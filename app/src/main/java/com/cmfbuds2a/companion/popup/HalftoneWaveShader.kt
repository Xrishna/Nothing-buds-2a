package com.cmfbuds2a.companion.popup

import android.graphics.RuntimeShader
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cmfbuds2a.companion.automation.WaveDotStyle
import com.cmfbuds2a.companion.automation.WaveSequenceConfig
import com.cmfbuds2a.companion.automation.WaveType
import kotlinx.coroutines.delay

/**
 * 1:1 AGSL port of the user's `Optical_Halftone_Lab` Liquid-Silk shader:
 * - Domain-warped 3D S-curve heightfield (`silkHeight`) + finite-difference surface normal (`silkSheen`).
 * - Grazing Blinn-Phong key light + Cauchy optical slope dispersion (Prism) vs pure platinum-silver (Mono).
 * - Unrolled 4-slot wave ripple perturbation (zero dynamic uniform array indexing for Adreno 710 safety).
 * - Premultiplied alpha output for crisp Skia / Compose compositing at 120 Hz.
 */
private const val LIQUID_SILK_BACKDROP_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uPrism;       // 0.0 = Platinum Silver, 1.0 = Cauchy Prism
uniform float uCell;        // Halftone dot pitch in physical pixels
uniform float uDispScale;   // Chromatic dispersion multiplier
uniform float uIntensity;   // Live shimmer level (1.0 connecting -> 0.68 connected, never off)
uniform float uBloom;       // Brief optical bloom crest on 3D reveal [0..1]
uniform float4 uR0;         // (nx, ny, startTime, strength)
uniform float4 uR1;
uniform float4 uR2;
uniform float4 uR3;

float rippleDelta(float2 uv, float t, float aspect, float4 rp) {
    if (rp.w <= 0.01) return 0.0;
    float age = t - rp.z;
    if (age < 0.0 || age >= 2.2) return 0.0;
    float2 dr = float2((uv.x - rp.x) * aspect, uv.y - rp.y);
    float dist = length(dr);
    float x = (dist - age * 0.68) * 9.0;
    float ring = exp(-(x * x));
    float fade = 1.0 - age / 2.2;
    return ring * fade * fade * rp.w * 0.48;
}

float silkHeight(float2 uv, float t, float aspect) {
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);
    float s = t * 0.58;

    float2 w = float2(
        0.22 * sin(p.y * 2.2 - s * 0.9 + p.x * 0.8),
        0.20 * cos(p.x * 2.0 + s * 0.75 - p.y * 0.7)
    );
    float2 q = p + w;

    float ang = 0.62 + 0.18 * sin(s * 0.45);
    float ca = cos(ang);
    float sa = sin(ang);
    float u1 = q.x * ca - q.y * sa;
    float u2 = q.x * sa + q.y * ca;

    float f1Base = 0.5 + 0.5 * cos(u1 * 3.15 - s * 1.55 + 0.55 * sin(u2 * 2.1 + s * 0.8));
    float f2Base = 0.5 + 0.5 * cos(u2 * 2.35 + s * 1.08 + 0.45 * cos(u1 * 2.4 - s * 0.9));
    float fold1 = pow(max(f1Base, 0.0001), 2.15);
    float fold2 = pow(max(f2Base, 0.0001), 2.65);

    float maskWave = 0.35 + 0.65 * smoothstep(-0.35, 0.65, sin(p.x * 1.35 + p.y * 1.15 - s * 0.72));
    float h = (fold1 * 0.72 + fold2 * 0.42) * maskWave;

    h += rippleDelta(uv, t, aspect, uR0);
    h += rippleDelta(uv, t, aspect, uR1);
    h += rippleDelta(uv, t, aspect, uR2);
    h += rippleDelta(uv, t, aspect, uR3);
    return clamp(h, 0.0, 1.35);
}

float silkSheen(float2 uv, float t, float aspect, out float2 gradOut) {
    float eps = 0.018;
    float hC = silkHeight(uv, t, aspect);
    float hX = silkHeight(uv + float2(eps, 0.0), t, aspect);
    float hY = silkHeight(uv + float2(0.0, eps), t, aspect);
    float2 grad = float2(hX - hC, hY - hC) / eps;
    gradOut = grad;

    float3 N = normalize(float3(-grad * 0.55, 1.0));
    float lAng = t * 0.28 + 0.85;
    float3 L = normalize(float3(cos(lAng) * 0.72, sin(lAng) * 0.55, 0.62));
    float3 H = normalize(L + float3(0.0, 0.0, 1.0));

    float diff = max(dot(N, L), 0.0);
    float spec = pow(max(dot(N, H), 0.0001), 6.0);
    float lum = hC * (0.58 + 0.42 * diff) + spec * 0.42 * smoothstep(0.08, 0.75, hC);
    return clamp(lum, 0.0, 1.0);
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float aspect = res.x / max(res.y, 1.0);

    float cell = max(uCell, 3.0);
    float2 cellIdx = floor(fragCoord / cell);
    float2 cellCenterPx = (cellIdx + 0.5) * cell;
    float2 cellUv = cellCenterPx / res;
    float2 local = (fragCoord - cellCenterPx) / cell;
    float distToDot = length(local);

    // Soft feathered rounded-rectangle inner edge vignette
    float2 vig = abs(cellUv - 0.5) * 2.0;
    float edgeFade = 1.0 - smoothstep(0.68, 1.04, max(vig.x, vig.y) * 0.84 + length(vig) * 0.16);
    edgeFade = mix(0.06, 1.0, edgeFade);

    float2 gradG;
    float lumG = silkSheen(cellUv, uTime, aspect, gradG) * edgeFade;
    float maxR = 0.415;
    float aa = 1.15 / cell;

    // Pure platinum-silver channel
    float eS = clamp(lumG * (uIntensity + uBloom * 0.42), 0.0, 1.0);
    float rS = smoothstep(0.05, 0.90, eS) * maxR;
    float dS = (1.0 - smoothstep(rS - aa, rS + aa, distToDot)) * smoothstep(0.03, 0.78, eS);
    float3 silverCol = float3(dS * 0.94, dS * 0.96, dS * 0.99);

    // Cauchy optical slope dispersion channel (ZERO per-cell confetti)
    float uDisp = 0.013 * uDispScale;
    float2 dispVec = gradG * uDisp + float2(0.016, 0.013) * uDispScale * 0.55;
    float2 gTmp;
    float lumR = silkSheen(cellUv + dispVec, uTime, aspect, gTmp) * edgeFade;
    float lumB = silkSheen(cellUv - dispVec, uTime, aspect, gTmp) * edgeFade;

    float boost = uIntensity + uBloom * 0.45;
    float eR = clamp(lumR * boost, 0.0, 1.0);
    float eG = clamp(lumG * boost, 0.0, 1.0);
    float eB = clamp(lumB * boost, 0.0, 1.0);

    float rR = smoothstep(0.05, 0.90, eR) * maxR;
    float rG = smoothstep(0.05, 0.90, eG) * maxR;
    float rB = smoothstep(0.05, 0.90, eB) * maxR;

    float dR = (1.0 - smoothstep(rR - aa, rR + aa, distToDot)) * smoothstep(0.03, 0.78, eR);
    float dG = (1.0 - smoothstep(rG - aa, rG + aa, distToDot)) * smoothstep(0.03, 0.78, eG);
    float dB = (1.0 - smoothstep(rB - aa, rB + aa, distToDot)) * smoothstep(0.03, 0.78, eB);

    float slopeMag = clamp(length(gradG) * 0.62, 0.0, 1.0);
    float safeGx = abs(gradG.x) < 0.0001 ? 0.0001 : gradG.x;
    float filmPhase = atan(gradG.y, safeGx) * 1.15 + lumG * 2.4 + uTime * 0.22;
    float3 coolBand = mix(float3(0.42, 0.68, 0.98), float3(0.46, 0.90, 0.84), 0.5 + 0.5 * sin(filmPhase));
    float3 warmBand = mix(float3(0.96, 0.64, 0.72), float3(0.76, 0.66, 0.96), 0.5 + 0.5 * cos(filmPhase));
    float3 pastelPrism = mix(coolBand, warmBand, 0.5 + 0.5 * sin(filmPhase * 0.85));

    float3 refracted = float3(dR, dG, dB);
    float3 tinted = mix(refracted, refracted * pastelPrism * 1.22, slopeMag * clamp(uDispScale, 0.0, 1.35) * 0.76);
    float peakNeutral = pow(max(eG, 0.0001), 2.15) * 0.52;
    float3 pearl = float3(0.96, 0.97, 1.0) * dG;
    float3 prismCol = mix(tinted, pearl, clamp(peakNeutral, 0.0, 0.76));

    float3 bgCol = mix(float3(0.024, 0.024, 0.032), float3(0.030, 0.030, 0.042), uPrism);
    float3 dotCol = mix(silverCol, prismCol, clamp(uPrism, 0.0, 1.0));

    // Soft centered optical bloom crest synchronized with the 3D bud reveal
    float centerDist = length((cellUv - 0.5) * float2(aspect * 0.85, 1.0));
    float bloomGlow = exp(-(centerDist * centerDist) * 4.5) * uBloom * 0.24;
    float3 finalRgb = bgCol + dotCol * (0.94 + uBloom * 0.16) + float3(0.84, 0.90, 1.0) * bloomGlow;
    return half4(clamp(finalRgb, float3(0.0), float3(1.0)), 1.0);
}
"""

/**
 * 1:1 AGSL port of `1_1_Video-Matched_Hexagonal_Halftone_Studio` Hexagonal Moiré shader.
 * Uses `p - r * floor(p / r)` instead of `mod` for guaranteed compatibility across Adreno SkSL.
 */
private const val HEX_MOIRE_BACKDROP_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uPrism;       // 0.0 = Silver, 1.0 = Chromatic Hex Moiré
uniform float uCell;        // Hex pitch in pixels
uniform float uDispScale;   // Chromatic scale offset multiplier
uniform float uIntensity;   // Live shimmer intensity
uniform float uBloom;       // Optical reveal bloom crest [0..1]

float2 safeMod(float2 x, float2 y) {
    return x - y * floor(x / y);
}

float hexSDF(float2 p) {
    float2 a = abs(p);
    return max(dot(a, float2(0.8660254, 0.5)), a.y) * 1.1547;
}

float silkRibbon(float2 uv, float t, float2 res) {
    float cyc = t * 1.256637 * 0.68;
    float aspect = res.x / max(res.y, 1.0);
    float2 p = (uv - 0.5) * 2.0;
    p.x *= aspect;

    float ang = -0.7854 + 0.82 * sin(cyc * 0.50) + 0.28 * cos(cyc * 1.0);
    float2 kDir = float2(cos(ang), sin(ang));
    float2 oDir = float2(-sin(ang), cos(ang));

    float2 bend = float2(
        0.18 * sin(p.y * 2.15 - cyc * 0.85 + 0.6 * p.x),
        0.18 * cos(p.x * 2.05 + cyc * 0.78 - 0.6 * p.y)
    );
    float2 q = p + bend;

    float travel = dot(q, kDir) * 2.75 - cyc * 1.65 + 0.42 * sin(dot(q, oDir) * 2.1 + cyc * 0.7);
    float crossEnv = 0.58 + 0.42 * sin(dot(p, oDir) * 1.65 - cyc * 0.95 + 0.8);
    float ribbon = pow(max(0.0001, cos(travel)), 2.2) * crossEnv;
    float edgeKiss = pow(max(0.0001, cos(dot(q, oDir) * 2.45 + cyc * 1.15)), 3.6) * 0.38;
    return clamp(ribbon + edgeKiss, 0.0, 1.15);
}

float evalHexChannel(float2 fc, float2 res, float t, float pitch, float scale, float2 shiftPx) {
    float2x2 rot16 = float2x2(0.9612617, -0.2756374, 0.2756374, 0.9612617);
    float2x2 inv16 = float2x2(0.9612617,  0.2756374, -0.2756374, 0.9612617);
    float2 center = res * 0.5;
    float2 p = (rot16 * ((fc - center) * scale + shiftPx)) / pitch;
    float2 r = float2(1.0, 1.7320508);
    float2 h = float2(0.5, 0.8660254);
    float2 a = safeMod(p, r) - h;
    float2 b = safeMod(p - h, r) - h;
    float2 gv = dot(a, a) < dot(b, b) ? a : b;

    float2 cellUV = ((inv16 * ((p - gv) * pitch) - shiftPx) / scale + center) / res;
    float wave = silkRibbon(cellUV, t, res);
    float dist = mix(length(gv), hexSDF(gv), 0.72);
    float radius = mix(0.055, 0.455, smoothstep(0.04, 0.98, wave));
    float aa = max(1.15 / pitch, 0.04);
    float mask = 1.0 - smoothstep(radius - aa, radius + aa, dist);
    return mask * (0.14 + 0.86 * smoothstep(0.02, 0.96, wave));
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float2 uv = fragCoord / res;
    float pitch = max(uCell, 4.0);
    float boost = uIntensity + uBloom * 0.35;

    float3 baseCol = float3(0.032, 0.032, 0.040);
    float gCh = evalHexChannel(fragCoord, res, uTime, pitch, 1.0, float2(0.0));
    float3 silver = mix(baseCol, float3(0.84, 0.86, 0.90), clamp(gCh * boost, 0.0, 1.0));

    float disp = uDispScale;
    float rCh = evalHexChannel(fragCoord, res, uTime, pitch, 1.0 - 0.018 * disp, float2( 0.24, -0.14) * pitch * disp);
    float bCh = evalHexChannel(fragCoord, res, uTime, pitch, 1.0 + 0.019 * disp, float2(-0.24,  0.16) * pitch * disp);
    float3 rawRGB = float3(rCh, gCh, bCh) * boost;
    float lum = dot(rawRGB, float3(0.299, 0.587, 0.114));
    float3 chromatic = mix(float3(lum), rawRGB * float3(0.92, 0.88, 0.98), 0.78);
    float3 prism = min(baseCol + chromatic * float3(0.82, 0.84, 0.90), float3(0.96, 0.97, 1.0));

    float3 col = mix(silver, prism, clamp(uPrism, 0.0, 1.0));
    float2 edge = min(uv, 1.0 - uv);
    float vig = smoothstep(0.0, 0.095, edge.x) * smoothstep(0.0, 0.095, edge.y);
    float bloom = exp(-dot(uv - 0.5, uv - 0.5) * 6.0) * uBloom * 0.20;
    col = mix(float3(0.018, 0.018, 0.024), col, 0.25 + 0.75 * vig) + float3(0.84, 0.90, 1.0) * bloom;
    return half4(clamp(col, float3(0.0), float3(1.0)), 1.0);
}
"""

/**
 * Fullscreen edge-to-edge halftone ripple field that emits traveling waves outward from the
 * **borders of the centered connecting pill** to the edges of the tablet display!
 * - Each of the 6 unrolled slots (`uR0..uR5`, `uP0..uP5`) carries its own optics:
 *   `0.0` = Monochromatic Platinum-Silver, `1.0` = Prism Cauchy Dispersion.
 * - Normal connecting wave (`strength ~ 1.0`): sleek expanding optical ring at 0.5s intervals.
 * - Connected climax wave (`strength >= 1.5`): massive high-amplitude full-diagonal shockwave
 *   sweeping edge-to-edge right as the pill morphs into the connected card!
 */
private const val EDGE_RIPPLE_FIELD_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uCell;         // Halftone dot pitch in physical pixels
uniform float uHexMode;      // 0.0 = square dot grid, 1.0 = rotated hex moiré grid
uniform float uDispScale;    // Prism dispersion scale
uniform float2 uOriginHalf;  // Half-size (px) of the connecting pill border origin
uniform float uOriginRadius; // Corner radius (px) of the connecting pill border
uniform float4 uR0;          // (nx, ny, startTime, strength)
uniform float4 uR1;
uniform float4 uR2;
uniform float4 uR3;
uniform float4 uR4;
uniform float4 uR5;
uniform float uP0;           // 0.0 = Mono Silver, 1.0 = Prism
uniform float uP1;
uniform float uP2;
uniform float uP3;
uniform float uP4;
uniform float uP5;

float2 safeMod(float2 x, float2 y) {
    return x - y * floor(x / y);
}

float hexSDF(float2 p) {
    float2 a = abs(p);
    return max(dot(a, float2(0.8660254, 0.5)), a.y) * 1.1547;
}

// Signed distance outside a centered rounded rectangle (pill border origin)
float pillBorderDistPx(float2 fc, float2 centerPx, float2 halfSize, float radius) {
    float2 q = abs(fc - centerPx) - (halfSize - float2(radius));
    float outD = length(max(q, float2(0.0)));
    float inD = min(max(q.x, q.y), 0.0);
    return max(outD + inD - radius, 0.0);
}

void accumRipple(
    float2 fc,
    float2 res,
    float diagPx,
    float4 rp,
    float isPrism,
    float dispScale,
    inout float3 accRgb,
    inout float accEnergy
) {
    if (rp.w <= 0.01) return;
    float age = uTime - rp.z;
    float isClimax = step(1.4, rp.w);
    float life = mix(1.95, 1.45, isClimax);
    if (age < 0.0 || age >= life) return;

    float progress = age / life;
    // Strong ease-out expansion so waves burst briskly off the pill border and glide to edges
    float eased = 1.0 - pow(max(1.0 - progress, 0.0001), mix(1.85, 2.55, isClimax));
    float maxDist = diagPx * mix(0.62, 0.78, isClimax);
    float waveFrontPx = eased * maxDist;

    float2 centerPx = rp.xy * res;
    float dBorder = pillBorderDistPx(fc, centerPx, uOriginHalf, uOriginRadius);
    float bandWidth = max(diagPx * mix(0.055, 0.115, isClimax) * (1.0 + progress * 0.45), 24.0);
    float delta = dBorder - waveFrontPx;

    float fade = (1.0 - smoothstep(0.0, 1.0, progress));
    fade = fade * fade * mix(0.95, 1.35, isClimax);

    // Subtle organic wave undulation along the expanding border ring so it feels alive like liquid silk
    float dxAng = fc.x - centerPx.x;
    float angle = atan(fc.y - centerPx.y, abs(dxAng) < 0.0001 ? 0.0001 : dxAng);
    float undul = 1.0 + 0.06 * sin(angle * 5.0 - uTime * 3.1 + rp.z * 2.0);
    float deltaW = delta / undul;

    // Monochromatic Platinum-Silver crest
    float monoNorm = deltaW / bandWidth;
    float monoCrest = exp(-(monoNorm * monoNorm)) * fade * min(rp.w, 1.35);
    float3 monoCol = float3(0.92, 0.95, 1.0) * monoCrest;

    // Prism Cauchy radial dispersion: R leads slightly ahead, G center, B trails behind
    float splitPx = bandWidth * 0.30 * clamp(dispScale, 0.15, 1.8);
    float rN = (deltaW - splitPx) / bandWidth;
    float gN = deltaW / bandWidth;
    float bN = (deltaW + splitPx) / bandWidth;

    float cR = exp(-(rN * rN));
    float cG = exp(-(gN * gN));
    float cB = exp(-(bN * bN));

    // Smooth thin-film angular pastel band (matches Optical_Halftone_Lab cool/warm thin film)
    float phase = angle * 1.4 + progress * 3.6 + uTime * 0.35;
    float3 cool = mix(float3(0.42, 0.72, 1.0), float3(0.42, 0.94, 0.88), 0.5 + 0.5 * sin(phase));
    float3 warm = mix(float3(1.0, 0.62, 0.78), float3(0.78, 0.64, 1.0), 0.5 + 0.5 * cos(phase));
    float3 film = mix(cool, warm, 0.5 + 0.5 * sin(phase * 0.85));

    float3 prismBase = float3(cR, cG, cB) * mix(float3(1.0), film * 1.28, 0.72);
    // Keep bright wave core pearlescent white
    prismBase = mix(prismBase, float3(0.96, 0.97, 1.0) * cG, pow(max(cG, 0.0001), 2.5) * 0.45);
    float3 prismCol = prismBase * fade * min(rp.w, 1.35);

    float energy = mix(monoCrest, max(cR, max(cG, cB)) * fade * min(rp.w, 1.35), isPrism);
    accRgb += mix(monoCol, prismCol, isPrism);
    accEnergy += energy;
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float diagPx = length(res);
    float cell = max(uCell, 4.0);

    float2 samplePx;
    float dotDist;
    if (uHexMode > 0.5) {
        float2x2 rot16 = float2x2(0.9612617, -0.2756374, 0.2756374, 0.9612617);
        float2x2 inv16 = float2x2(0.9612617,  0.2756374, -0.2756374, 0.9612617);
        float2 c = res * 0.5;
        float2 p = (rot16 * (fragCoord - c)) / (cell * 1.15);
        float2 r = float2(1.0, 1.7320508);
        float2 h = float2(0.5, 0.8660254);
        float2 a = safeMod(p, r) - h;
        float2 b = safeMod(p - h, r) - h;
        float2 gv = dot(a, a) < dot(b, b) ? a : b;
        samplePx = (inv16 * ((p - gv) * (cell * 1.15))) + c;
        dotDist = mix(length(gv), hexSDF(gv), 0.7);
    } else {
        float2 idx = floor(fragCoord / cell);
        samplePx = (idx + 0.5) * cell;
        dotDist = length((fragCoord - samplePx) / cell);
    }

    float3 accRgb = float3(0.0);
    float accEnergy = 0.0;
    accumRipple(samplePx, res, diagPx, uR0, uP0, uDispScale, accRgb, accEnergy);
    accumRipple(samplePx, res, diagPx, uR1, uP1, uDispScale, accRgb, accEnergy);
    accumRipple(samplePx, res, diagPx, uR2, uP2, uDispScale, accRgb, accEnergy);
    accumRipple(samplePx, res, diagPx, uR3, uP3, uDispScale, accRgb, accEnergy);
    accumRipple(samplePx, res, diagPx, uR4, uP4, uDispScale, accRgb, accEnergy);
    accumRipple(samplePx, res, diagPx, uR5, uP5, uDispScale, accRgb, accEnergy);

    if (accEnergy <= 0.008) {
        return half4(0.0);
    }

    float e = clamp(accEnergy, 0.0, 1.25);
    float maxR = 0.43;
    float radius = smoothstep(0.02, 0.86, e) * maxR;
    float aa = max(1.15 / cell, 0.05);
    float dotMask = 1.0 - smoothstep(radius - aa, radius + aa, dotDist);

    // Subtle soft halo strictly under the wave ring + crisp halftone dots
    float halo = clamp(e * 0.16, 0.0, 0.22);
    float alpha = clamp(dotMask * smoothstep(0.02, 0.65, e) * 0.92 + halo, 0.0, 0.95);
    float3 normCol = clamp(accRgb / max(accEnergy, 0.001), float3(0.0), float3(1.2));
    return half4(clamp(normCol * alpha, float3(0.0), float3(1.0)), alpha);
}
"""

data class RippleSlot(
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val startTimeSec: Float = -10f,
    val strength: Float = 0f,
    val isPrism: Boolean = false,
)

class RippleRingBuffer(val capacity: Int = 6) {
    private val slots = Array(capacity) { RippleSlot() }
    private var cursor = 0

    fun emit(
        nowSec: Float,
        type: WaveType,
        x: Float = 0.5f,
        y: Float = 0.5f,
        strength: Float = 1.0f,
    ) {
        slots[cursor] = RippleSlot(
            x = x,
            y = y,
            startTimeSec = nowSec,
            strength = strength,
            isPrism = type == WaveType.PRISM,
        )
        cursor = (cursor + 1) % capacity
    }

    fun clear() {
        for (i in slots.indices) {
            slots[i] = RippleSlot()
        }
        cursor = 0
    }

    fun get(index: Int): RippleSlot = slots[index.coerceIn(0, capacity - 1)]
}

@Composable
fun rememberContinuousFrameTimeSeconds(): State<Float> {
    val timeSec = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { frameNanos ->
                timeSec.floatValue = ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
            }
        }
    }
    return timeSec
}

@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Continuous 120 Hz AGSL halftone wave modifier reading frame time ONLY inside `drawBehind`
 * (zero Compose recompositions per frame). Never turns off after connecting; softens cleanly
 * from `1.0f` to `0.68f` so the 3D Dark Grey CMF Buds 2a pop cleanly above the living wave.
 */
@Composable
fun Modifier.halftoneWaveShimmer(
    isConnected: Boolean,
    dotPitch: Dp = 5.4.dp,
    waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    prismTargetOverride: Float? = null,
    bloomCrest: Float = 0f,
    rippleBuffer: RippleRingBuffer? = null,
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled()
    val density = LocalDensity.current
    val pitchPx = with(density) { (dotPitch.coerceIn(4.0.dp, 9.0.dp)).toPx() }
    val timeState = rememberContinuousFrameTimeSeconds()
    val intensityState = animateFloatAsState(
        targetValue = if (isConnected) 0.68f else 1.0f,
        animationSpec = spring(stiffness = 180f, dampingRatio = 0.85f),
        label = "halftoneIntensity",
    )
    val prismTarget = prismTargetOverride ?: waveConfig.resolveBackdropPrismFactor(null)
    val prismState = animateFloatAsState(
        targetValue = prismTarget,
        animationSpec = spring(stiffness = 120f, dampingRatio = 0.9f),
        label = "halftonePrism",
    )

    val useHex = waveConfig.dotStyle == WaveDotStyle.HEX_MOIRE
    val shader = remember(useHex) {
        RuntimeShader(if (useHex) HEX_MOIRE_BACKDROP_AGSL else LIQUID_SILK_BACKDROP_AGSL)
    }
    val brush = remember(shader) { ShaderBrush(shader) }

    return this.drawBehind {
        val t = if (reducedMotion) 0.6f else timeState.value
        shader.setFloatUniform("uRes", size.width, size.height)
        shader.setFloatUniform("uTime", t)
        shader.setFloatUniform("uPrism", prismState.value)
        shader.setFloatUniform("uCell", pitchPx)
        shader.setFloatUniform("uDispScale", waveConfig.sanitizedDispersion)
        shader.setFloatUniform("uIntensity", intensityState.value)
        shader.setFloatUniform("uBloom", if (reducedMotion) 0f else bloomCrest.coerceIn(0f, 1f))
        if (!useHex) {
            for (i in 0 until 4) {
                val rp = rippleBuffer?.get(i) ?: RippleSlot()
                shader.setFloatUniform("uR$i", rp.x, rp.y, rp.startTimeSec, rp.strength)
            }
        }
        drawRect(brush = brush, size = size)
    }
}

@Composable
fun HalftoneWaveBackdrop(
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    dotPitch: Dp = 5.4.dp,
    waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    prismTargetOverride: Float? = null,
    bloomCrest: Float = 0f,
    rippleBuffer: RippleRingBuffer? = null,
) {
    Spacer(
        modifier = modifier.halftoneWaveShimmer(
            isConnected = isConnected,
            dotPitch = dotPitch,
            waveConfig = waveConfig,
            prismTargetOverride = prismTargetOverride,
            bloomCrest = bloomCrest,
            rippleBuffer = rippleBuffer,
        ),
    )
}

/**
 * Fullscreen edge-to-edge halftone ripple field radiating outward from the centered connecting
 * pill borders (`originHalfWidthDp × originHalfHeightDp`, `originCornerRadiusDp`).
 * Pass a shared [rippleBuffer] and [frameTimeState] so climax bursts and connecting intervals
 * synchronize cleanly with the popup card morph.
 */
@Composable
fun EdgeToEdgeRippleField(
    rippleBuffer: RippleRingBuffer,
    frameTimeState: State<Float>,
    waveConfig: WaveSequenceConfig,
    modifier: Modifier = Modifier,
    originHalfWidth: Dp = 132.dp,
    originHalfHeight: Dp = 44.dp,
    originCornerRadius: Dp = 28.dp,
    dotPitch: Dp = 5.6.dp,
) {
    val reducedMotion = rememberReducedMotionEnabled()
    if (reducedMotion || !waveConfig.hasAnyWaveEnabled) return

    val density = LocalDensity.current
    val pitchPx = with(density) { dotPitch.coerceIn(4.0.dp, 9.0.dp).toPx() }
    val halfWPx = with(density) { originHalfWidth.toPx() }
    val halfHPx = with(density) { originHalfHeight.toPx() }
    val cornerPx = with(density) { originCornerRadius.toPx() }

    val shader = remember { RuntimeShader(EDGE_RIPPLE_FIELD_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }

    Spacer(
        modifier = modifier.drawBehind {
            shader.setFloatUniform("uRes", size.width, size.height)
            shader.setFloatUniform("uTime", frameTimeState.value)
            shader.setFloatUniform("uCell", pitchPx)
            shader.setFloatUniform("uHexMode", if (waveConfig.dotStyle == WaveDotStyle.HEX_MOIRE) 1f else 0f)
            shader.setFloatUniform("uDispScale", waveConfig.sanitizedDispersion)
            shader.setFloatUniform("uOriginHalf", halfWPx, halfHPx)
            shader.setFloatUniform("uOriginRadius", cornerPx)
            for (i in 0 until 6) {
                val rp = rippleBuffer.get(i)
                shader.setFloatUniform("uR$i", rp.x, rp.y, rp.startTimeSec, rp.strength)
                shader.setFloatUniform("uP$i", if (rp.isPrism) 1f else 0f)
            }
            drawRect(brush = brush, size = size)
        },
    )
}

/**
 * Emits ripples automatically at `waveConfig.sanitizedIntervalMs` while [isEmitting] is true,
 * calling [onWaveEmitted] with each emitted [WaveType] so callers can mirror the active wave optics.
 */
@Composable
fun AutoRippleEmitter(
    isEmitting: Boolean,
    waveConfig: WaveSequenceConfig,
    rippleBuffer: RippleRingBuffer,
    frameTimeState: State<Float>,
    onWaveEmitted: (index: Int, type: WaveType) -> Unit = { _, _ -> },
) {
    LaunchedEffect(isEmitting, waveConfig.mode, waveConfig.monoEnabled, waveConfig.prismEnabled, waveConfig.sanitizedIntervalMs) {
        if (!isEmitting || !waveConfig.hasAnyWaveEnabled) return@LaunchedEffect
        var idx = 0
        while (true) {
            val type = waveConfig.resolveRippleType(idx)
            if (type != null) {
                rippleBuffer.emit(
                    nowSec = frameTimeState.value,
                    type = type,
                    x = 0.5f,
                    y = 0.5f,
                    strength = 1.0f,
                )
                onWaveEmitted(idx, type)
                idx++
            }
            delay(waveConfig.sanitizedIntervalMs.toLong())
        }
    }
}

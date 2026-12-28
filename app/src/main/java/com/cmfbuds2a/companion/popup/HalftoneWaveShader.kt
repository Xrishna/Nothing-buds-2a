package com.cmfbuds2a.companion.popup

import android.graphics.RuntimeShader
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cmfbuds2a.companion.automation.WaveDotStyle
import com.cmfbuds2a.companion.automation.WaveSequenceConfig
import com.cmfbuds2a.companion.automation.WaveType
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 1:1 AGSL port of the user's `shimmer-reveal_(1)-yyamtu.html` + `VID_20261228_095021.mp4`:
 * - Exact 19.8° rotated hexagonal lattice (`cos = 0.94, sin = 0.342`).
 * - Exact sub-pixel horizontal chromatic RGB dot shift (`±0.26 * pitch`) in Prism mode,
 *   producing OLED optical lens dispersion rather than flat rainbow noise!
 * - Pure deep-black voids crossed by broad diagonal silk light curtains.
 * - Feathered rounded-rectangle inner border SDF glow (`1 - smoothstep(-feather, 4.5, sd)`).
 * - Unrolled 4-slot touch ripple perturbation (zero dynamic uniform array indexing for Adreno).
 */
private const val SHIMMER_CARD_BACKDROP_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uPrism;       // 0.0 = Mono Platinum-Silver, 1.0 = Chromatic RGB Shift Prism
uniform float uCell;        // Hex/Square dot pitch in px
uniform float uDispScale;   // Chromatic dispersion shift multiplier
uniform float uIntensity;   // 1.0 connecting -> 0.72 connected (always alive behind 3D buds!)
uniform float uBloom;       // Brief optical crest on reveal [0..1]
uniform float uCornerPx;    // Rounded-rect corner radius in px
uniform float uSquareMode;  // 0.0 = 19.8° Hex lattice (shimmer-reveal), 1.0 = Square liquid-silk grid
uniform float4 uR0;         // (nx, ny, startTime, strength)
uniform float4 uR1;
uniform float4 uR2;
uniform float4 uR3;

float2 safeMod(float2 x, float2 y) {
    return x - y * floor(x / y);
}

// Exact hx(p) from shimmer-reveal.html (19.8° rotated hexagonal lattice)
float2 hx(float2 p, float pitch) {
    float2x2 rot = float2x2(0.94, -0.342, 0.342, 0.94);
    float2 q = (rot * p) / pitch;
    float2 r = float2(1.0, 1.7320508);
    float2 a = safeMod(q, r) - r * 0.5;
    float2 b = safeMod(q - r * 0.5, r) - r * 0.5;
    return dot(a, a) < dot(b, b) ? a : b;
}

float dotShape(float2 p, float pitch, float squareMode) {
    if (squareMode > 0.5) {
        float2 idx = floor(p / pitch);
        float2 local = p - (idx + 0.5) * pitch;
        return smoothstep(pitch * 0.44, pitch * 0.14, length(local));
    }
    return smoothstep(pitch * 0.44, pitch * 0.16, length(hx(p, pitch)) * pitch);
}

float rippleWave(float2 uv, float t, float aspect, float4 rp) {
    if (rp.w <= 0.01) return 0.0;
    float age = t - rp.z;
    if (age < 0.0 || age >= 1.9) return 0.0;
    float2 dr = float2((uv.x - rp.x) * aspect, uv.y - rp.y);
    float dist = length(dr);
    float x = (dist - age * 0.72) * 8.5;
    float fade = 1.0 - age / 1.9;
    return exp(-(x * x)) * fade * fade * rp.w * 0.70;
}

// Broad volumetric diagonal light curtains matching VID_20261228_095021.mp4
float fieldLum(float2 uv, float t, float aspect) {
    float2 p = float2((uv.x - 0.5) * aspect, uv.y - 0.5);
    float s = t * 0.72;

    // Slow sweeping diagonal curtain sweeping corner-to-corner
    float ang = -0.78 + 0.62 * sin(s * 0.48) + 0.22 * cos(s * 0.92);
    float ca = cos(ang);
    float sa = sin(ang);
    float u1 = p.x * ca - p.y * sa;
    float u2 = p.x * sa + p.y * ca;

    // S-curve volumetric bend
    float warp = 0.24 * sin(u2 * 2.1 - s * 0.85) + 0.12 * cos(u1 * 1.8 + s * 0.62);
    float band1 = 0.5 + 0.5 * cos((u1 + warp) * 3.10 - s * 1.38);
    float band2 = 0.5 + 0.5 * cos((u2 - warp * 0.7) * 2.15 + s * 0.95);
    float curtain1 = pow(max(band1, 0.0001), 2.8);
    float curtain2 = pow(max(band2, 0.0001), 3.4);

    // Broad traveling breathing void so corners dip cleanly into velvet black
    float env = 0.30 + 0.70 * smoothstep(-0.25, 0.72, sin(p.x * 1.45 - p.y * 1.25 + s * 0.65));
    float h = (curtain1 * 0.86 + curtain2 * 0.38) * env;

    // Secondary opposing corner kiss light
    float cornerSweep = pow(max(0.5 + 0.5 * sin(p.x * 2.3 + p.y * 2.1 - s * 1.15), 0.0001), 4.2);
    h += cornerSweep * 0.34;

    h += rippleWave(uv, t, aspect, uR0);
    h += rippleWave(uv, t, aspect, uR1);
    h += rippleWave(uv, t, aspect, uR2);
    h += rippleWave(uv, t, aspect, uR3);
    return clamp(h, 0.0, 1.35);
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float2 uv = fragCoord / res;
    float aspect = res.x / max(res.y, 1.0);
    float pitch = max(uCell, 4.0);

    // Rounded-rectangle SDF feathered inner border glow matching shimmer-reveal.html
    float rad = min(uCornerPx, min(res.x, res.y) * 0.45);
    float2 q = abs(fragCoord - res * 0.5) - res * 0.5 + float2(rad);
    float sd = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - rad;
    float edgeMask = 1.0 - smoothstep(-min(res.x, res.y) * 0.095, 4.5, sd);
    // Subtle luminous border catch-light strictly where a curtain crosses the rim
    float rimCatch = smoothstep(-22.0, -2.0, sd) * (1.0 - smoothstep(-2.0, 1.5, sd));

    float lum = fieldLum(uv, uTime, aspect);
    float shiftPx = pitch * 0.26 * clamp(uDispScale, 0.0, 1.8) * uPrism;

    // Exact shimmer-reveal chromatic dot shift: R shifted +x, G center, B shifted -x
    float dR = dotShape(fragCoord + float2(shiftPx, 0.0), pitch, uSquareMode);
    float dG = dotShape(fragCoord, pitch, uSquareMode);
    float dB = dotShape(fragCoord - float2(shiftPx, 0.0), pitch, uSquareMode);
    float3 dots = float3(dR, dG, dB);

    // Subtle macro thin-film sheen strictly along wave slopes (zero confetti)
    float eps = 0.015;
    float lx = fieldLum(uv + float2(eps, 0.0), uTime, aspect);
    float ly = fieldLum(uv + float2(0.0, eps), uTime, aspect);
    float2 grad = float2(lx - lum, ly - lum) / eps;
    float slope = clamp(length(grad) * 0.42, 0.0, 1.0);
    float safeGx = abs(grad.x) < 0.0001 ? 0.0001 : grad.x;
    float phase = atan(grad.y, safeGx) + lum * 2.2 + uTime * 0.3;
    float3 cool = mix(float3(0.54, 0.78, 1.0), float3(0.56, 0.94, 0.90), 0.5 + 0.5 * sin(phase));
    float3 warm = mix(float3(1.0, 0.72, 0.84), float3(0.82, 0.72, 1.0), 0.5 + 0.5 * cos(phase));
    float3 film = mix(cool, warm, 0.5 + 0.5 * sin(phase * 0.7));

    // shimmer-reveal.html formula: field * (0.42 + 0.88 * dots) with velvet dark base
    float boost = uIntensity + uBloom * 0.55;
    float3 monoField = float3(lum) * (0.28 + 0.88 * dG) * float3(0.95, 0.96, 1.0);
    float3 prismField = float3(lum) * (0.26 + 0.94 * dots) * mix(float3(1.0), film * 1.18, slope * uDispScale * 0.65);

    float3 col = mix(monoField, prismField, clamp(uPrism, 0.0, 1.0)) * (boost * 0.78);
    // Add crisp luminous rim reflection catching along the rounded glass border
    col += mix(float3(0.92, 0.94, 0.98), film, uPrism * 0.55) * rimCatch * lum * boost * 0.36;

    // Brief optical bloom crest washing out from center during 3D reveal
    float cDist = length((uv - 0.5) * float2(aspect * 0.85, 1.0));
    col += float3(0.86, 0.91, 1.0) * exp(-(cDist * cDist) * 4.0) * uBloom * 0.28;

    float3 bg = float3(0.016, 0.016, 0.022);
    float3 finalRgb = bg + col * (0.22 + 0.78 * edgeMask);
    return half4(clamp(finalRgb, float3(0.0), float3(1.0)), 1.0);
}
"""

/**
 * Exact 1:1 `shimmer-reveal.html` reveal wave overlay rendered **over** the 3D Dark Grey
 * CMF Buds 2a during transition (`uProgress: 0 -> 1`, ~0.85s):
 * - Diagonal sweeping cloud opens bright light pockets around the 3D buds (`reveal_zoom.jpg`).
 * - Luminous crest (`+ t.rgb * 1.7 - 0.5`) flashes along the leading edge.
 * - Sparkling pinpoint micro-dot lattice (`KK` 19° grid, `1.3..3.3px`) sweeps right across the
 *   revealing buds before settling cleanly transparent so the interactive 3D model shines through!
 */
private const val SHIMMER_REVEAL_OVERLAY_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uProgress;   // 0.0 = hidden under shimmer veil, 1.0 = crystal clear 3D buds
uniform float uPrism;      // 0.0 = Mono silver crest, 1.0 = Chromatic glint crest
uniform float uCornerPx;

float2 safeMod(float2 x, float2 y) {
    return x - y * floor(x / y);
}

float microDotMask(float2 p) {
    // Rotated fine sparkle grid matching shimmer-reveal KK lattice
    float2x2 rot = float2x2(0.946, -0.324, 0.324, 0.946);
    float2 q = (rot * p) / 9.2;
    float2 r = float2(1.0, 1.7320508);
    float2 a = safeMod(q, r) - r * 0.5;
    float2 b = safeMod(q - r * 0.5, r) - r * 0.5;
    float2 g = dot(a, a) < dot(b, b) ? a : b;
    float d = length(g) * 9.2;
    return 1.0 - smoothstep(1.1, 2.9, d);
}

half4 main(float2 fragCoord) {
    if (uProgress >= 0.995) return half4(0.0);
    float2 res = max(uRes, float2(1.0));
    float2 uv = fragCoord / res;

    // Diagonal sweeping wave front (bottom-right -> center -> top-left, matching reveal_zoom.jpg)
    float diag = (uv.x * 0.58 + (1.0 - uv.y) * 0.42);
    float organic = 0.085 * sin(uv.y * 8.5 + uTime * 2.4) + 0.055 * cos(uv.x * 7.2 - uTime * 1.9);
    float waveFront = uProgress * 1.48 - 0.24;
    float d = diag + organic - waveFront;

    // Dark shroud ahead of the wave (reveals 3D buds cleanly behind wave)
    float shroud = smoothstep(-0.18, 0.14, d) * (1.0 - smoothstep(0.72, 1.0, uProgress));

    // Bright luminous crest flash right along the sweep boundary
    float crest = exp(-(d * d) / 0.018) * sin(clamp(uProgress, 0.0, 1.0) * 3.1415926);
    float sparkle = microDotMask(fragCoord) * smoothstep(-0.34, 0.0, d) * (1.0 - smoothstep(0.05, 0.34, d));
    sparkle *= (1.0 - smoothstep(0.65, 1.0, uProgress));

    // Subtle prism split on crest edges
    float3 crestTint = mix(
        float3(0.95, 0.97, 1.0),
        float3(0.84 + 0.16 * sin(uv.x * 6.0 + uTime), 0.90, 0.94 + 0.06 * cos(uv.y * 6.0)),
        uPrism * 0.72
    );

    float3 flashRgb = crestTint * (crest * 0.85 + sparkle * 0.92);
    float alpha = clamp(shroud * 0.92 + crest * 0.58 + sparkle * 0.55, 0.0, 0.95);
    float3 premul = shroud * float3(0.02, 0.022, 0.028) + flashRgb * (1.0 - shroud * 0.45);
    return half4(clamp(premul, float3(0.0), float3(1.0)), alpha);
}
"""

/**
 * Futuristic fullscreen edge-to-edge halftone wave field inspired by `VID_20261228_095021.mp4`
 * and `shimmer-reveal.html`:
 * - waves radiate outward from the **centered connecting pill's exact rounded border SDF**.
 * - **Razor-sharp rotated hexagonal lattice** (`19.8°`, `hx(p)`) with **true sub-pixel RGB
 *   horizontal chromatic shift** on Prism waves and **liquid platinum-silver** on Mono waves!
 * - Smooth feathered curtain tail + luminous leading specular filament + breathtaking climax wave.
 * - All 6 slots unrolled explicitly (zero dynamic uniform array indexing for Adreno 710 safety).
 */
private const val EDGE_RIPPLE_FIELD_AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float uCell;         // Halftone dot pitch in px
uniform float uSquareMode;   // 0.0 = 19.8° Hex (shimmer-reveal), 1.0 = Square liquid-silk
uniform float uDispScale;    // Chromatic shift multiplier
uniform float2 uOriginHalf;  // Half-size (px) of the connecting pill border
uniform float uOriginRadius; // Corner radius (px) of the connecting pill border
uniform float4 uR0;          // (nx, ny, startTime, strength)
uniform float4 uR1;
uniform float4 uR2;
uniform float4 uR3;
uniform float4 uR4;
uniform float4 uR5;
uniform float uP0;           // 0.0 = Mono Platinum-Silver, 1.0 = Prism Chromatic Shift
uniform float uP1;
uniform float uP2;
uniform float uP3;
uniform float uP4;
uniform float uP5;

float2 safeMod(float2 x, float2 y) {
    return x - y * floor(x / y);
}

float2 hx(float2 p, float pitch) {
    float2x2 rot = float2x2(0.94, -0.342, 0.342, 0.94);
    float2 q = (rot * p) / pitch;
    float2 r = float2(1.0, 1.7320508);
    float2 a = safeMod(q, r) - r * 0.5;
    float2 b = safeMod(q - r * 0.5, r) - r * 0.5;
    return dot(a, a) < dot(b, b) ? a : b;
}

float dotShape(float2 p, float pitch, float squareMode) {
    if (squareMode > 0.5) {
        float2 idx = floor(p / pitch);
        float2 local = p - (idx + 0.5) * pitch;
        return smoothstep(pitch * 0.44, pitch * 0.14, length(local));
    }
    return smoothstep(pitch * 0.43, pitch * 0.15, length(hx(p, pitch)) * pitch);
}

// Signed distance outside a centered rounded rectangle matching the pill border
float pillBorderDistPx(float2 fc, float2 centerPx, float2 halfSize, float radius) {
    float2 q = abs(fc - centerPx) - (halfSize - float2(radius));
    float outD = length(max(q, float2(0.0)));
    float inD = min(max(q.x, q.y), 0.0);
    return max(outD + inD - radius, 0.0);
}

void accumFutureWave(
    float2 fc,
    float2 res,
    float diagPx,
    float4 rp,
    float isPrism,
    inout float3 accTint,
    inout float accEnergy,
    inout float accPrismWeight,
    inout float accFilament
) {
    if (rp.w <= 0.01) return;
    float age = uTime - rp.z;
    float isClimax = step(1.4, rp.w);
    float life = mix(1.90, 1.40, isClimax);
    if (age < 0.0 || age >= life) return;

    float prog = age / life;
    // Snappy optical burst off the pill border, gliding smoothly to display edges
    float eased = 1.0 - pow(max(1.0 - prog, 0.0001), mix(2.05, 2.65, isClimax));
    float frontPx = eased * diagPx * mix(0.60, 0.80, isClimax);

    float2 centerPx = rp.xy * res;
    float dBorder = pillBorderDistPx(fc, centerPx, uOriginHalf, uOriginRadius);

    // Subtle organic liquid bend around the pill perimeter
    float dx = fc.x - centerPx.x;
    float ang = atan(fc.y - centerPx.y, abs(dx) < 0.0001 ? 0.0001 : dx);
    float bend = 1.0 + 0.045 * sin(ang * 4.0 - uTime * 2.6 + rp.z * 1.7);
    float delta = (dBorder - frontPx) / bend;

    // Asymmetric wave: razor-sharp leading filament + silky trailing halftone wake!
    float leadW = max(diagPx * mix(0.022, 0.048, isClimax), 16.0);
    float tailW = max(diagPx * mix(0.095, 0.195, isClimax) * (0.85 + prog * 0.55), 54.0);
    float w = delta >= 0.0 ? leadW : tailW;
    float n = delta / w;
    float curtain = exp(-(n * n));

    // Crisp leading edge optical filament right at the advancing rim
    float filN = delta / max(leadW * 0.36, 6.0);
    float filament = exp(-(filN * filN)) * mix(0.55, 1.15, isClimax);

    float env = (1.0 - smoothstep(0.0, 1.0, prog));
    env = env * env * mix(1.0, 1.45, isClimax);
    float energy = (curtain * 0.92 + filament * 0.55) * env * min(rp.w, 1.45);

    // Subtle thin-film prism gradient (cool sapphire/aqua <-> soft lilac/rose, zero neon garishness)
    float phase = ang * 1.1 + prog * 2.8 + uTime * 0.4;
    float3 cool = mix(float3(0.46, 0.74, 1.0), float3(0.46, 0.95, 0.88), 0.5 + 0.5 * sin(phase));
    float3 warm = mix(float3(1.0, 0.68, 0.82), float3(0.78, 0.68, 1.0), 0.5 + 0.5 * cos(phase));
    float3 film = mix(cool, warm, 0.5 + 0.5 * sin(phase * 0.75));
    float3 silver = float3(0.95, 0.96, 1.0);
    float3 waveTint = mix(silver, mix(silver, film, 0.72), isPrism);

    accTint += waveTint * energy;
    accEnergy += energy;
    accPrismWeight += isPrism * energy;
    accFilament += filament * env;
}

half4 main(float2 fragCoord) {
    float2 res = max(uRes, float2(1.0));
    float diagPx = length(res);
    float pitch = max(uCell, 4.0);

    float3 accTint = float3(0.0);
    float accEnergy = 0.0;
    float accPrismW = 0.0;
    float accFil = 0.0;

    accumFutureWave(fragCoord, res, diagPx, uR0, uP0, accTint, accEnergy, accPrismW, accFil);
    accumFutureWave(fragCoord, res, diagPx, uR1, uP1, accTint, accEnergy, accPrismW, accFil);
    accumFutureWave(fragCoord, res, diagPx, uR2, uP2, accTint, accEnergy, accPrismW, accFil);
    accumFutureWave(fragCoord, res, diagPx, uR3, uP3, accTint, accEnergy, accPrismW, accFil);
    accumFutureWave(fragCoord, res, diagPx, uR4, uP4, accTint, accEnergy, accPrismW, accFil);
    accumFutureWave(fragCoord, res, diagPx, uR5, uP5, accTint, accEnergy, accPrismW, accFil);

    if (accEnergy <= 0.01) {
        return half4(0.0);
    }

    float prismAmt = clamp(accPrismW / max(accEnergy, 0.001), 0.0, 1.0);
    float shiftPx = pitch * 0.28 * clamp(uDispScale, 0.0, 1.8) * prismAmt;
    float dR = dotShape(fragCoord + float2(shiftPx, 0.0), pitch, uSquareMode);
    float dG = dotShape(fragCoord, pitch, uSquareMode);
    float dB = dotShape(fragCoord - float2(shiftPx, 0.0), pitch, uSquareMode);
    float3 dots = float3(dR, dG, dB);

    float e = clamp(accEnergy, 0.0, 1.35);
    float3 baseTint = clamp(accTint / max(accEnergy, 0.001), float3(0.0), float3(1.2));
    // Volumetric optical dot illumination + subtle glass filament rim
    float3 rgb = baseTint * e * (0.14 + 0.96 * dots) + baseTint * clamp(accFil, 0.0, 0.8) * 0.30;
    float alpha = clamp(e * (0.18 + 0.72 * max(dR, max(dG, dB))) + accFil * 0.22, 0.0, 0.92);
    return half4(clamp(rgb, float3(0.0), float3(1.0)), alpha);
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
        for (i in slots.indices) slots[i] = RippleSlot()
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
 * Continuous 120 Hz AGSL shimmer-reveal card backdrop (`shimmer-reveal.html` 1:1 port).
 * Reads frame time ONLY inside `drawBehind` (zero per-frame Compose recompositions).
 */
@Composable
fun Modifier.halftoneWaveShimmer(
    isConnected: Boolean,
    dotPitch: Dp = 5.4.dp,
    cornerRadius: Dp = 24.dp,
    waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    prismTargetOverride: Float? = null,
    bloomCrest: Float = 0f,
    rippleBuffer: RippleRingBuffer? = null,
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled()
    val density = LocalDensity.current
    val pitchPx = with(density) { (dotPitch.coerceIn(4.0.dp, 9.5.dp)).toPx() }
    val cornerPx = with(density) { cornerRadius.toPx() }
    val timeState = rememberContinuousFrameTimeSeconds()
    val intensityState = animateFloatAsState(
        targetValue = if (isConnected) 0.72f else 1.0f,
        animationSpec = spring(stiffness = 180f, dampingRatio = 0.85f),
        label = "shimmerIntensity",
    )
    val prismTarget = prismTargetOverride ?: waveConfig.resolveBackdropPrismFactor(null)
    val prismState = animateFloatAsState(
        targetValue = prismTarget,
        animationSpec = spring(stiffness = 120f, dampingRatio = 0.9f),
        label = "shimmerPrism",
    )

    val shader = remember { RuntimeShader(SHIMMER_CARD_BACKDROP_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }
    val squareMode = if (waveConfig.dotStyle == WaveDotStyle.SILK_SQUARE) 1f else 0f

    return this.drawBehind {
        val t = if (reducedMotion) 0.6f else timeState.value
        shader.setFloatUniform("uRes", size.width, size.height)
        shader.setFloatUniform("uTime", t)
        shader.setFloatUniform("uPrism", prismState.value)
        shader.setFloatUniform("uCell", pitchPx)
        shader.setFloatUniform("uDispScale", waveConfig.sanitizedDispersion)
        shader.setFloatUniform("uIntensity", intensityState.value)
        shader.setFloatUniform("uBloom", if (reducedMotion) 0f else bloomCrest.coerceIn(0f, 1f))
        shader.setFloatUniform("uCornerPx", cornerPx)
        shader.setFloatUniform("uSquareMode", squareMode)
        for (i in 0 until 4) {
            val rp = rippleBuffer?.get(i) ?: RippleSlot()
            shader.setFloatUniform("uR$i", rp.x, rp.y, rp.startTimeSec, rp.strength)
        }
        drawRect(brush = brush, size = size)
    }
}

@Composable
fun HalftoneWaveBackdrop(
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    dotPitch: Dp = 5.4.dp,
    cornerRadius: Dp = 24.dp,
    waveConfig: WaveSequenceConfig = WaveSequenceConfig(),
    prismTargetOverride: Float? = null,
    bloomCrest: Float = 0f,
    rippleBuffer: RippleRingBuffer? = null,
) {
    Spacer(
        modifier = modifier.halftoneWaveShimmer(
            isConnected = isConnected,
            dotPitch = dotPitch,
            cornerRadius = cornerRadius,
            waveConfig = waveConfig,
            prismTargetOverride = prismTargetOverride,
            bloomCrest = bloomCrest,
            rippleBuffer = rippleBuffer,
        ),
    )
}

/**
 * Diagonal sparkling sweep overlay placed **above** the 3D buds during the reveal phase
 * (`uProgress: 0 -> 1`), replicating `shimmer-reveal.html` & `VID_20261228_094652.mp4`!
 */
@Composable
fun ShimmerRevealSweepOverlay(
    progress: Float,
    prismFactor: Float,
    cornerRadius: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    if (progress >= 0.995f) return
    val reducedMotion = rememberReducedMotionEnabled()
    if (reducedMotion) return
    val density = LocalDensity.current
    val cornerPx = with(density) { cornerRadius.toPx() }
    val timeState = rememberContinuousFrameTimeSeconds()
    val shader = remember { RuntimeShader(SHIMMER_REVEAL_OVERLAY_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }

    Spacer(
        modifier = modifier.drawBehind {
            shader.setFloatUniform("uRes", size.width, size.height)
            shader.setFloatUniform("uTime", timeState.value)
            shader.setFloatUniform("uProgress", progress.coerceIn(0f, 1f))
            shader.setFloatUniform("uPrism", prismFactor.coerceIn(0f, 1f))
            shader.setFloatUniform("uCornerPx", cornerPx)
            drawRect(brush = brush, size = size)
        },
    )
}

/**
 * Fullscreen futuristic edge-to-edge halftone ripple field radiating outward from the
 * centered connecting pill border SDF with sub-pixel RGB chromatic shift & sharp leading filaments.
 */
@Composable
fun EdgeToEdgeRippleField(
    rippleBuffer: RippleRingBuffer,
    frameTimeState: State<Float>,
    waveConfig: WaveSequenceConfig,
    modifier: Modifier = Modifier,
    originHalfWidth: Dp = 148.dp,
    originHalfHeight: Dp = 50.dp,
    originCornerRadius: Dp = 32.dp,
    dotPitch: Dp = 5.4.dp,
) {
    val reducedMotion = rememberReducedMotionEnabled()
    if (reducedMotion || !waveConfig.hasAnyWaveEnabled) return

    val density = LocalDensity.current
    val pitchPx = with(density) { dotPitch.coerceIn(4.0.dp, 9.5.dp).toPx() }
    val halfWPx = with(density) { originHalfWidth.toPx() }
    val halfHPx = with(density) { originHalfHeight.toPx() }
    val cornerPx = with(density) { originCornerRadius.toPx() }
    val squareMode = if (waveConfig.dotStyle == WaveDotStyle.SILK_SQUARE) 1f else 0f

    val shader = remember { RuntimeShader(EDGE_RIPPLE_FIELD_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }

    Spacer(
        modifier = modifier.drawBehind {
            shader.setFloatUniform("uRes", size.width, size.height)
            shader.setFloatUniform("uTime", frameTimeState.value)
            shader.setFloatUniform("uCell", pitchPx)
            shader.setFloatUniform("uSquareMode", squareMode)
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
 * Exact `shimmer-reveal.html` 3-dot wave spinner (`D.s` phase-offset harmonic orbit dots).
 */
@Composable
fun ThreeDotWaveSpinner(
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val t = rememberContinuousFrameTimeSeconds()
    Canvas(modifier = modifier.width(28.dp).height(16.dp)) {
        val cy = size.height * 0.5f
        val r = 2.6.dp.toPx()
        val spacing = 9.dp.toPx()
        val startX = (size.width - spacing * 2f) * 0.5f
        for (i in 0 until 3) {
            val phase = t.value * 4.8f - i * 0.85f
            val dy = sin(phase) * 3.8.dp.toPx()
            val alpha = 0.50f + 0.50f * (0.5f + 0.5f * cos(phase - PI.toFloat() * 0.25f))
            drawCircle(
                color = accentColor.copy(alpha = alpha.coerceIn(0.35f, 1f)),
                radius = r * (0.85f + 0.20f * alpha),
                center = Offset(startX + i * spacing, cy + dy),
            )
        }
    }
}

/**
 * Exact `shimmer-reveal.html` left-to-right gradient mask wipe status label (`0.28s`).
 */
@Composable
fun WipeStatusText(
    text: String,
    color: Color,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier,
) {
    val wipe = remember(text) { Animatable(0f) }
    LaunchedEffect(text) {
        wipe.snapTo(0f)
        wipe.animateTo(1.35f, tween(280, easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)))
    }
    Box(
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val g = wipe.value
                val startFrac = (g - 0.35f).coerceIn(0f, 1f)
                val endFrac = g.coerceIn(0.01f, 1f)
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black,
                        startFrac to Color.Black,
                        endFrac to Color.Transparent,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            letterSpacing = 0.3.sp,
            maxLines = 1,
        )
    }
}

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

package com.cmfbuds2a.companion.popup

import android.graphics.RuntimeShader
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Continuous 120 Hz AGSL RuntimeShader sculptural 3D halftone dot-matrix wave backdrop.
 * Inspired directly by the user's Screenrecorder halftone studies & demo video:
 * - Organic flowing diagonal topographic ribbon crests in luminous silver-white dots.
 * - Frame-time state is read ONLY inside `Modifier.drawBehind` for ZERO Compose recompositions at 120 Hz.
 * - Never shuts off after connecting: gently softens intensity from `1.0f` (Connecting) to `0.68f`
 *   (Connected) so the Dark Grey CMF Buds 2a float crisply above the living wave field.
 */
private const val HALFTONE_WAVE_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iPitchPx;
uniform float iIntensity;

half4 main(float2 fragCoord) {
    float2 res = max(iResolution, float2(1.0));
    float pitch = max(iPitchPx, 4.0);

    // Grid cell coordinates & centered local dot offset
    float2 cellIdx = floor(fragCoord / pitch);
    float2 cellCenter = (cellIdx + 0.5) * pitch;
    float2 delta = fragCoord - cellCenter;
    float dist = length(delta);

    // Normalized coordinates centered on viewport
    float2 cUv = cellCenter / res;
    float2 p = cUv - float2(0.5, 0.5);

    // Organic domain warp simulating undulating 3D topographic cloth/ribbon mesh
    float warpA = sin(cUv.x * 5.2 + iTime * 0.72) * 0.22;
    float warpB = cos(cUv.y * 4.4 - iTime * 0.58) * 0.18;
    float2 wUv = cUv + float2(warpB, warpA);

    // Layered sculptural diagonal wave ridges (sharp bright crests, deep dark troughs)
    float ridge1 = sin((wUv.x * 6.8 - wUv.y * 5.4) + iTime * 1.15);
    float ridge2 = sin((wUv.x * 3.6 + wUv.y * 7.2) - iTime * 0.85);
    float ridge3 = cos((wUv.x * 9.5 + wUv.y * 3.1) + iTime * 0.62);

    float elev = 0.5 + 0.5 * (0.48 * ridge1 + 0.34 * ridge2 + 0.18 * ridge3);
    // Emphasize luminous topographic crests like a 3D dot-matrix wireframe sheet
    float crest = pow(clamp(elev, 0.0, 1.0), 1.45);
    float band = smoothstep(0.58, 0.96, elev);

    // Radial soft vignette that keeps corners velvety charcoal
    float r = length(p * float2(1.08, 1.05));
    float vignette = 1.0 - smoothstep(0.28, 0.74, r);

    // Subtle cool-warm iridescent micro-edge glint along bright wave crests (seen in Screenrecorder)
    float specShift = sin((cUv.x - cUv.y) * 8.0 + iTime * 0.9);
    half3 tint = mix(
        half3(0.84, 0.87, 0.93),
        half3(0.92, 0.91, 0.89),
        half(0.5 + 0.5 * specShift)
    );

    float maxDotR = pitch * 0.39;
    float dotR = maxDotR * (0.14 + 0.86 * crest) * (0.38 + 0.62 * vignette);
    float aa = 0.95;
    float dotMask = 1.0 - smoothstep(dotR - aa, dotR + aa, dist);

    // Luminous backdrop haze strictly beneath crests so 3D dark grey buds pop dramatically
    float centerGlow = exp(-r * r * 4.8) * 0.10 * iIntensity;
    float alpha = dotMask * vignette * (0.08 + 0.44 * crest + 0.18 * band) * iIntensity;
    half3 finalRgb = tint * alpha + half3(0.76, 0.80, 0.88) * centerGlow;
    float finalAlpha = clamp(alpha + centerGlow, 0.0, 0.72);

    return half4(finalRgb, finalAlpha);
}
"""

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
fun Modifier.halftoneWaveShimmer(
    isConnected: Boolean,
    dotPitch: Dp = 4.6.dp,
): Modifier {
    val density = LocalDensity.current
    val pitchPx = with(density) { dotPitch.toPx() }
    val timeState = rememberContinuousFrameTimeSeconds()
    val intensityState = animateFloatAsState(
        targetValue = if (isConnected) 0.68f else 1.0f,
        animationSpec = spring(stiffness = 180f, dampingRatio = 0.85f),
        label = "halftoneIntensity",
    )
    val shader = remember { RuntimeShader(HALFTONE_WAVE_AGSL) }
    val brush = remember(shader) { ShaderBrush(shader) }

    return this.drawBehind {
        shader.setFloatUniform("iResolution", size.width, size.height)
        shader.setFloatUniform("iTime", timeState.value)
        shader.setFloatUniform("iPitchPx", pitchPx)
        shader.setFloatUniform("iIntensity", intensityState.value)
        drawRect(brush = brush, size = size)
    }
}

@Composable
fun HalftoneWaveBackdrop(
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    dotPitch: Dp = 4.6.dp,
) {
    Spacer(modifier = modifier.halftoneWaveShimmer(isConnected = isConnected, dotPitch = dotPitch))
}

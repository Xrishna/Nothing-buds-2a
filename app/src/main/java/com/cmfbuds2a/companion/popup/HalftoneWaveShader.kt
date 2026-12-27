package com.cmfbuds2a.companion.popup

import android.graphics.RuntimeShader
import androidx.compose.animation.core.LinearEasing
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
 * Continuous 120 Hz AGSL RuntimeShader halftone dot-matrix wave background.
 *
 * CRITICAL DESIGN:
 * - Frame-time state is read ONLY inside `Modifier.drawBehind` so Compose performs
 *   ZERO recompositions at 120 Hz.
 * - Never shuts off after connecting: gently softens intensity from `1.0f` (Connecting)
 *   to `0.62f` (Connected) so the luminous silver-white dot-matrix wave continues flowing
 *   continuously behind and around the 3D dark grey CMF Buds 2a.
 */
private const val HALFTONE_WAVE_AGSL = """
uniform float2 iResolution;
uniform float iTime;
uniform float iPitchPx;
uniform float iIntensity;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(iResolution, float2(1.0));
    float pitch = max(iPitchPx, 4.0);

    // Grid cell coordinates & centered local dot offset
    float2 cellIdx = floor(fragCoord / pitch);
    float2 cellCenter = (cellIdx + 0.5) * pitch;
    float2 delta = fragCoord - cellCenter;
    float dist = length(delta);

    // Normalized cell position for smooth organic diagonal waves
    float2 cUv = cellCenter / max(iResolution, float2(1.0));

    // Dual diagonal interference waves + subtle radial breath around earbud hero center
    float w1 = sin((cUv.x * 6.5 - cUv.y * 5.2) + iTime * 1.35);
    float w2 = sin((cUv.x * 4.0 + cUv.y * 7.8) - iTime * 0.92);
    float2 hero = cUv - float2(0.5, 0.48);
    float r = length(hero * float2(1.15, 1.0));
    float ripple = sin(r * 13.0 - iTime * 1.85);

    float wave = 0.5 + 0.5 * (0.45 * w1 + 0.30 * w2 + 0.25 * ripple);
    wave = smoothstep(0.18, 0.95, wave);

    // Soft dark edge vignette so dots melt cleanly into the #111114 glassmorphic card
    float vignette = 1.0 - smoothstep(0.24, 0.72, r);
    // Keep hero silhouette luminous and crisp behind dark grey matte hardware
    float centerGlow = exp(-r * r * 5.4) * 0.11 * iIntensity;

    float maxDotR = pitch * 0.36;
    float dotR = maxDotR * (0.18 + 0.82 * wave) * (0.35 + 0.65 * vignette);
    float aa = 1.0;
    float dotMask = 1.0 - smoothstep(dotR - aa, dotR + aa, dist);

    // Silver-white dot tint with soft cool-zinc specular shimmer
    float alpha = dotMask * vignette * (0.10 + 0.38 * wave) * iIntensity;
    half3 dotColor = half3(0.84, 0.86, 0.90);
    half3 glowColor = half3(0.76, 0.79, 0.85);
    half3 finalRgb = dotColor * alpha + glowColor * centerGlow;
    float finalAlpha = clamp(alpha + centerGlow, 0.0, 0.65);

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
        targetValue = if (isConnected) 0.64f else 1.0f,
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

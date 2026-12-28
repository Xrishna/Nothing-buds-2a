package com.cmfbuds2a.companion.automation

/**
 * Pure Kotlin wave & ripple configuration shared by the AGSL shader engine,
 * popup overlay controller, Wave Studio preferences, and unit tests.
 */
enum class WaveType(val shortLabel: String) {
    MONO_SILVER("Mono"),
    PRISM("Prism"),
}

enum class WaveSequenceMode(val label: String, val shortLabel: String) {
    ALT_MONO_PRISM("Alternating: Mono → Prism", "Mono ↔ Prism"),
    ALT_PRISM_MONO("Alternating: Prism → Mono", "Prism ↔ Mono"),
    MONO_ONLY("Monochromatic Silver Only", "Mono Only"),
    PRISM_ONLY("Prism Chromatic Only", "Prism Only"),
    CUSTOM_TWO_MONO_ONE_PRISM("Pattern: 2× Mono → Prism", "2 Mono : 1 Prism"),
}

enum class WaveDotStyle(val label: String, val shortLabel: String) {
    SILK_SQUARE("Liquid Silk (Square Grid)", "Liquid Silk"),
    HEX_MOIRE("Hexagonal Moiré", "Hex Moiré"),
}

enum class WaveConnectedClimax(val label: String, val shortLabel: String) {
    FOLLOW_LAST("Follow Sequence", "Follow"),
    PRISM("Large Prism Wave", "Prism"),
    MONO("Large Mono Wave", "Mono"),
}

data class WaveSequenceConfig(
    val mode: WaveSequenceMode = WaveSequenceMode.ALT_MONO_PRISM,
    val monoEnabled: Boolean = true,
    val prismEnabled: Boolean = true,
    val rippleIntervalMs: Int = 500,
    val edgeToEdgeEnabled: Boolean = true,
    val dotStyle: WaveDotStyle = WaveDotStyle.SILK_SQUARE,
    val dotPitchDp: Float = 5.4f,
    val prismDispersion: Float = 1.0f,
    val climaxMode: WaveConnectedClimax = WaveConnectedClimax.FOLLOW_LAST,
) {
    val sanitizedIntervalMs: Int
        get() = rippleIntervalMs.coerceIn(250, 1200)

    val sanitizedPitchDp: Float
        get() = dotPitchDp.coerceIn(4.0f, 9.0f)

    val sanitizedDispersion: Float
        get() = prismDispersion.coerceIn(0.0f, 1.8f)

    val hasAnyWaveEnabled: Boolean
        get() = monoEnabled || prismEnabled

    /**
     * Resolves which wave optics (Monochromatic Platinum-Silver or Prism Cauchy Dispersion)
     * should fire for zero-based [rippleIndex], respecting individual enable toggles.
     * Returns `null` when both wave types are turned off.
     */
    fun resolveRippleType(rippleIndex: Int): WaveType? {
        if (!monoEnabled && !prismEnabled) return null
        if (monoEnabled && !prismEnabled) return WaveType.MONO_SILVER
        if (!monoEnabled && prismEnabled) return WaveType.PRISM

        val safeIdx = rippleIndex.coerceAtLeast(0)
        return when (mode) {
            WaveSequenceMode.ALT_MONO_PRISM -> if (safeIdx % 2 == 0) WaveType.MONO_SILVER else WaveType.PRISM
            WaveSequenceMode.ALT_PRISM_MONO -> if (safeIdx % 2 == 0) WaveType.PRISM else WaveType.MONO_SILVER
            WaveSequenceMode.MONO_ONLY -> WaveType.MONO_SILVER
            WaveSequenceMode.PRISM_ONLY -> WaveType.PRISM
            WaveSequenceMode.CUSTOM_TWO_MONO_ONE_PRISM -> if (safeIdx % 3 == 2) WaveType.PRISM else WaveType.MONO_SILVER
        }
    }

    /**
     * Resolves the large connected climax wave fired when the buds finish syncing.
     */
    fun resolveClimaxType(emittedRippleCount: Int): WaveType? {
        if (!monoEnabled && !prismEnabled) return null
        if (monoEnabled && !prismEnabled) return WaveType.MONO_SILVER
        if (!monoEnabled && prismEnabled) return WaveType.PRISM

        return when (climaxMode) {
            WaveConnectedClimax.MONO -> WaveType.MONO_SILVER
            WaveConnectedClimax.PRISM -> WaveType.PRISM
            WaveConnectedClimax.FOLLOW_LAST -> {
                val lastIdx = (emittedRippleCount - 1).coerceAtLeast(0)
                resolveRippleType(lastIdx)
            }
        }
    }

    /**
     * Continuous shader `uPrism` target (`0f` = Silver, `1f` = Prism) for the live connected backdrop.
     */
    fun resolveBackdropPrismFactor(activeWave: WaveType?): Float = when {
        !monoEnabled && prismEnabled -> 1f
        monoEnabled && !prismEnabled -> 0f
        activeWave == WaveType.PRISM -> 1f
        activeWave == WaveType.MONO_SILVER -> 0f
        mode == WaveSequenceMode.PRISM_ONLY -> 1f
        else -> 0f
    }

    fun sequencePreviewLabels(count: Int = 4): List<String> =
        (0 until count).mapNotNull { resolveRippleType(it)?.shortLabel }
}

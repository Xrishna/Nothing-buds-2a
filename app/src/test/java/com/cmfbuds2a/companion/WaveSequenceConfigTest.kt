package com.cmfbuds2a.companion

import com.cmfbuds2a.companion.automation.WaveConnectedClimax
import com.cmfbuds2a.companion.automation.WaveSequenceConfig
import com.cmfbuds2a.companion.automation.WaveSequenceMode
import com.cmfbuds2a.companion.automation.WaveType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveSequenceConfigTest {
    @Test
    fun alternatingMonoPrism_cyclesEveryRipple() {
        val cfg = WaveSequenceConfig(mode = WaveSequenceMode.ALT_MONO_PRISM)
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(0))
        assertEquals(WaveType.PRISM, cfg.resolveRippleType(1))
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(2))
        assertEquals(WaveType.PRISM, cfg.resolveRippleType(3))
        assertEquals(listOf("Mono", "Prism", "Mono", "Prism"), cfg.sequencePreviewLabels(4))
    }

    @Test
    fun alternatingPrismMono_startsWithPrism() {
        val cfg = WaveSequenceConfig(mode = WaveSequenceMode.ALT_PRISM_MONO)
        assertEquals(WaveType.PRISM, cfg.resolveRippleType(0))
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(1))
        assertEquals(WaveType.PRISM, cfg.resolveRippleType(2))
    }

    @Test
    fun customTwoMonoOnePrism_matchesPattern() {
        val cfg = WaveSequenceConfig(mode = WaveSequenceMode.CUSTOM_TWO_MONO_ONE_PRISM)
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(0))
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(1))
        assertEquals(WaveType.PRISM, cfg.resolveRippleType(2))
        assertEquals(WaveType.MONO_SILVER, cfg.resolveRippleType(3))
    }

    @Test
    fun disablingOneWaveType_forcesEnabledType() {
        val monoOnly = WaveSequenceConfig(
            mode = WaveSequenceMode.PRISM_ONLY,
            monoEnabled = true,
            prismEnabled = false,
        )
        assertEquals(WaveType.MONO_SILVER, monoOnly.resolveRippleType(0))
        assertEquals(WaveType.MONO_SILVER, monoOnly.resolveClimaxType(3))
        assertEquals(0f, monoOnly.resolveBackdropPrismFactor(WaveType.PRISM), 0.001f)

        val prismOnly = WaveSequenceConfig(
            mode = WaveSequenceMode.MONO_ONLY,
            monoEnabled = false,
            prismEnabled = true,
        )
        assertEquals(WaveType.PRISM, prismOnly.resolveRippleType(0))
        assertEquals(WaveType.PRISM, prismOnly.resolveClimaxType(3))
        assertEquals(1f, prismOnly.resolveBackdropPrismFactor(WaveType.MONO_SILVER), 0.001f)
    }

    @Test
    fun disablingBothWaveTypes_mutesRipplesAndClimax() {
        val off = WaveSequenceConfig(monoEnabled = false, prismEnabled = false)
        assertFalse(off.hasAnyWaveEnabled)
        assertNull(off.resolveRippleType(0))
        assertNull(off.resolveClimaxType(4))
        assertTrue(off.sequencePreviewLabels(4).isEmpty())
    }

    @Test
    fun climaxWave_followsSequenceOrExplicitOverride() {
        val follow = WaveSequenceConfig(
            mode = WaveSequenceMode.ALT_MONO_PRISM,
            climaxMode = WaveConnectedClimax.FOLLOW_LAST,
        )
        assertEquals(WaveType.PRISM, follow.resolveClimaxType(2))
        assertEquals(WaveType.MONO_SILVER, follow.resolveClimaxType(3))

        val forcePrism = follow.copy(climaxMode = WaveConnectedClimax.PRISM)
        assertEquals(WaveType.PRISM, forcePrism.resolveClimaxType(3))

        val forceMono = follow.copy(climaxMode = WaveConnectedClimax.MONO)
        assertEquals(WaveType.MONO_SILVER, forceMono.resolveClimaxType(2))
    }

    @Test
    fun parameterSanitization_clampsToSafeRanges() {
        val extreme = WaveSequenceConfig(
            rippleIntervalMs = 50,
            dotPitchDp = 25f,
            prismDispersion = -2f,
        )
        assertEquals(250, extreme.sanitizedIntervalMs)
        assertEquals(9.0f, extreme.sanitizedPitchDp, 0.001f)
        assertEquals(0.0f, extreme.sanitizedDispersion, 0.001f)
    }
}

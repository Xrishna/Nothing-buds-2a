package com.cmfbuds2a.companion.audio

import android.content.Context
import android.media.audiofx.DynamicsProcessing
import android.provider.Settings
import android.util.Log

/**
 * System Audio Polish:
 * 1) Global 10-band parametric AutoEQ (built-in CMF Buds 2a bass-taming preset) +
 *    gentle Night Dialogue Compressor via Android `DynamicsProcessing` (API 28+).
 * 2) 1-tap `bluetooth_disable_absolute_volume` toggle helper (via WRITE_SECURE_SETTINGS or Shizuku).
 */
class SystemAudioPolish(private val context: Context) {
    companion object {
        private const val TAG = "CMFBuds2a_AudioPolish"
        private val BAND_FREQS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

        /**
         * CMF Buds 2a bass-taming Harman-leaning 10-band AutoEQ preset (dB):
         * gently trims the warm 62–250 Hz mid-bass hump and opens 4–8 kHz air.
         */
        val BUDS_2A_BASS_TAME_DB = floatArrayOf(-1.5f, -3.5f, -3.0f, -1.5f, 0.5f, 1.0f, 1.5f, 2.0f, 1.5f, 0.5f)
    }

    private var dynamicsProcessing: DynamicsProcessing? = null

    fun apply(autoEqEnabled: Boolean, nightCompressorEnabled: Boolean) {
        if (!autoEqEnabled && !nightCompressorEnabled) {
            release()
            return
        }
        runCatching {
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                /* channelCount = */ 2,
                /* preEqInUse = */ autoEqEnabled,
                /* preEqBandCount = */ BAND_FREQS.size,
                /* mbcInUse = */ nightCompressorEnabled,
                /* mbcBandCount = */ 1,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* limiterInUse = */ nightCompressorEnabled,
            ).build()

            release()
            val dp = DynamicsProcessing(0, /* global audio session */ 0, cfg)

            if (autoEqEnabled) {
                val eq = DynamicsProcessing.Eq(true, true, BAND_FREQS.size)
                BAND_FREQS.forEachIndexed { idx, freq ->
                    eq.getBand(idx).apply {
                        isEnabled = true
                        cutoffFrequency = freq
                        gain = BUDS_2A_BASS_TAME_DB[idx]
                    }
                }
                dp.setPreEqAllChannelsTo(eq)
            }

            if (nightCompressorEnabled) {
                val mbc = DynamicsProcessing.Mbc(true, true, 1)
                mbc.getBand(0).apply {
                    isEnabled = true
                    cutoffFrequency = 20_000f
                    attackTime = 12f
                    releaseTime = 160f
                    ratio = 3.2f
                    threshold = -24f
                    kneeWidth = 6f
                    noiseGateThreshold = -65f
                    expanderRatio = 1f
                    preGain = 0f
                    postGain = 4.5f
                }
                dp.setMbcAllChannelsTo(mbc)
                dp.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(true, true, 0, 5f, 80f, 10f, -1.5f, 0f),
                )
            }

            dp.enabled = true
            dynamicsProcessing = dp
            Log.i(TAG, "DynamicsProcessing applied eq=$autoEqEnabled nightComp=$nightCompressorEnabled")
        }.onFailure {
            Log.w(TAG, "DynamicsProcessing unavailable on this session: ${it.message}")
        }
    }

    fun release() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
    }

    fun isAbsoluteVolumeDisabled(): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "bluetooth_disable_absolute_volume", 0) == 1
    }.getOrDefault(false)

    fun trySetAbsoluteVolumeDisabledDirect(disabled: Boolean): Boolean = runCatching {
        Settings.Global.putInt(
            context.contentResolver,
            "bluetooth_disable_absolute_volume",
            if (disabled) 1 else 0,
        )
    }.getOrDefault(false)
}

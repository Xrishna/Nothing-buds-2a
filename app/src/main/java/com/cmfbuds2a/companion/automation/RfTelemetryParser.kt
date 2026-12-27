package com.cmfbuds2a.companion.automation

/**
 * Live RF Link & Audio Codec telemetry parsed from `dumpsys bluetooth_manager`.
 *
 * Verified directly against real Android 16 / HyperOS 3 Redmi Pad Pro 5G dumpsys:
 * `mCodecConfig: {codecName:AAC,mCodecType:1,mCodecPriority:2001,mSampleRate:0x1(44100),mBitsPerSample:0x1(16),mChannelMode:0x2(STEREO),...}`
 */
data class RfTelemetry(
    val codecName: String = "AAC",
    val sampleRateHz: Int? = null,
    val bitsPerSample: Int? = null,
    val channelMode: String? = null,
    val bitrateKbps: Int? = null,
    val rssiDbm: Int? = null,
    val glitchCount: Int? = null,
    val retransmissionCount: Int? = null,
) {
    val badgeText: String
        get() = buildString {
            append(codecName)
            if (sampleRateHz != null) append(" ${sampleRateHz / 1000.0}k".removeSuffix(".0k").replace("k", "kHz"))
        }
}

object RfTelemetryParser {
    private val CODEC_LINE = Regex("mCodecConfig:\\s*\\{([^}]+)\\}")
    private val CODEC_NAME = Regex("codecName:([A-Za-z0-9_+\\- ]+)")
    private val SAMPLE_RATE = Regex("mSampleRate:0x[0-9a-fA-F]+\\((\\d+)\\)")
    private val BITS = Regex("mBitsPerSample:0x[0-9a-fA-F]+\\((\\d+)\\)")
    private val CHANNEL = Regex("mChannelMode:0x[0-9a-fA-F]+\\(([A-Z|_]+)\\)")
    private val RSSI = Regex("(?:RSSI|rssi|mRssi)\\s*[:=]\\s*(-?\\d+)")
    private val GLITCH = Regex("(?:glitch(?:es|_count)?|mGlitchCount)\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val RETRANS = Regex("(?:retrans(?:mit|mission)?(?:_count)?|mRetransmissionCount)\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val BITRATE = Regex("(?:bitrate|bitRate|mBitrate)\\s*[:=]\\s*(\\d+)", RegexOption.IGNORE_CASE)

    fun parse(dumpsys: String): RfTelemetry {
        if (dumpsys.isBlank()) return RfTelemetry()
        val codecBlock = CODEC_LINE.find(dumpsys)?.groupValues?.getOrNull(1) ?: ""
        val codecName = CODEC_NAME.find(codecBlock)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it != "null" && it.isNotEmpty() }
            ?: Regex("Current Codec:\\s*([A-Za-z0-9_+\\-]+)").find(dumpsys)?.groupValues?.getOrNull(1)
            ?: "AAC"

        val sampleRate = SAMPLE_RATE.find(codecBlock)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val bits = BITS.find(codecBlock)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val channel = CHANNEL.find(codecBlock)?.groupValues?.getOrNull(1)
        val rssi = RSSI.find(dumpsys)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in -120..20 }
        val glitches = GLITCH.find(dumpsys)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val retrans = RETRANS.find(dumpsys)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val bitrate = BITRATE.find(dumpsys)?.groupValues?.getOrNull(1)?.toIntOrNull()

        return RfTelemetry(
            codecName = codecName,
            sampleRateHz = sampleRate,
            bitsPerSample = bits,
            channelMode = channel,
            bitrateKbps = bitrate,
            rssiDbm = rssi,
            glitchCount = glitches,
            retransmissionCount = retrans,
        )
    }
}

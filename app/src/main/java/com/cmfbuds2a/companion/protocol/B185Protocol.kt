package com.cmfbuds2a.companion.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Hardware-verified protocol constants, frame builder, inbound stream reassembler,
 * and state decoders for CMF by Nothing Buds 2a (Model B185, Dark Grey 70F8E3).
 *
 * See docs/B185_PROTOCOL.md for complete capture verification notes.
 */
object B185Protocol {
    const val HEADER_SYNC: Byte = 0x55
    const val HEADER_B1_STANDARD: Byte = 0x60
    const val HEADER_B1_PUSH: Byte = 0x20
    const val HEADER_B2_STANDARD: Byte = 0x01
    const val HEADER_B2_PUSH: Byte = 0x00
    const val HEADER_SIZE = 8
    const val MAX_PAYLOAD_LEN = 512

    /** Primary Nothing/CMF RFCOMM SPP control service UUID (resolve via SDP, never hardcode channel). */
    val SPP_CONTROL_UUID: UUID = UUID.fromString("aeac4a03-dff5-498f-843a-34487cf133eb")

    /** Secondary Fast Pair passive model-ID service UUID. */
    val FAST_PAIR_MODEL_UUID: UUID = UUID.fromString("df21fe2c-2515-4fdb-8886-f12c4d67927c")

    /** BLE Fast Pair advertising service UUID (0xFE2C) for instant lid-open wake-up. */
    val FAST_PAIR_BLE_UUID: UUID = UUID.fromString("0000fe2c-0000-1000-8000-00805f9b34fb")

    /** Known B185 Fast Pair 3-byte Model IDs. 70F8E3 is hardware-verified Dark Grey. */
    val KNOWN_B185_MODEL_IDS: Set<String> = setOf("70F8E3", "ED5412", "509CAE")

    // Verified Read Commands (0xC0xx -> reply 0x40xx)
    const val CMD_BATTERY_READ = 0xC007
    const val CMD_BATTERY_REPLY = 0x4007
    const val CMD_BATTERY_PUSH = 0xE001

    const val CMD_FIRMWARE_READ = 0xC042
    const val CMD_FIRMWARE_REPLY = 0x4042

    const val CMD_ANC_READ = 0xC01E
    const val CMD_ANC_REPLY = 0x401E
    const val CMD_ANC_PUSH = 0xE003
    const val CMD_ANC_PUSH_ALT = 0x6003

    const val CMD_EQ_MODE_READ = 0xC050
    const val CMD_EQ_MODE_REPLY = 0x4050

    const val CMD_CUSTOM_EQ_READ = 0xC044
    const val CMD_CUSTOM_EQ_REPLY = 0x4044

    const val CMD_BASS_READ = 0xC04E
    const val CMD_BASS_REPLY = 0x404E

    const val CMD_LOW_LATENCY_READ = 0xC041
    const val CMD_LOW_LATENCY_REPLY = 0x4041

    const val CMD_GESTURES_READ = 0xC018
    const val CMD_GESTURES_REPLY = 0x4018

    const val CMD_DUAL_CONN_READ = 0xC027
    const val CMD_DUAL_CONN_REPLY = 0x4027

    const val CMD_DUAL_LIST_READ = 0xC028
    const val CMD_DUAL_LIST_REPLY = 0x4028
    const val CMD_DUAL_CONN_PUSH = 0xE00E

    const val CMD_MODEL_ID_READ = 0xC01C
    const val CMD_MODEL_ID_REPLY = 0x401C

    // Verified Write Commands (0xF0xx -> ACK 0x70xx)
    const val CMD_ANC_SET = 0xF00F
    const val CMD_ANC_ACK = 0x700F

    const val CMD_EQ_MODE_SET = 0xF01D
    const val CMD_EQ_MODE_ACK = 0x701D

    const val CMD_BASS_SET = 0xF051 // Hardware-verified on B185 firmware 1.0.1.60!
    const val CMD_BASS_ACK = 0x7051

    const val CMD_LOW_LATENCY_SET = 0xF040 // Hardware-verified 1-byte payload on B185!
    const val CMD_LOW_LATENCY_ACK = 0x7040

    const val CMD_DUAL_CONN_SET = 0xF01A
    const val CMD_DUAL_CONN_ACK = 0x701A

    const val CMD_UTC_TIME_SET = 0xF00A
    const val CMD_UTC_TIME_ACK = 0x700A

    // Experimental (gated behind Debug toggle — not captured on B185 hardware)
    const val CMD_FIND_MY_RING_EXPERIMENTAL = 0xF002
    const val CMD_CUSTOM_EQ_SET_EXPERIMENTAL = 0xF041
}

enum class AncMode(val wireCode: Int, val label: String, val shortLabel: String) {
    ANC_ON(0x01, "Noise Cancellation", "ANC"),
    TRANSPARENCY(0x07, "Transparency", "Trans."),
    OFF(0x05, "Off", "Off");

    companion object {
        fun fromWire(code: Int): AncMode? = when (code and 0xFF) {
            0x01, 0x02, 0x03, 0x04 -> ANC_ON
            0x07 -> TRANSPARENCY
            0x05 -> OFF
            else -> null
        }
    }
}

enum class EqPreset(val wireWrite: Int, val label: String) {
    DIRAC(0x07, "Dirac"),
    ROCK(0x01, "Rock"),
    ELECTRONIC(0x02, "Electronic"),
    POP(0x03, "Pop"),
    VOCALS(0x04, "Vocals"),
    CLASSICAL(0x05, "Classical"),
    CUSTOM(0x06, "Custom");

    companion object {
        fun fromWire(code: Int): EqPreset? = when (code and 0xFF) {
            0x00, 0x07 -> DIRAC
            0x01 -> ROCK
            0x02 -> ELECTRONIC
            0x03 -> POP
            0x04 -> VOCALS
            0x05 -> CLASSICAL
            0x06 -> CUSTOM
            else -> null
        }
    }
}

data class BatteryComponent(
    val percent: Int,
    val isCharging: Boolean,
)

data class BatteryStatus(
    val left: BatteryComponent? = null,
    val right: BatteryComponent? = null,
    val case: BatteryComponent? = null,
) {
    val lowestActiveBudPercent: Int?
        get() = listOfNotNull(
            left?.takeIf { !it.isCharging }?.percent,
            right?.takeIf { !it.isCharging }?.percent,
        ).minOrNull() ?: listOfNotNull(left?.percent, right?.percent).minOrNull()
}

data class RawSppFrame(
    val headerB1: Int,
    val headerB2: Int,
    val commandId: Int,
    val opId: Int,
    val payload: ByteArray,
    val rawBytes: ByteArray,
    val crcStatus: CrcStatus,
) {
    enum class CrcStatus { VALID_FULL, VALID_PAYLOAD, MISSING_OR_UNVERIFIED, MISMATCH }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawSppFrame) return false
        return headerB1 == other.headerB1 &&
            headerB2 == other.headerB2 &&
            commandId == other.commandId &&
            opId == other.opId &&
            payload.contentEquals(other.payload) &&
            rawBytes.contentEquals(other.rawBytes) &&
            crcStatus == other.crcStatus
    }

    override fun hashCode(): Int {
        var r = headerB1
        r = 31 * r + headerB2
        r = 31 * r + commandId
        r = 31 * r + opId
        r = 31 * r + payload.contentHashCode()
        r = 31 * r + rawBytes.contentHashCode()
        r = 31 * r + crcStatus.hashCode()
        return r
    }
}

/**
 * Rolling 1..255 operation ID counter for outbound Nothing/CMF SPP frames.
 */
class OpCounter {
    private var current = 0

    @Synchronized
    fun next(): Int {
        current = if (current >= 255) 1 else current + 1
        return current
    }

    @Synchronized
    fun reset() {
        current = 0
    }
}

/**
 * Strictly typed encoder for verified B185 outbound frames.
 */
object B185FrameEncoder {
    fun encode(commandId: Int, opId: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= B185Protocol.MAX_PAYLOAD_LEN) {
            "Payload length ${payload.size} exceeds max ${B185Protocol.MAX_PAYLOAD_LEN}"
        }
        val frameWithoutCrc = ByteArray(B185Protocol.HEADER_SIZE + payload.size)
        frameWithoutCrc[0] = B185Protocol.HEADER_SYNC
        frameWithoutCrc[1] = B185Protocol.HEADER_B1_STANDARD
        frameWithoutCrc[2] = B185Protocol.HEADER_B2_STANDARD
        frameWithoutCrc[3] = (commandId and 0xFF).toByte()
        frameWithoutCrc[4] = ((commandId ushr 8) and 0xFF).toByte()
        frameWithoutCrc[5] = (payload.size and 0xFF).toByte()
        frameWithoutCrc[6] = ((payload.size ushr 8) and 0xFF).toByte()
        frameWithoutCrc[7] = (opId and 0xFF).toByte()
        System.arraycopy(payload, 0, frameWithoutCrc, B185Protocol.HEADER_SIZE, payload.size)

        val crc = Crc16.modbus(frameWithoutCrc)
        val out = ByteArray(frameWithoutCrc.size + 2)
        System.arraycopy(frameWithoutCrc, 0, out, 0, frameWithoutCrc.size)
        out[frameWithoutCrc.size] = (crc and 0xFF).toByte()
        out[frameWithoutCrc.size + 1] = ((crc ushr 8) and 0xFF).toByte()
        return out
    }

    fun batteryRead(opId: Int) = encode(B185Protocol.CMD_BATTERY_READ, opId)
    fun firmwareRead(opId: Int) = encode(B185Protocol.CMD_FIRMWARE_READ, opId)
    fun ancRead(opId: Int) = encode(B185Protocol.CMD_ANC_READ, opId, byteArrayOf(0x03))
    fun eqModeRead(opId: Int) = encode(B185Protocol.CMD_EQ_MODE_READ, opId)
    fun bassRead(opId: Int) = encode(B185Protocol.CMD_BASS_READ, opId)
    fun lowLatencyRead(opId: Int) = encode(B185Protocol.CMD_LOW_LATENCY_READ, opId)
    fun dualConnRead(opId: Int) = encode(B185Protocol.CMD_DUAL_CONN_READ, opId)
    fun modelIdRead(opId: Int) = encode(B185Protocol.CMD_MODEL_ID_READ, opId)

    /** Safe read-only opcode probe for the Diagnostics Opcode Scanner (0xC000..0xC0FF only). */
    fun readOnlyProbe(opcode: Int, opId: Int): ByteArray {
        require(opcode in 0xC000..0xC0FF) { "Scanner only permits read-only 0xC000..0xC0FF opcodes" }
        return encode(opcode, opId)
    }

    fun setAnc(mode: AncMode, opId: Int) =
        encode(B185Protocol.CMD_ANC_SET, opId, byteArrayOf(0x01, mode.wireCode.toByte(), 0x00))

    fun setEqPreset(preset: EqPreset, opId: Int) =
        encode(B185Protocol.CMD_EQ_MODE_SET, opId, byteArrayOf(preset.wireWrite.toByte(), 0x00))

    fun setUltraBass(enabled: Boolean, level: Int, opId: Int): ByteArray {
        val clamped = level.coerceIn(1, 5)
        val enByte: Byte = if (enabled) 0x01 else 0x00
        return encode(B185Protocol.CMD_BASS_SET, opId, byteArrayOf(enByte, (clamped * 2).toByte()))
    }

    /** B185 hardware-verified 1-byte Low Latency write (`0x01` = On, `0x02` = Off). */
    fun setLowLatency(enabled: Boolean, opId: Int) =
        encode(B185Protocol.CMD_LOW_LATENCY_SET, opId, byteArrayOf(if (enabled) 0x01 else 0x02))

    fun setDualConnection(enabled: Boolean, opId: Int) =
        encode(B185Protocol.CMD_DUAL_CONN_SET, opId, byteArrayOf(if (enabled) 0x01 else 0x00))

    fun setUtcTime(epochSeconds: Long, opId: Int): ByteArray {
        val bb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(epochSeconds.toInt())
        return encode(B185Protocol.CMD_UTC_TIME_SET, opId, bb.array())
    }

    /** Experimental: ring left/right bud (`0xF002 [devId, state]`). Requires Debug toggle. */
    fun experimentalRingBud(isLeft: Boolean, ringing: Boolean, opId: Int): ByteArray {
        val devId: Byte = if (isLeft) 0x02 else 0x03
        val state: Byte = if (ringing) 0x01 else 0x00
        return encode(B185Protocol.CMD_FIND_MY_RING_EXPERIMENTAL, opId, byteArrayOf(devId, state))
    }
}

/**
 * Streaming RFCOMM frame reassembler handling chunk splits, coalesced frames,
 * both 0x55 0x60 replies and 0x55 0x20 pushes, and B185 payload-only CRC-16/MODBUS.
 */
class B185FrameParser(private val acceptAnyHeaderByte1: Boolean = true) {
    private val buffer = ArrayList<Byte>(256)

    fun push(chunk: ByteArray, length: Int = chunk.size): List<RawSppFrame> {
        for (i in 0 until length) buffer.add(chunk[i])
        val frames = mutableListOf<RawSppFrame>()

        while (buffer.isNotEmpty()) {
            val syncIdx = buffer.indexOf(B185Protocol.HEADER_SYNC)
            if (syncIdx < 0) {
                buffer.clear()
                break
            }
            if (syncIdx > 0) {
                buffer.subList(0, syncIdx).clear()
            }
            if (buffer.size < B185Protocol.HEADER_SIZE) break

            val b1 = buffer[1].toInt() and 0xFF
            val b2 = buffer[2].toInt() and 0xFF
            val validB1 = if (acceptAnyHeaderByte1) {
                b1 == 0x60 || b1 == 0x20 || b1 == 0x00 || b1 == 0x40
            } else {
                b1 == 0x60 || b1 == 0x20
            }
            if (!validB1) {
                buffer.removeAt(0)
                continue
            }

            val cmdId = (buffer[3].toInt() and 0xFF) or ((buffer[4].toInt() and 0xFF) shl 8)
            val payloadLen = (buffer[5].toInt() and 0xFF) or ((buffer[6].toInt() and 0xFF) shl 8)
            if (payloadLen > B185Protocol.MAX_PAYLOAD_LEN) {
                buffer.removeAt(0)
                continue
            }

            val bodyEnd = B185Protocol.HEADER_SIZE + payloadLen
            if (buffer.size < bodyEnd) break

            val bodyBytes = ByteArray(bodyEnd) { buffer[it] }
            val payloadBytes = bodyBytes.copyOfRange(B185Protocol.HEADER_SIZE, bodyEnd)
            val fullCrc = Crc16.modbus(bodyBytes)
            val payloadCrc = Crc16.modbus(payloadBytes)

            var consumed = bodyEnd
            var crcStatus = RawSppFrame.CrcStatus.MISSING_OR_UNVERIFIED
            if (buffer.size >= bodyEnd + 2) {
                val tailCrc = (buffer[bodyEnd].toInt() and 0xFF) or
                    ((buffer[bodyEnd + 1].toInt() and 0xFF) shl 8)
                when (tailCrc) {
                    payloadCrc -> {
                        crcStatus = RawSppFrame.CrcStatus.VALID_PAYLOAD
                        consumed = bodyEnd + 2
                    }
                    fullCrc -> {
                        crcStatus = RawSppFrame.CrcStatus.VALID_FULL
                        consumed = bodyEnd + 2
                    }
                    else -> {
                        // Next frame starts right at 0x55 with no CRC? Don't swallow it.
                        if (buffer[bodyEnd] != B185Protocol.HEADER_SYNC) {
                            crcStatus = RawSppFrame.CrcStatus.MISMATCH
                            consumed = bodyEnd + 2
                        }
                    }
                }
            }

            val rawBytes = ByteArray(consumed) { buffer[it] }
            repeat(consumed) { buffer.removeAt(0) }

            frames.add(
                RawSppFrame(
                    headerB1 = b1,
                    headerB2 = b2,
                    commandId = cmdId,
                    opId = bodyBytes[7].toInt() and 0xFF,
                    payload = payloadBytes,
                    rawBytes = rawBytes,
                    crcStatus = crcStatus,
                ),
            )
        }
        return frames
    }

    fun clear() = buffer.clear()
}

/**
 * Pure Kotlin payload decoders for B185 replies and unsolicited pushes.
 */
object B185PayloadDecoder {
    fun decodeBattery(payload: ByteArray): BatteryStatus? {
        if (payload.isEmpty()) return null
        val count = payload[0].toInt() and 0xFF
        var left: BatteryComponent? = null
        var right: BatteryComponent? = null
        var case: BatteryComponent? = null
        for (i in 0 until count) {
            val idx = 1 + i * 2
            if (idx + 1 >= payload.size) break
            val devId = payload[idx].toInt() and 0xFF
            val levelByte = payload[idx + 1].toInt() and 0xFF
            val percent = (levelByte and 0x7F).coerceIn(0, 100)
            val charging = (levelByte and 0x80) != 0
            val comp = BatteryComponent(percent = percent, isCharging = charging)
            when (devId) {
                2 -> left = comp
                3 -> right = comp
                4 -> case = comp
                6 -> if (left == null && right == null) {
                    left = comp
                    right = comp
                }
            }
        }
        return if (left == null && right == null && case == null) null else BatteryStatus(left, right, case)
    }

    fun decodeAnc(payload: ByteArray): AncMode? {
        if (payload.size < 2) return null
        return AncMode.fromWire(payload[1].toInt() and 0xFF)
    }

    fun decodeEqPreset(payload: ByteArray): EqPreset? {
        if (payload.isEmpty()) return null
        return EqPreset.fromWire(payload[0].toInt() and 0xFF)
    }

    fun decodeUltraBass(payload: ByteArray): Pair<Boolean, Int>? {
        if (payload.size < 2) return null
        val enabled = (payload[0].toInt() and 0xFF) == 1
        val level = ((payload[1].toInt() and 0xFF) / 2).coerceIn(1, 5)
        return enabled to level
    }

    fun decodeLowLatency(payload: ByteArray): Boolean? {
        if (payload.isEmpty()) return null
        return when (payload[0].toInt() and 0xFF) {
            0x01 -> true
            0x02 -> false
            else -> null
        }
    }

    fun decodeDualConnectionEnabled(payload: ByteArray): Boolean? {
        if (payload.isEmpty()) return null
        return (payload[0].toInt() and 0xFF) == 1
    }

    fun decodeFirmware(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        return payload.toString(Charsets.US_ASCII).trim('\u0000', ' ')
            .takeIf { it.isNotEmpty() && it.all { ch -> ch.code in 32..126 } }
    }

    fun decodeFastPairModelId(chunk: ByteArray): String? {
        if (chunk.size != 7) return null
        return chunk.copyOfRange(4, 7).joinToString("") { "%02X".format(it) }
    }

    fun ByteArray.toHexString(): String = joinToString("") { "%02x".format(it) }
    fun ByteArray.toSpacedHex(): String = joinToString(" ") { "%02X".format(it) }
}

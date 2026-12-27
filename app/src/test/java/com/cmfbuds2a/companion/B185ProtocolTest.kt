package com.cmfbuds2a.companion

import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.protocol.B185FrameEncoder
import com.cmfbuds2a.companion.protocol.B185FrameParser
import com.cmfbuds2a.companion.protocol.B185PayloadDecoder
import com.cmfbuds2a.companion.protocol.B185PayloadDecoder.toHexString
import com.cmfbuds2a.companion.protocol.B185Protocol
import com.cmfbuds2a.companion.protocol.EqPreset
import com.cmfbuds2a.companion.protocol.RawSppFrame
import com.cmfbuds2a.companion.protocol.Crc16
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class B185ProtocolTest {

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    @Test
    fun crc16ModbusStandardCheckVector() {
        val input = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(0x4B37, Crc16.modbus(input))
    }

    @Test
    fun goldenTxFramesMatchProtocolSpec() {
        assertEquals("55600107c0000001acdf", B185FrameEncoder.batteryRead(1).toHexString())
        assertEquals("55600150c0000001d913", B185FrameEncoder.eqModeRead(1).toHexString())
        assertEquals("55600142c00000016110", B185FrameEncoder.firmwareRead(1).toHexString())
        assertEquals("5560011ec0010001039c89", B185FrameEncoder.ancRead(1).toHexString())
        assertEquals("5560014ec00000017111", B185FrameEncoder.bassRead(1).toHexString())
        assertEquals("55600141c00000012510", B185FrameEncoder.lowLatencyRead(1).toHexString())

        assertEquals("5560010ff0030001010500fb17", B185FrameEncoder.setAnc(AncMode.OFF, 1).toHexString())
        assertEquals("5560010ff0030001010700fa77", B185FrameEncoder.setAnc(AncMode.TRANSPARENCY, 1).toHexString())
        assertEquals("5560010ff0030001010100f9d7", B185FrameEncoder.setAnc(AncMode.ANC_ON, 1).toHexString())

        assertEquals("5560011df00200010700f959", B185FrameEncoder.setEqPreset(EqPreset.DIRAC, 1).toHexString())
        assertEquals("5560011df00200010100faf9", B185FrameEncoder.setEqPreset(EqPreset.ROCK, 1).toHexString())

        // Hardware-verified B185 Ultra Bass writes (0xF051)
        assertEquals("55600151f0020001010af73a", B185FrameEncoder.setUltraBass(true, 5, 1).toHexString())
        assertEquals("55600151f00200010002f76c", B185FrameEncoder.setUltraBass(false, 1, 1).toHexString())

        // Hardware-verified 1-byte Low Latency writes (0xF040)
        assertEquals("55600140f0010001015032", B185FrameEncoder.setLowLatency(true, 1).toHexString())
        assertEquals("55600140f0010001021033", B185FrameEncoder.setLowLatency(false, 1).toHexString())
    }

    @Test
    fun parsesRealHardwarePayloadOnlyCrcRxFrames() {
        val parser = B185FrameParser(acceptAnyHeaderByte1 = true)
        // Real B185 0x4007 BatteryReply from btsnoop_hci (trailing 1cbc == crc16(payload))
        val batFrame = hexToBytes("556001074005000102026403641cbc")
        val ackFrame = hexToBytes("5560010f7000000cffff")
        val pushFrame = hexToBytes("5520000ee008001200fcd908a3d228db52ea")

        val stream = batFrame + ackFrame + pushFrame
        val frames = parser.push(stream)
        assertEquals(3, frames.size)

        assertEquals(B185Protocol.CMD_BATTERY_REPLY, frames[0].commandId)
        assertEquals(RawSppFrame.CrcStatus.VALID_PAYLOAD, frames[0].crcStatus)
        val bat = B185PayloadDecoder.decodeBattery(frames[0].payload)
        assertNotNull(bat)
        val b = requireNotNull(bat)
        assertEquals(100, b.left?.percent)
        assertEquals(100, b.right?.percent)
        assertFalse(b.left?.isCharging ?: true)

        assertEquals(B185Protocol.CMD_ANC_ACK, frames[1].commandId)
        assertEquals(RawSppFrame.CrcStatus.VALID_PAYLOAD, frames[1].crcStatus)

        assertEquals(B185Protocol.CMD_DUAL_CONN_PUSH, frames[2].commandId)
        assertEquals(0x20, frames[2].headerB1)
        assertEquals(RawSppFrame.CrcStatus.VALID_PAYLOAD, frames[2].crcStatus)
    }

    @Test
    fun reassemblesSplitChunksAndSkipsGarbage() {
        val parser = B185FrameParser()
        val combined = hexToBytes("00ff135560014240080001312e302e312e3630")
        assertTrue(parser.push(combined.copyOfRange(0, 7)).isEmpty())
        val frames = parser.push(combined.copyOfRange(7, combined.size))
        assertEquals(1, frames.size)
        assertEquals("1.0.1.60", B185PayloadDecoder.decodeFirmware(frames[0].payload))
    }

    @Test
    fun decodesChargingFlagsAndFastPairModelId() {
        val bat = B185PayloadDecoder.decodeBattery(hexToBytes("03 02 d8 03 55 04 40"))
        assertNotNull(bat)
        val b = requireNotNull(bat)
        assertEquals(88, b.left?.percent)
        assertTrue(b.left?.isCharging ?: false)
        assertEquals(85, b.right?.percent)
        assertFalse(b.right?.isCharging ?: true)
        assertEquals(64, b.case?.percent)

        assertEquals("70F8E3", B185PayloadDecoder.decodeFastPairModelId(hexToBytes("0301000370f8e3")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun readOnlyScannerRejectsWriteOpcodes() {
        B185FrameEncoder.readOnlyProbe(0xF00F, 1)
    }
}

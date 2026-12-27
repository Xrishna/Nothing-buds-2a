package com.cmfbuds2a.companion

import com.cmfbuds2a.companion.automation.IdleShutoffStateMachine
import com.cmfbuds2a.companion.automation.RfTelemetryParser
import com.cmfbuds2a.companion.protocol.AncMode
import com.cmfbuds2a.companion.shizuku.AudioFlingerParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleShutoffAndParsersTest {

    @Test
    fun idleStateMachineResetsOnAudioAndRunsAncOffThenDisconnect() = runTest {
        var now = 1_000L
        val events = mutableListOf<String>()
        val machine = IdleShutoffStateMachine(
            clockMs = { now },
            transport = object : IdleShutoffStateMachine.Transport {
                override suspend fun sendAncOffAndAwaitAck(waitMs: Long): Boolean {
                    events.add("ANC_OFF:$waitMs")
                    return true
                }

                override suspend fun disconnectBudsOnly(): Boolean {
                    events.add("DISCONNECT_BUDS")
                    return true
                }
            },
            timeoutMs = 15 * 60_000L,
            ackWaitMs = 1_500L,
        )

        // Start silence
        assertFalse(machine.onTick(true, true, false, AncMode.ANC_ON))
        // 10 minutes silent -> not yet
        now += 10 * 60_000L
        assertFalse(machine.onTick(true, true, false, AncMode.ANC_ON))
        assertEquals(5 * 60_000L, machine.remainingSilenceMs)

        // Media resumes -> resets timer!
        assertFalse(machine.onTick(true, true, true, AncMode.ANC_ON))
        assertEquals(IdleShutoffStateMachine.Phase.IDLE_RESET, machine.phase)

        // Silence again for 15 minutes
        now += 1_000L
        assertFalse(machine.onTick(true, true, false, AncMode.ANC_ON))
        now += 15 * 60_000L
        assertTrue(machine.onTick(true, true, false, AncMode.ANC_ON))
        assertEquals(listOf("ANC_OFF:1500", "DISCONNECT_BUDS"), events)

        // Subsequent tick after COMPLETED does not double-fire
        assertFalse(machine.onTick(true, true, false, AncMode.OFF))
        assertEquals(2, events.size)
    }

    @Test
    fun parsesRealHyperOsBluetoothManagerCodecDump() {
        val sample = """
            === A2dpStateMachine for XX:XX:XX:XX:17:C3 (Active) ===
              mCodecConfig: {codecName:AAC,mCodecType:1,mCodecPriority:2001,mSampleRate:0x1(44100),mBitsPerSample:0x1(16),mChannelMode:0x2(STEREO),mPeerMaxQuality:-1,mCodecSpecific1:133}
              RSSI: -54
              mGlitchCount: 2
              mRetransmissionCount: 4
        """.trimIndent()
        val parsed = RfTelemetryParser.parse(sample)
        assertEquals("AAC", parsed.codecName)
        assertEquals(44100, parsed.sampleRateHz)
        assertEquals(16, parsed.bitsPerSample)
        assertEquals("STEREO", parsed.channelMode)
        assertEquals(-54, parsed.rssiDbm)
        assertEquals(2, parsed.glitchCount)
        assertEquals(4, parsed.retransmissionCount)
    }

    @Test
    fun parsesRealHyperOsAudioFlingerStandbyVsActive() {
        val standby = """
            Output thread 0xb400007d090a85d0, name AudioOut_25, tid 2666, type 0 (MIXER):
              Standby: yes
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              2 Tracks of which 0 are active
        """.trimIndent()
        assertFalse(AudioFlingerParser.isA2dpAudioActive(standby))

        val active = """
            Output thread 0xb400007d090a85d0, name AudioOut_25, tid 2666, type 0 (MIXER):
              Standby: no
              Output devices: 0x80 (AUDIO_DEVICE_OUT_BLUETOOTH_A2DP)
              2 Tracks of which 1 are active
        """.trimIndent()
        assertTrue(AudioFlingerParser.isA2dpAudioActive(active))
    }
}

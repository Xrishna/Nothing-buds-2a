package com.cmfbuds2a.companion.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Local, 100% offline Tablet-Mic Conversation Awareness using simple energy + zero-crossing VAD
 * on the tablet's BUILT-IN microphone (never touches the earbuds' HFP mic, preserving stereo A2DP!).
 *
 * When sustained nearby speech is detected, switches Buds 2a to Transparency, then restores ANC
 * after 15 seconds of silence.
 */
class TabletMicConversationAwareness(
    private val onSpeechDetected: () -> Unit,
    private val onSilenceTimeout: () -> Unit,
) {
    companion object {
        private const val TAG = "CMFBuds2a_ConvAware"
        private const val SAMPLE_RATE = 16_000
        private const val SILENCE_RESTORE_MS = 15_000L
        private const val SPEECH_RMS_THRESHOLD = 1450.0
        private const val SPEECH_HOLD_MS = 700L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var speechActive = false

    @SuppressLint("MissingPermission")
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(1024)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull() ?: return@launch

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return@launch
            }

            val pcm = ShortArray(minBuf)
            var speechStartMs = 0L
            var lastSpeechMs = 0L

            try {
                recorder.startRecording()
                Log.i(TAG, "Tablet-mic Conversation Awareness started")
                while (isActive) {
                    val read = recorder.read(pcm, 0, pcm.size)
                    if (read <= 0) continue

                    val rms = computeRms(pcm, read)
                    val zcr = computeZeroCrossingRate(pcm, read)
                    // Typical human speech has moderate ZCR (0.04..0.28) and sustained RMS energy
                    val looksLikeSpeech = rms > SPEECH_RMS_THRESHOLD && zcr in 0.04f..0.28f
                    val now = System.currentTimeMillis()

                    if (looksLikeSpeech) {
                        if (speechStartMs == 0L) speechStartMs = now
                        lastSpeechMs = now
                        if (!speechActive && now - speechStartMs >= SPEECH_HOLD_MS) {
                            speechActive = true
                            onSpeechDetected()
                        }
                    } else {
                        speechStartMs = 0L
                        if (speechActive && now - lastSpeechMs >= SILENCE_RESTORE_MS) {
                            speechActive = false
                            onSilenceTimeout()
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "VAD loop stopped: ${t.message}")
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        speechActive = false
    }

    private fun computeRms(buf: ShortArray, len: Int): Double {
        var sum = 0.0
        for (i in 0 until len) {
            val s = buf[i].toDouble()
            sum += s * s
        }
        return sqrt(sum / len)
    }

    private fun computeZeroCrossingRate(buf: ShortArray, len: Int): Float {
        if (len < 2) return 0f
        var crossings = 0
        for (i in 1 until len) {
            if ((buf[i] >= 0) != (buf[i - 1] >= 0)) crossings++
        }
        return crossings.toFloat() / len
    }
}

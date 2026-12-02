package com.example.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import android.util.Log
import com.example.model.VoicePacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Real-time online Voice Chat engine using Android AudioRecord + AudioTrack
 * with 8kHz IMA-ADPCM compression (~1KB per 250ms chunk) synced via Firestore.
 */
class VoiceChatManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var recordJob: Job? = null
    private var playbackTrack: AudioTrack? = null
    private val lastPlayedSeq = mutableMapOf<String, Long>()
    private var outgoingSeq = 0L

    private val _micEnabled = MutableStateFlow(false)
    val micEnabled = _micEnabled.asStateFlow()

    private val _speakerMuted = MutableStateFlow(false)
    val speakerMuted = _speakerMuted.asStateFlow()

    private val _localLevel = MutableStateFlow(0f)
    val localLevel = _localLevel.asStateFlow()

    @Volatile
    private var voiceGain: Float = 0.90f

    fun setSpeakerMuted(muted: Boolean) {
        _speakerMuted.value = muted
    }

    fun getVoiceVolume(): Float = voiceGain

    fun setVoiceVolume(volume: Float) {
        voiceGain = volume.coerceIn(0f, 1f)
    }

    @SuppressLint("MissingPermission")
    fun startCapture(
        onPacketReady: suspend (speaking: Boolean, level: Double, seq: Long, encodedBase64: String) -> Unit
    ) {
        if (recordJob?.isActive == true) return
        _micEnabled.value = true
        recordJob = scope.launch {
            val sampleRate = 8000
            val chunkSamples = 2000 // 250ms chunks
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSamples * 2)

            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    Log.w("VoiceChat", "AudioRecord failed to initialize")
                    _micEnabled.value = false
                    return@launch
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                recorder.startRecording()
                val pcm = ShortArray(chunkSamples)
                var silentCount = 0

                while (isActive && _micEnabled.value) {
                    var offset = 0
                    while (offset < chunkSamples && isActive && _micEnabled.value) {
                        val read = recorder.read(pcm, offset, chunkSamples - offset)
                        if (read > 0) offset += read else break
                    }
                    if (offset <= 0) {
                        delay(50)
                        continue
                    }

                    var sumSq = 0.0
                    for (i in 0 until offset) {
                        val v = pcm[i] / 32768.0
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / offset).toFloat()
                    val normalized = (rms * 5.0f).coerceIn(0f, 1f)
                    _localLevel.value = normalized

                    val isTalking = normalized > 0.04f
                    if (isTalking) {
                        silentCount = 0
                        outgoingSeq++
                        val adpcm = encodeAdpcm(pcm, offset)
                        val b64 = Base64.encodeToString(adpcm, Base64.NO_WRAP)
                        onPacketReady(true, normalized.toDouble(), outgoingSeq, b64)
                    } else {
                        silentCount++
                        if (silentCount == 2) {
                            outgoingSeq++
                            onPacketReady(false, 0.0, outgoingSeq, "")
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.w("VoiceChat", "Voice capture stopped: ${e.message}")
            } finally {
                _localLevel.value = 0f
                _micEnabled.value = false
                try { aec?.release() } catch (_: Throwable) {}
                try { ns?.release() } catch (_: Throwable) {}
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Throwable) {}
            }
        }
    }

    fun stopCapture(onSilentNotify: (suspend (seq: Long) -> Unit)? = null) {
        _micEnabled.value = false
        recordJob?.cancel()
        recordJob = null
        _localLevel.value = 0f
        if (onSilentNotify != null) {
            scope.launch {
                outgoingSeq++
                try { onSilentNotify(outgoingSeq) } catch (_: Throwable) {}
            }
        }
    }

    fun handleIncomingVoicePackets(localUid: String, packets: List<VoicePacket>) {
        val gain = voiceGain
        if (_speakerMuted.value || gain <= 0.01f) return
        val remoteSpeaking = packets.filter { it.userId != localUid && it.speaking && it.audioData.isNotBlank() }
        if (remoteSpeaking.isEmpty()) return

        ensurePlaybackTrack()
        for (pkt in remoteSpeaking) {
            val prev = lastPlayedSeq[pkt.userId] ?: -1L
            if (pkt.seq <= prev) continue
            lastPlayedSeq[pkt.userId] = pkt.seq
            scope.launch {
                try {
                    val bytes = Base64.decode(pkt.audioData, Base64.NO_WRAP)
                    val pcm = decodeAdpcm(bytes)
                    if (gain < 0.99f) {
                        for (i in pcm.indices) {
                            pcm[i] = (pcm[i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                    }
                    playbackTrack?.write(pcm, 0, pcm.size)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun ensurePlaybackTrack() {
        if (playbackTrack != null) return
        try {
            val sampleRate = 8000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            playbackTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            playbackTrack?.play()
        } catch (e: Throwable) {
            Log.w("VoiceChat", "Playback init failed: ${e.message}")
        }
    }

    fun release() {
        stopCapture()
        try {
            playbackTrack?.stop()
            playbackTrack?.release()
        } catch (_: Throwable) {}
        playbackTrack = null
        lastPlayedSeq.clear()
    }

    // ------------------------------------------------------------------------
    // IMA-ADPCM 4-BIT CODEC (4:1 compression, crisp voice at 8kHz)
    // ------------------------------------------------------------------------
    companion object {
        private val INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
        )
        private val STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
            19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
            130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
            337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
            5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )

        fun encodeAdpcm(pcm: ShortArray, length: Int): ByteArray {
            val out = ByteArray((length + 1) / 2 + 4)
            var predictor = 0
            var stepIndex = 0
            // Header: 2 bytes sample count
            out[0] = (length and 0xFF).toByte()
            out[1] = ((length shr 8) and 0xFF).toByte()
            out[2] = 0
            out[3] = 0

            var outIdx = 4
            var highNibble = false
            var packed = 0

            for (i in 0 until length) {
                val sample = pcm[i].toInt()
                val step = STEP_TABLE[stepIndex]
                var diff = sample - predictor
                var code = 0
                if (diff < 0) {
                    code = 8
                    diff = -diff
                }
                var tempStep = step
                if (diff >= tempStep) {
                    code = code or 4
                    diff -= tempStep
                }
                tempStep = tempStep shr 1
                if (diff >= tempStep) {
                    code = code or 2
                    diff -= tempStep
                }
                tempStep = tempStep shr 1
                if (diff >= tempStep) {
                    code = code or 1
                }

                var delta = step shr 3
                if ((code and 4) != 0) delta += step
                if ((code and 2) != 0) delta += step shr 1
                if ((code and 1) != 0) delta += step shr 2
                if ((code and 8) != 0) predictor -= delta else predictor += delta
                predictor = predictor.coerceIn(-32768, 32767)

                stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, 88)

                if (!highNibble) {
                    packed = code and 0x0F
                    highNibble = true
                } else {
                    packed = packed or ((code and 0x0F) shl 4)
                    out[outIdx++] = packed.toByte()
                    highNibble = false
                }
            }
            if (highNibble && outIdx < out.size) {
                out[outIdx] = packed.toByte()
            }
            return out
        }

        fun decodeAdpcm(adpcm: ByteArray): ShortArray {
            if (adpcm.size < 4) return ShortArray(0)
            val length = (adpcm[0].toInt() and 0xFF) or ((adpcm[1].toInt() and 0xFF) shl 8)
            if (length <= 0 || length > 16000) return ShortArray(0)
            val pcm = ShortArray(length)
            var predictor = 0
            var stepIndex = 0
            var inIdx = 4
            var highNibble = false
            var currentByte = 0

            for (i in 0 until length) {
                val code: Int = if (!highNibble) {
                    if (inIdx >= adpcm.size) break
                    currentByte = adpcm[inIdx++].toInt() and 0xFF
                    highNibble = true
                    currentByte and 0x0F
                } else {
                    highNibble = false
                    (currentByte shr 4) and 0x0F
                }

                val step = STEP_TABLE[stepIndex]
                var delta = step shr 3
                if ((code and 4) != 0) delta += step
                if ((code and 2) != 0) delta += step shr 1
                if ((code and 1) != 0) delta += step shr 2
                if ((code and 8) != 0) predictor -= delta else predictor += delta
                predictor = predictor.coerceIn(-32768, 32767)
                pcm[i] = predictor.toShort()
                stepIndex = (stepIndex + INDEX_TABLE[code]).coerceIn(0, 88)
            }
            return pcm
        }
    }
}

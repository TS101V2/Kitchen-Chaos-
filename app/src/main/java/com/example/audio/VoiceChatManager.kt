package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.model.VoicePacket
import com.example.network.VoiceFramePacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

enum class VoiceSessionStatus(val label: String) {
    IDLE("Idle"),
    JOINING("Connecting"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
    ERROR("Error")
}

data class VoiceSpeakerState(
    val userId: String,
    val displayName: String,
    val speaking: Boolean,
    val audioLevel: Float,
    val sessionId: Long,
    val lastSeq: Long,
    val lastUpdatedMs: Long
)

/**
 * Pure-JVM thread-safe tracker for P2P voice frame deduplication, session-reset
 * detection (when a peer toggles mic off/on or reconnects), and active speaker UI state.
 */
class VoiceFrameTracker {
    private val lock = Any()
    private val states = linkedMapOf<String, VoiceSpeakerState>()

    fun acceptFrame(localUid: String, frame: VoiceFramePacket, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (frame.userId.isBlank() || frame.userId == localUid) return false
        synchronized(lock) {
            val prev = states[frame.userId]
            val sessionChanged = prev != null && frame.sessionId > 0L && prev.sessionId != frame.sessionId
            val effectiveLastSeq = if (sessionChanged || prev == null) -1L else prev.lastSeq
            if (frame.seq <= effectiveLastSeq) {
                return false
            }
            states[frame.userId] = VoiceSpeakerState(
                userId = frame.userId,
                displayName = frame.displayName.ifBlank { prev?.displayName ?: "Chef" },
                speaking = frame.speaking,
                audioLevel = if (frame.speaking) frame.audioLevel.coerceIn(0f, 1f) else 0f,
                sessionId = if (frame.sessionId > 0L) frame.sessionId else (prev?.sessionId ?: 0L),
                lastSeq = frame.seq,
                lastUpdatedMs = nowMs
            )
            return frame.speaking && frame.audioData.isNotBlank()
        }
    }

    fun pruneStaleSpeaking(nowMs: Long = System.currentTimeMillis(), staleMs: Long = 700L): Map<String, VoiceSpeakerState> {
        synchronized(lock) {
            val entries = states.entries.iterator()
            while (entries.hasNext()) {
                val (uid, st) = entries.next()
                if (st.speaking && nowMs - st.lastUpdatedMs > staleMs) {
                    states[uid] = st.copy(speaking = false, audioLevel = 0f)
                }
            }
            return states.toMap()
        }
    }

    fun snapshot(): Map<String, VoiceSpeakerState> = synchronized(lock) { states.toMap() }

    fun removeSpeaker(userId: String) {
        synchronized(lock) {
            states.remove(userId)
        }
    }

    fun clear() {
        synchronized(lock) {
            states.clear()
        }
    }
}

/**
 * Independent real-time Voice Chat engine using Android AudioRecord + AudioTrack
 * with 16kHz wideband IMA-ADPCM (40ms low-latency chunks) + hardware AEC/NS
 * transported over an isolated WebRTC channel completely decoupled from gameplay state.
 */
class VoiceChatManager(
    appContext: Context? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var contextRef: Context? = appContext?.applicationContext

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private var pruneJob: Job? = null
    private val playbackQueue = Channel<VoiceFramePacket>(
        capacity = 48,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private val speakerTracks = HashMap<String, Pair<Int, AudioTrack>>()
    private val tracker = VoiceFrameTracker()

    @Volatile
    private var activeSessionId = 0L

    @Volatile
    private var outgoingSeq = 0L

    @Volatile
    private var framesSent = 0L

    @Volatile
    private var framesReceived = 0L

    @Volatile
    private var framesPlayed = 0L

    @Volatile
    private var framesRejected = 0L

    @Volatile
    private var savedAudioMode: Int? = null

    @Volatile
    private var savedSpeakerphoneOn: Boolean? = null

    @Volatile
    private var audioFocusGranted = false

    private var audioFocusRequest: AudioFocusRequest? = null

    private val _sessionStatus = MutableStateFlow(VoiceSessionStatus.IDLE)
    val sessionStatus = _sessionStatus.asStateFlow()

    private val _micEnabled = MutableStateFlow(false)
    val micEnabled = _micEnabled.asStateFlow()

    private val _speakerMuted = MutableStateFlow(false)
    val speakerMuted = _speakerMuted.asStateFlow()

    private val _localLevel = MutableStateFlow(0f)
    val localLevel = _localLevel.asStateFlow()

    private val _speakerStates = MutableStateFlow<Map<String, VoiceSpeakerState>>(emptyMap())
    val speakerStates = _speakerStates.asStateFlow()

    private val _voiceDiagnostics = MutableStateFlow("Idle")
    val voiceDiagnostics = _voiceDiagnostics.asStateFlow()

    @Volatile
    private var voiceGain: Float = 0.90f

    @Volatile
    private var lastTransportError: String? = null

    fun bindContext(context: Context) {
        if (contextRef == null) {
            contextRef = context.applicationContext
        }
    }

    fun setSessionTransportState(
        inRoom: Boolean,
        voiceChannelOpen: Boolean,
        isReconnecting: Boolean = false,
        errorMsg: String? = null
    ) {
        lastTransportError = errorMsg
        val nextStatus = when {
            !inRoom -> VoiceSessionStatus.IDLE
            !errorMsg.isNullOrBlank() && !voiceChannelOpen -> VoiceSessionStatus.ERROR
            isReconnecting -> VoiceSessionStatus.RECONNECTING
            voiceChannelOpen -> VoiceSessionStatus.CONNECTED
            else -> VoiceSessionStatus.JOINING
        }
        if (_sessionStatus.value != nextStatus) {
            _sessionStatus.value = nextStatus
            if (nextStatus == VoiceSessionStatus.CONNECTED) {
                ensurePlaybackPipeline()
            }
        }
        updateDiagnosticsSummary()
    }

    fun setSpeakerMuted(muted: Boolean) {
        _speakerMuted.value = muted
        updateDiagnosticsSummary()
    }

    fun getVoiceVolume(): Float = voiceGain

    fun setVoiceVolume(volume: Float) {
        voiceGain = volume.coerceIn(0f, 1f)
    }

    fun removeSpeaker(userId: String) {
        tracker.removeSpeaker(userId)
        _speakerStates.value = tracker.snapshot()
        speakerTracks.remove(userId)?.second?.let { track ->
            runCatching {
                track.stop()
                track.release()
            }
        }
        updateDiagnosticsSummary()
    }

    @SuppressLint("MissingPermission")
    fun startCapture(
        userId: String,
        displayName: String,
        onFrameReady: suspend (VoiceFramePacket) -> Unit
    ) {
        if (recordJob?.isActive == true) return
        ensurePlaybackPipeline()
        configureCommunicationAudioMode(active = true)

        val nextSession = System.currentTimeMillis().coerceAtLeast(activeSessionId + 1L)
        activeSessionId = nextSession
        outgoingSeq = 0L
        _micEnabled.value = true
        updateDiagnosticsSummary("Mic active (16kHz wideband, 40ms)")

        recordJob = scope.launch {
            val sampleRate = DEFAULT_SAMPLE_RATE
            val chunkSamples = CHUNK_SAMPLES // 40ms at 16kHz (~324B ADPCM)
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSamples * 6)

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
                    Log.w(TAG, "AudioRecord failed to initialize")
                    _micEnabled.value = false
                    _sessionStatus.value = VoiceSessionStatus.ERROR
                    updateDiagnosticsSummary("AudioRecord init failed")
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
                        delay(20)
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

                    val isTalking = normalized > 0.03f
                    if (isTalking) {
                        silentCount = 0
                        val seq = ++outgoingSeq
                        val adpcm = encodeAdpcm(pcm, offset, sampleRate)
                        val b64 = Base64.encodeToString(adpcm, Base64.NO_WRAP)
                        framesSent++
                        onFrameReady(
                            VoiceFramePacket(
                                userId = userId,
                                displayName = displayName,
                                sessionId = activeSessionId,
                                seq = seq,
                                speaking = true,
                                audioLevel = normalized,
                                audioData = b64
                            )
                        )
                        updateDiagnosticsSummary()
                    } else {
                        silentCount++
                        if (silentCount == 4) { // ~160ms tail before signaling silence
                            val seq = ++outgoingSeq
                            framesSent++
                            onFrameReady(
                                VoiceFramePacket(
                                    userId = userId,
                                    displayName = displayName,
                                    sessionId = activeSessionId,
                                    seq = seq,
                                    speaking = false,
                                    audioLevel = 0f,
                                    audioData = ""
                                )
                            )
                            updateDiagnosticsSummary()
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Voice capture stopped: ${e.message}")
                updateDiagnosticsSummary("Mic stopped: ${e.message ?: "error"}")
            } finally {
                _localLevel.value = 0f
                _micEnabled.value = false
                try { aec?.release() } catch (_: Throwable) {}
                try { ns?.release() } catch (_: Throwable) {}
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Throwable) {}
                if (_speakerStates.value.values.none { it.speaking }) {
                    configureCommunicationAudioMode(active = false)
                }
                updateDiagnosticsSummary()
            }
        }
    }

    fun stopCapture(
        userId: String = "",
        displayName: String = "",
        onSilentNotify: (suspend (VoiceFramePacket) -> Unit)? = null
    ) {
        val wasEnabled = _micEnabled.value || recordJob?.isActive == true
        _micEnabled.value = false
        recordJob?.cancel()
        recordJob = null
        _localLevel.value = 0f
        if (wasEnabled && onSilentNotify != null && userId.isNotBlank()) {
            val stopSeq = ++outgoingSeq
            val stopFrame = VoiceFramePacket(
                userId = userId,
                displayName = displayName,
                sessionId = activeSessionId,
                seq = stopSeq,
                speaking = false,
                audioLevel = 0f,
                audioData = ""
            )
            scope.launch {
                try {
                    onSilentNotify(stopFrame)
                } catch (_: Throwable) {
                }
            }
        }
        if (_speakerStates.value.values.none { it.speaking }) {
            configureCommunicationAudioMode(active = false)
        }
        updateDiagnosticsSummary()
    }

    fun handleIncomingP2pVoiceFrame(localUid: String, frame: VoiceFramePacket) {
        if (frame.userId == localUid || frame.userId.isBlank()) return
        framesReceived++
        val shouldPlay = tracker.acceptFrame(localUid, frame, System.currentTimeMillis())
        _speakerStates.value = tracker.snapshot()
        if (!shouldPlay) {
            if (frame.speaking) {
                framesRejected++
            }
            updateDiagnosticsSummary()
            return
        }
        val gain = voiceGain
        if (_speakerMuted.value || gain <= 0.01f) {
            updateDiagnosticsSummary()
            return
        }
        ensurePlaybackPipeline()
        configureCommunicationAudioMode(active = true)
        playbackQueue.trySend(frame)
        updateDiagnosticsSummary()
    }

    /** Backward-compatible entry point if older callers pass VoicePacket lists. */
    fun handleIncomingVoicePackets(localUid: String, packets: List<VoicePacket>) {
        for (pkt in packets) {
            handleIncomingP2pVoiceFrame(
                localUid = localUid,
                frame = VoiceFramePacket(
                    userId = pkt.userId,
                    displayName = pkt.displayName,
                    sessionId = 1L,
                    seq = pkt.seq,
                    speaking = pkt.speaking,
                    audioLevel = pkt.audioLevel.toFloat(),
                    audioData = pkt.audioData
                )
            )
        }
    }

    private fun ensurePlaybackPipeline() {
        if (playbackJob?.isActive != true) {
            playbackJob = scope.launch {
                try {
                    for (frame in playbackQueue) {
                        val gain = voiceGain
                        if (_speakerMuted.value || gain <= 0.01f) continue
                        try {
                            val bytes = Base64.decode(frame.audioData, Base64.NO_WRAP)
                            val sampleRate = decodeSampleRate(bytes)
                            val pcm = decodeAdpcm(bytes)
                            if (pcm.isEmpty()) continue
                            val track = getOrCreateSpeakerTrack(frame.userId, sampleRate) ?: continue
                            if (gain < 0.99f) {
                                for (i in pcm.indices) {
                                    pcm[i] = (pcm[i] * gain).toInt()
                                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                        .toShort()
                                }
                            }
                            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                track.play()
                            }
                            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                            framesPlayed++
                        } catch (_: Throwable) {
                        }
                    }
                } finally {
                    releaseAllSpeakerTracks()
                }
            }
        }
        if (pruneJob?.isActive != true) {
            pruneJob = scope.launch {
                while (isActive) {
                    delay(250L)
                    val updated = tracker.pruneStaleSpeaking(System.currentTimeMillis(), staleMs = 700L)
                    if (updated != _speakerStates.value) {
                        _speakerStates.value = updated
                        if (!_micEnabled.value && updated.values.none { it.speaking }) {
                            configureCommunicationAudioMode(active = false)
                        }
                        updateDiagnosticsSummary()
                    }
                }
            }
        }
    }

    private fun getOrCreateSpeakerTrack(speakerUid: String, sampleRate: Int): AudioTrack? {
        speakerTracks[speakerUid]?.let { (cachedRate, existing) ->
            if (cachedRate == sampleRate && existing.state == AudioTrack.STATE_INITIALIZED) {
                return existing
            }
            try {
                existing.stop()
                existing.release()
            } catch (_: Throwable) {
            }
            speakerTracks.remove(speakerUid)
        }
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(16384)
            val track = AudioTrack.Builder()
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
            track.play()
            speakerTracks[speakerUid] = sampleRate to track
            track
        } catch (e: Throwable) {
            Log.w(TAG, "Speaker AudioTrack init failed for $speakerUid: ${e.message}")
            null
        }
    }

    private fun releaseAllSpeakerTracks() {
        speakerTracks.values.forEach { (_, track) ->
            try {
                track.stop()
                track.release()
            } catch (_: Throwable) {
            }
        }
        speakerTracks.clear()
    }

    @Suppress("DEPRECATION")
    private fun configureCommunicationAudioMode(active: Boolean) {
        val ctx = contextRef ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (active) {
                requestVoiceAudioFocus(am)
                if (savedAudioMode == null) {
                    savedAudioMode = am.mode
                }
                if (savedSpeakerphoneOn == null) {
                    savedSpeakerphoneOn = am.isSpeakerphoneOn
                }
                if (am.mode != AudioManager.MODE_IN_COMMUNICATION) {
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                }
                val hasExternalRoute = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                        dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            dev.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                } else {
                    am.isWiredHeadsetOn || am.isBluetoothScoOn
                }
                if (!hasExternalRoute && !am.isSpeakerphoneOn) {
                    am.isSpeakerphoneOn = true
                }
            } else {
                abandonVoiceAudioFocus(am)
                savedSpeakerphoneOn?.let { prev ->
                    am.isSpeakerphoneOn = prev
                }
                savedSpeakerphoneOn = null
                savedAudioMode?.let { prev ->
                    am.mode = prev
                }
                savedAudioMode = null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "AudioManager mode update skipped: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun requestVoiceAudioFocus(am: AudioManager) {
        if (audioFocusGranted) return
        val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        if (_micEnabled.value) stopCapture()
                    }
                }
                .build()
                .also { audioFocusRequest = it }
            am.requestAudioFocus(req)
        } else {
            am.requestAudioFocus(
                { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS && _micEnabled.value) {
                        stopCapture()
                    }
                },
                AudioManager.STREAM_VOICE_CALL,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
        }
        audioFocusGranted = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    @Suppress("DEPRECATION")
    private fun abandonVoiceAudioFocus(am: AudioManager) {
        if (!audioFocusGranted) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            am.abandonAudioFocus(null)
        }
        audioFocusGranted = false
    }

    private fun updateDiagnosticsSummary(overrideStatus: String? = null) {
        val status = _sessionStatus.value.label
        val activeSpeakers = _speakerStates.value.values.count { it.speaking }
        val micLabel = if (_micEnabled.value) "Mic ON" else "Mic OFF"
        val spkLabel = if (_speakerMuted.value) "Spk MUTED" else "Spk ON"
        val base = overrideStatus ?: "$status • $micLabel • $spkLabel • RX talking=$activeSpeakers"
        val errSuffix = lastTransportError?.let { " • $it" } ?: ""
        _voiceDiagnostics.value = "$base • tx=$framesSent rx=$framesReceived play=$framesPlayed drop=$framesRejected$errSuffix"
    }

    fun resetRoomVoiceState() {
        stopCapture()
        tracker.clear()
        _speakerStates.value = emptyMap()
        _sessionStatus.value = VoiceSessionStatus.IDLE
        lastTransportError = null
        playbackJob?.cancel()
        playbackJob = null
        pruneJob?.cancel()
        pruneJob = null
        releaseAllSpeakerTracks()
        while (playbackQueue.tryReceive().isSuccess) {
            // drain
        }
        configureCommunicationAudioMode(active = false)
        framesSent = 0L
        framesReceived = 0L
        framesPlayed = 0L
        framesRejected = 0L
        updateDiagnosticsSummary("Idle")
    }

    fun release() {
        resetRoomVoiceState()
    }

    // ------------------------------------------------------------------------
    // IMA-ADPCM 4-BIT CODEC (4:1 compression; supports 8kHz legacy & 16kHz wideband)
    // ------------------------------------------------------------------------
    companion object {
        private const val TAG = "VoiceChat"
        const val DEFAULT_SAMPLE_RATE = 16000
        const val CHUNK_SAMPLES = 640 // 40ms low-latency frame at 16kHz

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

        fun decodeSampleRate(adpcm: ByteArray): Int {
            if (adpcm.size < 4) return 8000
            val encoded = adpcm[2].toInt() and 0xFF
            return if (encoded in 80..240) encoded * 100 else 8000
        }

        fun encodeAdpcm(pcm: ShortArray, length: Int, sampleRate: Int = DEFAULT_SAMPLE_RATE): ByteArray {
            val out = ByteArray((length + 1) / 2 + 4)
            var predictor = 0
            var stepIndex = 0
            // Header: bytes 0..1 sample count, byte 2 sampleRate / 100
            out[0] = (length and 0xFF).toByte()
            out[1] = ((length shr 8) and 0xFF).toByte()
            out[2] = (sampleRate / 100).coerceIn(80, 240).toByte()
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

package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SoundEffectsEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile var muted: Boolean = false
    @Volatile var masterVolume: Float = 0.85f
    @Volatile var uiVolume: Float = 0.80f
    @Volatile var uiMuted: Boolean = false
    @Volatile var ambientVolume: Float = 0.65f
    @Volatile var ambientMuted: Boolean = false

    private val toneCache = ConcurrentHashMap<String, ShortArray>()

    fun playUiClick() {
        val gain = effectiveGain(AudioChannel.UI)
        if (gain <= 0.01f) return
        playCachedTone("ui_click", 580.0, 780.0, 38, 0.04f, 0.24f * gain)
    }

    fun playChop() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("chop", 320.0, 140.0, 55, 0.35f, 0.45f * gain)
    }

    fun playPickDrop() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("pick", 440.0, 620.0, 60, 0.05f, 0.35f * gain)
    }

    fun playDash() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("dash", 280.0, 90.0, 110, 0.50f, 0.32f * gain)
    }

    fun playWash() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("wash", 550.0, 880.0, 100, 0.25f, 0.32f * gain)
    }

    fun playSizzle() {
        val gain = effectiveGain(AudioChannel.AMBIENT)
        if (gain <= 0.01f) return
        playCachedTone("sizzle", 180.0, 160.0, 90, 0.72f, 0.24f * gain)
    }

    fun playCountdownTick(go: Boolean = false) {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        if (go) {
            playCachedTone("cd_go", 660.0, 1046.5, 170, 0.0f, 0.42f * gain)
        } else {
            playCachedTone("cd_tick", 523.25, 493.88, 80, 0.0f, 0.32f * gain)
        }
    }

    fun playOrderBell() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedChime("bell", doubleArrayOf(880.0, 1174.66, 1567.98), 260, 0.45f * gain)
    }

    fun playCookReady() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("cook_ready", 660.0, 990.0, 140, 0.0f, 0.40f * gain)
    }

    fun playBurnAlarm() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("burn_alarm", 240.0, 190.0, 160, 0.10f, 0.42f * gain)
    }

    fun playCoin() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedChime("coin", doubleArrayOf(1046.5, 1318.5, 1567.98), 180, 0.42f * gain)
    }

    fun playStarEarned(starCount: Int) {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f || starCount <= 0) return
        val notes = when (starCount.coerceIn(1, 3)) {
            1 -> doubleArrayOf(659.25, 783.99)
            2 -> doubleArrayOf(659.25, 783.99, 1046.50)
            else -> doubleArrayOf(659.25, 783.99, 1046.50, 1318.51, 1567.98)
        }
        playCachedChime("star_${starCount.coerceIn(1, 3)}", notes, 320, 0.46f * gain)
    }

    fun playTeleport() {
        val gain = effectiveGain(AudioChannel.SFX)
        if (gain <= 0.01f) return
        playCachedTone("teleport", 320.0, 1280.0, 170, 0.12f, 0.40f * gain)
    }

    fun playFlame() {
        val gain = effectiveGain(AudioChannel.AMBIENT)
        if (gain <= 0.01f) return
        playCachedTone("flame", 180.0, 80.0, 190, 0.65f, 0.36f * gain)
    }

    fun playTestMix() {
        val gain = effectiveGain(AudioChannel.SFX).coerceAtLeast(effectiveGain(AudioChannel.UI))
        if (gain <= 0.01f) return
        playCachedChime("test_mix", doubleArrayOf(587.33, 880.0, 1174.66), 240, 0.44f * gain)
    }

    private enum class AudioChannel { SFX, UI, AMBIENT }

    private fun effectiveGain(channel: AudioChannel): Float {
        if (muted) return 0f
        return when (channel) {
            AudioChannel.SFX -> masterVolume.coerceIn(0f, 1f)
            AudioChannel.UI -> if (uiMuted) 0f else uiVolume.coerceIn(0f, 1f)
            AudioChannel.AMBIENT -> if (ambientMuted) 0f else ambientVolume.coerceIn(0f, 1f)
        }
    }

    private fun playCachedTone(
        key: String,
        freqStart: Double,
        freqEnd: Double,
        durationMs: Int,
        noiseMix: Float,
        gain: Float
    ) {
        val scaledGain = gain.coerceIn(0f, 1f)
        if (scaledGain <= 0.01f) return
        scope.launch {
            val base = toneCache.getOrPut(key) {
                synthesizeUnitTone(freqStart, freqEnd, durationMs, noiseMix)
            }
            val scaled = ShortArray(base.size)
            for (i in base.indices) {
                scaled[i] = (base[i] * scaledGain).toInt().toShort()
            }
            playBuffer(scaled)
        }
    }

    private fun playCachedChime(
        key: String,
        freqs: DoubleArray,
        durationMs: Int,
        gain: Float
    ) {
        val scaledGain = gain.coerceIn(0f, 1f)
        if (scaledGain <= 0.01f) return
        scope.launch {
            val base = toneCache.getOrPut(key) {
                synthesizeUnitChime(freqs, durationMs)
            }
            val scaled = ShortArray(base.size)
            for (i in base.indices) {
                scaled[i] = (base[i] * scaledGain).toInt().toShort()
            }
            playBuffer(scaled)
        }
    }

    private fun synthesizeUnitTone(freqStart: Double, freqEnd: Double, durationMs: Int, noiseMix: Float): ShortArray {
        val sampleRate = 22050
        val count = (sampleRate * durationMs) / 1000
        val pcm = ShortArray(count)
        var phase = 0.0
        var rand = 12345
        for (i in 0 until count) {
            val t = i.toDouble() / count
            val freq = freqStart + (freqEnd - freqStart) * t
            phase += 2.0 * PI * freq / sampleRate
            rand = (rand * 1103515245 + 12345) and 0x7fffffff
            val noise = ((rand % 2000) / 1000.0) - 1.0
            val env = exp(-t * 5.0)
            val sig = (sin(phase) * (1.0 - noiseMix) + noise * noiseMix) * env
            pcm[i] = (sig * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun synthesizeUnitChime(freqs: DoubleArray, durationMs: Int): ShortArray {
        val sampleRate = 22050
        val count = (sampleRate * durationMs) / 1000
        val pcm = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / count
            val env = exp(-t * 4.5)
            var sum = 0.0
            for (f in freqs) {
                sum += sin(2.0 * PI * f * i / sampleRate)
            }
            val sig = (sum / freqs.size) * env
            pcm[i] = (sig * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return pcm
    }

    private fun playBuffer(pcm: ShortArray) {
        try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(22050)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((pcm.size * 1000L / 22050L) + 35L)
            track.stop()
            track.release()
        } catch (_: Throwable) {
            // Audio device unavailable in headless test environments
        }
    }
}

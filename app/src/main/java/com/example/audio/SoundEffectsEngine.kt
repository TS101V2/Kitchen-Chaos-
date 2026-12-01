package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SoundEffectsEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile var muted: Boolean = false

    fun playChop() = playTone(freqStart = 320.0, freqEnd = 140.0, durationMs = 55, noiseMix = 0.35f, volume = 0.45f)
    fun playPickDrop() = playTone(freqStart = 440.0, freqEnd = 620.0, durationMs = 60, noiseMix = 0.05f, volume = 0.35f)
    fun playDash() = playTone(freqStart = 280.0, freqEnd = 90.0, durationMs = 110, noiseMix = 0.5f, volume = 0.3f)
    fun playWash() = playTone(freqStart = 550.0, freqEnd = 880.0, durationMs = 100, noiseMix = 0.25f, volume = 0.32f)
    fun playOrderBell() {
        if (muted) return
        scope.launch {
            playBuffer(synthesizeChime(doubleArrayOf(880.0, 1174.66, 1567.98), 260, 0.45f))
        }
    }
    fun playCookReady() = playTone(freqStart = 660.0, freqEnd = 990.0, durationMs = 140, noiseMix = 0.0f, volume = 0.4f)
    fun playBurnAlarm() = playTone(freqStart = 240.0, freqEnd = 190.0, durationMs = 160, noiseMix = 0.1f, volume = 0.42f)
    fun playCoin() {
        if (muted) return
        scope.launch {
            playBuffer(synthesizeChime(doubleArrayOf(1046.5, 1318.5, 1567.98), 180, 0.42f))
        }
    }
    fun playTeleport() = playTone(freqStart = 320.0, freqEnd = 1280.0, durationMs = 170, noiseMix = 0.12f, volume = 0.40f)
    fun playFlame() = playTone(freqStart = 180.0, freqEnd = 80.0, durationMs = 190, noiseMix = 0.65f, volume = 0.36f)

    private fun playTone(freqStart: Double, freqEnd: Double, durationMs: Int, noiseMix: Float, volume: Float) {
        if (muted) return
        scope.launch {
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
                val sig = (sin(phase) * (1.0 - noiseMix) + noise * noiseMix) * env * volume
                pcm[i] = (sig * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            playBuffer(pcm)
        }
    }

    private fun synthesizeChime(freqs: DoubleArray, durationMs: Int, volume: Float): ShortArray {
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
            val sig = (sum / freqs.size) * env * volume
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
            Thread.sleep((pcm.size * 1000L / 22050L) + 40L)
            track.stop()
            track.release()
        } catch (_: Throwable) {
            // Audio device unavailable in headless test environments
        }
    }
}

package com.example.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.model.WorldTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

enum class BgmTrack {
    SILENT,
    MENU,
    LOBBY,
    WARDROBE,
    PREP_CALM,
    WORLD_BISTRO,
    WORLD_SUSHI,
    WORLD_VOLCANO,
    WORLD_SPACE,
    WORLD_GLACIER,
    WORLD_CANDY,
    DANGER_FIRE,
    HURRY_UP,
    RESULTS_VICTORY,
    RESULTS_DEFEAT;

    companion object {
        fun forWorldTheme(theme: WorldTheme): BgmTrack = when (theme) {
            WorldTheme.BISTRO -> WORLD_BISTRO
            WorldTheme.SUSHI_HARBOUR -> WORLD_SUSHI
            WorldTheme.VOLCANO_GRILL -> WORLD_VOLCANO
            WorldTheme.ZERO_G_DINER -> WORLD_SPACE
            WorldTheme.GLACIER_LODGE -> WORLD_GLACIER
            WorldTheme.CANDY_CASTLE -> WORLD_CANDY
        }
    }
}

/**
 * Procedural chiptune/marimba-synth background music engine using streaming AudioTrack.
 * Adapts dynamically to Menu, Lobby, Wardrobe, Prep Calm, World themes, Fire Danger,
 * Hurry-Up urgency, and Victory/Defeat results.
 */
class BackgroundMusicEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var playJob: Job? = null

    @Volatile var muted: Boolean = false
        set(value) {
            field = value
            if (value) stopTrackLoop() else if (currentTrack != BgmTrack.SILENT) startTrackLoop()
        }

    @Volatile var masterVolume: Float = 0.70f

    @Volatile var currentTrack: BgmTrack = BgmTrack.SILENT
        private set

    @Volatile var hurryUp: Boolean = false

    fun setTrack(track: BgmTrack, isHurryUp: Boolean = false) {
        hurryUp = isHurryUp
        if (currentTrack == track && playJob?.isActive == true) return
        currentTrack = track
        if (track == BgmTrack.SILENT || muted) {
            stopTrackLoop()
        } else {
            startTrackLoop()
        }
    }

    fun release() {
        currentTrack = BgmTrack.SILENT
        stopTrackLoop()
    }

    private fun stopTrackLoop() {
        playJob?.cancel()
        playJob = null
    }

    private fun startTrackLoop() {
        playJob?.cancel()
        playJob = scope.launch {
            val sampleRate = 22050
            var audioTrack: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                audioTrack.play()

                var step = 0
                var phaseLead = 0.0
                var phaseBass = 0.0
                var phaseHarmony = 0.0
                var phaseKick = 0.0
                var noiseSeed = 0x13579BDF

                while (isActive && !muted && currentTrack != BgmTrack.SILENT) {
                    val track = currentTrack
                    val pattern = patternFor(track)
                    val tempoMult = if (hurryUp && track != BgmTrack.HURRY_UP && track != BgmTrack.DANGER_FIRE) 1.22 else 1.0
                    val pitchMult = if (hurryUp && track != BgmTrack.RESULTS_DEFEAT) 2.0.pow(1.0 / 12.0) else 1.0
                    val stepSec = (60.0 / (pattern.bpm * tempoMult)) * 0.5 // eighth-note step
                    val samples = (sampleRate * stepSec).toInt().coerceIn(700, 14000)

                    val leadMidi = pattern.melody[step % pattern.melody.size]
                    val bassMidi = pattern.bass[step % pattern.bass.size]
                    val harmMidi = if (step % 2 == 0 && leadMidi > 0) leadMidi - 5 else 0

                    val leadFreq = if (leadMidi > 0) midiToHz(leadMidi) * pitchMult else 0.0
                    val bassFreq = if (bassMidi > 0) midiToHz(bassMidi) * pitchMult else 0.0
                    val harmFreq = if (harmMidi > 0) midiToHz(harmMidi) * pitchMult else 0.0

                    val percActive = pattern.hasPercussion || hurryUp
                    val isKickStep = percActive && (step % 4 == 0)
                    val isHatStep = percActive && (step % 2 == 1)
                    val bgmGain = masterVolume.coerceIn(0f, 1f).toDouble()

                    val pcm = ShortArray(samples)
                    for (i in 0 until samples) {
                        val t = i.toDouble() / samples
                        val leadEnv = if (leadFreq > 0) exp(-t * 4.0) else 0.0
                        val bassEnv = if (bassFreq > 0) exp(-t * 2.8) else 0.0
                        val harmEnv = if (harmFreq > 0) exp(-t * 4.8) else 0.0

                        phaseLead += 2.0 * PI * leadFreq / sampleRate
                        phaseBass += 2.0 * PI * bassFreq / sampleRate
                        phaseHarmony += 2.0 * PI * harmFreq / sampleRate

                        val leadSig = (sin(phaseLead) * 0.76 + sin(phaseLead * 2.0) * 0.24) * leadEnv * 0.13
                        val bassSig = (sin(phaseBass) * 0.85 + sin(phaseBass * 3.0) * 0.12) * bassEnv * 0.12
                        val harmSig = sin(phaseHarmony) * harmEnv * 0.055

                        var percSig = 0.0
                        if (isKickStep) {
                            val kickFreq = 120.0 * exp(-t * 14.0) + 46.0
                            phaseKick += 2.0 * PI * kickFreq / sampleRate
                            percSig += sin(phaseKick) * exp(-t * 10.0) * 0.11
                        }
                        if (isHatStep) {
                            noiseSeed = noiseSeed xor (noiseSeed shl 13)
                            noiseSeed = noiseSeed xor (noiseSeed ushr 17)
                            noiseSeed = noiseSeed xor (noiseSeed shl 5)
                            val n = ((noiseSeed and 0xFFFF) / 32768.0) - 1.0
                            percSig += n * exp(-t * 22.0) * 0.032
                        }

                        val total = ((leadSig + bassSig + harmSig + percSig) * bgmGain).coerceIn(-0.48, 0.48)
                        pcm[i] = (total * Short.MAX_VALUE).toInt().toShort()
                    }
                    audioTrack.write(pcm, 0, pcm.size)
                    step = (step + 1) % 64
                }
            } catch (_: Throwable) {
                // Audio device unavailable in headless test environments
            } finally {
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun midiToHz(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)

    private data class Pattern(
        val bpm: Double,
        val hasPercussion: Boolean,
        val melody: IntArray,
        val bass: IntArray
    )

    private fun patternFor(track: BgmTrack): Pattern = when (track) {
        BgmTrack.MENU -> Pattern(
            bpm = 118.0,
            hasPercussion = false,
            melody = intArrayOf(
                72, 76, 79, 76, 77, 74, 71, 74, 72, 76, 79, 84, 81, 79, 76, 74,
                72, 74, 76, 79, 81, 79, 77, 74, 72, 76, 79, 81, 79, 76, 74, 0
            ),
            bass = intArrayOf(
                48, 55, 52, 55, 53, 57, 55, 50, 48, 55, 52, 55, 53, 55, 48, 0,
                48, 55, 52, 55, 53, 57, 55, 50, 48, 52, 55, 57, 55, 50, 48, 0
            )
        )
        BgmTrack.LOBBY -> Pattern(
            bpm = 124.0,
            hasPercussion = true,
            melody = intArrayOf(
                74, 0, 77, 79, 81, 79, 77, 74, 72, 0, 76, 79, 81, 79, 76, 72,
                74, 77, 81, 84, 81, 79, 77, 74, 76, 79, 83, 81, 79, 76, 74, 0
            ),
            bass = intArrayOf(
                50, 57, 50, 57, 48, 55, 48, 55, 45, 52, 45, 52, 47, 55, 50, 55,
                50, 57, 53, 57, 48, 55, 52, 55, 50, 57, 55, 52, 50, 48, 47, 45
            )
        )
        BgmTrack.WARDROBE -> Pattern(
            bpm = 112.0,
            hasPercussion = false,
            melody = intArrayOf(
                79, 83, 86, 83, 81, 84, 83, 79, 76, 79, 83, 81, 79, 76, 74, 0,
                79, 83, 86, 88, 86, 83, 81, 79, 78, 81, 83, 86, 84, 83, 79, 0
            ),
            bass = intArrayOf(
                55, 62, 59, 62, 57, 60, 55, 59, 52, 59, 57, 60, 55, 59, 50, 57,
                55, 62, 59, 62, 57, 60, 55, 59, 54, 57, 59, 62, 60, 57, 55, 0
            )
        )
        BgmTrack.PREP_CALM -> Pattern(
            bpm = 104.0,
            hasPercussion = false,
            melody = intArrayOf(
                72, 76, 79, 0, 77, 76, 74, 0, 72, 74, 76, 79, 81, 79, 76, 0,
                74, 77, 81, 0, 79, 76, 74, 0, 72, 76, 79, 84, 79, 76, 72, 0
            ),
            bass = intArrayOf(
                48, 0, 55, 0, 53, 0, 50, 0, 48, 0, 52, 0, 53, 0, 48, 0,
                50, 0, 57, 0, 55, 0, 50, 0, 48, 0, 55, 0, 48, 0, 48, 0
            )
        )
        BgmTrack.WORLD_BISTRO -> Pattern(
            bpm = 132.0,
            hasPercussion = true,
            melody = intArrayOf(
                72, 74, 76, 79, 76, 74, 72, 0, 74, 76, 77, 81, 79, 77, 76, 74,
                72, 76, 79, 84, 83, 81, 79, 76, 77, 76, 74, 72, 74, 76, 72, 0
            ),
            bass = intArrayOf(
                48, 55, 48, 55, 50, 57, 55, 50, 48, 55, 53, 57, 55, 50, 48, 55,
                48, 52, 55, 57, 53, 57, 55, 52, 50, 57, 55, 50, 48, 55, 48, 0
            )
        )
        BgmTrack.WORLD_SUSHI -> Pattern(
            bpm = 136.0,
            hasPercussion = true,
            melody = intArrayOf(
                74, 76, 78, 81, 83, 81, 78, 76, 74, 78, 81, 86, 83, 81, 78, 74,
                76, 78, 81, 83, 86, 83, 81, 78, 74, 76, 78, 81, 78, 76, 74, 0
            ),
            bass = intArrayOf(
                50, 57, 50, 57, 47, 54, 47, 54, 50, 57, 52, 59, 55, 50, 57, 50,
                52, 59, 50, 57, 47, 54, 50, 57, 50, 57, 54, 57, 50, 54, 50, 0
            )
        )
        BgmTrack.WORLD_VOLCANO -> Pattern(
            bpm = 144.0,
            hasPercussion = true,
            melody = intArrayOf(
                69, 72, 74, 76, 75, 74, 72, 69, 69, 76, 79, 77, 76, 74, 72, 71,
                69, 74, 76, 81, 79, 77, 76, 74, 72, 74, 76, 75, 74, 72, 71, 69
            ),
            bass = intArrayOf(
                45, 45, 52, 45, 48, 48, 55, 48, 45, 45, 53, 52, 50, 48, 47, 45,
                45, 50, 52, 57, 55, 53, 52, 50, 48, 50, 52, 51, 50, 48, 47, 45
            )
        )
        BgmTrack.WORLD_SPACE -> Pattern(
            bpm = 138.0,
            hasPercussion = true,
            melody = intArrayOf(
                72, 79, 75, 82, 79, 75, 72, 79, 74, 81, 77, 84, 82, 79, 77, 75,
                72, 75, 79, 84, 82, 79, 75, 74, 72, 79, 77, 75, 74, 72, 70, 0
            ),
            bass = intArrayOf(
                48, 60, 48, 60, 46, 58, 46, 58, 44, 56, 44, 56, 43, 55, 43, 55,
                48, 60, 46, 58, 44, 56, 43, 55, 48, 55, 46, 53, 44, 51, 43, 48
            )
        )
        BgmTrack.WORLD_GLACIER -> Pattern(
            bpm = 134.0,
            hasPercussion = true,
            melody = intArrayOf(
                76, 83, 79, 81, 76, 79, 74, 76, 72, 79, 76, 74, 71, 74, 76, 79,
                76, 81, 83, 84, 83, 81, 79, 76, 74, 76, 79, 76, 74, 72, 71, 0
            ),
            bass = intArrayOf(
                52, 59, 52, 59, 48, 55, 48, 55, 50, 57, 47, 54, 48, 55, 52, 59,
                52, 57, 59, 60, 55, 59, 52, 57, 50, 55, 52, 57, 48, 55, 52, 0
            )
        )
        BgmTrack.WORLD_CANDY -> Pattern(
            bpm = 142.0,
            hasPercussion = true,
            melody = intArrayOf(
                79, 83, 86, 83, 84, 81, 79, 78, 79, 84, 86, 88, 86, 84, 83, 81,
                79, 81, 83, 86, 88, 86, 84, 83, 81, 84, 83, 81, 79, 78, 79, 0
            ),
            bass = intArrayOf(
                55, 62, 55, 62, 52, 59, 55, 50, 55, 62, 57, 64, 55, 52, 50, 55,
                55, 59, 62, 59, 60, 57, 55, 52, 57, 60, 59, 57, 55, 50, 55, 0
            )
        )
        BgmTrack.DANGER_FIRE -> Pattern(
            bpm = 166.0,
            hasPercussion = true,
            melody = intArrayOf(
                76, 82, 76, 82, 77, 83, 77, 83, 76, 82, 79, 85, 83, 79, 77, 76,
                74, 80, 74, 80, 76, 82, 76, 82, 77, 83, 82, 79, 77, 76, 74, 72
            ),
            bass = intArrayOf(
                40, 40, 46, 40, 41, 41, 47, 41, 40, 40, 43, 46, 45, 43, 41, 40,
                38, 38, 44, 38, 40, 40, 46, 40, 41, 47, 46, 43, 41, 40, 38, 36
            )
        )
        BgmTrack.HURRY_UP -> Pattern(
            bpm = 172.0,
            hasPercussion = true,
            melody = intArrayOf(
                79, 83, 86, 79, 84, 88, 86, 83, 79, 81, 83, 86, 88, 91, 88, 86,
                84, 81, 79, 84, 83, 79, 77, 83, 79, 83, 86, 88, 86, 83, 81, 79
            ),
            bass = intArrayOf(
                48, 55, 48, 55, 53, 60, 55, 62, 48, 55, 52, 59, 55, 62, 55, 59,
                53, 60, 53, 60, 55, 62, 50, 57, 48, 55, 52, 57, 55, 52, 50, 55
            )
        )
        BgmTrack.RESULTS_VICTORY -> Pattern(
            bpm = 136.0,
            hasPercussion = true,
            melody = intArrayOf(
                72, 76, 79, 84, 84, 83, 81, 84, 79, 83, 86, 88, 88, 86, 84, 0,
                77, 81, 84, 88, 86, 84, 83, 81, 79, 83, 84, 88, 84, 0, 84, 0
            ),
            bass = intArrayOf(
                48, 55, 52, 55, 48, 55, 53, 57, 55, 62, 59, 62, 48, 55, 48, 0,
                53, 57, 60, 57, 55, 59, 62, 59, 48, 55, 52, 55, 48, 0, 48, 0
            )
        )
        BgmTrack.RESULTS_DEFEAT -> Pattern(
            bpm = 96.0,
            hasPercussion = false,
            melody = intArrayOf(
                76, 0, 75, 0, 74, 0, 73, 72, 71, 0, 69, 0, 67, 0, 0, 0,
                72, 74, 75, 72, 71, 69, 67, 0, 69, 71, 72, 69, 67, 0, 0, 0
            ),
            bass = intArrayOf(
                48, 0, 47, 0, 46, 0, 45, 0, 43, 0, 45, 0, 43, 0, 0, 0,
                48, 0, 51, 0, 47, 0, 43, 0, 45, 0, 48, 0, 43, 0, 0, 0
            )
        )
        BgmTrack.SILENT -> Pattern(120.0, false, intArrayOf(0), intArrayOf(0))
    }
}

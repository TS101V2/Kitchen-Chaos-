package com.example.data

import android.content.Context
import android.content.SharedPreferences

data class GameSettings(
    val sfxVolume: Float = 0.85f,
    val bgmVolume: Float = 0.70f,
    val sfxMuted: Boolean = false,
    val bgmMuted: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val cameraShakeEnabled: Boolean = true,
    val joystickScale: Float = 1.0f,
    val sousChefAutoAssist: Boolean = false
)

class SettingsPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): GameSettings = GameSettings(
        sfxVolume = prefs.getFloat(KEY_SFX_VOL, 0.85f).coerceIn(0f, 1f),
        bgmVolume = prefs.getFloat(KEY_BGM_VOL, 0.70f).coerceIn(0f, 1f),
        sfxMuted = prefs.getBoolean(KEY_SFX_MUTED, false),
        bgmMuted = prefs.getBoolean(KEY_BGM_MUTED, false),
        hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
        cameraShakeEnabled = prefs.getBoolean(KEY_CAM_SHAKE, true),
        joystickScale = prefs.getFloat(KEY_JOY_SCALE, 1.0f).coerceIn(0.85f, 1.25f),
        sousChefAutoAssist = prefs.getBoolean(KEY_AUTO_ASSIST, false)
    )

    fun save(settings: GameSettings) {
        prefs.edit()
            .putFloat(KEY_SFX_VOL, settings.sfxVolume.coerceIn(0f, 1f))
            .putFloat(KEY_BGM_VOL, settings.bgmVolume.coerceIn(0f, 1f))
            .putBoolean(KEY_SFX_MUTED, settings.sfxMuted)
            .putBoolean(KEY_BGM_MUTED, settings.bgmMuted)
            .putBoolean(KEY_HAPTICS, settings.hapticsEnabled)
            .putBoolean(KEY_CAM_SHAKE, settings.cameraShakeEnabled)
            .putFloat(KEY_JOY_SCALE, settings.joystickScale.coerceIn(0.85f, 1.25f))
            .putBoolean(KEY_AUTO_ASSIST, settings.sousChefAutoAssist)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "kitchen_chaos_settings"
        const val KEY_SFX_VOL = "sfx_volume"
        const val KEY_BGM_VOL = "bgm_volume"
        const val KEY_SFX_MUTED = "sfx_muted"
        const val KEY_BGM_MUTED = "bgm_muted"
        const val KEY_HAPTICS = "haptics_enabled"
        const val KEY_CAM_SHAKE = "camera_shake_enabled"
        const val KEY_JOY_SCALE = "joystick_scale"
        const val KEY_AUTO_ASSIST = "sous_chef_auto_assist"
    }
}

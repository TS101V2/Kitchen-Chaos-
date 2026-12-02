package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class QualityPreset(val label: String) {
    AUTO("Auto"),
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
    ULTRA("Ultra"),
    CUSTOM("Custom")
}

data class DevicePerformanceProfile(
    val cpuCores: Int,
    val memoryClassMb: Int,
    val isLowRamDevice: Boolean,
    val isEmulatorOrWeakGpu: Boolean,
    val recommendedPreset: QualityPreset
) {
    val tierLabel: String
        get() = when (recommendedPreset) {
            QualityPreset.LOW -> "Entry / Low-RAM ($memoryClassMb MB, $cpuCores cores)"
            QualityPreset.MEDIUM -> "Balanced Mobile ($memoryClassMb MB, $cpuCores cores)"
            QualityPreset.HIGH -> "Capable Device ($memoryClassMb MB, $cpuCores cores)"
            QualityPreset.ULTRA -> "High-End Flagship ($memoryClassMb MB, $cpuCores cores)"
            else -> "Balanced ($memoryClassMb MB, $cpuCores cores)"
        }
}

data class ResolvedRenderProfile(
    val fpsLimit: Int,
    val resolutionScale: Float,
    val shadowQuality: Int,
    val ambientOcclusion: Boolean,
    val outlinesEnabled: Boolean,
    val lightingQuality: Int,
    val textureDetail: Int,
    val particleQuality: Int
)

data class GameSettings(
    // Preserved core constructor fields (order & defaults keep backwards compatibility)
    val sfxVolume: Float = 0.85f,
    val bgmVolume: Float = 0.55f,
    val sfxMuted: Boolean = false,
    val bgmMuted: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val cameraShakeEnabled: Boolean = true,
    val joystickScale: Float = 1.0f,
    val sousChefAutoAssist: Boolean = false,

    // Graphics
    val qualityPreset: QualityPreset = QualityPreset.AUTO,
    val fpsLimit: Int = 60, // 30, 60, 0 = Unlimited
    val resolutionScale: Float = 1.0f, // 0.55f..1.0f
    val shadowQuality: Int = 2, // 0 = Off, 1 = Low, 2 = High
    val ambientOcclusion: Boolean = true,
    val outlinesEnabled: Boolean = true,
    val lightingQuality: Int = 1, // 0 = Simple Fast, 1 = Studio Full
    val textureDetail: Int = 2, // 0 = Low, 1 = Medium, 2 = High
    val particleQuality: Int = 2, // 0 = Low, 1 = Medium, 2 = High

    // Audio
    val masterVolume: Float = 1.0f,
    val uiVolume: Float = 0.80f,
    val ambientVolume: Float = 0.65f,
    val voiceVolume: Float = 0.90f,
    val muteAll: Boolean = false,
    val uiMuted: Boolean = false,
    val ambientMuted: Boolean = false,
    val voiceMuted: Boolean = false,

    // Gameplay
    val cameraFollowEnabled: Boolean = true,
    val joystickSensitivity: Float = 1.0f, // 0.70f..1.40f
    val tutorialHintsEnabled: Boolean = true,

    // Interface
    val uiScale: Float = 1.0f, // 0.85f..1.15f
    val compactReceipts: Boolean = false,
    val largerText: Boolean = false,
    val highContrastHud: Boolean = false,
    val safeAreaExtraDp: Int = 0, // 0, 8, 16
    val interfaceAnimationsEnabled: Boolean = true,

    // Device & Performance
    val lowEndDeviceMode: Boolean = false,
    val batterySaverMode: Boolean = false,
    val showFpsCounter: Boolean = false,

    // Auto-Updater (Firebase + GitHub)
    val autoCheckUpdates: Boolean = true,
    val skippedUpdateTag: String = ""
) {
    fun clamped(): GameSettings = copy(
        sfxVolume = sfxVolume.coerceIn(0f, 1f),
        bgmVolume = bgmVolume.coerceIn(0f, 1f),
        joystickScale = joystickScale.coerceIn(0.75f, 1.25f),
        fpsLimit = when (fpsLimit) {
            0, 30, 60 -> fpsLimit
            in 1..44 -> 30
            else -> 60
        },
        resolutionScale = resolutionScale.coerceIn(0.55f, 1.0f),
        shadowQuality = shadowQuality.coerceIn(0, 2),
        lightingQuality = lightingQuality.coerceIn(0, 1),
        textureDetail = textureDetail.coerceIn(0, 2),
        particleQuality = particleQuality.coerceIn(0, 2),
        masterVolume = masterVolume.coerceIn(0f, 1f),
        uiVolume = uiVolume.coerceIn(0f, 1f),
        ambientVolume = ambientVolume.coerceIn(0f, 1f),
        voiceVolume = voiceVolume.coerceIn(0f, 1f),
        joystickSensitivity = joystickSensitivity.coerceIn(0.70f, 1.40f),
        uiScale = uiScale.coerceIn(0.85f, 1.15f),
        safeAreaExtraDp = when {
            safeAreaExtraDp >= 12 -> 16
            safeAreaExtraDp >= 4 -> 8
            else -> 0
        }
    )

    fun withQualityPreset(
        preset: QualityPreset,
        recommendedTier: QualityPreset = QualityPreset.HIGH
    ): GameSettings {
        val effectiveTier = if (preset == QualityPreset.AUTO) recommendedTier else preset
        return when (effectiveTier) {
            QualityPreset.LOW -> copy(
                qualityPreset = preset,
                fpsLimit = 30,
                resolutionScale = 0.70f,
                shadowQuality = 0,
                ambientOcclusion = false,
                outlinesEnabled = false,
                lightingQuality = 0,
                textureDetail = 0,
                particleQuality = 0
            )
            QualityPreset.MEDIUM -> copy(
                qualityPreset = preset,
                fpsLimit = 60,
                resolutionScale = 0.85f,
                shadowQuality = 1,
                ambientOcclusion = false,
                outlinesEnabled = false,
                lightingQuality = 1,
                textureDetail = 1,
                particleQuality = 1
            )
            QualityPreset.HIGH -> copy(
                qualityPreset = preset,
                fpsLimit = 60,
                resolutionScale = 1.0f,
                shadowQuality = 2,
                ambientOcclusion = true,
                outlinesEnabled = true,
                lightingQuality = 1,
                textureDetail = 2,
                particleQuality = 2
            )
            QualityPreset.ULTRA -> copy(
                qualityPreset = preset,
                fpsLimit = 0,
                resolutionScale = 1.0f,
                shadowQuality = 2,
                ambientOcclusion = true,
                outlinesEnabled = true,
                lightingQuality = 1,
                textureDetail = 2,
                particleQuality = 2
            )
            QualityPreset.AUTO, QualityPreset.CUSTOM -> copy(qualityPreset = preset)
        }.clamped()
    }

    fun resolveRenderProfile(deviceTier: QualityPreset = QualityPreset.HIGH): ResolvedRenderProfile {
        val base = if (qualityPreset == QualityPreset.AUTO) {
            withQualityPreset(QualityPreset.AUTO, deviceTier)
        } else {
            this
        }
        var fps = base.fpsLimit
        var res = base.resolutionScale
        var shadows = base.shadowQuality
        var ao = base.ambientOcclusion
        var outlines = base.outlinesEnabled
        var lighting = base.lightingQuality
        var tex = base.textureDetail
        var particles = base.particleQuality

        if (lowEndDeviceMode) {
            res = res.coerceAtMost(0.75f)
            shadows = shadows.coerceAtMost(1)
            ao = false
            outlines = false
            lighting = 0
            tex = tex.coerceAtMost(1)
            particles = 0
            if (fps == 0) fps = 60
        }

        if (batterySaverMode) {
            fps = 30
            res = res.coerceAtMost(0.80f)
            particles = particles.coerceAtMost(1)
        }

        return ResolvedRenderProfile(
            fpsLimit = fps,
            resolutionScale = res.coerceIn(0.55f, 1.0f),
            shadowQuality = shadows.coerceIn(0, 2),
            ambientOcclusion = ao,
            outlinesEnabled = outlines,
            lightingQuality = lighting.coerceIn(0, 1),
            textureDetail = tex.coerceIn(0, 2),
            particleQuality = particles.coerceIn(0, 2)
        )
    }

    fun effectiveSfxVolume(): Float = if (muteAll || sfxMuted) 0f else (masterVolume * sfxVolume).coerceIn(0f, 1f)
    fun effectiveBgmVolume(): Float = if (muteAll || bgmMuted) 0f else (masterVolume * bgmVolume).coerceIn(0f, 1f)
    fun effectiveUiVolume(): Float = if (muteAll || uiMuted) 0f else (masterVolume * uiVolume).coerceIn(0f, 1f)
    fun effectiveAmbientVolume(): Float = if (muteAll || ambientMuted) 0f else (masterVolume * ambientVolume).coerceIn(0f, 1f)
    fun effectiveVoiceVolume(): Float = if (muteAll || voiceMuted) 0f else (masterVolume * voiceVolume).coerceIn(0f, 1f)
}

object DeviceCapabilityDetector {
    fun detect(context: Context): DevicePerformanceProfile {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice ?: false
        val memClassMb = am?.memoryClass ?: 256
        val hw = (Build.HARDWARE + " " + Build.MODEL).lowercase()
        val isEmu = hw.contains("ranchu") || hw.contains("goldfish") || hw.contains("emulator")

        val recommended = when {
            isLowRam || memClassMb <= 192 || cores <= 2 -> QualityPreset.LOW
            isEmu || memClassMb <= 256 || cores <= 4 -> QualityPreset.MEDIUM
            memClassMb >= 512 && cores >= 8 -> QualityPreset.ULTRA
            else -> QualityPreset.HIGH
        }

        return DevicePerformanceProfile(
            cpuCores = cores,
            memoryClassMb = memClassMb,
            isLowRamDevice = isLowRam,
            isEmulatorOrWeakGpu = isEmu,
            recommendedPreset = recommended
        )
    }
}

class SettingsPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("kitchen_chaos_settings", Context.MODE_PRIVATE)

    fun load(): GameSettings {
        val presetName = prefs.getString("quality_preset", QualityPreset.AUTO.name) ?: QualityPreset.AUTO.name
        val preset = QualityPreset.entries.firstOrNull { it.name == presetName } ?: QualityPreset.AUTO

        return GameSettings(
            sfxVolume = prefs.getFloat("sfx_vol", 0.85f),
            bgmVolume = prefs.getFloat("bgm_vol", 0.55f),
            sfxMuted = prefs.getBoolean("sfx_muted", false),
            bgmMuted = prefs.getBoolean("bgm_muted", false),
            hapticsEnabled = prefs.getBoolean("haptics", true),
            cameraShakeEnabled = prefs.getBoolean("camera_shake", true),
            joystickScale = prefs.getFloat("joystick_scale", 1.0f),
            sousChefAutoAssist = prefs.getBoolean("sous_assist", false),
            qualityPreset = preset,
            fpsLimit = prefs.getInt("fps_limit", 60),
            resolutionScale = prefs.getFloat("res_scale", 1.0f),
            shadowQuality = prefs.getInt("shadow_quality", 2),
            ambientOcclusion = prefs.getBoolean("ao_enabled", true),
            outlinesEnabled = prefs.getBoolean("outlines_enabled", true),
            lightingQuality = prefs.getInt("lighting_quality", 1),
            textureDetail = prefs.getInt("texture_detail", 2),
            particleQuality = prefs.getInt("particle_quality", 2),
            masterVolume = prefs.getFloat("master_vol", 1.0f),
            uiVolume = prefs.getFloat("ui_vol", 0.80f),
            ambientVolume = prefs.getFloat("ambient_vol", 0.65f),
            voiceVolume = prefs.getFloat("voice_vol", 0.90f),
            muteAll = prefs.getBoolean("mute_all", false),
            uiMuted = prefs.getBoolean("ui_muted", false),
            ambientMuted = prefs.getBoolean("ambient_muted", false),
            voiceMuted = prefs.getBoolean("voice_muted", false),
            cameraFollowEnabled = prefs.getBoolean("camera_follow", true),
            joystickSensitivity = prefs.getFloat("joystick_sens", 1.0f),
            tutorialHintsEnabled = prefs.getBoolean("tutorial_hints", true),
            uiScale = prefs.getFloat("ui_scale", 1.0f),
            compactReceipts = prefs.getBoolean("compact_receipts", false),
            largerText = prefs.getBoolean("larger_text", false),
            highContrastHud = prefs.getBoolean("high_contrast_hud", false),
            safeAreaExtraDp = prefs.getInt("safe_area_extra_dp", 0),
            interfaceAnimationsEnabled = prefs.getBoolean("ui_animations", true),
            lowEndDeviceMode = prefs.getBoolean("low_end_mode", false),
            batterySaverMode = prefs.getBoolean("battery_saver", false),
            showFpsCounter = prefs.getBoolean("show_fps", false),
            autoCheckUpdates = prefs.getBoolean("auto_check_updates", true),
            skippedUpdateTag = prefs.getString("skipped_update_tag", "") ?: ""
        ).clamped()
    }

    fun save(settings: GameSettings) {
        val c = settings.clamped()
        prefs.edit()
            .putFloat("sfx_vol", c.sfxVolume)
            .putFloat("bgm_vol", c.bgmVolume)
            .putBoolean("sfx_muted", c.sfxMuted)
            .putBoolean("bgm_muted", c.bgmMuted)
            .putBoolean("haptics", c.hapticsEnabled)
            .putBoolean("camera_shake", c.cameraShakeEnabled)
            .putFloat("joystick_scale", c.joystickScale)
            .putBoolean("sous_assist", c.sousChefAutoAssist)
            .putString("quality_preset", c.qualityPreset.name)
            .putInt("fps_limit", c.fpsLimit)
            .putFloat("res_scale", c.resolutionScale)
            .putInt("shadow_quality", c.shadowQuality)
            .putBoolean("ao_enabled", c.ambientOcclusion)
            .putBoolean("outlines_enabled", c.outlinesEnabled)
            .putInt("lighting_quality", c.lightingQuality)
            .putInt("texture_detail", c.textureDetail)
            .putInt("particle_quality", c.particleQuality)
            .putFloat("master_vol", c.masterVolume)
            .putFloat("ui_vol", c.uiVolume)
            .putFloat("ambient_vol", c.ambientVolume)
            .putFloat("voice_vol", c.voiceVolume)
            .putBoolean("mute_all", c.muteAll)
            .putBoolean("ui_muted", c.uiMuted)
            .putBoolean("ambient_muted", c.ambientMuted)
            .putBoolean("voice_muted", c.voiceMuted)
            .putBoolean("camera_follow", c.cameraFollowEnabled)
            .putFloat("joystick_sens", c.joystickSensitivity)
            .putBoolean("tutorial_hints", c.tutorialHintsEnabled)
            .putFloat("ui_scale", c.uiScale)
            .putBoolean("compact_receipts", c.compactReceipts)
            .putBoolean("larger_text", c.largerText)
            .putBoolean("high_contrast_hud", c.highContrastHud)
            .putInt("safe_area_extra_dp", c.safeAreaExtraDp)
            .putBoolean("ui_animations", c.interfaceAnimationsEnabled)
            .putBoolean("low_end_mode", c.lowEndDeviceMode)
            .putBoolean("battery_saver", c.batterySaverMode)
            .putBoolean("show_fps", c.showFpsCounter)
            .putBoolean("auto_check_updates", c.autoCheckUpdates)
            .putString("skipped_update_tag", c.skippedUpdateTag.take(40))
            .apply()
    }
}

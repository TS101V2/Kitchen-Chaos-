package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.data.DevicePerformanceProfile
import com.example.data.GameSettings
import com.example.data.QualityPreset
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.BerryChef
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCreamBg
import com.example.update.UpdateCheckState
import kotlin.math.roundToInt

private enum class SettingsTab(
    val label: String,
    val icon: ImageVector,
    val tag: String
) {
    GAMEPLAY("Gameplay", Icons.Filled.SportsEsports, "settings_tab_gameplay"),
    GRAPHICS("Graphics", Icons.Filled.AutoAwesome, "settings_tab_graphics"),
    AUDIO("Audio", Icons.Filled.GraphicEq, "settings_tab_audio"),
    INTERFACE("Interface", Icons.Filled.Visibility, "settings_tab_interface"),
    DEVICE("Device", Icons.Filled.PhoneAndroid, "settings_tab_device")
}

@Composable
fun KitchenSettingsDialog(
    settings: GameSettings,
    onUpdate: (GameSettings) -> Unit,
    onDismiss: () -> Unit,
    deviceProfile: DevicePerformanceProfile = DevicePerformanceProfile(
        cpuCores = 4,
        memoryClassMb = 256,
        isLowRamDevice = false,
        isEmulatorOrWeakGpu = false,
        recommendedPreset = QualityPreset.HIGH
    ),
    liveFps: Int = 60,
    liveFrameMs: Float = 16.6f,
    onApplyPreset: (QualityPreset) -> Unit = { preset ->
        onUpdate(settings.withQualityPreset(preset, deviceProfile.recommendedPreset))
    },
    onApplyRecommended: () -> Unit = {
        onUpdate(
            settings
                .withQualityPreset(QualityPreset.AUTO, deviceProfile.recommendedPreset)
                .copy(lowEndDeviceMode = deviceProfile.isLowRamDevice)
        )
    },
    onTestAudio: () -> Unit = {},
    onResetDefaults: () -> Unit = { onUpdate(GameSettings()) },
    updateState: UpdateCheckState = UpdateCheckState.Idle,
    canPublishRelease: Boolean = false,
    publishingRelease: Boolean = false,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onPublishReleaseToFirebase: () -> Unit = {}
) {
    var activeTab by remember { mutableStateOf(SettingsTab.GAMEPLAY) }
    val resolved = remember(settings, deviceProfile.recommendedPreset) {
        settings.resolveRenderProfile(deviceProfile.recommendedPreset)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        OvercookedPanel(
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = 580.dp)
                .heightIn(max = 600.dp)
                .fillMaxWidth()
                .testTag("settings_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Pinned Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, tint = FlameTerracotta)
                        Column {
                            Text(
                                text = "Kitchen Settings",
                                style = MaterialTheme.typography.headlineSmall,
                                color = EspressoInk,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "${settings.qualityPreset.label} • ${(resolved.resolutionScale * 100).roundToInt()}% • ${if (resolved.fpsLimit == 0) "Max" else "${resolved.fpsLimit}"} FPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = CocoaMuted
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("settings_close_icon")
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close settings", tint = EspressoInk)
                    }
                }

                // Pinned Category Tab Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SettingsTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Surface(
                            color = if (selected) FlameTerracotta else WarmCreamBg,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, if (selected) EspressoInk else CocoaOutline),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { activeTab = tab }
                                .testTag(tab.tag)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) Color.White else EspressoInk,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (selected) Color.White else EspressoInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Scrollable Active Category Body + Done Button
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (activeTab) {
                        SettingsTab.GAMEPLAY -> GameplaySettingsTab(settings = settings, onUpdate = onUpdate)
                        SettingsTab.GRAPHICS -> GraphicsSettingsTab(
                            settings = settings,
                            resolvedProfile = resolved,
                            recommendedTier = deviceProfile.recommendedPreset,
                            onApplyPreset = onApplyPreset,
                            onUpdate = onUpdate
                        )
                        SettingsTab.AUDIO -> AudioSettingsTab(
                            settings = settings,
                            onUpdate = onUpdate,
                            onTestAudio = onTestAudio
                        )
                        SettingsTab.INTERFACE -> InterfaceSettingsTab(settings = settings, onUpdate = onUpdate)
                        SettingsTab.DEVICE -> DeviceSettingsTab(
                            settings = settings,
                            deviceProfile = deviceProfile,
                            liveFps = liveFps,
                            liveFrameMs = liveFrameMs,
                            updateState = updateState,
                            canPublishRelease = canPublishRelease,
                            publishingRelease = publishingRelease,
                            onUpdate = onUpdate,
                            onApplyRecommended = onApplyRecommended,
                            onResetDefaults = onResetDefaults,
                            onCheckForUpdates = onCheckForUpdates,
                            onOpenUpdateDialog = onOpenUpdateDialog,
                            onPublishReleaseToFirebase = onPublishReleaseToFirebase
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    OvercookedTactileButton(
                        text = "Done",
                        color = BasilGreen,
                        tag = "settings_close_button",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun GameplaySettingsTab(
    settings: GameSettings,
    onUpdate: (GameSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingSliderBlock(
            label = "Joystick Size (${(settings.joystickScale * 100).roundToInt()}%)",
            value = settings.joystickScale,
            valueRange = 0.75f..1.25f,
            accent = BasilGreen,
            tag = "settings_joystick_slider",
            onValueChange = { onUpdate(settings.copy(joystickScale = it)) }
        )
        SettingSliderBlock(
            label = "Joystick Sensitivity (${(settings.joystickSensitivity * 100).roundToInt()}%)",
            value = settings.joystickSensitivity,
            valueRange = 0.70f..1.40f,
            accent = FlameTerracotta,
            tag = "settings_sensitivity_slider",
            onValueChange = { onUpdate(settings.copy(joystickSensitivity = it)) }
        )
        SettingSwitchRow(
            title = "Dynamic Camera Follow",
            subtitle = "Gently pan camera toward active chef",
            checked = settings.cameraFollowEnabled,
            tag = "settings_camera_follow_switch",
            onCheckedChange = { onUpdate(settings.copy(cameraFollowEnabled = it)) }
        )
        SettingSwitchRow(
            title = "Haptic Feedback",
            subtitle = "Tactile pulse on grab, chop, dash & serve",
            checked = settings.hapticsEnabled,
            tag = "settings_haptics_switch",
            onCheckedChange = { onUpdate(settings.copy(hapticsEnabled = it)) }
        )
        SettingSwitchRow(
            title = "Camera Shake",
            subtitle = "Screen rumble on fires & stage hazards",
            checked = settings.cameraShakeEnabled,
            tag = "settings_shake_switch",
            onCheckedChange = { onUpdate(settings.copy(cameraShakeEnabled = it)) }
        )
        SettingSwitchRow(
            title = "Solo Sous-Chef Auto-Assist",
            subtitle = "Idle solo partner automatically chops nearby items",
            checked = settings.sousChefAutoAssist,
            tag = "settings_assist_switch",
            onCheckedChange = { onUpdate(settings.copy(sousChefAutoAssist = it)) }
        )
        SettingSwitchRow(
            title = "Tutorial & Kitchen Guides",
            subtitle = "Show helpful prep tips when starting a new stage",
            checked = settings.tutorialHintsEnabled,
            tag = "settings_hints_switch",
            onCheckedChange = { onUpdate(settings.copy(tutorialHintsEnabled = it)) }
        )
    }
}

@Composable
private fun GraphicsSettingsTab(
    settings: GameSettings,
    resolvedProfile: com.example.data.ResolvedRenderProfile,
    recommendedTier: QualityPreset,
    onApplyPreset: (QualityPreset) -> Unit,
    onUpdate: (GameSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Quality Preset (Auto recommends ${recommendedTier.label})",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = EspressoInk
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                QualityPreset.AUTO,
                QualityPreset.LOW,
                QualityPreset.MEDIUM,
                QualityPreset.HIGH,
                QualityPreset.ULTRA
            ).forEach { preset ->
                ChoiceChip(
                    label = preset.label,
                    selected = settings.qualityPreset == preset,
                    accent = FlameTerracotta,
                    tag = "settings_preset_${preset.name.lowercase()}",
                    onClick = { onApplyPreset(preset) }
                )
            }
            if (settings.qualityPreset == QualityPreset.CUSTOM) {
                ChoiceChip(
                    label = "Custom",
                    selected = true,
                    accent = BerryChef,
                    tag = "settings_preset_custom",
                    onClick = {}
                )
            }
        }

        // FPS Limit
        SettingChoiceRow(
            title = "Frame Rate Limit",
            options = listOf(30 to "30 FPS", 60 to "60 FPS", 0 to "Unlimited"),
            selectedValue = settings.fpsLimit,
            tagPrefix = "settings_fps_cap",
            onSelect = { fps -> onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, fpsLimit = fps)) }
        )

        // Resolution Scale
        SettingSliderBlock(
            label = "3D Render Resolution (${(settings.resolutionScale * 100).roundToInt()}%)",
            value = settings.resolutionScale,
            valueRange = 0.55f..1.0f,
            accent = BasilGreen,
            tag = "settings_resolution_slider",
            onValueChange = { scale ->
                onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, resolutionScale = scale))
            }
        )

        // Shadow Quality
        SettingChoiceRow(
            title = "Floor & Prop Shadows",
            options = listOf(0 to "Off", 1 to "Low", 2 to "High"),
            selectedValue = settings.shadowQuality,
            tagPrefix = "settings_shadow",
            onSelect = { q -> onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, shadowQuality = q)) }
        )

        // Lighting Quality
        SettingChoiceRow(
            title = "Lighting Shading",
            options = listOf(0 to "Fast Matte", 1 to "Studio Specular"),
            selectedValue = settings.lightingQuality,
            tagPrefix = "settings_lighting",
            onSelect = { q -> onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, lightingQuality = q)) }
        )

        // Texture Detail
        SettingChoiceRow(
            title = "Texture Filtering Detail",
            options = listOf(0 to "Low", 1 to "Medium", 2 to "High"),
            selectedValue = settings.textureDetail,
            tagPrefix = "settings_texture",
            onSelect = { q -> onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, textureDetail = q)) }
        )

        // Particles Quality
        SettingChoiceRow(
            title = "Steam, Sparks & FX Density",
            options = listOf(0 to "Low", 1 to "Medium", 2 to "High"),
            selectedValue = settings.particleQuality,
            tagPrefix = "settings_particles",
            onSelect = { q -> onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, particleQuality = q)) }
        )

        SettingSwitchRow(
            title = "Ambient Occlusion",
            subtitle = "Soft floor & station contact shading",
            checked = settings.ambientOcclusion,
            tag = "settings_ao_switch",
            onCheckedChange = { enabled ->
                onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, ambientOcclusion = enabled))
            }
        )
        SettingSwitchRow(
            title = "Stylized Cartoon Outlines",
            subtitle = "Crisp ink silhouettes on counters & chefs",
            checked = settings.outlinesEnabled,
            tag = "settings_outlines_switch",
            onCheckedChange = { enabled ->
                onUpdate(settings.copy(qualityPreset = QualityPreset.CUSTOM, outlinesEnabled = enabled))
            }
        )

        if (settings.lowEndDeviceMode || settings.batterySaverMode) {
            Surface(
                color = SaffronGold.copy(alpha = 0.25f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, CocoaOutline)
            ) {
                Text(
                    text = "Device saver active -> Effective output: ${(resolvedProfile.resolutionScale * 100).roundToInt()}% res, ${resolvedProfile.fpsLimit} FPS",
                    style = MaterialTheme.typography.labelSmall,
                    color = EspressoInk,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun AudioSettingsTab(
    settings: GameSettings,
    onUpdate: (GameSettings) -> Unit,
    onTestAudio: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingSwitchRow(
            title = "Mute All Audio",
            subtitle = "Silence music, kitchen FX, UI chimes & voice",
            checked = settings.muteAll,
            tag = "settings_mute_all_switch",
            onCheckedChange = { onUpdate(settings.copy(muteAll = it)) }
        )
        AudioChannelSliderRow(
            label = "Master Volume",
            volume = settings.masterVolume,
            muted = settings.muteAll,
            activeColor = EspressoInk,
            icon = Icons.Filled.Tune,
            mutedIcon = Icons.AutoMirrored.Filled.VolumeOff,
            sliderTag = "settings_master_slider",
            onToggleMute = { onUpdate(settings.copy(muteAll = !settings.muteAll)) },
            onVolumeChange = { onUpdate(settings.copy(masterVolume = it, muteAll = false)) }
        )
        AudioChannelSliderRow(
            label = "Sound Effects",
            volume = settings.sfxVolume,
            muted = settings.sfxMuted,
            activeColor = FlameTerracotta,
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            mutedIcon = Icons.AutoMirrored.Filled.VolumeOff,
            sliderTag = "settings_sfx_slider",
            onToggleMute = { onUpdate(settings.copy(sfxMuted = !settings.sfxMuted)) },
            onVolumeChange = { onUpdate(settings.copy(sfxVolume = it, sfxMuted = false)) }
        )
        AudioChannelSliderRow(
            label = "Background Music",
            volume = settings.bgmVolume,
            muted = settings.bgmMuted,
            activeColor = SaffronGold,
            icon = Icons.Filled.MusicNote,
            mutedIcon = Icons.Filled.MusicOff,
            sliderTag = "settings_bgm_slider",
            onToggleMute = { onUpdate(settings.copy(bgmMuted = !settings.bgmMuted)) },
            onVolumeChange = { onUpdate(settings.copy(bgmVolume = it, bgmMuted = false)) }
        )
        AudioChannelSliderRow(
            label = "UI & Receipt Sounds",
            volume = settings.uiVolume,
            muted = settings.uiMuted,
            activeColor = BasilGreen,
            icon = Icons.Filled.NotificationsActive,
            mutedIcon = Icons.Filled.NotificationsOff,
            sliderTag = "settings_ui_vol_slider",
            onToggleMute = { onUpdate(settings.copy(uiMuted = !settings.uiMuted)) },
            onVolumeChange = { onUpdate(settings.copy(uiVolume = it, uiMuted = false)) }
        )
        AudioChannelSliderRow(
            label = "Kitchen Ambience (Sizzle & Burners)",
            volume = settings.ambientVolume,
            muted = settings.ambientMuted,
            activeColor = FlameTerracotta,
            icon = Icons.Filled.GraphicEq,
            mutedIcon = Icons.AutoMirrored.Filled.VolumeOff,
            sliderTag = "settings_ambient_vol_slider",
            onToggleMute = { onUpdate(settings.copy(ambientMuted = !settings.ambientMuted)) },
            onVolumeChange = { onUpdate(settings.copy(ambientVolume = it, ambientMuted = false)) }
        )
        AudioChannelSliderRow(
            label = "Co-op Voice Chat",
            volume = settings.voiceVolume,
            muted = settings.voiceMuted,
            activeColor = BerryChef,
            icon = Icons.Filled.RecordVoiceOver,
            mutedIcon = Icons.AutoMirrored.Filled.VolumeOff,
            sliderTag = "settings_voice_vol_slider",
            onToggleMute = { onUpdate(settings.copy(voiceMuted = !settings.voiceMuted)) },
            onVolumeChange = { onUpdate(settings.copy(voiceVolume = it, voiceMuted = false)) }
        )

        OvercookedTactileButton(
            text = "Test Audio Mix",
            color = SaffronGold,
            textColor = EspressoInk,
            height = 48.dp,
            tag = "settings_test_audio_button",
            modifier = Modifier.fillMaxWidth(),
            onClick = onTestAudio
        )
    }
}

@Composable
private fun InterfaceSettingsTab(
    settings: GameSettings,
    onUpdate: (GameSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingSliderBlock(
            label = "HUD & Receipt Scale (${(settings.uiScale * 100).roundToInt()}%)",
            value = settings.uiScale,
            valueRange = 0.85f..1.15f,
            accent = BasilGreen,
            tag = "settings_ui_scale_slider",
            onValueChange = { onUpdate(settings.copy(uiScale = it)) }
        )
        SettingSwitchRow(
            title = "Compact Order Receipts",
            subtitle = "Shrinks conveyor slips for smaller screens",
            checked = settings.compactReceipts,
            tag = "settings_compact_receipts_switch",
            onCheckedChange = { onUpdate(settings.copy(compactReceipts = it)) }
        )
        SettingSwitchRow(
            title = "Larger HUD Typography",
            subtitle = "Boosts receipt dish titles & quantity counts",
            checked = settings.largerText,
            tag = "settings_larger_text_switch",
            onCheckedChange = { onUpdate(settings.copy(largerText = it)) }
        )
        SettingSwitchRow(
            title = "High-Contrast HUD",
            subtitle = "Crisper borders & ink behind timers and slips",
            checked = settings.highContrastHud,
            tag = "settings_high_contrast_switch",
            onCheckedChange = { onUpdate(settings.copy(highContrastHud = it)) }
        )
        SettingChoiceRow(
            title = "Screen Edge Safe Margin",
            options = listOf(0 to "0 dp", 8 to "8 dp", 16 to "16 dp"),
            selectedValue = settings.safeAreaExtraDp,
            tagPrefix = "settings_safe_margin",
            onSelect = { dp -> onUpdate(settings.copy(safeAreaExtraDp = dp)) }
        )
        SettingSwitchRow(
            title = "Interface Animations",
            subtitle = "Smooth conveyor receipt slide & exit stamps",
            checked = settings.interfaceAnimationsEnabled,
            tag = "settings_ui_anim_switch",
            onCheckedChange = { onUpdate(settings.copy(interfaceAnimationsEnabled = it)) }
        )
    }
}

@Composable
private fun DeviceSettingsTab(
    settings: GameSettings,
    deviceProfile: DevicePerformanceProfile,
    liveFps: Int,
    liveFrameMs: Float,
    updateState: UpdateCheckState,
    canPublishRelease: Boolean,
    publishingRelease: Boolean,
    onUpdate: (GameSettings) -> Unit,
    onApplyRecommended: () -> Unit,
    onResetDefaults: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onPublishReleaseToFirebase: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            color = WarmCreamBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.5.dp, CocoaOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Filled.Memory, contentDescription = null, tint = FlameTerracotta, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Hardware & Frame Diagnostics",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = EspressoInk
                    )
                }
                Text(
                    text = deviceProfile.tierLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = EspressoInk,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Recommended Preset: ${deviceProfile.recommendedPreset.label} • Live Renderer: $liveFps FPS (${String.format("%.1f", liveFrameMs)} ms/frame)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CocoaMuted
                )
            }
        }

        // App Auto-Updater Card (Firebase + GitHub Repo Base)
        Surface(
            color = WarmCreamBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.5.dp, CocoaOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "App Updates (${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = EspressoInk
                )
                val statusLabel = when (updateState) {
                    UpdateCheckState.Idle -> "Installed v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE}) • Tap Check"
                    UpdateCheckState.Checking -> "Checking Firebase & GitHub Releases..."
                    is UpdateCheckState.UpToDate -> "Up to date: v${updateState.latestVersionName} (${updateState.sourceLabel})"
                    is UpdateCheckState.UpdateAvailable -> "Update available: ${updateState.info.releaseTag} (${updateState.info.source.label})"
                    is UpdateCheckState.Error -> updateState.message
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (updateState is UpdateCheckState.UpdateAvailable) FlameTerracotta else CocoaMuted,
                    fontWeight = if (updateState is UpdateCheckState.UpdateAvailable) FontWeight.Bold else FontWeight.Normal
                )
                SettingSwitchRow(
                    title = "Auto-Check Updates on Launch",
                    subtitle = "Checks Firebase & GitHub Releases for new APKs",
                    checked = settings.autoCheckUpdates,
                    tag = "settings_auto_update_switch",
                    onCheckedChange = { onUpdate(settings.copy(autoCheckUpdates = it)) }
                )
                OvercookedTactileButton(
                    text = if (updateState is UpdateCheckState.Checking) "Checking..." else "Check GitHub & Firebase",
                    color = FlameTerracotta,
                    height = 48.dp,
                    enabled = updateState !is UpdateCheckState.Checking,
                    tag = "settings_check_updates_button",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCheckForUpdates
                )
                if (updateState is UpdateCheckState.UpdateAvailable) {
                    OvercookedTactileButton(
                        text = "View Update (${updateState.info.releaseTag})",
                        color = BasilGreen,
                        height = 48.dp,
                        tag = "settings_open_update_button",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onOpenUpdateDialog
                    )
                }
                if (canPublishRelease) {
                    OvercookedTactileButton(
                        text = if (publishingRelease) "Syncing to Firebase..." else "Sync GitHub Release to Firebase",
                        color = SaffronGold,
                        textColor = EspressoInk,
                        height = 48.dp,
                        enabled = !publishingRelease,
                        tag = "settings_sync_firebase_update_button",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onPublishReleaseToFirebase
                    )
                }
            }
        }

        OvercookedTactileButton(
            text = "Apply Recommended (${deviceProfile.recommendedPreset.label})",
            color = SaffronGold,
            textColor = EspressoInk,
            height = 48.dp,
            tag = "settings_apply_recommended_button",
            modifier = Modifier.fillMaxWidth(),
            onClick = onApplyRecommended
        )

        SettingSwitchRow(
            title = "Low-End Device Compatibility Mode",
            subtitle = "Caps shaders, shadows, AO & resolution for max stability",
            checked = settings.lowEndDeviceMode,
            tag = "settings_low_end_switch",
            onCheckedChange = { onUpdate(settings.copy(lowEndDeviceMode = it)) }
        )
        SettingSwitchRow(
            title = "Battery Saver Mode",
            subtitle = "Caps frame rate at 30 FPS & trims resolution & FX",
            checked = settings.batterySaverMode,
            tag = "settings_battery_saver_switch",
            onCheckedChange = { onUpdate(settings.copy(batterySaverMode = it)) }
        )
        SettingSwitchRow(
            title = "Show Live FPS Counter",
            subtitle = "Displays real-time frame rate badge in kitchen HUD",
            checked = settings.showFpsCounter,
            tag = "settings_fps_switch",
            onCheckedChange = { onUpdate(settings.copy(showFpsCounter = it)) }
        )

        OvercookedTactileButton(
            text = "Reset All Settings to Defaults",
            color = BerryChef,
            height = 48.dp,
            tag = "settings_reset_defaults_button",
            modifier = Modifier.fillMaxWidth(),
            leadingContent = {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            },
            onClick = onResetDefaults
        )
    }
}

@Composable
private fun AudioChannelSliderRow(
    label: String,
    volume: Float,
    muted: Boolean,
    activeColor: Color,
    icon: ImageVector,
    mutedIcon: ImageVector,
    sliderTag: String,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(
            onClick = onToggleMute,
            modifier = Modifier.size(48.dp)
        ) {
            Icon(
                imageVector = if (muted) mutedIcon else icon,
                contentDescription = "Toggle $label mute",
                tint = if (muted) MaterialTheme.colorScheme.error else EspressoInk
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$label (${(volume * 100).roundToInt()}%)",
                style = MaterialTheme.typography.labelLarge,
                color = EspressoInk
            )
            Slider(
                value = volume,
                onValueChange = onVolumeChange,
                colors = SliderDefaults.colors(thumbColor = activeColor, activeTrackColor = activeColor),
                modifier = Modifier.testTag(sliderTag)
            )
        }
    }
}

@Composable
private fun SettingSliderBlock(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    tag: String,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = EspressoInk
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun <T> SettingChoiceRow(
    title: String,
    options: List<Pair<T, String>>,
    selectedValue: T,
    tagPrefix: String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = EspressoInk
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { (value, label) ->
                ChoiceChip(
                    label = label,
                    selected = selectedValue == value,
                    accent = BasilGreen,
                    tag = "${tagPrefix}_${label.lowercase().replace(" ", "_")}",
                    onClick = { onSelect(value) }
                )
            }
        }
    }
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    accent: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) accent else WarmCreamBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, if (selected) EspressoInk else CocoaOutline),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = if (selected) Color.White else EspressoInk,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    tag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = EspressoInk)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = CocoaMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = BasilGreen),
            modifier = Modifier.testTag(tag)
        )
    }
}

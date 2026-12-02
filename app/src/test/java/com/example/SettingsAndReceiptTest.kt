package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.audio.SoundEffectsEngine
import com.example.audio.VoiceChatManager
import com.example.data.DevicePerformanceProfile
import com.example.data.GameSettings
import com.example.data.QualityPreset
import com.example.data.SettingsPreferences
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemPrepState
import com.example.model.OrderTicket
import com.example.model.RecipeCatalog
import com.example.ui.KitchenSettingsDialog
import com.example.ui.OrderReceiptConveyorRail
import com.example.ui.extractReceiptNumber
import com.example.ui.groupReceiptIngredients
import com.example.ui.theme.KitchenChaosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsAndReceiptTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `quality presets and device saver flags resolve deterministic render profiles`() {
        val low = GameSettings().withQualityPreset(QualityPreset.LOW)
        val resolvedLow = low.resolveRenderProfile()
        assertEquals(30, resolvedLow.fpsLimit)
        assertEquals(0.70f, resolvedLow.resolutionScale, 0.001f)
        assertEquals(0, resolvedLow.shadowQuality)
        assertFalse(resolvedLow.ambientOcclusion)
        assertFalse(resolvedLow.outlinesEnabled)
        assertEquals(0, resolvedLow.lightingQuality)

        val highWithBatteryAndLowEnd = GameSettings()
            .withQualityPreset(QualityPreset.HIGH)
            .copy(lowEndDeviceMode = true, batterySaverMode = true)
        val capped = highWithBatteryAndLowEnd.resolveRenderProfile()
        assertEquals(30, capped.fpsLimit)
        assertTrue(capped.resolutionScale <= 0.75f)
        assertEquals(0, capped.particleQuality)
        assertFalse(capped.ambientOcclusion)
        assertFalse(capped.outlinesEnabled)
    }

    @Test
    fun `settings preferences persist full categorized graphics audio interface and device fields`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SettingsPreferences(context)
        val input = GameSettings(
            qualityPreset = QualityPreset.CUSTOM,
            fpsLimit = 30,
            resolutionScale = 0.72f,
            shadowQuality = 1,
            ambientOcclusion = false,
            outlinesEnabled = false,
            lightingQuality = 0,
            textureDetail = 1,
            particleQuality = 0,
            masterVolume = 0.65f,
            uiVolume = 0.40f,
            ambientVolume = 0.25f,
            voiceVolume = 0.55f,
            muteAll = true,
            uiMuted = true,
            ambientMuted = false,
            voiceMuted = true,
            cameraFollowEnabled = false,
            joystickSensitivity = 1.22f,
            tutorialHintsEnabled = false,
            uiScale = 0.92f,
            compactReceipts = true,
            largerText = true,
            highContrastHud = true,
            safeAreaExtraDp = 16,
            interfaceAnimationsEnabled = false,
            lowEndDeviceMode = true,
            batterySaverMode = true,
            showFpsCounter = true
        )

        prefs.save(input)
        val loaded = prefs.load()

        assertEquals(QualityPreset.CUSTOM, loaded.qualityPreset)
        assertEquals(30, loaded.fpsLimit)
        assertEquals(0.72f, loaded.resolutionScale, 0.001f)
        assertEquals(1, loaded.shadowQuality)
        assertFalse(loaded.ambientOcclusion)
        assertFalse(loaded.outlinesEnabled)
        assertEquals(0, loaded.lightingQuality)
        assertEquals(1, loaded.textureDetail)
        assertEquals(0, loaded.particleQuality)
        assertEquals(0.65f, loaded.masterVolume, 0.001f)
        assertEquals(0.40f, loaded.uiVolume, 0.001f)
        assertEquals(0.25f, loaded.ambientVolume, 0.001f)
        assertEquals(0.55f, loaded.voiceVolume, 0.001f)
        assertTrue(loaded.muteAll)
        assertTrue(loaded.uiMuted)
        assertFalse(loaded.cameraFollowEnabled)
        assertEquals(1.22f, loaded.joystickSensitivity, 0.001f)
        assertFalse(loaded.tutorialHintsEnabled)
        assertEquals(0.92f, loaded.uiScale, 0.001f)
        assertTrue(loaded.compactReceipts)
        assertTrue(loaded.largerText)
        assertTrue(loaded.highContrastHud)
        assertEquals(16, loaded.safeAreaExtraDp)
        assertFalse(loaded.interfaceAnimationsEnabled)
        assertTrue(loaded.lowEndDeviceMode)
        assertTrue(loaded.batterySaverMode)
        assertTrue(loaded.showFpsCounter)

        assertEquals(0f, loaded.effectiveSfxVolume(), 0.001f)
        val unmuted = loaded.copy(muteAll = false, uiMuted = false)
        assertEquals(0.65f * 0.40f, unmuted.effectiveUiVolume(), 0.001f)
    }

    @Test
    fun `audio engines store and route volume channels`() {
        val sfx = SoundEffectsEngine()
        sfx.masterVolume = 0.90f
        sfx.uiVolume = 0.35f
        sfx.ambientVolume = 0.45f
        sfx.uiMuted = true
        assertEquals(0.90f, sfx.masterVolume, 0.001f)
        assertEquals(0.35f, sfx.uiVolume, 0.001f)
        assertEquals(0.45f, sfx.ambientVolume, 0.001f)
        assertTrue(sfx.uiMuted)

        val voice = VoiceChatManager()
        voice.setVoiceVolume(1.6f)
        assertEquals(1.0f, voice.getVoiceVolume(), 0.001f)
        voice.setVoiceVolume(0.7f)
        assertEquals(0.7f, voice.getVoiceVolume(), 0.001f)
    }

    @Test
    fun `receipt grouping merges identical ingredients and formats ticket numbers`() {
        val soup = RecipeCatalog.byId("onion_soup")!!
        val groups = groupReceiptIngredients(soup.requiredIngredients)
        assertEquals(1, groups.size)
        assertEquals(2, groups[0].count)

        val mixed = listOf(
            IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED),
            IngredientSpec(IngredientType.TOMATO, ItemPrepState.COOKED),
            IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED)
        )
        val mixedGroups = groupReceiptIngredients(mixed)
        assertEquals(2, mixedGroups.size)
        assertEquals(2, mixedGroups[0].count)
        assertEquals(1, mixedGroups[1].count)

        assertEquals("#007", extractReceiptNumber("ord_7", 0))
        assertEquals("#004", extractReceiptNumber("ticket", 3))
    }

    @Test
    fun `order receipt conveyor renders physical slips and grouped ingredient counts`() {
        val onionSoup = RecipeCatalog.byId("onion_soup")!!
        val cheeseburger = RecipeCatalog.byId("cheeseburger")!!
        val tickets = listOf(
            OrderTicket(id = "ord_12", recipe = onionSoup, remainingSec = 55f, maxSec = 75f),
            OrderTicket(id = "ord_13", recipe = cheeseburger, remainingSec = 14f, maxSec = 85f)
        )

        composeTestRule.setContent {
            KitchenChaosTheme {
                OrderReceiptConveyorRail(
                    orders = tickets,
                    matchedRecipeId = "onion_soup",
                    ordersServedCount = 1,
                    ordersFailedCount = 0,
                    compactReceipts = false,
                    uiScale = 1.0f,
                    largerText = false,
                    highContrastHud = false,
                    animationsEnabled = false
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("order_receipt_rail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("order_receipt_ord_12").assertIsDisplayed()
        composeTestRule.onNodeWithTag("order_receipt_ord_13").assertIsDisplayed()
        composeTestRule.onNodeWithText("#012").assertIsDisplayed()
        composeTestRule.onNodeWithText("ONION SOUP").assertIsDisplayed()
        composeTestRule.onNodeWithText("×2").assertIsDisplayed()
        composeTestRule.onNodeWithText("SERVE!").assertIsDisplayed()
    }

    @Test
    fun `categorized settings dialog switches tabs and updates graphics interface and device settings`() {
        val device = DevicePerformanceProfile(
            cpuCores = 4,
            memoryClassMb = 256,
            isLowRamDevice = false,
            isEmulatorOrWeakGpu = false,
            recommendedPreset = QualityPreset.MEDIUM
        )
        var settings by mutableStateOf(GameSettings())
        var testAudioCalls = 0
        var resetCalls = 0

        composeTestRule.setContent {
            KitchenChaosTheme {
                KitchenSettingsDialog(
                    settings = settings,
                    deviceProfile = device,
                    liveFps = 58,
                    liveFrameMs = 17.2f,
                    onUpdate = { settings = it },
                    onApplyPreset = { settings = settings.withQualityPreset(it, device.recommendedPreset) },
                    onApplyRecommended = {
                        settings = settings.withQualityPreset(QualityPreset.AUTO, device.recommendedPreset)
                    },
                    onTestAudio = { testAudioCalls++ },
                    onResetDefaults = {
                        resetCalls++
                        settings = GameSettings()
                    },
                    onDismiss = {}
                )
            }
        }

        // Graphics tab -> Low preset
        composeTestRule.onNodeWithTag("settings_tab_graphics").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_preset_low").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(QualityPreset.LOW, settings.qualityPreset)
        assertEquals(30, settings.fpsLimit)

        // Audio tab -> Test Mix
        composeTestRule.onNodeWithTag("settings_tab_audio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_test_audio_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, testAudioCalls)

        // Interface tab -> Compact Receipts
        composeTestRule.onNodeWithTag("settings_tab_interface").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_compact_receipts_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(settings.compactReceipts)

        // Device tab -> Show FPS & Reset Defaults
        composeTestRule.onNodeWithTag("settings_tab_device").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_fps_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(settings.showFpsCounter)

        composeTestRule.onNodeWithTag("settings_reset_defaults_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, resetCalls)
        assertFalse(settings.compactReceipts)
    }
}

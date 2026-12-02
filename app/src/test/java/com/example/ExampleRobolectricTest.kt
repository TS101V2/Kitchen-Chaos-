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
import com.example.data.GameSettings
import com.example.data.KitchenRepository
import com.example.data.LocalOfflineStore
import com.example.data.SettingsPreferences
import com.example.data.isFirebaseConfigured
import com.example.data.safeAuthStateFlow
import com.example.data.safeCurrentFirebaseUser
import com.example.ui.AuthScreen
import com.example.ui.KitchenChaosLogoBadge
import com.example.ui.KitchenSettingsDialog
import com.example.ui.OvercookedTactileButton
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.KitchenChaosTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Kitchen Chaos", appName)
  }

  @Test
  fun `settings preferences persist and clamp audio and joystick bounds`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = SettingsPreferences(context)
    prefs.save(
      GameSettings(
        sfxVolume = 1.8f,
        bgmVolume = -0.5f,
        sfxMuted = true,
        bgmMuted = false,
        hapticsEnabled = false,
        cameraShakeEnabled = false,
        joystickScale = 2.0f,
        sousChefAutoAssist = true
      )
    )
    val loaded = prefs.load()
    assertEquals(1.0f, loaded.sfxVolume, 0.001f)
    assertEquals(0.0f, loaded.bgmVolume, 0.001f)
    assertTrue(loaded.sfxMuted)
    assertFalse(loaded.bgmMuted)
    assertFalse(loaded.hapticsEnabled)
    assertFalse(loaded.cameraShakeEnabled)
    assertEquals(1.25f, loaded.joystickScale, 0.001f)
    assertTrue(loaded.sousChefAutoAssist)
  }

  @Test
  fun `settings dialog updates switches and triggers dismiss callback`() {
    var settings by mutableStateOf(GameSettings())
    var dismissed = false

    composeTestRule.setContent {
      KitchenChaosTheme {
        KitchenSettingsDialog(
          settings = settings,
          onUpdate = { settings = it },
          onDismiss = { dismissed = true }
        )
      }
    }

    composeTestRule.onNodeWithTag("settings_dialog").assertIsDisplayed()
    composeTestRule.onNodeWithText("Kitchen Settings").assertIsDisplayed()

    composeTestRule.onNodeWithTag("settings_assist_switch").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(settings.sousChefAutoAssist)

    composeTestRule.onNodeWithTag("settings_shake_switch").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertFalse(settings.cameraShakeEnabled)

    composeTestRule.onNodeWithTag("settings_close_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(dismissed)
  }

  @Test
  fun `logo badge and tactile button render and handle click`() {
    var clicked = false

    composeTestRule.setContent {
      KitchenChaosTheme {
        KitchenChaosLogoBadge()
        OvercookedTactileButton(
          text = "Start Shift",
          color = BasilGreen,
          tag = "test_start_btn",
          onClick = { clicked = true }
        )
      }
    }

    composeTestRule.onNodeWithText("CO-OP CULINARY PARTY").assertIsDisplayed()
    composeTestRule.onNodeWithTag("test_start_btn").performClick()
    assertTrue(clicked)
  }

  @Test
  fun `unconfigured firebase guards never crash and offline repository persists progress`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    if (!isFirebaseConfigured(context)) {
      assertNull(safeCurrentFirebaseUser(context))
      assertNull(safeAuthStateFlow(context).first())
    }

    val offlineRepo = KitchenRepository(
      db = null,
      auth = null,
      offlineStore = LocalOfflineStore(context)
    )
    val profile = offlineRepo.ensureUserProfile("CI Tester").getOrThrow()
    assertEquals("CI Tester", profile.displayName)

    val reward = offlineRepo.recordShiftResult(
      levelId = "w1_l1",
      score = 420,
      stars = 3,
      ordersServed = 5,
      isOnlineCoop = false
    ).getOrThrow()
    assertTrue(reward.coinsEarned > 0)
    assertEquals(3L, offlineRepo.observeLevelProgress(LocalOfflineStore.OFFLINE_UID).first().first().stars)
  }

  @Test
  fun `auth screen exposes play solo offline button when firebase is unconfigured`() {
    var offlineStarted = false
    composeTestRule.setContent {
      KitchenChaosTheme {
        AuthScreen(
          firebaseReady = false,
          onAuthSuccess = {},
          onPlayOffline = { offlineStarted = true }
        )
      }
    }

    composeTestRule.onNodeWithTag("offline_solo_button").assertIsDisplayed().performClick()
    assertTrue(offlineStarted)
  }
}


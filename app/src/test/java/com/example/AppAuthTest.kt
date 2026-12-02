package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.getAppSigningSha1
import com.example.ui.AuthScreen
import com.example.ui.theme.KitchenChaosTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppAuthTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `auth screen exposes google sign in and play solo offline when firebase is ready`() {
        var offlineTriggered = false
        composeTestRule.setContent {
            KitchenChaosTheme {
                AuthScreen(
                    firebaseReady = true,
                    onAuthSuccess = {},
                    onPlayOffline = { offlineTriggered = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("offline_solo_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(offlineTriggered)
    }

    @Test
    fun `app signing sha1 lookup is safe without throwing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sha1 = getAppSigningSha1(context)
        if (sha1 != null) {
            assertTrue(sha1.matches(Regex("^([0-9A-F]{2}:){19}[0-9A-F]{2}$")))
        }
    }
}

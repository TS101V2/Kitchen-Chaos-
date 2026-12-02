package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.DevicePerformanceProfile
import com.example.data.GameSettings
import com.example.data.QualityPreset
import com.example.data.SettingsPreferences
import com.example.model.AppReleaseConfig
import com.example.ui.KitchenSettingsDialog
import com.example.ui.UpdateAvailableDialog
import com.example.ui.theme.KitchenChaosTheme
import com.example.update.AppUpdateInfo
import com.example.update.AppUpdaterRepository
import com.example.update.GitHubReleaseClient
import com.example.update.GitHubReleaseMetadata
import com.example.update.UpdateCheckState
import com.example.update.UpdateSource
import com.example.update.VersionComparator
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
class AppUpdaterTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `version comparator handles semver tags and versionCode hints`() {
        assertEquals("1.2.3", VersionComparator.normalizeVersionName("v1.2.3+build9"))
        assertTrue(VersionComparator.compareVersions("v1.2.0", "1.1.9") > 0)
        assertEquals(0, VersionComparator.compareVersions("v1.2", "1.2.0"))
        assertTrue(VersionComparator.compareVersions("2.0.0", "1.99.99") > 0)

        assertTrue(VersionComparator.isNewerBuild(1, "1.0", 2, "1.0"))
        assertTrue(VersionComparator.isNewerBuild(1, "1.0", 1, "1.1"))
        assertFalse(VersionComparator.isNewerBuild(2, "1.2.0", 2, "v1.2"))

        val hint = VersionComparator.extractVersionCodeHint("<!-- versionCode:14 -->\nAdded recipes")
        assertEquals(14, hint)
    }

    @Test
    fun `github release json parser selects release apk and sanitizes metadata`() {
        val json = JSONObject().apply {
            put("tag_name", "v1.4.0")
            put("name", "Kitchen Chaos v1.4.0")
            put("body", "<!-- versionCode:12 -->\nNew pastry kitchen and faster renderer.")
            put("html_url", "https://github.com/TS101V2/Kitchen-Chaos-/releases/tag/v1.4.0")
            put(
                "assets",
                JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("name", "app-debug.apk")
                            put("browser_download_url", "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.4.0/app-debug.apk")
                            put("size", 18_000_000L)
                        }
                    )
                    put(
                        JSONObject().apply {
                            put("name", "app-release.apk")
                            put("browser_download_url", "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.4.0/app-release.apk")
                            put("size", 15_500_000L)
                        }
                    )
                }
            )
        }

        val parsed = GitHubReleaseClient.parseReleaseJson(json, "TS101V2", "Kitchen-Chaos-")
        assertEquals("v1.4.0", parsed.tagName)
        assertEquals("app-release.apk", parsed.apkAssetName)
        assertEquals(12, parsed.versionCodeHint)
        assertEquals(15_500_000L, parsed.apkSizeBytes)
        assertTrue(parsed.apkDownloadUrl!!.endsWith("app-release.apk"))
    }

    @Test
    fun `merge release metadata prioritizes newer github tag, enforces firebase minSupported, and blocks untrusted urls`() {
        val fbConfig = AppReleaseConfig(
            id = "release",
            latestVersionCode = 3L,
            latestVersionName = "1.2.0",
            minSupportedVersionCode = 2L,
            releaseTag = "v1.2.0",
            githubOwner = "TS101V2",
            githubRepo = "Kitchen-Chaos-",
            downloadUrl = "http://untrusted.example.com/payload.apk",
            releaseNotes = "Firebase mandatory patch",
            forceUpdate = false
        )
        val ghRelease = GitHubReleaseMetadata(
            tagName = "v1.3.0",
            releaseName = "Kitchen Chaos v1.3.0",
            releaseNotes = "Added ice kitchen levels",
            htmlUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/tag/v1.3.0",
            apkDownloadUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.3.0/app-release.apk",
            apkAssetName = "app-release.apk",
            apkSizeBytes = 14_200_000L,
            versionCodeHint = 5
        )

        val merged = AppUpdaterRepository.mergeReleaseMetadata(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            defaultOwner = "TS101V2",
            defaultRepo = "Kitchen-Chaos-",
            firebaseConfig = fbConfig,
            githubRelease = ghRelease
        )

        assertEquals(UpdateSource.FIREBASE_AND_GITHUB, merged.source)
        assertTrue(merged.isUpdateAvailable)
        assertTrue(merged.isMandatory) // currentVersionCode (1) < minSupportedVersionCode (2)
        assertEquals("v1.3.0", merged.releaseTag)
        assertEquals(5, merged.latestVersionCode)
        assertEquals(
            "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.3.0/app-release.apk",
            merged.downloadUrl
        )

        val fbOnlyUntrusted = AppUpdaterRepository.mergeReleaseMetadata(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            defaultOwner = "TS101V2",
            defaultRepo = "Kitchen-Chaos-",
            firebaseConfig = fbConfig,
            githubRelease = null
        )
        assertEquals(UpdateSource.FIREBASE_ONLY, fbOnlyUntrusted.source)
        assertEquals("https://github.com/TS101V2/Kitchen-Chaos-/releases", fbOnlyUntrusted.downloadUrl)
    }

    @Test
    fun `repository checkForUpdates succeeds with github feed when offline from firebase`() = runBlocking {
        val repo = AppUpdaterRepository(
            db = null,
            auth = null,
            githubOwner = "TS101V2",
            githubRepo = "Kitchen-Chaos-",
            currentVersionCode = 1,
            currentVersionName = "1.0",
            githubFetcher = { owner, name ->
                assertEquals("TS101V2", owner)
                assertEquals("Kitchen-Chaos-", name)
                GitHubReleaseMetadata(
                    tagName = "v1.1.0",
                    releaseName = "Kitchen Chaos v1.1.0",
                    releaseNotes = "Smoother cooking controls",
                    htmlUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/tag/v1.1.0",
                    apkDownloadUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.1.0/app-release.apk",
                    apkAssetName = "app-release.apk",
                    apkSizeBytes = 12_000_000L,
                    versionCodeHint = 2
                )
            }
        )

        val result = repo.checkForUpdates()
        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertTrue(info.isUpdateAvailable)
        assertEquals("v1.1.0", info.releaseTag)
        assertEquals(UpdateSource.GITHUB_RELEASE, info.source)
    }

    @Test
    fun `settings preferences persist auto update and skipped tag`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SettingsPreferences(context)
        prefs.save(GameSettings(autoCheckUpdates = false, skippedUpdateTag = "v1.2.0"))
        val loaded = prefs.load()
        assertFalse(loaded.autoCheckUpdates)
        assertEquals("v1.2.0", loaded.skippedUpdateTag)
    }

    @Test
    fun `update available dialog handles optional and mandatory states`() {
        var downloadClicks = 0
        var skipClicks = 0
        val optionalInfo = AppUpdateInfo(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            latestVersionCode = 4,
            latestVersionName = "1.2.0",
            minSupportedVersionCode = 1,
            releaseTag = "v1.2.0",
            releaseNotes = "Added cooperative bakery stage.",
            downloadUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/download/v1.2.0/app-release.apk",
            releasePageUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases/tag/v1.2.0",
            apkAssetName = "app-release.apk",
            apkSizeBytes = 15_000_000L,
            source = UpdateSource.FIREBASE_AND_GITHUB,
            isMandatory = false,
            isUpdateAvailable = true
        )

        composeTestRule.setContent {
            KitchenChaosTheme {
                UpdateAvailableDialog(
                    info = optionalInfo,
                    onDownloadUpdate = { downloadClicks++ },
                    onOpenGitHub = {},
                    onSkipVersion = { skipClicks++ },
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("update_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("v1.2.0").assertIsDisplayed()
        composeTestRule.onNodeWithText("Added cooperative bakery stage.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("update_download_button").performClick()
        composeTestRule.onNodeWithTag("update_skip_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, downloadClicks)
        assertEquals(1, skipClicks)
    }

    @Test
    fun `mandatory update dialog hides skip and later buttons`() {
        val mandatoryInfo = AppUpdateInfo(
            currentVersionCode = 1,
            currentVersionName = "1.0",
            latestVersionCode = 5,
            latestVersionName = "2.0.0",
            minSupportedVersionCode = 3,
            releaseTag = "v2.0.0",
            releaseNotes = "Critical server protocol update.",
            downloadUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases",
            releasePageUrl = "https://github.com/TS101V2/Kitchen-Chaos-/releases",
            source = UpdateSource.FIREBASE_ONLY,
            isMandatory = true,
            isUpdateAvailable = true
        )

        composeTestRule.setContent {
            KitchenChaosTheme {
                UpdateAvailableDialog(
                    info = mandatoryInfo,
                    onDownloadUpdate = {},
                    onOpenGitHub = {},
                    onSkipVersion = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Required Kitchen Update").assertIsDisplayed()
        composeTestRule.onNodeWithTag("update_skip_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("update_later_button").assertDoesNotExist()
    }

    @Test
    fun `settings device tab displays updater toggle and manual check button`() {
        val device = DevicePerformanceProfile(
            cpuCores = 4,
            memoryClassMb = 256,
            isLowRamDevice = false,
            isEmulatorOrWeakGpu = false,
            recommendedPreset = QualityPreset.MEDIUM
        )
        var settings = GameSettings()
        var manualChecks = 0

        composeTestRule.setContent {
            KitchenChaosTheme {
                KitchenSettingsDialog(
                    settings = settings,
                    deviceProfile = device,
                    liveFps = 60,
                    liveFrameMs = 16.6f,
                    updateState = UpdateCheckState.UpToDate(
                        checkedAtMs = 1L,
                        latestVersionName = "1.0",
                        sourceLabel = "GitHub Release"
                    ),
                    onUpdate = { settings = it },
                    onApplyPreset = {},
                    onApplyRecommended = {},
                    onTestAudio = {},
                    onCheckForUpdates = { manualChecks++ },
                    onResetDefaults = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_tab_device").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_auto_update_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_check_updates_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, manualChecks)
    }
}

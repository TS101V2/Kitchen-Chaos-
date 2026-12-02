package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.EconomyCatalog
import com.example.model.LevelCatalog
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.BerryChef
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.update.UpdateCheckState

@Composable
fun MainMenuScreen(
    viewModel: KitchenViewModel,
    onSignOut: () -> Unit
) {
    val profileUi by viewModel.profileState.collectAsStateWithLifecycle()
    val progressMap by viewModel.levelProgressMap.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
    val bgmMuted by viewModel.bgmMuted.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val liveFps by viewModel.liveFps.collectAsStateWithLifecycle()
    val liveFrameMs by viewModel.liveFrameMs.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val showUpdateDialog by viewModel.showUpdateDialog.collectAsStateWithLifecycle()
    val publishingRelease by viewModel.publishingRelease.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }

    val profile = (profileUi as? UiState.Success)?.data
    val skin = ChefSkin.fromId(profile?.chefSkinId ?: "classic_toque")
    val outfit = ChefOutfit.fromId(profile?.equippedOutfitId ?: "classic_apron")
    val totalStarsEarned = progressMap.values.sumOf { it.stars.toInt() }
    val claimableQuests = if (profile == null) 0 else EconomyCatalog.dailyChallenges.count { ch ->
        val prog = if (ch.isOrdersChallenge) profile.dailyOrdersProgress else profile.dailyShiftsProgress
        prog >= ch.targetCount && ch.id !in profile.dailyClaimedIds
    }

    OvercookedBackdrop {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Column: Hero Banner + Career Stats
            Column(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(3.dp, CocoaOutline),
                    shadowElevation = 5.dp
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = painterResource(id = R.drawable.img_hero_kitchen),
                            contentDescription = "Kitchen Chaos 3D banner",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Color(0x18000000), Color(0xDC160C09))
                                    )
                                )
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                        ) {
                            WalletPill(
                                coins = profile?.coins ?: 150L,
                                gems = profile?.gems ?: 10L
                            )
                        }
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (updateState is UpdateCheckState.UpdateAvailable) {
                                Surface(
                                    color = SaffronGold,
                                    shape = CircleShape,
                                    border = BorderStroke(1.5.dp, EspressoInk),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    IconButton(
                                        onClick = {
                                            viewModel.playUiClick()
                                            viewModel.openUpdateDialog()
                                        },
                                        modifier = Modifier.testTag("menu_update_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.SystemUpdate,
                                            contentDescription = "Update available",
                                            tint = EspressoInk,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                            Surface(
                                color = Color(0xB81E1614),
                                shape = CircleShape,
                                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
                                modifier = Modifier.size(48.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        viewModel.playUiClick()
                                        showSettings = true
                                    },
                                    modifier = Modifier.testTag("menu_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Settings,
                                        contentDescription = "Kitchen settings",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xB81E1614),
                                shape = CircleShape,
                                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
                                modifier = Modifier.size(48.dp)
                            ) {
                                IconButton(
                                    onClick = { viewModel.toggleBgmMute() },
                                    modifier = Modifier.testTag("menu_bgm_button")
                                ) {
                                    Icon(
                                        imageVector = if (bgmMuted) Icons.Filled.MusicOff else Icons.Filled.MusicNote,
                                        contentDescription = if (bgmMuted) "Unmute music" else "Mute music",
                                        tint = if (bgmMuted) Color(0xFFFF8A80) else SaffronGold,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xB81E1614),
                                shape = CircleShape,
                                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f)),
                                modifier = Modifier.size(48.dp)
                            ) {
                                IconButton(
                                    onClick = onSignOut,
                                    modifier = Modifier.testTag("sign_out_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Logout,
                                        contentDescription = "Sign out",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(14.dp)
                        ) {
                            KitchenChaosLogoBadge()
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineLarge,
                                color = Color.White
                            )
                            Text(
                                text = "Chef ${profile?.displayName ?: "..."} • ${skin.displayName} • ${outfit.displayName}",
                                style = MaterialTheme.typography.labelLarge,
                                color = SaffronGold,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Compact Stats Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MenuStatChip("Stars", "$totalStarsEarned/${LevelCatalog.levels.size * 3}", SaffronGold, Modifier.weight(1f))
                    MenuStatChip("Score", "${profile?.totalScore ?: 0}", FlameTerracotta, Modifier.weight(1f))
                    MenuStatChip("Dishes", "${profile?.ordersServed ?: 0}", BasilGreen, Modifier.weight(1f))
                }
            }

            // Right Column: Tactile Overcooked Action Stack
            Column(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.Center
            ) {
                if (statusMsg != null) {
                    OvercookedPanel(
                        backgroundColor = Color(0xFFFFECB3),
                        cornerRadius = 12.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clickable { viewModel.clearStatusMessage() }
                    ) {
                        Text(
                            text = statusMsg ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = EspressoInk,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                OvercookedTactileButton(
                    text = "ONLINE CO-OP",
                    color = FlameTerracotta,
                    height = 60.dp,
                    tag = "multiplayer_hub_button",
                    modifier = Modifier.fillMaxWidth(),
                    leadingContent = {
                        Icon(Icons.Filled.Public, contentDescription = null, tint = Color.White)
                    },
                    onClick = {
                        viewModel.playUiClick()
                        viewModel.navigateTo(AppScreen.MULTIPLAYER_HUB)
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                OvercookedTactileButton(
                    text = "SOLO CAMPAIGN (${LevelCatalog.levels.size} KITCHENS)",
                    color = BasilGreen,
                    height = 56.dp,
                    tag = "campaign_button",
                    modifier = Modifier.fillMaxWidth(),
                    leadingContent = {
                        Icon(Icons.Filled.Groups, contentDescription = null, tint = Color.White)
                    },
                    onClick = {
                        viewModel.playUiClick()
                        viewModel.navigateTo(AppScreen.CAMPAIGN)
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OvercookedTactileButton(
                        text = "QUICK RUSH",
                        color = SaffronGold,
                        textColor = EspressoInk,
                        height = 52.dp,
                        tag = "quick_play_button",
                        modifier = Modifier.weight(1f),
                        leadingContent = {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = EspressoInk)
                        },
                        onClick = {
                            viewModel.playUiClick()
                            viewModel.startSoloLevel(LevelCatalog.levels.first())
                        }
                    )
                    OvercookedTactileButton(
                        text = if (claimableQuests > 0) "SHOP ($claimableQuests!)" else "CHEF SHOP",
                        color = BerryChef,
                        height = 52.dp,
                        tag = "wardrobe_button",
                        modifier = Modifier.weight(1f),
                        leadingContent = {
                            Icon(Icons.Filled.Checkroom, contentDescription = null, tint = Color.White)
                        },
                        onClick = {
                            viewModel.playUiClick()
                            viewModel.navigateTo(AppScreen.WARDROBE)
                        }
                    )
                }
            }
        }

        if (showSettings) {
            KitchenSettingsDialog(
                settings = settings,
                deviceProfile = viewModel.deviceProfile,
                liveFps = liveFps,
                liveFrameMs = liveFrameMs,
                onUpdate = { viewModel.updateSettings(it) },
                onApplyPreset = { viewModel.applyQualityPreset(it) },
                onApplyRecommended = { viewModel.applyRecommendedPreset() },
                onTestAudio = { viewModel.playAudioTestMix() },
                onResetDefaults = { viewModel.resetSettingsToDefaults() },
                updateState = updateState,
                canPublishRelease = viewModel.canPublishRelease,
                publishingRelease = publishingRelease,
                onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                onOpenUpdateDialog = {
                    showSettings = false
                    viewModel.openUpdateDialog()
                },
                onPublishReleaseToFirebase = { viewModel.publishLatestGitHubToFirebase() },
                onDismiss = {
                    viewModel.playUiClick()
                    showSettings = false
                }
            )
        }

        val currentUpdate = updateState
        if (showUpdateDialog && currentUpdate is UpdateCheckState.UpdateAvailable) {
            UpdateAvailableDialog(
                info = currentUpdate.info,
                onDownloadUpdate = { viewModel.launchUpdateDownload(context) },
                onOpenGitHub = { viewModel.openReleaseNotesPage(context) },
                onSkipVersion = { viewModel.skipUpdateVersion(currentUpdate.info.releaseTag) },
                onDismiss = { viewModel.dismissUpdateDialog() }
            )
        }
    }
}

@Composable
private fun MenuStatChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    OvercookedPanel(modifier = modifier, cornerRadius = 12.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                if (label == "Stars") {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                }
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = accent
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = CocoaMuted
            )
        }
    }
}

package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCreamBg
import com.example.update.AppUpdateInfo

@Composable
fun UpdateAvailableDialog(
    info: AppUpdateInfo,
    onDownloadUpdate: () -> Unit,
    onOpenGitHub: () -> Unit,
    onSkipVersion: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = { if (!info.isMandatory) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !info.isMandatory,
            dismissOnClickOutside = !info.isMandatory
        )
    ) {
        OvercookedPanel(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("update_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SystemUpdate,
                            contentDescription = null,
                            tint = FlameTerracotta,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = if (info.isMandatory) "Required Kitchen Update" else "Update Ready",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = EspressoInk
                            )
                            Text(
                                text = "${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO} • ${info.source.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = CocoaMuted
                            )
                        }
                    }

                    Surface(
                        color = if (info.isMandatory) FlameTerracotta else SaffronGold,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, CocoaOutline)
                    ) {
                        Text(
                            text = info.releaseTag,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (info.isMandatory) Color.White else EspressoInk,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Version comparison bar
                Surface(
                    color = WarmCreamBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, CocoaOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Installed: v${info.currentVersionName} (${info.currentVersionCode})  ->  Latest: v${info.latestVersionName} (${info.latestVersionCode})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = EspressoInk
                        )
                        if (!info.apkAssetName.isNullOrBlank()) {
                            val sizeMb = if (info.apkSizeBytes > 0L) {
                                String.format(" • %.1f MB", info.apkSizeBytes / (1024f * 1024f))
                            } else ""
                            Text(
                                text = "Package: ${info.apkAssetName}$sizeMb",
                                style = MaterialTheme.typography.labelSmall,
                                color = CocoaMuted
                            )
                        }
                    }
                }

                // Release notes box
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, CocoaOutline.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 140.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = info.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = EspressoInk
                        )
                    }
                }

                OvercookedTactileButton(
                    text = if (info.apkAssetName != null) "Download APK Update" else "Get Update from GitHub",
                    color = BasilGreen,
                    tag = "update_download_button",
                    modifier = Modifier.fillMaxWidth(),
                    leadingContent = {
                        Icon(Icons.Filled.CloudDownload, contentDescription = null, tint = Color.White)
                    },
                    onClick = onDownloadUpdate
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onOpenGitHub,
                        modifier = Modifier.testTag("update_github_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = " Release Notes",
                            fontWeight = FontWeight.Bold,
                            color = EspressoInk
                        )
                    }

                    if (!info.isMandatory) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(
                                onClick = onSkipVersion,
                                modifier = Modifier.testTag("update_skip_button")
                            ) {
                                Text("Skip", color = CocoaMuted, fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("update_later_button")
                            ) {
                                Text("Later", color = FlameTerracotta, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

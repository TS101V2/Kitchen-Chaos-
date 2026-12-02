package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.data.getAppSigningSha1
import com.example.data.onGoogleSignInClicked
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCreamBg

@Composable
fun AuthScreen(
    firebaseReady: Boolean = true,
    onAuthSuccess: () -> Unit,
    onPlayOffline: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }
    val signingSha1 = remember(context) { getAppSigningSha1(context) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var shaCopied by remember { mutableStateOf(false) }

    OvercookedBackdrop {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Framed Overcooked Hero Diorama
            Surface(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(3.dp, CocoaOutline),
                shadowElevation = 6.dp
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_kitchen),
                        contentDescription = "3D co-op chefs cooking together",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0x11000000), Color(0xD81A0E0A))
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp)
                    ) {
                        KitchenChaosLogoBadge()
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displayLarge,
                            color = Color.White
                        )
                    }
                }
            }

            // Right: Compact Overcooked Sign-In Card
            OvercookedPanel(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Fire up the stoves!",
                            style = MaterialTheme.typography.headlineMedium,
                            color = EspressoInk
                        )
                        Text(
                            text = if (firebaseReady) {
                                stringResource(R.string.sign_in_description)
                            } else {
                                "Play all 24 3D solo kitchens plus Wi-Fi, Direct IP & Relay co-op without an account! Add GOOGLE_SERVICES_JSON_BASE64 for Google Sign-In & Cloud Public rooms."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = CocoaMuted
                        )
                    }

                    // 2x2 Feature Chips
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeatureTile(Icons.Filled.SportsEsports, "24 3D Kitchens", Modifier.weight(1f))
                            FeatureTile(Icons.Filled.Groups, "4P Online Co-Op", Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeatureTile(Icons.Filled.Mic, "Live Voice & Chat", Modifier.weight(1f))
                            FeatureTile(Icons.Filled.Restaurant, "16 Tasty Recipes", Modifier.weight(1f))
                        }
                    }

                    if (errorMessage != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("auth_error_banner")
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = errorMessage ?: "",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall
                                )
                                if (!signingSha1.isNullOrBlank()) {
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cb?.setPrimaryClip(ClipData.newPlainText("Kitchen Chaos SHA-1", signingSha1))
                                                shaCopied = true
                                            }
                                        },
                                        modifier = Modifier.testTag("auth_copy_sha1_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ContentCopy,
                                            contentDescription = "Copy SHA-1",
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (shaCopied) "SHA-1 Copied!" else "Copy APK SHA-1",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f, fill = false))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!firebaseReady && onPlayOffline != null) {
                            OvercookedTactileButton(
                                text = "Play Local & Co-Op (No Sign-In)",
                                color = BasilGreen,
                                height = 50.dp,
                                tag = "offline_solo_button",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onPlayOffline
                            )
                        }
                        OvercookedTactileButton(
                            text = if (isLoading) "Signing in..." else stringResource(R.string.sign_in_google_cta),
                            color = if (firebaseReady) FlameTerracotta else SaffronGold,
                            textColor = if (firebaseReady) Color.White else EspressoInk,
                            enabled = !isLoading,
                            height = if (firebaseReady) 50.dp else 44.dp,
                            tag = "google_sign_in_button",
                            modifier = Modifier.fillMaxWidth(),
                            leadingContent = if (isLoading) {
                                {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp
                                    )
                                }
                            } else null,
                            onClick = {
                                val cm = credentialManager
                                if (cm == null) {
                                    errorMessage = "Credential Manager unavailable on this device."
                                    return@OvercookedTactileButton
                                }
                                errorMessage = null
                                shaCopied = false
                                isLoading = true
                                onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = cm,
                                    onAuthSuccess = {
                                        isLoading = false
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        isLoading = false
                                        errorMessage = msg
                                    },
                                    scope = scope,
                                    onAuthCancelled = { diagnostic ->
                                        isLoading = false
                                        errorMessage = diagnostic
                                            ?: "Google Sign-In was cancelled. Try again or tap Play Local & Co-Op (No Sign-In)."
                                    }
                                )
                            }
                        )
                        if (firebaseReady && onPlayOffline != null) {
                            OvercookedTactileButton(
                                text = "Play Local & Co-Op (No Sign-In)",
                                color = WarmCreamBg,
                                textColor = EspressoInk,
                                height = 48.dp,
                                tag = "offline_solo_button",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = onPlayOffline
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureTile(icon: ImageVector, label: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = WarmCreamBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.2.dp, CocoaOutline.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = BasilGreen,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = EspressoInk,
                maxLines = 1
            )
        }
    }
}

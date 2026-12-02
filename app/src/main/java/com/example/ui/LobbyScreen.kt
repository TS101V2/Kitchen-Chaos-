package com.example.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.LevelCatalog
import com.example.model.WorldTheme
import com.example.network.HybridHostNetworkAdapter
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.WarmCardLight

private val QUICK_CALLOUTS = listOf(
    "Ready!",
    "I'll chop!",
    "On stove!",
    "Wash plates!",
    "Pass food!"
)

@Composable
fun LobbyScreen(viewModel: KitchenViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val room by viewModel.activeRoom.collectAsStateWithLifecycle()
    val roomCodeFallback by viewModel.activeRoomCode.collectAsStateWithLifecycle()
    val players by viewModel.roomPlayers.collectAsStateWithLifecycle()
    val messages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val speakerStates by viewModel.voiceChat.speakerStates.collectAsStateWithLifecycle()
    val netDiagnostics by viewModel.networkDiagnostics.collectAsStateWithLifecycle()
    val hostedEndpoint by viewModel.hostedEndpoint.collectAsStateWithLifecycle()

    val micEnabled by viewModel.voiceChat.micEnabled.collectAsStateWithLifecycle()
    val speakerMuted by viewModel.voiceChat.speakerMuted.collectAsStateWithLifecycle()
    val localMicLevel by viewModel.voiceChat.localLevel.collectAsStateWithLifecycle()

    var chatInput by remember { mutableStateOf("") }
    var micPermissionError by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }
    var copiedIpNotice by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }

    BackHandler {
        if (diagnosticsOpen) diagnosticsOpen = false else viewModel.leaveCurrentRoom()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.onAppPaused()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            micPermissionError = false
            viewModel.toggleMicVoiceChat()
        } else {
            micPermissionError = true
        }
    }

    val currentRoom = room
    val displayedCode = currentRoom?.roomCode ?: roomCodeFallback ?: "..."
    val isHost = currentRoom?.hostId == viewModel.currentUserId
    val me = players.firstOrNull { it.userId == viewModel.currentUserId }
    val selectedWorld = currentRoom?.worldIndex?.toInt()?.coerceIn(0, WorldTheme.entries.lastIndex) ?: 0
    val selectedLevelIdx = currentRoom?.levelIndex?.toInt()?.coerceIn(0, 3) ?: 0
    val selectedLevel = LevelCatalog.get(selectedWorld, selectedLevelIdx)

    OvercookedBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Bar: Back + Room Name + Room Code Pill + Voice Controls + Host/Guest Primary Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = WarmCardLight,
                    shape = CircleShape,
                    border = BorderStroke(2.dp, CocoaOutline),
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.leaveCurrentRoom() },
                        modifier = Modifier.testTag("lobby_leave_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Leave room", tint = EspressoInk)
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentRoom?.roomName ?: "Kitchen Lobby",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = EspressoInk,
                        maxLines = 1
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = Color(0xFFFFE7C2),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.2.dp, CocoaOutline),
                            modifier = Modifier.clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Kitchen Code", displayedCode))
                                copiedNotice = true
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (copiedNotice) "COPIED: $displayedCode" else "CODE: $displayedCode",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = FlameTerracotta
                                )
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = "Copy room code",
                                    tint = FlameTerracotta,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                        val ep = hostedEndpoint
                        if (ep != null && ep.tcpPort > 0 && ep.shareAddress().isNotBlank()) {
                            val shareAddr = ep.shareAddress()
                            val addrLabel = if (ep.upnpMapped) "WAN $shareAddr" else "IP $shareAddr"
                            Surface(
                                color = Color(0xFFEAF7EB),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.2.dp, BasilGreen),
                                modifier = Modifier
                                    .clickable {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(
                                            ClipData.newPlainText(
                                                "Kitchen Invite",
                                                HybridHostNetworkAdapter.buildShareUri(ep)
                                            )
                                        )
                                        copiedIpNotice = true
                                    }
                                    .testTag("lobby_copy_ip_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (copiedIpNotice) "COPIED LINK" else addrLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = BasilGreen
                                    )
                                    Icon(
                                        imageVector = Icons.Filled.ContentCopy,
                                        contentDescription = "Copy host address",
                                        tint = BasilGreen,
                                        modifier = Modifier.size(11.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${players.size}/${currentRoom?.maxPlayers ?: 4} Chefs",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = CocoaMuted
                        )
                        val pillColor = when {
                            netDiagnostics.isRelayed -> SaffronGold
                            netDiagnostics.isActiveLink -> BasilGreen
                            else -> FlameTerracotta
                        }
                        Surface(
                            color = Color(0xFFFFF4E6),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.2.dp, pillColor),
                            modifier = Modifier
                                .clickable { diagnosticsOpen = true }
                                .testTag("lobby_p2p_status_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(pillColor, CircleShape)
                                )
                                Text(
                                    text = when {
                                        netDiagnostics.isRelayed -> "Relay ${netDiagnostics.rttMs}ms"
                                        netDiagnostics.isActiveLink && netDiagnostics.connectionPathType.contains("LAN", ignoreCase = true) ->
                                            "LAN ${netDiagnostics.rttMs}ms"
                                        netDiagnostics.isActiveLink && netDiagnostics.connectionPathType.contains("Host", ignoreCase = true) ->
                                            "Host ${netDiagnostics.rttMs}ms"
                                        netDiagnostics.isActiveLink && netDiagnostics.connectionPathType.contains("Direct", ignoreCase = true) ->
                                            "Direct ${netDiagnostics.rttMs}ms"
                                        netDiagnostics.isActiveLink -> "P2P ${netDiagnostics.rttMs}ms"
                                        else -> "NET: ${netDiagnostics.iceState}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EspressoInk
                                )
                            }
                        }
                    }
                }

                Surface(
                    color = WarmCardLight,
                    shape = CircleShape,
                    border = BorderStroke(1.5.dp, CocoaOutline),
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.toggleSpeakerMute() },
                        modifier = Modifier.testTag("lobby_speaker_toggle")
                    ) {
                        Icon(
                            imageVector = if (speakerMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (speakerMuted) "Unmute speakers" else "Mute speakers",
                            tint = if (speakerMuted) MaterialTheme.colorScheme.error else EspressoInk
                        )
                    }
                }

                OvercookedTactileButton(
                    text = if (micEnabled) "Mic ON" else "Mic OFF",
                    color = if (micEnabled) BasilGreen else Color(0xFF6B5B56),
                    height = 42.dp,
                    tag = "lobby_mic_toggle",
                    leadingContent = {
                        Icon(
                            imageVector = if (micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    onClick = {
                        if (micEnabled) {
                            viewModel.toggleMicVoiceChat()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) viewModel.toggleMicVoiceChat()
                            else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                )

                if (isHost) {
                    OvercookedTactileButton(
                        text = "START!",
                        color = FlameTerracotta,
                        height = 42.dp,
                        tag = "host_start_kitchen_button",
                        leadingContent = {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        },
                        onClick = { viewModel.hostStartMatch() }
                    )
                } else {
                    OvercookedTactileButton(
                        text = if (me?.ready == true) "Ready!" else "Ready?",
                        color = if (me?.ready == true) BasilGreen else SaffronGold,
                        textColor = if (me?.ready == true) Color.White else EspressoInk,
                        height = 42.dp,
                        tag = "guest_ready_button",
                        onClick = { viewModel.toggleReady() }
                    )
                }
            }

            if (micEnabled) {
                LinearProgressIndicator(
                    progress = { localMicLevel },
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = BasilGreen
                )
            }
            if (micPermissionError) {
                Text(
                    text = stringResource(R.string.mic_permission_rationale),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Landscape 2-Column Body: Squad + Host Map Picker (Left) | Live Squad Chat (Right)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Squad Roster
                    OvercookedPanel(modifier = Modifier.weight(0.85f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Squad Roster", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                                if (currentRoom == null) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                }
                            }
                            if (players.isEmpty()) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "Connecting chefs to kitchen...",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CocoaMuted
                                    )
                                }
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    items(players, key = { it.userId }) { p ->
                                        val remoteVoice = speakerStates[p.userId]
                                        val isTalking = (p.userId == viewModel.currentUserId && micEnabled && localMicLevel > 0.08f) ||
                                            (remoteVoice?.speaking == true)
                                        val color = when (p.colorIndex.toInt() % 4) {
                                            0 -> Color(0xFFE63946)
                                            1 -> Color(0xFF3A86FF)
                                            2 -> Color(0xFF2EC4B6)
                                            else -> Color(0xFF8338EC)
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                color = color,
                                                shape = CircleShape,
                                                border = BorderStroke(1.5.dp, CocoaOutline),
                                                modifier = Modifier.size(30.dp)
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(p.displayName.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = p.displayName + if (p.userId == currentRoom?.hostId) " (Host)" else "",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = EspressoInk,
                                                    maxLines = 1
                                                )
                                                Text(
                                                    text = "${ChefSkin.fromId(p.chefSkinId).displayName} • ${ChefOutfit.fromId(p.equippedOutfitId).displayName}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = CocoaMuted,
                                                    maxLines = 1
                                                )
                                            }
                                            if (isTalking) {
                                                Icon(Icons.Filled.GraphicEq, contentDescription = "Speaking", tint = BasilGreen, modifier = Modifier.padding(end = 4.dp))
                                            }
                                            if (p.ready || p.userId == currentRoom?.hostId) {
                                                Icon(Icons.Filled.CheckCircle, contentDescription = "Ready", tint = BasilGreen, modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Selected Kitchen & Host Controls
                    OvercookedPanel(modifier = Modifier.weight(1.15f).fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = selectedLevel.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = EspressoInk,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${selectedLevel.shiftSeconds}s",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = FlameTerracotta
                                    )
                                }
                                Text(
                                    text = selectedLevel.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CocoaMuted,
                                    maxLines = 2
                                )

                                // Recipe previews on active map
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    selectedLevel.recipes.forEach { rec ->
                                        Surface(
                                            color = Color(rec.badgeColorHex).copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = rec.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = EspressoInk,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (isHost) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        WorldTheme.entries.forEachIndexed { wIdx, w ->
                                            FilterChip(
                                                selected = selectedWorld == wIdx,
                                                onClick = { viewModel.selectLobbyLevel(wIdx, selectedLevelIdx) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = Color(w.accentHex),
                                                    selectedLabelColor = Color.White,
                                                    containerColor = Color(0xFFFFF4E6)
                                                ),
                                                label = { Text("W${wIdx + 1}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) }
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        repeat(4) { lIdx ->
                                            FilterChip(
                                                selected = selectedLevelIdx == lIdx,
                                                onClick = { viewModel.selectLobbyLevel(selectedWorld, lIdx) },
                                                label = { Text("${selectedWorld + 1}-${lIdx + 1}", style = MaterialTheme.typography.labelSmall) }
                                            )
                                        }
                                        Spacer(modifier = Modifier.weight(1f))
                                        OvercookedTactileButton(
                                            text = "Start Kitchen!",
                                            color = BasilGreen,
                                            height = 38.dp,
                                            tag = "lobby_panel_start_button",
                                            onClick = { viewModel.hostStartMatch() }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Right: Live Squad Chat
                OvercookedPanel(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(stringResource(R.string.text_chat_label), style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QUICK_CALLOUTS.forEach { callout ->
                                SuggestionChip(
                                    onClick = { viewModel.sendChat(callout, callout = true) },
                                    label = { Text(callout) }
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .background(Color(0xFFFFF1E0), RoundedCornerShape(10.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            if (messages.isEmpty()) {
                                item {
                                    Text(
                                        text = "Say hi to your kitchen squad!",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = CocoaMuted
                                    )
                                }
                            } else {
                                items(messages.takeLast(16)) { msg ->
                                    Text(
                                        text = "${msg.senderName}: ${msg.text}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (msg.callout) FontWeight.Bold else FontWeight.Normal,
                                        color = if (msg.callout) FlameTerracotta else EspressoInk
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { if (it.length <= 200) chatInput = it },
                                placeholder = { Text("Message squad...") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("lobby_chat_input")
                            )
                            IconButton(
                                onClick = {
                                    if (chatInput.isNotBlank()) {
                                        viewModel.sendChat(chatInput)
                                        chatInput = ""
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("lobby_chat_send")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = FlameTerracotta)
                            }
                        }
                    }
                }
            }
        }

        if (diagnosticsOpen) {
            MultiplayerDiagnosticsDialog(
                diagnostics = netDiagnostics,
                speakers = speakerStates,
                localMicEnabled = micEnabled,
                onRetryConnection = { viewModel.retryDirectP2PConnection() },
                onDismiss = { diagnosticsOpen = false }
            )
        }
    }
}

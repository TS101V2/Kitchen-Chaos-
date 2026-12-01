package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.LevelCatalog
import com.example.model.MultiplayerRoom
import com.example.model.WorldTheme
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.WarmCardLight

@Composable
fun MultiplayerHubScreen(viewModel: KitchenViewModel) {
    BackHandler { viewModel.navigateTo(AppScreen.MENU) }

    val publicRoomsUi by viewModel.publicRoomsState.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
    val profile = viewModel.currentProfile()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Connect, 1 = Host
    var joinCodeInput by rememberSaveable { mutableStateOf("") }

    var roomName by rememberSaveable { mutableStateOf("${profile.displayName}'s Kitchen") }
    var hostWorld by rememberSaveable { mutableIntStateOf(0) }
    var hostLevel by rememberSaveable { mutableIntStateOf(0) }
    var publicRoom by rememberSaveable { mutableStateOf(true) }
    var maxPlayers by rememberSaveable { mutableIntStateOf(4) }

    OvercookedBackdrop {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Compact Header + Connect / Host Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        color = WarmCardLight,
                        shape = CircleShape,
                        border = BorderStroke(2.dp, CocoaOutline),
                        modifier = Modifier.size(44.dp)
                    ) {
                        IconButton(
                            onClick = { viewModel.navigateTo(AppScreen.MENU) },
                            modifier = Modifier.testTag("mp_hub_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = EspressoInk)
                        }
                    }
                    Text("Online Co-Op", style = MaterialTheme.typography.titleLarge, color = EspressoInk)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        leadingIcon = { Icon(Icons.Filled.Public, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Connect / Join", fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = FlameTerracotta,
                            selectedLabelColor = Color.White,
                            selectedLeadingIconColor = Color.White,
                            containerColor = WarmCardLight
                        ),
                        modifier = Modifier.testTag("tab_connect")
                    )
                    FilterChip(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        leadingIcon = { Icon(Icons.Filled.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Host Kitchen", fontWeight = FontWeight.Bold) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BasilGreen,
                            selectedLabelColor = Color.White,
                            selectedLeadingIconColor = Color.White,
                            containerColor = WarmCardLight
                        ),
                        modifier = Modifier.testTag("tab_host")
                    )
                }
            }

            if (statusMsg != null) {
                OvercookedPanel(
                    backgroundColor = Color(0xFFFFD6D6),
                    cornerRadius = 10.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.clearStatusMessage() }
                ) {
                    Text(
                        text = statusMsg ?: "",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            if (selectedTab == 0) {
                // Landscape 2-Column Connect Layout
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Left: Connect by Code Card
                    OvercookedPanel(
                        modifier = Modifier
                            .weight(0.85f)
                            .fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Key, contentDescription = null, tint = FlameTerracotta)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.join_by_code_cta),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = EspressoInk
                                    )
                                }
                                Text(
                                    text = "Enter your friend's 6-character kitchen code to jump right into their lobby.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = CocoaMuted
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(
                                    value = joinCodeInput,
                                    onValueChange = { joinCodeInput = it.uppercase().take(8) },
                                    label = { Text("Room Code (e.g. CHEF42)") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("room_code_input")
                                )
                            }

                            OvercookedTactileButton(
                                text = if (busy) "Connecting..." else "Connect to Kitchen",
                                color = FlameTerracotta,
                                enabled = !busy && joinCodeInput.trim().length >= 4,
                                height = 50.dp,
                                tag = "connect_code_button",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { viewModel.joinRoomByCode(joinCodeInput) }
                            )
                        }
                    }

                    // Right: Live Public Kitchens Browser
                    OvercookedPanel(
                        modifier = Modifier
                            .weight(1.15f)
                            .fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.public_rooms_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = EspressoInk
                            )
                            when (val ui = publicRoomsUi) {
                                is UiState.Loading -> {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator()
                                    }
                                }
                                is UiState.Error -> {
                                    Text(ui.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                                }
                                is UiState.Success -> {
                                    if (ui.data.isEmpty()) {
                                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Icon(Icons.Filled.Groups, contentDescription = null, tint = CocoaMuted, modifier = Modifier.size(36.dp))
                                                Spacer(modifier = Modifier.height(6.dp))
                                                Text("No open public kitchens right now.", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                                                Text("Switch to Host Kitchen to start a room!", style = MaterialTheme.typography.bodyMedium, color = CocoaMuted)
                                            }
                                        }
                                    } else {
                                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(ui.data, key = { it.roomCode }) { room ->
                                                PublicRoomRow(
                                                    room = room,
                                                    busy = busy,
                                                    onJoin = { viewModel.joinRoomByCode(room.roomCode) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Landscape 2-Column Host Layout
                val selectedLvl = LevelCatalog.get(hostWorld, hostLevel)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Left: Room Settings + Host CTA
                    OvercookedPanel(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = roomName,
                                    onValueChange = { if (it.length <= 40) roomName = it },
                                    label = { Text("Kitchen Name") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("host_room_name_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("Public Lobby", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                                        Text(
                                            text = if (publicRoom) "Visible in Public Browser" else "Code-only private room",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CocoaMuted
                                        )
                                    }
                                    Switch(
                                        checked = publicRoom,
                                        onCheckedChange = { publicRoom = it },
                                        modifier = Modifier.testTag("host_public_switch")
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Max Chefs", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf(2, 3, 4).forEach { cap ->
                                            FilterChip(
                                                selected = maxPlayers == cap,
                                                onClick = { maxPlayers = cap },
                                                label = { Text("$cap") }
                                            )
                                        }
                                    }
                                }
                            }

                            OvercookedTactileButton(
                                text = if (busy) "Creating..." else stringResource(R.string.host_room_cta),
                                color = BasilGreen,
                                enabled = !busy && roomName.isNotBlank(),
                                height = 50.dp,
                                tag = "create_host_room_button",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    viewModel.hostNewRoom(roomName, hostWorld, hostLevel, publicRoom, maxPlayers)
                                }
                            )
                        }
                    }

                    // Right: World & Level Picker
                    OvercookedPanel(
                        modifier = Modifier
                            .weight(1.05f)
                            .fillMaxHeight()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("Starting World", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                WorldTheme.entries.forEachIndexed { idx, w ->
                                    FilterChip(
                                        selected = hostWorld == idx,
                                        onClick = { hostWorld = idx },
                                        label = { Text("W${idx + 1}: ${w.title.substringBefore(" ")}") }
                                    )
                                }
                            }
                            Text("Starting Level", style = MaterialTheme.typography.titleMedium, color = EspressoInk)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                repeat(4) { idx ->
                                    FilterChip(
                                        selected = hostLevel == idx,
                                        onClick = { hostLevel = idx },
                                        label = { Text("${hostWorld + 1}-${idx + 1}") }
                                    )
                                }
                            }
                            Surface(
                                color = Color(0xFFFFEFE0),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.2.dp, CocoaOutline.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth().weight(1f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(selectedLvl.title, style = MaterialTheme.typography.titleLarge, color = EspressoInk)
                                    Text(selectedLvl.description, style = MaterialTheme.typography.bodyMedium, color = CocoaMuted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PublicRoomRow(
    room: MultiplayerRoom,
    busy: Boolean,
    onJoin: () -> Unit
) {
    val level = LevelCatalog.get(room.worldIndex.toInt(), room.levelIndex.toInt())
    Surface(
        color = Color(0xFFFFF1E0),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, CocoaOutline.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("public_room_${room.roomCode}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(room.roomName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = EspressoInk)
                Text(
                    text = "${room.hostName} • ${level.title} • ${room.playerCount}/${room.maxPlayers} Chefs",
                    style = MaterialTheme.typography.labelSmall,
                    color = CocoaMuted
                )
            }
            OvercookedTactileButton(
                text = "Join",
                color = FlameTerracotta,
                enabled = !busy && room.playerCount < room.maxPlayers,
                height = 38.dp,
                tag = "join_room_${room.roomCode}",
                onClick = onJoin
            )
        }
    }
}

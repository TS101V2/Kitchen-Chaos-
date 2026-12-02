package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.MusicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.StarOutline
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.engine.Kitchen3DRenderer
import com.example.model.KitchenGuideInfo
import com.example.model.LevelCatalog
import com.example.model.LevelGuideCatalog
import com.example.ui.theme.BasilGreen
import com.example.ui.theme.BerryChef
import com.example.ui.theme.CocoaMuted
import com.example.ui.theme.CocoaOutline
import com.example.ui.theme.EspressoInk
import com.example.ui.theme.FlameTerracotta
import com.example.ui.theme.SaffronGold
import com.example.ui.theme.SkyChef
import com.example.ui.theme.WarmCardLight
import com.example.ui.theme.WarmCreamBg
import kotlinx.coroutines.delay
import kotlin.math.hypot

@Composable
fun GameScreen(viewModel: KitchenViewModel) {
    val activeSim = viewModel.currentSimulation
    val guideInfo = remember(activeSim) { activeSim?.level?.let { LevelGuideCatalog.guideFor(it) } }
    var guideOpen by remember(activeSim) {
        mutableStateOf(
            guideInfo != null &&
                guideInfo.autoShowOnEntry &&
                viewModel.shouldAutoShowGuide(guideInfo.level)
        )
    }
    var pauseOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var chatOpen by remember { mutableStateOf(false) }
    var diagnosticsOpen by remember { mutableStateOf(false) }
    var chatDraft by remember { mutableStateOf("") }
    var kickoffText by remember(activeSim) { mutableStateOf<String?>(null) }

    BackHandler {
        when {
            diagnosticsOpen -> diagnosticsOpen = false
            settingsOpen -> settingsOpen = false
            guideOpen -> {
                guideInfo?.level?.id?.let { viewModel.markGuideSeen(it) }
                guideOpen = false
            }
            chatOpen -> chatOpen = false
            else -> pauseOpen = !pauseOpen
        }
    }

    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hud by viewModel.hudState.collectAsStateWithLifecycle()
    val settings by viewModel.settingsState.collectAsStateWithLifecycle()
    val resolvedProfile by viewModel.resolvedRenderProfile.collectAsStateWithLifecycle()
    val liveFps by viewModel.liveFps.collectAsStateWithLifecycle()
    val liveFrameMs by viewModel.liveFrameMs.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val publishingRelease by viewModel.publishingRelease.collectAsStateWithLifecycle()
    val sfxMuted by viewModel.sfxMuted.collectAsStateWithLifecycle()
    val bgmMuted by viewModel.bgmMuted.collectAsStateWithLifecycle()
    val lastShiftReward by viewModel.lastShiftReward.collectAsStateWithLifecycle()
    val micEnabled by viewModel.voiceChat.micEnabled.collectAsStateWithLifecycle()
    val speakerStates by viewModel.voiceChat.speakerStates.collectAsStateWithLifecycle()
    val messages by viewModel.chatMessages.collectAsStateWithLifecycle()
    val netDiagnostics by viewModel.networkDiagnostics.collectAsStateWithLifecycle()
    val p2pError by viewModel.directP2PFailedMessage.collectAsStateWithLifecycle()
    val activeRoom by viewModel.activeRoom.collectAsStateWithLifecycle()

    LaunchedEffect(pauseOpen, settingsOpen, guideOpen, hud.isSoloMode, hud.shiftEnded) {
        viewModel.gameplayPaused = hud.isSoloMode && !hud.shiftEnded && (pauseOpen || settingsOpen || guideOpen)
    }

    LaunchedEffect(activeSim, guideOpen) {
        if (activeSim != null && !guideOpen && !hud.shiftEnded && hud.remainingSec >= activeSim.level.shiftSeconds - 2) {
            kickoffText = "READY..."
            viewModel.sfx.playCountdownTick(go = false)
            delay(450)
            kickoffText = "COOK!"
            viewModel.sfx.playCountdownTick(go = true)
            delay(900)
            kickoffText = null
        } else if (guideOpen) {
            kickoffText = null
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.toggleMicVoiceChat()
    }

    val renderer = remember {
        Kitchen3DRenderer(
            assetManager = context.assets,
            simulationProvider = { viewModel.currentSimulation },
            onFrameTick = { dt -> viewModel.onRenderFrameTick(dt) }
        )
    }

    val glView = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
    }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(resolvedProfile, settings.cameraFollowEnabled) {
        renderer.renderProfile = resolvedProfile
        renderer.cameraFollowEnabled = settings.cameraFollowEnabled
    }

    LaunchedEffect(viewportSize, resolvedProfile.resolutionScale) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            val scale = resolvedProfile.resolutionScale.coerceIn(0.55f, 1.0f)
            runCatching {
                if (scale >= 0.99f) {
                    glView.holder.setSizeFromLayout()
                } else {
                    val w = (viewportSize.width * scale).toInt().coerceAtLeast(320)
                    val h = (viewportSize.height * scale).toInt().coerceAtLeast(180)
                    glView.holder.setFixedSize(w, h)
                }
            }
        }
    }

    LaunchedEffect(settings.showFpsCounter, settingsOpen) {
        if (settings.showFpsCounter || settingsOpen) {
            while (true) {
                viewModel.updateLiveFpsTelemetry(renderer.currentFps, renderer.avgFrameMs)
                delay(450)
            }
        }
    }

    DisposableEffect(lifecycleOwner, glView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    glView.onPause()
                    viewModel.onAppPaused()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
    ) {
        // 1. Live 3D Overcooked-Style OpenGL Viewport
        AndroidView(
            factory = { glView },
            modifier = Modifier.fillMaxSize()
        )

        // 2. Slim Landscape Overcooked HUD Overlay
        val safePadH = (10 + settings.safeAreaExtraDp).dp
        val safePadV = (6 + settings.safeAreaExtraDp / 2).dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = safePadH, vertical = safePadV)
        ) {
            // Top-Left: Hanging Torn Paper Order Receipts Conveyor Rail
            OrderReceiptConveyorRail(
                orders = hud.orders,
                matchedRecipeId = hud.activeChefItem?.matchedRecipeId,
                ordersServedCount = hud.ordersServed,
                ordersFailedCount = hud.ordersFailed,
                compactReceipts = settings.compactReceipts,
                uiScale = settings.uiScale,
                largerText = settings.largerText,
                highContrastHud = settings.highContrastHud,
                animationsEnabled = settings.interfaceAnimationsEnabled,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth(0.56f)
            )

            // Top-Right: Sleek Timer + Score + Tiny Comms/Guide/Pause Pills
            Row(
                modifier = Modifier.align(Alignment.TopEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Score / Coin Pill + TIP Multiplier
                Surface(
                    color = Color(0xE0261712),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.5.dp, SaffronGold)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.MonetizationOn, contentDescription = null, tint = SaffronGold, modifier = Modifier.size(16.dp))
                        Text(
                            text = "${hud.score}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        if (hud.combo >= 1) {
                            Surface(
                                color = if (hud.combo > 1) BasilGreen else Color(0xFF5D4037),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "TIP x${hud.combo}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                // Timer Pill (with PREP badge on new-recipe intro maps until 1st serve)
                val mins = hud.remainingSec / 60
                val secs = hud.remainingSec % 60
                val urgent = !hud.prepTimerPaused && hud.remainingSec <= 25
                Surface(
                    color = when {
                        hud.prepTimerPaused -> Color(0xE01B4332)
                        urgent -> Color(0xE8B71C1C)
                        else -> Color(0xE0261712)
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.5.dp,
                        when {
                            hud.prepTimerPaused -> BasilGreen
                            urgent -> Color(0xFFFF8A80)
                            else -> Color.White.copy(alpha = 0.35f)
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.Timer, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Text(
                            text = "%d:%02d".format(mins, secs),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        if (hud.prepTimerPaused) {
                            Surface(color = SaffronGold, shape = RoundedCornerShape(5.dp)) {
                                Text(
                                    text = "PREP",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = EspressoInk,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                // WebRTC P2P / TURN Relay Status Pill (clickable for live Multiplayer & Voice diagnostics)
                if (!hud.isSoloMode) {
                    val anyRemoteSpeaking = speakerStates.values.any { it.speaking }
                    val pillColor = when {
                        netDiagnostics.isRelayed -> SaffronGold
                        netDiagnostics.isActiveLink -> BasilGreen
                        else -> FlameTerracotta
                    }
                    Surface(
                        color = Color(0xE0261712),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.2.dp, pillColor),
                        modifier = Modifier
                            .clickable { diagnosticsOpen = true }
                            .testTag("game_p2p_diagnostics_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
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
                                    else -> netDiagnostics.iceState
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            if (anyRemoteSpeaking) {
                                Text(
                                    text = "VOX",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = SaffronGold
                                )
                            }
                        }
                    }
                }

                // Compact Action Icons (40dp)
                if (!hud.isSoloMode) {
                    HudMiniIconButton(
                        icon = if (micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff,
                        bg = if (micEnabled) BasilGreen else Color(0xCC261712),
                        desc = "Voice mic",
                        tag = "game_mic_button",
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
                    HudMiniIconButton(
                        icon = Icons.AutoMirrored.Filled.Chat,
                        bg = Color(0xCC261712),
                        desc = "Kitchen chat",
                        tag = "game_chat_toggle",
                        onClick = { chatOpen = !chatOpen }
                    )
                }
                if (guideInfo != null) {
                    HudMiniIconButton(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        bg = if (guideInfo.autoShowOnEntry) Color(0xFFD96B27) else Color(0xCC261712),
                        desc = "Kitchen recipe guide",
                        tag = "game_guide_button",
                        onClick = { guideOpen = true }
                    )
                }
                HudMiniIconButton(
                    icon = if (bgmMuted) Icons.Filled.MusicOff else Icons.Filled.MusicNote,
                    bg = Color(0xCC261712),
                    desc = "Toggle BGM",
                    tag = "game_bgm_button",
                    onClick = { viewModel.toggleBgmMute() }
                )
                HudMiniIconButton(
                    icon = if (sfxMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    bg = Color(0xCC261712),
                    desc = "Toggle SFX",
                    tag = "game_sfx_button",
                    onClick = { viewModel.toggleSfxMute() }
                )
                HudMiniIconButton(
                    icon = Icons.Filled.Pause,
                    bg = Color(0xCC261712),
                    desc = "Pause",
                    tag = "game_pause_button",
                    onClick = { pauseOpen = true }
                )
            }

            if (settings.showFpsCounter) {
                Surface(
                    color = if (settings.highContrastHud) Color(0xF00E0A09) else Color(0xC81A1210),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        when {
                            liveFps >= 50 -> BasilGreen
                            liveFps >= 28 -> SaffronGold
                            else -> Color(0xFFE63946)
                        }
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 42.dp)
                        .testTag("hud_fps_counter")
                ) {
                    Text(
                        text = "$liveFps FPS • ${"%.1f".format(liveFrameMs)} ms • ${(resolvedProfile.resolutionScale * 100).toInt()}%",
                        color = Color.White,
                        fontSize = if (settings.largerText) 11.sp else 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Center-Top Alert / Score Pop Banner
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (hud.fireCount > 0) {
                    Surface(
                        color = Color(0xE8D93025),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, Color.Yellow)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.LocalFireDepartment, contentDescription = null, tint = Color.Yellow, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("FIRE! Grab Extinguisher!", color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                if (hud.tipFlashText != null) {
                    Surface(
                        color = Color(0xE6261712),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, SaffronGold)
                    ) {
                        Text(
                            text = hud.tipFlashText ?: "",
                            color = SaffronGold,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Bottom-Left: Slim Translucent Joystick + Contextual Holding/Target Pill
            Row(
                modifier = Modifier.align(Alignment.BottomStart),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VirtualJoystick(
                    scaleFactor = (settings.joystickScale * settings.uiScale).coerceIn(0.75f, 1.35f),
                    modifier = Modifier.testTag("virtual_joystick"),
                    onStickMoved = { dx, dy ->
                        val sens = settings.joystickSensitivity
                        viewModel.joyX = (dx * sens).coerceIn(-1f, 1f)
                        viewModel.joyY = (dy * sens).coerceIn(-1f, 1f)
                    }
                )

                val showHint = settings.tutorialHintsEnabled && hud.targetHint.isNotBlank()
                if (hud.activeChefHolding.isNotBlank() || showHint) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showHint) {
                            Surface(
                                color = if (settings.highContrastHud) Color(0xF0140B08) else Color(0xCC261712),
                                shape = RoundedCornerShape(8.dp),
                                border = if (settings.highContrastHud) BorderStroke(1.dp, SaffronGold) else null
                            ) {
                                Text(
                                    text = hud.targetHint,
                                    color = SaffronGold,
                                    style = if (settings.largerText) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        if (hud.activeChefHolding.isNotBlank()) {
                            Surface(
                                color = if (settings.highContrastHud) Color(0xFFFFFFFF) else Color(0xE6FFF8EE),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(if (settings.highContrastHud) 2.dp else 1.5.dp, CocoaOutline)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    hud.activeChefItem?.ingredient?.let { spec ->
                                        IngredientIconBadge(spec = spec, sizeDp = 22.dp)
                                    }
                                    Text(
                                        text = hud.activeChefHolding,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = EspressoInk
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom-Right: Sleek Overcooked Arcade Action Cluster
            Column(
                modifier = Modifier.align(Alignment.BottomEnd),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hud.isSoloMode) {
                        ArcadeCircleButton(
                            label = "SWAP",
                            color = BerryChef,
                            sizeDp = 48,
                            tag = "btn_swap_chef",
                            onClick = {
                                if (settings.hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.onActionSwapChef()
                            }
                        )
                    }
                    ArcadeCircleButton(
                        label = "TOSS",
                        color = SkyChef,
                        sizeDp = 48,
                        tag = "btn_throw",
                        onClick = {
                            if (settings.hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.onActionThrow()
                        }
                    )
                    ArcadeCircleButton(
                        label = "DASH",
                        color = SaffronGold,
                        textColor = EspressoInk,
                        sizeDp = 48,
                        tag = "btn_dash",
                        onClick = {
                            if (settings.hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.onActionDash()
                        }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                    // Holdable CHOP/USE button
                    Surface(
                        color = BasilGreen,
                        shape = CircleShape,
                        border = BorderStroke(2.5.dp, CocoaOutline),
                        shadowElevation = 5.dp,
                        modifier = Modifier
                            .size(60.dp)
                            .pointerInput(settings.hapticsEnabled) {
                                detectTapGestures(
                                    onPress = {
                                        if (settings.hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.chopHeld = true
                                        tryAwaitRelease()
                                        viewModel.chopHeld = false
                                    }
                                )
                            }
                            .testTag("btn_chop")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "CHOP",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    ArcadeCircleButton(
                        label = "GRAB",
                        color = FlameTerracotta,
                        sizeDp = 66,
                        tag = "btn_grab",
                        onClick = {
                            if (settings.hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.onActionInteract()
                        }
                    )
                }
            }

            // Collapsible In-Game Chat Drawer (Multiplayer)
            if (chatOpen && !hud.isSoloMode) {
                OvercookedPanel(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 48.dp)
                        .widthIn(max = 290.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Squad Chat", color = EspressoInk, style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { chatOpen = false }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = "Close chat", tint = EspressoInk)
                            }
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf("Order up!", "Chop!", "Stove!", "FIRE!").forEach { q ->
                                SuggestionChip(
                                    onClick = { viewModel.sendChat(q, callout = true) },
                                    label = { Text(q) }
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            messages.takeLast(4).forEach { m ->
                                Text(
                                    text = "${m.senderName}: ${m.text}",
                                    color = if (m.callout) FlameTerracotta else EspressoInk,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = chatDraft,
                                onValueChange = { if (it.length <= 160) chatDraft = it },
                                placeholder = { Text("Chat...") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    if (chatDraft.isNotBlank()) {
                                        viewModel.sendChat(chatDraft)
                                        chatDraft = ""
                                    }
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send", tint = FlameTerracotta)
                            }
                        }
                    }
                }
            }
        }

        // Non-blocking arcade kickoff flash
        AnimatedVisibility(
            visible = kickoffText != null && !guideOpen && !hud.shiftEnded,
            enter = fadeIn() + scaleIn(initialScale = 0.72f),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                color = FlameTerracotta,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(3.dp, SaffronGold),
                shadowElevation = 8.dp
            ) {
                Text(
                    text = kickoffText ?: "",
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp)
                )
            }
        }

        // 3. Overcooked-Style Map Intro / Recipe Guide Overlay
        if (guideOpen && guideInfo != null && !hud.shiftEnded) {
            OvercookedRecipeGuideOverlay(
                guide = guideInfo,
                isSoloMode = hud.isSoloMode,
                onDismiss = {
                    viewModel.markGuideSeen(guideInfo.level.id)
                    guideOpen = false
                }
            )
        }

        // 4. Pause Menu Overlay
        if (pauseOpen && !hud.shiftEnded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xAA000000))
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                OvercookedPanel(
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(hud.levelTitle, style = MaterialTheme.typography.headlineMedium, color = EspressoInk)
                        OvercookedTactileButton(
                            text = "Resume Cooking",
                            color = BasilGreen,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { pauseOpen = false }
                        )
                        OvercookedTactileButton(
                            text = "Kitchen Settings",
                            color = BerryChef,
                            tag = "pause_settings_button",
                            modifier = Modifier.fillMaxWidth(),
                            leadingContent = {
                                Icon(Icons.Filled.Settings, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            },
                            onClick = { settingsOpen = true }
                        )
                        if (guideInfo != null) {
                            OvercookedTactileButton(
                                text = "Recipe & Map Guide",
                                color = SkyChef,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    pauseOpen = false
                                    guideOpen = true
                                }
                            )
                        }
                        if (hud.isSoloMode) {
                            OvercookedTactileButton(
                                text = "Restart Kitchen",
                                color = SaffronGold,
                                textColor = EspressoInk,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    pauseOpen = false
                                    viewModel.currentSimulation?.level?.let { viewModel.startSoloLevel(it) }
                                }
                            )
                        }
                        OvercookedTactileButton(
                            text = if (hud.isSoloMode) "Exit to Campaign" else "Return to Lobby",
                            color = FlameTerracotta,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                pauseOpen = false
                                viewModel.exitGameToMenu()
                            }
                        )
                    }
                }
            }
        }

        if (settingsOpen && !hud.shiftEnded) {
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
                onPublishReleaseToFirebase = { viewModel.publishLatestGitHubToFirebase() },
                onDismiss = { settingsOpen = false }
            )
        }

        // 5. End-of-Shift Results Overlay
        if (hud.shiftEnded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xBC140B08)),
                contentAlignment = Alignment.Center
            ) {
                OvercookedPanel(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (hud.earnedStars > 0) "SERVICE COMPLETE!" else "TIME'S UP!",
                            style = MaterialTheme.typography.headlineLarge,
                            color = if (hud.earnedStars > 0) BasilGreen else FlameTerracotta
                        )
                        Text(hud.levelTitle, style = MaterialTheme.typography.titleMedium, color = EspressoInk)

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(3) { idx ->
                                val earned = idx < hud.earnedStars
                                val starScale by animateFloatAsState(
                                    targetValue = if (earned) 1.15f else 0.92f,
                                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                                    label = "starScale_$idx"
                                )
                                Icon(
                                    imageVector = if (earned) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                    contentDescription = null,
                                    tint = if (earned) SaffronGold else CocoaMuted,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .graphicsLayer {
                                            scaleX = starScale
                                            scaleY = starScale
                                        }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ResultStatTile("Score", "${hud.score}", FlameTerracotta, Modifier.weight(1f))
                            ResultStatTile("Served", "${hud.ordersServed}", BasilGreen, Modifier.weight(1f))
                            ResultStatTile("Speed Bonus", "+${hud.speedTipsEarned}", SaffronGold, Modifier.weight(1f))
                            ResultStatTile("Max Combo", "${hud.peakCombo}x", SkyChef, Modifier.weight(1f))
                            ResultStatTile("Missed/Burnt", "${hud.ordersFailed}/${hud.dishesBurnt}", CocoaMuted, Modifier.weight(1.1f))
                        }

                        val coinsEarned = lastShiftReward?.coinsEarned ?: hud.coinsPreview
                        val gemsEarned = lastShiftReward?.gemsEarned ?: 0
                        Surface(
                            color = Color(0xFFFFF1E0),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, SaffronGold),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.MonetizationOn, contentDescription = null, tint = SaffronGold, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "+$coinsEarned Coins",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = EspressoInk
                                )
                                if (gemsEarned > 0) {
                                    Spacer(modifier = Modifier.width(14.dp))
                                    Icon(Icons.Filled.Diamond, contentDescription = null, tint = SkyChef, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "+$gemsEarned Gems",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = SkyChef
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (hud.isSoloMode) {
                                val currentLvl = viewModel.currentSimulation?.level
                                val nextIdx = LevelCatalog.levels.indexOfFirst { it.id == currentLvl?.id } + 1
                                val nextLevel = LevelCatalog.levels.getOrNull(nextIdx)
                                OvercookedTactileButton(
                                    text = "Replay",
                                    color = SaffronGold,
                                    textColor = EspressoInk,
                                    modifier = Modifier.weight(1f),
                                    leadingContent = { Icon(Icons.Filled.Replay, contentDescription = null, tint = EspressoInk, modifier = Modifier.size(16.dp)) },
                                    onClick = { currentLvl?.let { viewModel.startSoloLevel(it) } }
                                )
                                if (nextLevel != null) {
                                    OvercookedTactileButton(
                                        text = "Next Kitchen",
                                        color = BasilGreen,
                                        modifier = Modifier.weight(1.2f),
                                        onClick = { viewModel.startSoloLevel(nextLevel) }
                                    )
                                }
                            } else if (activeRoom?.hostId == viewModel.currentUserId) {
                                OvercookedTactileButton(
                                    text = "Back to Lobby",
                                    color = BasilGreen,
                                    modifier = Modifier.weight(1f),
                                    onClick = { viewModel.hostReturnToLobby() }
                                )
                            }
                            OvercookedTactileButton(
                                text = "Exit",
                                color = FlameTerracotta,
                                modifier = Modifier.weight(0.8f),
                                onClick = { viewModel.exitGameToMenu() }
                            )
                        }
                    }
                }
            }
        if (p2pError != null) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { viewModel.dismissDirectP2PFailedDialog() },
                title = {
                    Text("Host Connection Interrupted", fontWeight = FontWeight.ExtraBold, color = EspressoInk)
                },
                text = {
                    Text(
                        text = "${p2pError}\n\nKitchen Chaos runs the game server directly on the host device over local Wi-Fi, UPnP Direct IP:Port, or Relay fallback when symmetric mobile carrier NAT blocks direct sockets. Tap Reconnect Now to re-establish the host link.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = EspressoInk
                    )
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { viewModel.retryDirectP2PConnection() }) {
                        Text("Reconnect Now", color = FlameTerracotta, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { viewModel.dismissDirectP2PFailedDialog() }) {
                        Text("Dismiss", color = CocoaMuted)
                    }
                }
            )
        }

        if (diagnosticsOpen && !hud.isSoloMode) {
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
}


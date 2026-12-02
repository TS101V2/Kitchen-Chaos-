package com.example.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.BackgroundMusicEngine
import com.example.audio.BgmTrack
import com.example.audio.SoundEffectsEngine
import com.example.audio.VoiceChatManager
import com.example.data.DevicePerformanceProfile
import com.example.data.GameSettings
import com.example.data.KitchenRepository
import com.example.data.QualityPreset
import com.example.data.ResolvedRenderProfile
import com.example.data.SettingsPreferences
import com.example.engine.KitchenSimulation
import com.example.model.AppReleaseConfig
import com.example.update.AppUpdaterRepository
import com.example.update.UpdateCheckState
import com.example.model.ChatMessage
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.ChefTrail
import com.example.model.DailyChallenge
import com.example.model.GameHudState
import com.example.model.LevelConfig
import com.example.model.LevelProgress
import com.example.model.MultiplayerRoom
import com.example.model.RoomPlayer
import com.example.model.ShiftRewardSummary
import com.example.model.UserProfile
import com.example.network.ConnectionDiagnostics
import com.example.network.DiscoveredKitchen
import com.example.network.HostEndpoint
import com.example.network.HybridHostNetworkAdapter
import com.example.network.JoinAckPacket
import com.example.network.JoinHelloPacket
import com.example.network.KeyframeRequestPacket
import com.example.network.KitchenHostService
import com.example.network.KitchenNetworkAdapter
import com.example.network.LobbyChatPacket
import com.example.network.LobbyCommandPacket
import com.example.network.LobbyStatePacket
import com.example.network.LoopbackTestNetworkAdapter
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
import com.example.network.RelayConfigParser
import com.example.network.ReliableGameEventPacket
import com.example.network.RoomPlayerSnapshot
import com.example.network.VoiceFramePacket
import com.example.network.WebRtcPacket
import com.example.network.WorldSnapshotPacket
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class AppScreen {
    MENU,
    CAMPAIGN,
    WARDROBE,
    MULTIPLAYER_HUB,
    LOBBY,
    GAME
}

enum class HostMode(val label: String, val subtitle: String) {
    HYBRID("Hybrid (Wi-Fi + Internet)", "Auto LAN + UPnP + Relay"),
    LAN_ONLY("Local Wi-Fi / Hotspot", "Instant offline LAN & Direct IP"),
    CLOUD_PUBLIC("Cloud Public Browser", "Listed globally via Firebase")
}

@OptIn(ExperimentalCoroutinesApi::class)
class KitchenViewModel(
    private val repository: KitchenRepository,
    val currentUserId: String,
    initialDisplayName: String,
    private val settingsPreferences: SettingsPreferences? = null,
    val deviceProfile: DevicePerformanceProfile = DevicePerformanceProfile(
        cpuCores = 4,
        memoryClassMb = 256,
        isLowRamDevice = false,
        isEmulatorOrWeakGpu = false,
        recommendedPreset = QualityPreset.HIGH
    ),
    private val updaterRepository: AppUpdaterRepository? = null,
    val networkAdapter: KitchenNetworkAdapter? = null,
    private val applicationContext: Context? = null
) : ViewModel() {

    val sfx = SoundEffectsEngine()
    val bgm = BackgroundMusicEngine()
    val voiceChat = VoiceChatManager()

    val canUseCloudRooms: Boolean
        get() = repository.isCloudAuthenticated()

    val relayConfigured: Boolean
        get() = RelayConfigParser.resolveRelayUrl().isNotBlank()

    val realNetworkAdapter: KitchenNetworkAdapter = networkAdapter
        ?: (applicationContext?.let { HybridHostNetworkAdapter(it, repository, viewModelScope) }
            ?: LoopbackTestNetworkAdapter(currentUserId))

    private val hybridAdapter: HybridHostNetworkAdapter?
        get() = realNetworkAdapter as? HybridHostNetworkAdapter

    val discoveredKitchens: StateFlow<List<DiscoveredKitchen>> =
        hybridAdapter?.discoveredKitchens ?: MutableStateFlow(emptyList())

    val hostedEndpoint: StateFlow<HostEndpoint?> =
        hybridAdapter?.hostedEndpoint ?: MutableStateFlow(null)

    private val _rawNetworkDiagnostics = MutableStateFlow(ConnectionDiagnostics())

    private val _directP2PFailedMessage = MutableStateFlow<String?>(null)
    val directP2PFailedMessage = _directP2PFailedMessage.asStateFlow()

    private val _currentScreen = MutableStateFlow(AppScreen.MENU)
    val currentScreen = _currentScreen.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _activeRoomCode = MutableStateFlow<String?>(null)
    val activeRoomCode = _activeRoomCode.asStateFlow()

    private val _hudState = MutableStateFlow(GameHudState())
    val hudState = _hudState.asStateFlow()

    private val _settingsState = MutableStateFlow(settingsPreferences?.load() ?: GameSettings())
    val settingsState = _settingsState.asStateFlow()

    private val _resolvedRenderProfile = MutableStateFlow(
        _settingsState.value.resolveRenderProfile(deviceProfile.recommendedPreset)
    )
    val resolvedRenderProfile = _resolvedRenderProfile.asStateFlow()

    private val _liveFps = MutableStateFlow(60)
    val liveFps = _liveFps.asStateFlow()

    private val _liveFrameMs = MutableStateFlow(16.6f)
    val liveFrameMs = _liveFrameMs.asStateFlow()

    private val _sfxMuted = MutableStateFlow(_settingsState.value.sfxMuted)
    val sfxMuted = _sfxMuted.asStateFlow()

    private val _bgmMuted = MutableStateFlow(_settingsState.value.bgmMuted)
    val bgmMuted = _bgmMuted.asStateFlow()

    private val _lastShiftReward = MutableStateFlow<ShiftRewardSummary?>(null)
    val lastShiftReward = _lastShiftReward.asStateFlow()

    private val _updateState = MutableStateFlow<UpdateCheckState>(UpdateCheckState.Idle)
    val updateState = _updateState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog = _showUpdateDialog.asStateFlow()

    private val _publishingRelease = MutableStateFlow(false)
    val publishingRelease = _publishingRelease.asStateFlow()

    val canPublishRelease: Boolean
        get() = updaterRepository?.isCurrentUserAdmin() == true

    @Volatile
    var currentSimulation: KitchenSimulation? = null
        private set

    private var hudEmitAccum = 0f
    private var lastHudSecond = -1
    private var lastHudScore = -1
    private var lastHudOrderCount = -1
    private var lastHudServed = -1
    private var lastHudFires = -1
    private var lastHudTargetX = Int.MIN_VALUE
    private var lastHudTargetZ = Int.MIN_VALUE
    private var lastHudHolding = ""
    private var lastHudChefIndex = -1
    private var lastHudShiftEnded = false
    private var lastHudPrepPaused = false

    @Volatile var joyX: Float = 0f
    @Volatile var joyY: Float = 0f
    @Volatile var chopHeld: Boolean = false
    @Volatile var gameplayPaused: Boolean = false

    private val seenGuideLevels = mutableSetOf<String>()
    private var localInputSeq = 0L
    private var localActionSeq = 0L
    private var lastSyncedMemberUids: List<String> = emptyList()
    private var netSyncJob: Job? = null
    private var heartbeatJob: Job? = null
    private var p2pSessionRoomCode: String? = null
    private var p2pSessionHostId: String? = null
    private var observedActiveRoomCode: String? = null
    private var resultSavedForMatch = false

    private val _hybridRoom = MutableStateFlow<MultiplayerRoom?>(null)
    private val _hybridPlayers = MutableStateFlow<List<RoomPlayer>>(emptyList())
    private val _hybridChat = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val hybridPeerHelloMap = mutableMapOf<String, JoinHelloPacket>()
    private var currentRoomUsesCloud = false
    private var currentHostMode = HostMode.HYBRID
    private var lastDirectTargets: List<Pair<String, Int>> = emptyList()
    private var lastRelayUrl: String = ""
    private var lastUseWebRtcFallback: Boolean = false
    @Volatile private var lastSnapshotAppliedAtMs: Long = 0L

    val networkDiagnostics: StateFlow<ConnectionDiagnostics> = combine(
        _rawNetworkDiagnostics,
        voiceChat.voiceDiagnostics,
        _activeRoomCode
    ) { diag, voiceSummary, code ->
        val snapTick = currentSimulation?.lastAppliedSnapshotTick ?: 0L
        diag.copy(
            roomCode = diag.roomCode.ifBlank { code ?: "" },
            localUid = diag.localUid.ifBlank { currentUserId },
            voiceState = voiceSummary,
            lastSnapshotTick = maxOf(diag.lastSnapshotTick, snapTick)
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), ConnectionDiagnostics())

    init {
        applicationContext?.let { voiceChat.bindContext(it) }
        applySettingsToEngines(_settingsState.value)
        bgm.setTrack(BgmTrack.MENU)
        viewModelScope.launch {
            repository.ensureUserProfile(initialDisplayName).onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Failed to load chef profile"
            }
        }
        viewModelScope.launch {
            _activeRoomCode.collect { code ->
                heartbeatJob?.cancel()
                heartbeatJob = null
                if (code != null && currentRoomUsesCloud && canUseCloudRooms) {
                    heartbeatJob = viewModelScope.launch {
                        repository.sendHeartbeat(code)
                        while (isActive) {
                            delay(12000L)
                            repository.sendHeartbeat(code).onFailure { err ->
                                Log.w(TAG, "Heartbeat error", err)
                            }
                        }
                    }
                }
            }
        }
        val updater = updaterRepository
        if (updater != null) {
            viewModelScope.launch {
                if (_settingsState.value.autoCheckUpdates) {
                    checkForUpdates(manual = false)
                }
            }
            viewModelScope.launch {
                updater.observeFirebaseRelease().collect { fbConfig ->
                    if (fbConfig != null && _settingsState.value.autoCheckUpdates) {
                        checkForUpdates(manual = false, firebaseOverride = fbConfig)
                    }
                }
            }
        }
    }

    val profileState: StateFlow<UiState<UserProfile?>> = repository.observeUserProfile(currentUserId)
        .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Profile observe error", root)
            emit(UiState.Error(root.message ?: "Failed to load chef profile"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val levelProgressMap: StateFlow<Map<String, LevelProgress>> = repository.observeLevelProgress(currentUserId)
        .map { list -> list.associateBy { it.levelId } }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            Log.w(TAG, "Progress observe error", fsErr ?: error)
            emit(emptyMap())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyMap())

    val publicRoomsState: StateFlow<UiState<List<MultiplayerRoom>>> = repository.observePublicWaitingRooms(currentUserId)
        .map<List<MultiplayerRoom>, UiState<List<MultiplayerRoom>>> { UiState.Success(it) }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w(TAG, "Public rooms error", root)
            emit(UiState.Error(root.message ?: "Unable to fetch live kitchens"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    private val firestoreRoomFlow: Flow<MultiplayerRoom?> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null || !canUseCloudRooms) flowOf(null)
            else repository.observeRoom(code).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(null)
            }
        }

    val activeRoom: StateFlow<MultiplayerRoom?> = combine(
        _activeRoomCode,
        _hybridRoom,
        firestoreRoomFlow
    ) { code, hybrid, fs ->
        if (code == null) null
        else when {
            hybrid != null && hybrid.roomCode == code -> {
                if (currentRoomUsesCloud && fs != null && fs.roomCode == code) {
                    val mergedStatus = if (fs.status == "playing" && hybrid.status == "waiting") "playing" else hybrid.status
                    val mergedMembers = (hybrid.memberUids + fs.memberUids).distinct()
                    hybrid.copy(
                        status = mergedStatus,
                        memberUids = mergedMembers,
                        playerCount = maxOf(hybrid.playerCount, mergedMembers.size.toLong())
                    )
                } else hybrid
            }
            currentRoomUsesCloud && fs != null && fs.roomCode == code -> fs
            else -> null
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val firestorePlayersFlow: Flow<List<RoomPlayer>> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null || !canUseCloudRooms) flowOf(emptyList())
            else repository.observeRoomPlayers(code, currentUserId).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(emptyList())
            }
        }

    val roomPlayers: StateFlow<List<RoomPlayer>> = combine(
        _activeRoomCode,
        _hybridPlayers,
        firestorePlayersFlow
    ) { code, hybrid, fs ->
        if (code == null) emptyList()
        else if (!currentRoomUsesCloud || fs.isEmpty()) hybrid.sortedBy { it.colorIndex }
        else {
            val byId = LinkedHashMap<String, RoomPlayer>()
            for (p in fs) byId[p.userId] = p
            for (p in hybrid) byId[p.userId] = p
            byId.values.sortedBy { it.colorIndex }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val firestoreChatFlow: Flow<List<ChatMessage>> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null || !canUseCloudRooms) flowOf(emptyList())
            else repository.observeChatMessages(code, currentUserId).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(emptyList())
            }
        }

    val chatMessages: StateFlow<List<ChatMessage>> = combine(
        _activeRoomCode,
        _hybridChat,
        firestoreChatFlow
    ) { code, hybrid, fs ->
        if (code == null) emptyList()
        else if (!currentRoomUsesCloud || fs.isEmpty()) hybrid
        else (fs + hybrid).distinctBy { it.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    init {
        // React to room membership, P2P/Socket session lifetime, and status transitions automatically
        viewModelScope.launch {
            activeRoom.collect { room ->
                val expectedCode = _activeRoomCode.value
                if (room == null) {
                    if (expectedCode != null && observedActiveRoomCode == expectedCode) {
                        leaveRoomLocalCleanup()
                        _statusMessage.value = "Kitchen room was closed or no longer exists."
                    }
                    return@collect
                }
                observedActiveRoomCode = room.roomCode
                ensureRoomP2pConnected(room, forceRestart = false)

                if (currentRoomUsesCloud && canUseCloudRooms && room.memberUids != lastSyncedMemberUids && currentUserId in room.memberUids) {
                    lastSyncedMemberUids = room.memberUids
                    repository.syncPlayerMembership(room.roomCode, room.memberUids)
                    if (room.hostId == currentUserId) {
                        repository.updateLobbyConfig(
                            roomCode = room.roomCode,
                            worldIndex = room.worldIndex.toInt(),
                            levelIndex = room.levelIndex.toInt(),
                            memberUids = room.memberUids
                        )
                    }
                }

                if (room.status == "playing" && _currentScreen.value == AppScreen.LOBBY) {
                    startOnlineKitchenSession(room)
                } else if (room.status == "waiting" && _currentScreen.value == AppScreen.GAME && currentSimulation?.isSoloMode == false) {
                    stopSimulationAndSync()
                    bgm.setTrack(BgmTrack.LOBBY)
                    _currentScreen.value = AppScreen.LOBBY
                } else if (room.status == "finished" && _activeRoomCode.value == room.roomCode) {
                    leaveRoomLocalCleanup()
                    _statusMessage.value = "Host closed the kitchen room."
                }
            }
        }

        // Synchronize live cosmetics & host notification counts from room roster metadata
        viewModelScope.launch {
            roomPlayers.collect { players ->
                val sim = currentSimulation
                if (sim != null && !sim.isSoloMode && players.isNotEmpty()) {
                    sim.enqueueRosterSync(players, ChefTrail.fromId(currentProfile().equippedTrailId))
                }
                val r = activeRoom.value
                if (r != null && r.hostId == currentUserId && p2pSessionRoomCode == r.roomCode) {
                    applicationContext?.let { ctx ->
                        KitchenHostService.start(
                            ctx,
                            r.roomCode,
                            players.size.coerceAtLeast(1),
                            hostedEndpoint.value?.shareAddress()
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            hostedEndpoint.collect { ep ->
                val r = activeRoom.value
                if (ep != null && r != null && r.hostId == currentUserId && r.roomCode == ep.roomCode) {
                    applicationContext?.let { ctx ->
                        KitchenHostService.start(
                            ctx,
                            r.roomCode,
                            roomPlayers.value.size.coerceAtLeast(1),
                            ep.shareAddress()
                        )
                    }
                }
            }
        }
    }

    private fun bgmForScreen(screen: AppScreen): BgmTrack = when (screen) {
        AppScreen.MENU, AppScreen.CAMPAIGN -> BgmTrack.MENU
        AppScreen.WARDROBE -> BgmTrack.WARDROBE
        AppScreen.MULTIPLAYER_HUB, AppScreen.LOBBY -> BgmTrack.LOBBY
        AppScreen.GAME -> BgmTrack.MENU
    }

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
        if (screen != AppScreen.GAME) {
            bgm.setTrack(bgmForScreen(screen))
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun playUiClick() {
        sfx.playUiClick()
    }

    fun updateSettings(next: GameSettings) {
        val clamped = next.clamped()
        _settingsState.value = clamped
        _sfxMuted.value = clamped.sfxMuted || clamped.muteAll
        _bgmMuted.value = clamped.bgmMuted || clamped.muteAll
        applySettingsToEngines(clamped)
        settingsPreferences?.save(clamped)
    }

    fun applyQualityPreset(preset: QualityPreset) {
        updateSettings(_settingsState.value.withQualityPreset(preset, deviceProfile.recommendedPreset))
    }

    fun applyRecommendedPreset() {
        updateSettings(
            _settingsState.value.withQualityPreset(QualityPreset.AUTO, deviceProfile.recommendedPreset)
                .copy(lowEndDeviceMode = deviceProfile.recommendedPreset == QualityPreset.LOW)
        )
    }

    fun resetSettingsToDefaults() {
        updateSettings(GameSettings().withQualityPreset(QualityPreset.AUTO, deviceProfile.recommendedPreset))
    }

    fun playAudioTestMix() {
        sfx.playTestMix()
    }

    fun updateLiveFpsTelemetry(fps: Int, frameMs: Float) {
        if (_liveFps.value != fps) _liveFps.value = fps
        if (kotlin.math.abs(_liveFrameMs.value - frameMs) > 0.3f) _liveFrameMs.value = frameMs
    }

    fun checkForUpdates(manual: Boolean = true, firebaseOverride: AppReleaseConfig? = null) {
        val updater = updaterRepository ?: return
        viewModelScope.launch {
            if (manual || _updateState.value !is UpdateCheckState.UpdateAvailable) {
                _updateState.value = UpdateCheckState.Checking
            }
            updater.checkForUpdates(firebaseOverride).fold(
                onSuccess = { info ->
                    if (info.isUpdateAvailable) {
                        _updateState.value = UpdateCheckState.UpdateAvailable(info)
                        val skipped = _settingsState.value.skippedUpdateTag == info.releaseTag
                        if (manual || info.isMandatory || !skipped) {
                            _showUpdateDialog.value = true
                        }
                    } else {
                        _updateState.value = UpdateCheckState.UpToDate(
                            checkedAtMs = System.currentTimeMillis(),
                            latestVersionName = info.latestVersionName,
                            sourceLabel = info.source.label
                        )
                        if (manual) {
                            _statusMessage.value = "Kitchen Chaos is up to date (v${info.currentVersionName})."
                        }
                    }
                },
                onFailure = { err ->
                    val msg = err.localizedMessage ?: "Unable to check for updates"
                    _updateState.value = UpdateCheckState.Error(msg)
                    if (manual) {
                        _statusMessage.value = msg
                    }
                }
            )
        }
    }

    fun openUpdateDialog() {
        if (_updateState.value is UpdateCheckState.UpdateAvailable) {
            _showUpdateDialog.value = true
        }
    }

    fun dismissUpdateDialog() {
        val current = _updateState.value
        if (current is UpdateCheckState.UpdateAvailable && current.info.isMandatory) return
        _showUpdateDialog.value = false
    }

    fun skipUpdateVersion(tag: String) {
        updateSettings(_settingsState.value.copy(skippedUpdateTag = tag))
        _showUpdateDialog.value = false
        _statusMessage.value = "Skipped update $tag."
    }

    fun launchUpdateDownload(context: Context) {
        val current = _updateState.value as? UpdateCheckState.UpdateAvailable ?: return
        val opened = updaterRepository?.openUpdateUrl(context, current.info.downloadUrl) ?: false
        if (!opened) {
            _statusMessage.value = "No browser app available to open GitHub release link."
        }
    }

    fun openReleaseNotesPage(context: Context) {
        val current = _updateState.value as? UpdateCheckState.UpdateAvailable ?: return
        val opened = updaterRepository?.openUpdateUrl(context, current.info.releasePageUrl) ?: false
        if (!opened) {
            _statusMessage.value = "No browser app available to open GitHub release notes."
        }
    }

    fun publishLatestGitHubToFirebase() {
        val updater = updaterRepository ?: return
        if (_publishingRelease.value) return
        viewModelScope.launch {
            _publishingRelease.value = true
            updater.publishGitHubReleaseToFirebase().fold(
                onSuccess = { published ->
                    _statusMessage.value = "Synced ${published.releaseTag} to Firebase!"
                    checkForUpdates(manual = false, firebaseOverride = published)
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to sync release to Firebase."
                }
            )
            _publishingRelease.value = false
        }
    }

    private fun applySettingsToEngines(settings: GameSettings) {
        val resolved = settings.resolveRenderProfile(deviceProfile.recommendedPreset)
        _resolvedRenderProfile.value = resolved

        sfx.masterVolume = settings.effectiveSfxVolume()
        sfx.muted = settings.muteAll || settings.sfxMuted
        sfx.uiVolume = settings.effectiveUiVolume()
        sfx.uiMuted = settings.muteAll || settings.uiMuted
        sfx.ambientVolume = settings.effectiveAmbientVolume()
        sfx.ambientMuted = settings.muteAll || settings.ambientMuted

        bgm.masterVolume = settings.effectiveBgmVolume()
        bgm.muted = settings.muteAll || settings.bgmMuted

        voiceChat.setVoiceVolume(settings.effectiveVoiceVolume())
        voiceChat.setSpeakerMuted(settings.muteAll || settings.voiceMuted)

        currentSimulation?.let { sim ->
            sim.cameraShakeEnabled = settings.cameraShakeEnabled
            sim.autoAssistEnabled = settings.sousChefAutoAssist
            sim.particleQuality = resolved.particleQuality
        }
    }

    fun toggleSfxMute() {
        val next = !_settingsState.value.sfxMuted
        updateSettings(_settingsState.value.copy(sfxMuted = next))
    }

    fun toggleBgmMute() {
        val next = !_settingsState.value.bgmMuted
        updateSettings(_settingsState.value.copy(bgmMuted = next))
    }

    fun equipChefLoadout(
        skinId: String,
        outfitId: String,
        trailId: String,
        displayName: String,
        exitAfterSave: Boolean = true
    ) {
        viewModelScope.launch {
            _busy.value = true
            repository.equipCosmetics(skinId, outfitId, trailId, displayName).fold(
                onSuccess = {
                    sfx.playCoin()
                    _statusMessage.value = "Chef style saved!"
                    if (exitAfterSave) {
                        _currentScreen.value = AppScreen.MENU
                        bgm.setTrack(BgmTrack.MENU)
                    }
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to save chef style"
                }
            )
            _busy.value = false
        }
    }

    fun purchaseAndEquipCosmetic(
        cosmeticId: String,
        coinCost: Int,
        gemCost: Int,
        category: String,
        displayName: String
    ) {
        val prof = currentProfile()
        viewModelScope.launch {
            _busy.value = true
            repository.purchaseCosmetic(cosmeticId, coinCost, gemCost, prof).fold(
                onSuccess = {
                    val nextSkin = if (category == "skin") cosmeticId else prof.chefSkinId
                    val nextOutfit = if (category == "outfit") cosmeticId else prof.equippedOutfitId
                    val nextTrail = if (category == "trail") cosmeticId else prof.equippedTrailId
                    repository.equipCosmetics(nextSkin, nextOutfit, nextTrail, displayName.ifBlank { prof.displayName })
                    sfx.playCoin()
                    _statusMessage.value = "Unlocked & equipped!"
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Purchase failed"
                }
            )
            _busy.value = false
        }
    }

    fun claimDailyChallenge(challenge: DailyChallenge) {
        val prof = currentProfile()
        val progress = if (challenge.isOrdersChallenge) prof.dailyOrdersProgress else prof.dailyShiftsProgress
        if (progress < challenge.targetCount) {
            _statusMessage.value = "Keep cooking! ${progress}/${challenge.targetCount} complete."
            return
        }
        viewModelScope.launch {
            _busy.value = true
            repository.claimDailyChallenge(challenge.id, challenge.rewardCoins, challenge.rewardGems, prof).fold(
                onSuccess = {
                    sfx.playCoin()
                    _statusMessage.value = "Claimed +${challenge.rewardCoins} Coins & +${challenge.rewardGems} Gems!"
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to claim quest"
                }
            )
            _busy.value = false
        }
    }

    fun currentProfile(): UserProfile {
        return (profileState.value as? UiState.Success)?.data
            ?: UserProfile(userId = currentUserId, displayName = "Chef")
    }

    // ------------------------------------------------------------------------
    // SOLO CAMPAIGN SESSION
    // ------------------------------------------------------------------------

    fun shouldAutoShowGuide(level: LevelConfig): Boolean =
        _settingsState.value.tutorialHintsEnabled && level.id !in seenGuideLevels

    fun markGuideSeen(levelId: String) {
        seenGuideLevels.add(levelId)
    }

    fun startSoloLevel(level: LevelConfig) {
        val prof = currentProfile()
        resultSavedForMatch = false
        gameplayPaused = false
        _lastShiftReward.value = null
        val resolved = _resolvedRenderProfile.value
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = currentUserId,
            sfx = sfx
        ).apply {
            cameraShakeEnabled = _settingsState.value.cameraShakeEnabled
            autoAssistEnabled = _settingsState.value.sousChefAutoAssist
            particleQuality = resolved.particleQuality
        }
        sim.initSoloChefs(
            playerName = prof.displayName,
            skin = ChefSkin.fromId(prof.chefSkinId),
            outfit = ChefOutfit.fromId(prof.equippedOutfitId),
            trail = ChefTrail.fromId(prof.equippedTrailId)
        )
        currentSimulation = sim
        resetHudTracker()
        _hudState.value = sim.buildHudState()
        _currentScreen.value = AppScreen.GAME
        bgm.setTrack(
            if (sim.prepTimerPaused) BgmTrack.PREP_CALM else BgmTrack.forWorldTheme(level.worldTheme),
            isHurryUp = false
        )
    }

    private fun resetHudTracker() {
        hudEmitAccum = 0f
        lastHudSecond = -1
        lastHudScore = -1
        lastHudOrderCount = -1
        lastHudServed = -1
        lastHudFires = -1
        lastHudTargetX = Int.MIN_VALUE
        lastHudTargetZ = Int.MIN_VALUE
        lastHudHolding = ""
        lastHudChefIndex = -1
        lastHudShiftEnded = false
        lastHudPrepPaused = false
    }

    // ------------------------------------------------------------------------
    // ONLINE MULTIPLAYER HOST / CONNECT / LOBBY / CHAT / VOICE
    // ------------------------------------------------------------------------

    fun startLanDiscovery() {
        hybridAdapter?.startLanDiscovery()
    }

    fun stopLanDiscovery() {
        hybridAdapter?.stopLanDiscovery()
    }

    private fun generateLocalRoomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }

    private fun currentLobbyStatePacket(room: MultiplayerRoom, players: List<RoomPlayer>): LobbyStatePacket {
        return LobbyStatePacket(
            roomCode = room.roomCode,
            roomName = room.roomName,
            hostId = room.hostId,
            hostName = room.hostName,
            worldIndex = room.worldIndex.toInt(),
            levelIndex = room.levelIndex.toInt(),
            status = room.status,
            maxPlayers = room.maxPlayers.toInt(),
            players = players.map { p ->
                RoomPlayerSnapshot(
                    userId = p.userId,
                    displayName = p.displayName,
                    chefSkinId = p.chefSkinId,
                    equippedOutfitId = p.equippedOutfitId,
                    colorIndex = p.colorIndex.toInt(),
                    ready = p.ready
                )
            },
            endpoint = hostedEndpoint.value
        )
    }

    private fun broadcastHostLobbyState() {
        val room = _hybridRoom.value ?: return
        if (room.hostId != currentUserId) return
        val players = _hybridPlayers.value
        hybridAdapter?.updateHostedLobbyMetadata(
            roomName = room.roomName,
            worldIndex = room.worldIndex.toInt(),
            levelIndex = room.levelIndex.toInt(),
            playerCount = players.size.coerceAtLeast(1),
            status = room.status
        )
        realNetworkAdapter.broadcastReliableToClients(currentLobbyStatePacket(room, players).toJson())
    }

    fun hostNewRoom(
        roomName: String,
        worldIndex: Int,
        levelIndex: Int,
        publicRoom: Boolean,
        maxPlayers: Int,
        hostMode: HostMode = if (publicRoom && canUseCloudRooms) HostMode.CLOUD_PUBLIC else HostMode.HYBRID
    ) {
        val prof = currentProfile()
        val safeRoomName = roomName.trim().take(50).ifBlank { "${prof.displayName}'s Kitchen" }
        val safeMax = maxPlayers.coerceIn(2, 4)
        val safeWorld = worldIndex.coerceIn(0, 5)
        val safeLevel = levelIndex.coerceIn(0, 3)

        if (hostMode == HostMode.CLOUD_PUBLIC && !canUseCloudRooms) {
            _statusMessage.value = "Sign in with Google for Cloud Public listing, or host in Hybrid / Local Wi-Fi mode."
            return
        }

        viewModelScope.launch {
            _busy.value = true
            hybridPeerHelloMap.clear()
            _hybridChat.value = emptyList()
            currentHostMode = hostMode

            val shouldUseCloud = (hostMode == HostMode.CLOUD_PUBLIC || (hostMode == HostMode.HYBRID && publicRoom)) && canUseCloudRooms
            val code: String
            if (shouldUseCloud) {
                val cloudRes = repository.hostRoom(
                    roomName = safeRoomName,
                    hostName = prof.displayName,
                    chefSkinId = prof.chefSkinId,
                    equippedOutfitId = prof.equippedOutfitId,
                    worldIndex = safeWorld,
                    levelIndex = safeLevel,
                    publicRoom = publicRoom,
                    maxPlayers = safeMax
                )
                if (cloudRes.isFailure) {
                    if (hostMode == HostMode.CLOUD_PUBLIC) {
                        _busy.value = false
                        _statusMessage.value = cloudRes.exceptionOrNull()?.localizedMessage ?: "Failed to create cloud room"
                        return@launch
                    }
                    // Hybrid mode smoothly falls back to instant local/direct/relay hosting
                    currentRoomUsesCloud = false
                    code = generateLocalRoomCode()
                } else {
                    currentRoomUsesCloud = true
                    code = cloudRes.getOrThrow()
                }
            } else {
                currentRoomUsesCloud = false
                code = generateLocalRoomCode()
            }

            val hostPlayer = RoomPlayer(
                id = currentUserId,
                userId = currentUserId,
                displayName = prof.displayName,
                chefSkinId = prof.chefSkinId,
                equippedOutfitId = prof.equippedOutfitId,
                colorIndex = 0L,
                ready = true,
                memberUids = listOf(currentUserId)
            )
            val hostRoom = MultiplayerRoom(
                id = code,
                roomCode = code,
                hostId = currentUserId,
                hostName = prof.displayName,
                roomName = safeRoomName,
                worldIndex = safeWorld.toLong(),
                levelIndex = safeLevel.toLong(),
                status = "waiting",
                publicRoom = shouldUseCloud && publicRoom,
                maxPlayers = safeMax.toLong(),
                memberUids = listOf(currentUserId),
                playerCount = 1L
            )

            _hybridPlayers.value = listOf(hostPlayer)
            _hybridRoom.value = hostRoom
            lastSyncedMemberUids = listOf(currentUserId)
            lastDirectTargets = emptyList()
            lastRelayUrl = if (hostMode == HostMode.LAN_ONLY) "" else RelayConfigParser.resolveRelayUrl()
            lastUseWebRtcFallback = currentRoomUsesCloud

            hybridAdapter?.configureHostRoom(
                roomName = safeRoomName,
                hostDisplayName = prof.displayName,
                worldIndex = safeWorld,
                levelIndex = safeLevel,
                maxPlayers = safeMax,
                onHandshakeHello = { hello, colorSlot ->
                    val curRoom = _hybridRoom.value
                    val curPlayers = _hybridPlayers.value
                    when {
                        curRoom == null -> JoinAckPacket(accepted = false, reason = "Room closed")
                        curPlayers.none { it.userId == hello.userId } && curPlayers.size >= curRoom.maxPlayers.toInt() ->
                            JoinAckPacket(accepted = false, reason = "Kitchen is full")
                        else -> {
                            hybridPeerHelloMap[hello.userId] = hello
                            JoinAckPacket(accepted = true, assignedColorIndex = colorSlot)
                        }
                    }
                },
                onPeerHello = { hello, _ ->
                    upsertHybridPeerFromHello(hello)
                }
            )

            observedActiveRoomCode = code
            _activeRoomCode.value = code
            _currentScreen.value = AppScreen.LOBBY
            bgm.setTrack(BgmTrack.LOBBY)
            _busy.value = false
        }
    }

    private fun upsertHybridPeerFromHello(hello: JoinHelloPacket, preferredSlot: Int? = null) {
        val room = _hybridRoom.value ?: return
        if (room.hostId != currentUserId || hello.userId == currentUserId) return
        hybridPeerHelloMap[hello.userId] = hello
        val currentList = _hybridPlayers.value.toMutableList()
        val existingIdx = currentList.indexOfFirst { it.userId == hello.userId }
        val usedSlots = currentList.filter { it.userId != hello.userId }.map { it.colorIndex.toInt() }.toSet()
        val assignedSlot = preferredSlot ?: (1..3).firstOrNull { it !in usedSlots } ?: currentList.size.coerceIn(1, 3)

        val player = if (existingIdx >= 0) {
            currentList[existingIdx].copy(
                displayName = hello.displayName.ifBlank { currentList[existingIdx].displayName },
                chefSkinId = hello.chefSkinId.ifBlank { currentList[existingIdx].chefSkinId },
                equippedOutfitId = hello.equippedOutfitId.ifBlank { currentList[existingIdx].equippedOutfitId }
            )
        } else {
            RoomPlayer(
                id = hello.userId,
                userId = hello.userId,
                displayName = hello.displayName.ifBlank { "Chef" },
                chefSkinId = hello.chefSkinId.ifBlank { "classic_toque" },
                equippedOutfitId = hello.equippedOutfitId.ifBlank { "classic_apron" },
                colorIndex = assignedSlot.toLong(),
                ready = false
            )
        }

        if (existingIdx >= 0) currentList[existingIdx] = player else currentList.add(player)
        val sorted = currentList.sortedBy { it.colorIndex }
        val memberUids = sorted.map { it.userId }.distinct()
        val finalPlayers = sorted.map { it.copy(memberUids = memberUids) }
        _hybridPlayers.value = finalPlayers
        _hybridRoom.value = room.copy(
            memberUids = memberUids,
            playerCount = finalPlayers.size.toLong()
        )
        broadcastHostLobbyState()
    }

    fun joinDiscoveredKitchen(discovered: DiscoveredKitchen) {
        val ep = discovered.endpoint
        connectGuestHybrid(
            provisionalCode = ep.roomCode,
            wireRoomCode = ep.roomCode,
            hostUid = ep.hostUid,
            roomName = ep.roomName,
            hostName = ep.hostName,
            worldIndex = ep.worldIndex,
            levelIndex = ep.levelIndex,
            maxPlayers = ep.maxPlayers,
            directTargets = ep.directTargets(),
            relayUrl = ep.relayUrl.ifBlank { RelayConfigParser.resolveRelayUrl() },
            useCloud = false
        )
    }

    fun joinRoomByCode(code: String) {
        joinRoomByCodeOrAddress(code)
    }

    fun joinRoomByCodeOrAddress(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) {
            _statusMessage.value = "Enter a Room Code, Host IP:Port, or Invite Link."
            return
        }

        val directAddr = HybridHostNetworkAdapter.parseDirectAddress(trimmed)
        val inviteCode = if (trimmed.startsWith("kitchenchaos://", ignoreCase = true)) {
            val query = trimmed.substringAfter('?', "")
            query.split('&').mapNotNull { part ->
                val kv = part.split('=', limit = 2)
                if (kv.size == 2 && kv[0].equals("code", ignoreCase = true)) kv[1].uppercase() else null
            }.firstOrNull().orEmpty()
        } else ""

        val cleanedCode = if (directAddr == null) {
            trimmed.uppercase().replace(Regex("[^A-Z0-9]"), "")
        } else inviteCode

        // 1. Check nearby LAN / Hotspot discovered rooms first (instant zero-internet connect)
        val lanMatch = discoveredKitchens.value.firstOrNull { d ->
            (cleanedCode.isNotBlank() && d.endpoint.roomCode.equals(cleanedCode, ignoreCase = true)) ||
                (directAddr != null && directAddr in d.endpoint.directTargets())
        }
        if (lanMatch != null && directAddr == null) {
            joinDiscoveredKitchen(lanMatch)
            return
        }

        // 2. Direct IP:Port or kitchenchaos:// invite link
        if (directAddr != null) {
            val targets = buildList {
                add(directAddr)
                lanMatch?.endpoint?.directTargets()?.forEach { t -> if (t != directAddr) add(t) }
            }
            connectGuestHybrid(
                provisionalCode = cleanedCode.ifBlank { "DIRECT" },
                wireRoomCode = cleanedCode,
                hostUid = lanMatch?.endpoint?.hostUid ?: "",
                roomName = lanMatch?.endpoint?.roomName ?: "Direct Kitchen (${directAddr.first})",
                hostName = lanMatch?.endpoint?.hostName ?: "Host",
                worldIndex = lanMatch?.endpoint?.worldIndex ?: 0,
                levelIndex = lanMatch?.endpoint?.levelIndex ?: 0,
                maxPlayers = lanMatch?.endpoint?.maxPlayers ?: 4,
                directTargets = targets,
                relayUrl = RelayConfigParser.resolveRelayUrl(),
                useCloud = false
            )
            return
        }

        if (cleanedCode.length < 4 || cleanedCode.length > 12) {
            _statusMessage.value = "Enter a 6-character code or Host IP:Port (e.g. 192.168.1.42:41234)."
            return
        }

        val prof = currentProfile()
        viewModelScope.launch {
            _busy.value = true
            // 3. Try Firestore Cloud lookup when signed in
            if (canUseCloudRooms) {
                val res = repository.joinRoom(
                    rawCode = cleanedCode,
                    playerName = prof.displayName,
                    chefSkinId = prof.chefSkinId,
                    equippedOutfitId = prof.equippedOutfitId
                )
                if (res.isSuccess) {
                    val code = res.getOrThrow()
                    currentRoomUsesCloud = true
                    _hybridRoom.value = null
                    _hybridPlayers.value = emptyList()
                    _hybridChat.value = emptyList()
                    lastDirectTargets = emptyList()
                    lastRelayUrl = RelayConfigParser.resolveRelayUrl()
                    lastUseWebRtcFallback = true
                    val hello = JoinHelloPacket(
                        userId = currentUserId,
                        displayName = prof.displayName,
                        chefSkinId = prof.chefSkinId,
                        equippedOutfitId = prof.equippedOutfitId,
                        trailId = prof.equippedTrailId,
                        roomCode = code
                    )
                    hybridAdapter?.configureGuestJoin(
                        hello = hello,
                        directTargets = emptyList(),
                        relayUrl = lastRelayUrl,
                        useWebRtcFallback = true
                    )
                    observedActiveRoomCode = code
                    _activeRoomCode.value = code
                    _currentScreen.value = AppScreen.LOBBY
                    bgm.setTrack(BgmTrack.LOBBY)
                    _busy.value = false
                    return@launch
                } else if (!relayConfigured) {
                    _busy.value = false
                    _statusMessage.value = res.exceptionOrNull()?.localizedMessage ?: "Could not connect to room"
                    return@launch
                }
            }

            // 4. Relay-only code join (works across separate ISPs without Google Sign-In)
            if (relayConfigured) {
                _busy.value = false
                connectGuestHybrid(
                    provisionalCode = cleanedCode,
                    wireRoomCode = cleanedCode,
                    hostUid = "",
                    roomName = "Kitchen $cleanedCode",
                    hostName = "Host",
                    worldIndex = 0,
                    levelIndex = 0,
                    maxPlayers = 4,
                    directTargets = emptyList(),
                    relayUrl = RelayConfigParser.resolveRelayUrl(),
                    useCloud = false
                )
            } else {
                _busy.value = false
                _statusMessage.value = "Room '$cleanedCode' wasn't found on Wi-Fi. Enter Host IP:Port (or configure Relay / Sign in for internet rooms)."
            }
        }
    }

    private fun connectGuestHybrid(
        provisionalCode: String,
        wireRoomCode: String,
        hostUid: String,
        roomName: String,
        hostName: String,
        worldIndex: Int,
        levelIndex: Int,
        maxPlayers: Int,
        directTargets: List<Pair<String, Int>>,
        relayUrl: String,
        useCloud: Boolean
    ) {
        val prof = currentProfile()
        currentRoomUsesCloud = useCloud
        lastDirectTargets = directTargets
        lastRelayUrl = relayUrl
        lastUseWebRtcFallback = useCloud

        val hello = JoinHelloPacket(
            userId = currentUserId,
            displayName = prof.displayName,
            chefSkinId = prof.chefSkinId,
            equippedOutfitId = prof.equippedOutfitId,
            trailId = prof.equippedTrailId,
            roomCode = wireRoomCode
        )
        hybridAdapter?.configureGuestJoin(
            hello = hello,
            directTargets = directTargets,
            relayUrl = relayUrl,
            useWebRtcFallback = useCloud
        )

        val provisionalPlayer = RoomPlayer(
            id = currentUserId,
            userId = currentUserId,
            displayName = prof.displayName,
            chefSkinId = prof.chefSkinId,
            equippedOutfitId = prof.equippedOutfitId,
            colorIndex = 1L,
            ready = false,
            memberUids = listOf(currentUserId)
        )
        val provisionalRoom = MultiplayerRoom(
            id = provisionalCode,
            roomCode = provisionalCode,
            hostId = hostUid,
            hostName = hostName,
            roomName = roomName,
            worldIndex = worldIndex.toLong(),
            levelIndex = levelIndex.toLong(),
            status = "waiting",
            publicRoom = false,
            maxPlayers = maxPlayers.toLong(),
            memberUids = listOf(currentUserId),
            playerCount = 1L
        )
        _hybridChat.value = emptyList()
        _hybridPlayers.value = listOf(provisionalPlayer)
        _hybridRoom.value = provisionalRoom
        observedActiveRoomCode = provisionalCode
        _activeRoomCode.value = provisionalCode
        _currentScreen.value = AppScreen.LOBBY
        bgm.setTrack(BgmTrack.LOBBY)
    }

    fun selectLobbyLevel(worldIndex: Int, levelIndex: Int) {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        val updated = room.copy(
            worldIndex = worldIndex.coerceIn(0, 5).toLong(),
            levelIndex = levelIndex.coerceIn(0, 3).toLong()
        )
        _hybridRoom.value = updated
        broadcastHostLobbyState()
        if (currentRoomUsesCloud && canUseCloudRooms) {
            viewModelScope.launch {
                repository.updateLobbyConfig(
                    roomCode = room.roomCode,
                    worldIndex = worldIndex,
                    levelIndex = levelIndex,
                    memberUids = room.memberUids
                )
            }
        }
    }

    fun toggleReady() {
        val room = activeRoom.value ?: return
        val me = roomPlayers.value.firstOrNull { it.userId == currentUserId }
        val nextReady = !(me?.ready ?: false)
        if (room.hostId == currentUserId) {
            val updated = _hybridPlayers.value.map {
                if (it.userId == currentUserId) it.copy(ready = nextReady) else it
            }
            _hybridPlayers.value = updated
            broadcastHostLobbyState()
        } else {
            _hybridPlayers.value = _hybridPlayers.value.map {
                if (it.userId == currentUserId) it.copy(ready = nextReady) else it
            }
            realNetworkAdapter.sendReliableToHost(
                LobbyCommandPacket(
                    userId = currentUserId,
                    cmd = LobbyCommandPacket.CMD_READY,
                    ready = nextReady
                ).toJson()
            )
        }
        if (currentRoomUsesCloud && canUseCloudRooms) {
            viewModelScope.launch {
                repository.toggleReady(room.roomCode, nextReady, room.memberUids)
            }
        }
    }

    fun hostStartMatch() {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        val playingRoom = room.copy(status = "playing")
        _hybridRoom.value = playingRoom
        broadcastHostLobbyState()

        localActionSeq++
        realNetworkAdapter.broadcastReliableToClients(
            ReliableGameEventPacket(
                eventSeq = localActionSeq,
                kind = ReliableGameEventPacket.KIND_MATCH_START
            ).toJson()
        )
        startOnlineKitchenSession(playingRoom)
        if (currentRoomUsesCloud && canUseCloudRooms) {
            viewModelScope.launch {
                repository.updateLobbyConfig(
                    roomCode = room.roomCode,
                    worldIndex = room.worldIndex.toInt(),
                    levelIndex = room.levelIndex.toInt(),
                    status = "playing",
                    memberUids = room.memberUids
                )
            }
        }
    }

    fun hostReturnToLobby() {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        stopSimulationAndSync()
        val waitingRoom = room.copy(status = "waiting")
        _hybridRoom.value = waitingRoom
        broadcastHostLobbyState()

        localActionSeq++
        realNetworkAdapter.broadcastReliableToClients(
            ReliableGameEventPacket(
                eventSeq = localActionSeq,
                kind = ReliableGameEventPacket.KIND_RETURN_LOBBY
            ).toJson()
        )
        bgm.setTrack(BgmTrack.LOBBY)
        _currentScreen.value = AppScreen.LOBBY
        if (currentRoomUsesCloud && canUseCloudRooms) {
            viewModelScope.launch {
                repository.updateLobbyConfig(
                    roomCode = room.roomCode,
                    worldIndex = room.worldIndex.toInt(),
                    levelIndex = room.levelIndex.toInt(),
                    status = "waiting",
                    memberUids = room.memberUids
                )
            }
        }
    }

    fun sendChat(text: String, callout: Boolean = false) {
        val cleanText = text.trim().take(240)
        if (cleanText.isEmpty()) return
        val room = activeRoom.value ?: return
        val prof = currentProfile()
        if (room.hostId == currentUserId) {
            val pkt = LobbyChatPacket(
                id = "${currentUserId}_${System.currentTimeMillis()}_${_hybridChat.value.size}",
                senderId = currentUserId,
                senderName = prof.displayName,
                text = cleanText,
                callout = callout
            )
            appendHybridChat(pkt, room.memberUids)
            realNetworkAdapter.broadcastReliableToClients(pkt.toJson())
        } else {
            val sentP2p = realNetworkAdapter.getDiagnostics().isActiveLink
            if (sentP2p) {
                realNetworkAdapter.sendReliableToHost(
                    LobbyCommandPacket(
                        userId = currentUserId,
                        cmd = LobbyCommandPacket.CMD_CHAT,
                        text = cleanText,
                        callout = callout
                    ).toJson()
                )
            } else if (currentRoomUsesCloud && canUseCloudRooms) {
                viewModelScope.launch {
                    repository.sendChatMessage(
                        roomCode = room.roomCode,
                        senderName = prof.displayName,
                        text = cleanText,
                        callout = callout,
                        memberUids = room.memberUids
                    ).onFailure { err ->
                        _statusMessage.value = err.localizedMessage ?: "Chat failed"
                    }
                }
            }
        }
    }

    private fun appendHybridChat(pkt: LobbyChatPacket, memberUids: List<String>) {
        val cur = _hybridChat.value
        if (cur.any { it.id == pkt.id }) return
        _hybridChat.value = (cur + pkt.toChatMessage(memberUids)).takeLast(60)
    }

    fun toggleMicVoiceChat() {
        val room = activeRoom.value ?: return
        val prof = currentProfile()
        val isHost = room.hostId == currentUserId
        ensureRoomP2pConnected(room, forceRestart = false)
        if (voiceChat.micEnabled.value) {
            voiceChat.stopCapture(currentUserId, prof.displayName) { silentFrame ->
                transmitVoiceFrame(isHost = isHost, json = silentFrame.toJson())
            }
        } else {
            voiceChat.startCapture(currentUserId, prof.displayName) { frame ->
                transmitVoiceFrame(isHost = isHost, json = frame.toJson())
            }
        }
    }

    private fun transmitVoiceFrame(isHost: Boolean, json: String) {
        if (isHost) {
            realNetworkAdapter.broadcastVoiceToClients(json, excludeUid = null)
        } else {
            realNetworkAdapter.sendVoiceToHost(json)
        }
    }

    fun onAppPaused() {
        if (voiceChat.micEnabled.value) {
            val prof = currentProfile()
            val isHost = activeRoom.value?.hostId == currentUserId
            voiceChat.stopCapture(currentUserId, prof.displayName) { silentFrame ->
                transmitVoiceFrame(isHost = isHost, json = silentFrame.toJson())
            }
        }
    }

    fun toggleSpeakerMute() {
        voiceChat.setSpeakerMuted(!voiceChat.speakerMuted.value)
    }

    fun leaveCurrentRoom() {
        val room = activeRoom.value
        if (room != null && room.hostId == currentUserId) {
            _hybridRoom.value = room.copy(status = "finished")
            broadcastHostLobbyState()
        }
        leaveRoomLocalCleanup()
        if (room != null && currentRoomUsesCloud && canUseCloudRooms) {
            val wasHost = room.hostId == currentUserId
            viewModelScope.launch {
                repository.leaveOrCloseRoom(room)
                repository.cleanupSignaling(room.roomCode, isHost = wasHost)
            }
        }
    }

    private fun leaveRoomLocalCleanup() {
        stopSimulationAndSync()
        stopRoomP2pAndService()
        heartbeatJob?.cancel()
        heartbeatJob = null
        voiceChat.resetRoomVoiceState()
        _activeRoomCode.value = null
        _hybridRoom.value = null
        _hybridPlayers.value = emptyList()
        _hybridChat.value = emptyList()
        hybridPeerHelloMap.clear()
        currentRoomUsesCloud = false
        observedActiveRoomCode = null
        lastSyncedMemberUids = emptyList()
        _currentScreen.value = AppScreen.MULTIPLAYER_HUB
        bgm.setTrack(BgmTrack.LOBBY)
    }

    private fun ensureRoomP2pConnected(room: MultiplayerRoom, forceRestart: Boolean) {
        if (!forceRestart && p2pSessionRoomCode == room.roomCode && p2pSessionHostId == room.hostId) {
            return
        }
        p2pSessionRoomCode = room.roomCode
        p2pSessionHostId = room.hostId
        val isHost = room.hostId == currentUserId

        if (isHost) {
            applicationContext?.let { ctx ->
                KitchenHostService.start(
                    ctx,
                    room.roomCode,
                    roomPlayers.value.size.coerceAtLeast(1),
                    hostedEndpoint.value?.shareAddress()
                )
            }
            voiceChat.setSessionTransportState(inRoom = true, voiceChannelOpen = false)
            realNetworkAdapter.startHost(
                roomCode = room.roomCode,
                hostUid = currentUserId,
                onClientConnected = { clientUid ->
                    Log.d(TAG, "Peer Connected to Host Server: $clientUid")
                    if (_hybridPlayers.value.none { it.userId == clientUid }) {
                        val hello = hybridPeerHelloMap[clientUid] ?: JoinHelloPacket(
                            userId = clientUid,
                            displayName = "Chef ${clientUid.takeLast(4).uppercase()}",
                            roomCode = room.roomCode
                        )
                        upsertHybridPeerFromHello(hello)
                    } else {
                        broadcastHostLobbyState()
                    }
                    _hybridRoom.value?.let { curRoom ->
                        realNetworkAdapter.sendReliableToClient(
                            clientUid,
                            currentLobbyStatePacket(curRoom, _hybridPlayers.value).toJson()
                        )
                    }
                    for (chatMsg in _hybridChat.value.takeLast(16)) {
                        realNetworkAdapter.sendReliableToClient(
                            clientUid,
                            LobbyChatPacket(
                                id = chatMsg.id,
                                senderId = chatMsg.senderId,
                                senderName = chatMsg.senderName,
                                text = chatMsg.text,
                                callout = chatMsg.callout
                            ).toJson()
                        )
                    }
                    applicationContext?.let { ctx ->
                        KitchenHostService.start(
                            ctx,
                            room.roomCode,
                            roomPlayers.value.size.coerceAtLeast(1),
                            hostedEndpoint.value?.shareAddress()
                        )
                    }
                    // Immediately push match start & reliable keyframe if a match is already running
                    currentSimulation?.takeIf { !it.isSoloMode && it.isHostAuthoritative }?.let { sim ->
                        realNetworkAdapter.sendReliableToClient(
                            clientUid,
                            ReliableGameEventPacket(
                                eventSeq = ++localActionSeq,
                                kind = ReliableGameEventPacket.KIND_MATCH_START
                            ).toJson()
                        )
                        realNetworkAdapter.sendReliableToClient(
                            clientUid,
                            sim.exportWorldSnapshotSafe().toJson()
                        )
                    }
                },
                onClientDisconnected = { clientUid ->
                    Log.d(TAG, "Peer Disconnected from Host Server: $clientUid")
                    hybridPeerHelloMap.remove(clientUid)
                    val remaining = _hybridPlayers.value.filter { it.userId != clientUid }
                    val memberUids = remaining.map { it.userId }
                    _hybridPlayers.value = remaining.map { it.copy(memberUids = memberUids) }
                    _hybridRoom.value = _hybridRoom.value?.copy(
                        memberUids = memberUids,
                        playerCount = remaining.size.coerceAtLeast(1).toLong()
                    )
                    broadcastHostLobbyState()
                    currentSimulation?.enqueuePeerDisconnected(clientUid)
                    voiceChat.removeSpeaker(clientUid)
                },
                onPacketReceived = { senderUid, packetJson, isReliable ->
                    routeIncomingPacket(isHost = true, senderUid = senderUid, packetJson = packetJson, isReliable = isReliable)
                },
                onDiagnosticsUpdated = { d ->
                    _rawNetworkDiagnostics.value = d
                    syncVoiceStatusFromDiagnostics(d)
                },
                onVoicePacketReceived = { senderUid, packetJson ->
                    handleIsolatedVoicePacket(isHost = true, senderUid = senderUid, packetJson = packetJson)
                }
            )
        } else {
            val wireCode = if (room.roomCode == "DIRECT") "" else room.roomCode
            val prof = currentProfile()
            val hello = JoinHelloPacket(
                userId = currentUserId,
                displayName = prof.displayName,
                chefSkinId = prof.chefSkinId,
                equippedOutfitId = prof.equippedOutfitId,
                trailId = prof.equippedTrailId,
                roomCode = wireCode
            )
            hybridAdapter?.configureGuestJoin(
                hello = hello,
                directTargets = lastDirectTargets,
                relayUrl = lastRelayUrl,
                useWebRtcFallback = lastUseWebRtcFallback
            )
            voiceChat.setSessionTransportState(inRoom = true, voiceChannelOpen = false)
            realNetworkAdapter.connectClient(
                roomCode = wireCode,
                clientUid = currentUserId,
                hostUid = room.hostId,
                onConnected = {
                    Log.d(TAG, "Connected to Host Server (${room.hostId})")
                    _directP2PFailedMessage.value = null
                    val ackEp = hybridAdapter?.latestLobbyAck?.value?.endpoint
                    if (ackEp != null) {
                        adoptResolvedEndpointOnGuest(ackEp)
                    }
                    // Send hello reliably in case transport was WebRTC/Relay without initial hello payload
                    realNetworkAdapter.sendReliableToHost(hello.toJson())
                },
                onDisconnected = { reason ->
                    Log.w(TAG, "Disconnected from Host Server: $reason")
                    _directP2PFailedMessage.value = reason
                },
                onPacketReceived = { senderUid, packetJson, isReliable ->
                    routeIncomingPacket(isHost = false, senderUid = senderUid, packetJson = packetJson, isReliable = isReliable)
                },
                onDiagnosticsUpdated = { d ->
                    _rawNetworkDiagnostics.value = d
                    syncVoiceStatusFromDiagnostics(d)
                },
                onVoicePacketReceived = { senderUid, packetJson ->
                    handleIsolatedVoicePacket(isHost = false, senderUid = senderUid, packetJson = packetJson)
                }
            )
        }
    }

    private fun adoptResolvedEndpointOnGuest(ep: HostEndpoint) {
        val current = _hybridRoom.value
        p2pSessionRoomCode = ep.roomCode
        p2pSessionHostId = ep.hostUid
        observedActiveRoomCode = ep.roomCode
        _hybridRoom.value = (current ?: MultiplayerRoom()).copy(
            id = ep.roomCode,
            roomCode = ep.roomCode,
            hostId = ep.hostUid,
            hostName = ep.hostName,
            roomName = ep.roomName,
            worldIndex = ep.worldIndex.toLong(),
            levelIndex = ep.levelIndex.toLong(),
            status = ep.status,
            maxPlayers = ep.maxPlayers.toLong(),
            playerCount = ep.playerCount.toLong()
        )
        if (_activeRoomCode.value != ep.roomCode) {
            _activeRoomCode.value = ep.roomCode
        }
    }

    private fun syncVoiceStatusFromDiagnostics(d: ConnectionDiagnostics) {
        val inRoom = _activeRoomCode.value != null
        val vocOpen = d.voiceReady ||
            d.dataChannelStates.contains("voc:OPEN", ignoreCase = true) ||
            d.isActiveLink
        val reconnecting = d.iceState.equals("Reconnecting", ignoreCase = true)
        voiceChat.setSessionTransportState(
            inRoom = inRoom,
            voiceChannelOpen = vocOpen,
            isReconnecting = reconnecting,
            errorMsg = if (!vocOpen && d.iceState.contains("Fail", ignoreCase = true)) d.lastError else null
        )
    }

    private fun handleIsolatedVoicePacket(
        isHost: Boolean,
        senderUid: String,
        packetJson: String
    ) {
        if (packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        try {
            val json = JSONObject(packetJson)
            if (json.optString("t") != VoiceFramePacket.TYPE) return
            val frame = VoiceFramePacket.fromJson(json) ?: return
            if (isHost && frame.userId != senderUid) return
            voiceChat.handleIncomingP2pVoiceFrame(currentUserId, frame)
            if (isHost) {
                realNetworkAdapter.broadcastVoiceToClients(packetJson, excludeUid = senderUid)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error handling isolated voice packet", e)
        }
    }

    private fun routeIncomingPacket(
        isHost: Boolean,
        senderUid: String,
        packetJson: String,
        isReliable: Boolean
    ) {
        if (packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        try {
            val json = JSONObject(packetJson)
            val sim = currentSimulation
            when (json.optString("t")) {
                JoinHelloPacket.TYPE -> {
                    if (!isHost) return
                    val hello = JoinHelloPacket.fromJson(json) ?: return
                    if (hello.userId != senderUid && senderUid.isNotBlank()) return
                    upsertHybridPeerFromHello(hello)
                }
                LobbyCommandPacket.TYPE -> {
                    if (!isHost) return
                    val cmd = LobbyCommandPacket.fromJson(json) ?: return
                    if (cmd.userId != senderUid && senderUid.isNotBlank()) return
                    when (cmd.cmd) {
                        LobbyCommandPacket.CMD_READY -> {
                            _hybridPlayers.value = _hybridPlayers.value.map { p ->
                                if (p.userId == cmd.userId) p.copy(ready = cmd.ready) else p
                            }
                            broadcastHostLobbyState()
                        }
                        LobbyCommandPacket.CMD_CHAT -> {
                            val cleanText = cmd.text.trim().take(240)
                            if (cleanText.isNotEmpty()) {
                                val senderName = _hybridPlayers.value
                                    .firstOrNull { it.userId == cmd.userId }?.displayName ?: "Chef"
                                val chatPkt = LobbyChatPacket(
                                    id = "${cmd.userId}_${System.currentTimeMillis()}_${_hybridChat.value.size}",
                                    senderId = cmd.userId,
                                    senderName = senderName,
                                    text = cleanText,
                                    callout = cmd.callout
                                )
                                appendHybridChat(chatPkt, _hybridRoom.value?.memberUids ?: emptyList())
                                realNetworkAdapter.broadcastReliableToClients(chatPkt.toJson())
                            }
                        }
                    }
                }
                LobbyStatePacket.TYPE -> {
                    if (isHost) return
                    val lobbyPkt = LobbyStatePacket.fromJson(json) ?: return
                    val newRoom = lobbyPkt.toMultiplayerRoom()
                    val members = newRoom.memberUids
                    val mappedPlayers = lobbyPkt.players.map { it.toRoomPlayer(members) }
                    p2pSessionRoomCode = newRoom.roomCode
                    p2pSessionHostId = newRoom.hostId
                    observedActiveRoomCode = newRoom.roomCode
                    _hybridPlayers.value = mappedPlayers
                    _hybridRoom.value = newRoom
                    if (_activeRoomCode.value != newRoom.roomCode) {
                        _activeRoomCode.value = newRoom.roomCode
                    }
                    if (newRoom.status == "playing" && _currentScreen.value == AppScreen.LOBBY) {
                        viewModelScope.launch { startOnlineKitchenSession(newRoom) }
                    } else if (newRoom.status == "waiting" && _currentScreen.value == AppScreen.GAME && currentSimulation?.isSoloMode == false) {
                        viewModelScope.launch {
                            stopSimulationAndSync()
                            bgm.setTrack(BgmTrack.LOBBY)
                            _currentScreen.value = AppScreen.LOBBY
                        }
                    } else if (newRoom.status == "finished") {
                        viewModelScope.launch {
                            leaveRoomLocalCleanup()
                            _statusMessage.value = "Host closed the kitchen room."
                        }
                    }
                }
                LobbyChatPacket.TYPE -> {
                    if (isHost) return
                    val chatPkt = LobbyChatPacket.fromJson(json) ?: return
                    appendHybridChat(chatPkt, _hybridRoom.value?.memberUids ?: emptyList())
                }
                KeyframeRequestPacket.TYPE -> {
                    if (!isHost) return
                    val req = KeyframeRequestPacket.fromJson(json) ?: return
                    val targetUid = if (senderUid.isNotBlank()) senderUid else req.userId
                    sim?.takeIf { it.isHostAuthoritative && !it.isSoloMode }?.let { s ->
                        realNetworkAdapter.sendReliableToClient(
                            targetUid,
                            s.exportWorldSnapshotSafe().toJson()
                        )
                    }
                }
                PlayerInputPacket.TYPE -> {
                    if (!isHost) return
                    val input = PlayerInputPacket.fromJson(json) ?: return
                    sim?.takeIf { it.isHostAuthoritative && !it.isSoloMode }?.enqueueClientInput(senderUid, input)
                }
                PlayerActionPacket.TYPE -> {
                    if (!isHost) return
                    val action = PlayerActionPacket.fromJson(json) ?: return
                    sim?.takeIf { it.isHostAuthoritative && !it.isSoloMode }?.enqueueClientAction(senderUid, action)
                }
                WorldSnapshotPacket.TYPE -> {
                    if (isHost) return
                    val snap = WorldSnapshotPacket.fromJson(json) ?: return
                    lastSnapshotAppliedAtMs = System.currentTimeMillis()
                    sim?.takeIf { !it.isHostAuthoritative && !it.isSoloMode }?.enqueueWorldSnapshot(snap)
                }
                ReliableGameEventPacket.TYPE -> {
                    if (isHost) return
                    val evt = ReliableGameEventPacket.fromJson(json) ?: return
                    when (evt.kind) {
                        ReliableGameEventPacket.KIND_MATCH_START -> {
                            val room = activeRoom.value
                            if (room != null && _currentScreen.value == AppScreen.LOBBY) {
                                viewModelScope.launch { startOnlineKitchenSession(room) }
                            }
                        }
                        ReliableGameEventPacket.KIND_RETURN_LOBBY -> {
                            if (_currentScreen.value == AppScreen.GAME && currentSimulation?.isSoloMode == false) {
                                viewModelScope.launch {
                                    stopSimulationAndSync()
                                    bgm.setTrack(BgmTrack.LOBBY)
                                    _currentScreen.value = AppScreen.LOBBY
                                }
                            }
                        }
                    }
                    sim?.takeIf { !it.isHostAuthoritative && !it.isSoloMode }?.enqueueReliableGameEvent(evt)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error routing P2P packet (reliable=$isReliable)", e)
        }
    }

    private fun startOnlineKitchenSession(room: MultiplayerRoom) {
        resultSavedForMatch = false
        gameplayPaused = false
        _lastShiftReward.value = null
        localInputSeq = 0L
        localActionSeq = 0L
        lastSnapshotAppliedAtMs = System.currentTimeMillis()
        val level = com.example.model.LevelCatalog.get(room.worldIndex.toInt(), room.levelIndex.toInt())
        val isHost = room.hostId == currentUserId
        val prof = currentProfile()
        val localTrail = ChefTrail.fromId(prof.equippedTrailId)
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = false,
            isHostAuthoritative = isHost,
            localChefId = currentUserId,
            sfx = sfx
        ).apply {
            cameraShakeEnabled = _settingsState.value.cameraShakeEnabled
            autoAssistEnabled = _settingsState.value.sousChefAutoAssist
            particleQuality = _resolvedRenderProfile.value.particleQuality
        }
        val initialRoster = roomPlayers.value.ifEmpty {
            listOf(
                RoomPlayer(
                    id = currentUserId,
                    userId = currentUserId,
                    displayName = prof.displayName,
                    chefSkinId = prof.chefSkinId,
                    equippedOutfitId = prof.equippedOutfitId,
                    colorIndex = if (isHost) 0L else 1L,
                    ready = true,
                    memberUids = listOf(currentUserId)
                )
            )
        }
        sim.syncRosterFromRoomPlayers(initialRoster, localTrail)
        currentSimulation = sim
        resetHudTracker()
        _hudState.value = sim.buildHudState()
        _currentScreen.value = AppScreen.GAME
        bgm.setTrack(
            if (sim.prepTimerPaused) BgmTrack.PREP_CALM else BgmTrack.forWorldTheme(level.worldTheme),
            isHurryUp = false
        )

        // Ensure host/guest transport is active (reuses warm Lobby connections when already live)
        ensureRoomP2pConnected(room, forceRestart = false)

        if (isHost) {
            realNetworkAdapter.broadcastReliableToClients(sim.exportWorldSnapshotSafe().toJson())
        } else {
            realNetworkAdapter.sendReliableToHost(
                KeyframeRequestPacket(userId = currentUserId, lastTick = -1L).toJson()
            )
        }

        netSyncJob?.cancel()
        netSyncJob = viewModelScope.launch {
            var hostKeyframeTicks = 0
            var lastKeyframeReqAtMs = 0L
            while (isActive && _currentScreen.value == AppScreen.GAME) {
                val s = currentSimulation ?: break
                if (s.isHostAuthoritative) {
                    s.pollLatestHostSnapshot()?.let { snap ->
                        realNetworkAdapter.broadcastUnreliableToClients(snap.toJson())
                    }
                    val events = s.drainOutgoingEvents()
                    for (evt in events) {
                        realNetworkAdapter.broadcastReliableToClients(evt.toJson())
                    }
                    hostKeyframeTicks++
                    if (events.isNotEmpty() || hostKeyframeTicks >= 40) {
                        hostKeyframeTicks = 0
                        realNetworkAdapter.broadcastReliableToClients(s.exportWorldSnapshotSafe().toJson())
                    }
                    delay(25)
                } else {
                    val queuedInput = s.consumeLatestOutboundInput()
                    if (queuedInput != null) {
                        localInputSeq = maxOf(localInputSeq + 1L, queuedInput.seq)
                        realNetworkAdapter.sendUnreliableToHost(queuedInput.toJson())
                    } else {
                        val local = s.getLocalChef()
                        if (local != null) {
                            localInputSeq++
                            val fallbackInput = PlayerInputPacket(
                                userId = currentUserId,
                                seq = localInputSeq,
                                joyX = joyX,
                                joyY = joyY,
                                chopping = chopHeld && !s.shiftEnded,
                                dashing = local.dashing,
                                facingYaw = local.facingYaw,
                                dt = 0.033f
                            )
                            realNetworkAdapter.sendUnreliableToHost(fallbackInput.toJson())
                        }
                    }
                    val now = System.currentTimeMillis()
                    if ((s.lastAppliedSnapshotTick < 0L || now - lastSnapshotAppliedAtMs > 1200L) &&
                        now - lastKeyframeReqAtMs > 850L
                    ) {
                        lastKeyframeReqAtMs = now
                        realNetworkAdapter.sendReliableToHost(
                            KeyframeRequestPacket(
                                userId = currentUserId,
                                lastTick = s.lastAppliedSnapshotTick
                            ).toJson()
                        )
                    }
                    delay(33)
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // GAMEPLAY LOOP CALLBACKS FROM GLSURFACEVIEW
    // ------------------------------------------------------------------------

    fun onRenderFrameTick(dt: Float) {
        val sim = currentSimulation ?: return
        if (!(sim.isSoloMode && gameplayPaused)) {
            sim.update(
                dt = dt,
                joyX = joyX,
                joyY = joyY,
                choppingHeld = chopHeld,
                remotePlayers = emptyList()
            )
        }

        hudEmitAccum += dt
        val curSec = sim.remainingSec.toInt().coerceAtLeast(0)
        val curHolding = sim.getLocalChef()?.holdingItem?.label() ?: ""
        val discreteChanged = curSec != lastHudSecond ||
            sim.score != lastHudScore ||
            sim.orders.size != lastHudOrderCount ||
            sim.ordersServed != lastHudServed ||
            sim.highlightedX != lastHudTargetX ||
            sim.highlightedZ != lastHudTargetZ ||
            curHolding != lastHudHolding ||
            sim.activeSoloChefIndex != lastHudChefIndex ||
            sim.shiftEnded != lastHudShiftEnded ||
            sim.prepTimerPaused != lastHudPrepPaused

        if (discreteChanged || hudEmitAccum >= 0.08f) {
            hudEmitAccum = 0f
            val hud = sim.buildHudState()
            lastHudSecond = curSec
            lastHudScore = sim.score
            lastHudOrderCount = sim.orders.size
            lastHudServed = sim.ordersServed
            lastHudFires = hud.fireCount
            lastHudTargetX = sim.highlightedX
            lastHudTargetZ = sim.highlightedZ
            lastHudHolding = curHolding
            lastHudChefIndex = sim.activeSoloChefIndex
            lastHudShiftEnded = sim.shiftEnded
            lastHudPrepPaused = sim.prepTimerPaused
            _hudState.value = hud

            if (!hud.shiftEnded) {
                when {
                    hud.fireCount > 0 -> bgm.setTrack(BgmTrack.DANGER_FIRE, isHurryUp = true)
                    !hud.prepTimerPaused && hud.remainingSec in 1..25 ->
                        bgm.setTrack(BgmTrack.HURRY_UP, isHurryUp = true)
                    hud.prepTimerPaused ->
                        bgm.setTrack(BgmTrack.PREP_CALM, isHurryUp = false)
                    else ->
                        bgm.setTrack(BgmTrack.forWorldTheme(hud.worldTheme), isHurryUp = false)
                }
            } else {
                bgm.setTrack(
                    if (hud.earnedStars > 0) BgmTrack.RESULTS_VICTORY else BgmTrack.RESULTS_DEFEAT,
                    isHurryUp = false
                )
                if (!resultSavedForMatch) {
                    resultSavedForMatch = true
                    sfx.playStarEarned(hud.earnedStars)
                    viewModelScope.launch {
                        repository.recordShiftResult(
                            levelId = sim.level.id,
                            score = hud.score,
                            stars = hud.earnedStars,
                            ordersServed = hud.ordersServed,
                            isOnlineCoop = !sim.isSoloMode
                        ).onSuccess { reward ->
                            _lastShiftReward.value = reward
                            sfx.playCoin()
                        }
                    }
                }
            }
        }
    }

    fun onActionInteract() {
        val sim = currentSimulation ?: return
        if (sim.isHostAuthoritative) {
            sim.triggerLocalInteract()
        } else {
            sendRemoteAction("interact")
        }
    }

    fun onActionThrow() {
        val sim = currentSimulation ?: return
        if (sim.isHostAuthoritative) {
            sim.triggerLocalThrow()
        } else {
            sendRemoteAction("throw")
        }
    }

    fun onActionDash() {
        val sim = currentSimulation ?: return
        sim.triggerLocalDash()
        if (!sim.isHostAuthoritative) {
            sendRemoteAction("dash")
        }
    }

    fun onActionSwapChef() {
        currentSimulation?.switchSoloChef()
    }

    private fun sendRemoteAction(actionType: String) {
        localActionSeq++
        val seq = localActionSeq
        val act = PlayerActionPacket(
            userId = currentUserId,
            seq = seq,
            actionType = actionType
        )
        realNetworkAdapter.sendReliableToHost(act.toJson())
    }

    fun dismissDirectP2PFailedDialog() {
        _directP2PFailedMessage.value = null
    }

    fun retryDirectP2PConnection() {
        val room = activeRoom.value ?: return
        _directP2PFailedMessage.value = null
        ensureRoomP2pConnected(room, forceRestart = true)
    }

    fun exitGameToMenu() {
        val wasSolo = currentSimulation?.isSoloMode ?: true
        stopSimulationAndSync()
        if (wasSolo) {
            bgm.setTrack(BgmTrack.MENU)
            _currentScreen.value = AppScreen.CAMPAIGN
        } else {
            bgm.setTrack(BgmTrack.LOBBY)
            val room = activeRoom.value
            if (room != null && room.hostId == currentUserId) {
                hostReturnToLobby()
            } else {
                _currentScreen.value = AppScreen.LOBBY
            }
        }
    }

    private fun stopSimulationAndSync() {
        netSyncJob?.cancel()
        netSyncJob = null
        currentSimulation = null
        gameplayPaused = false
        joyX = 0f
        joyY = 0f
        chopHeld = false
    }

    private fun stopRoomP2pAndService() {
        p2pSessionRoomCode = null
        p2pSessionHostId = null
        realNetworkAdapter.disconnect()
        _rawNetworkDiagnostics.value = ConnectionDiagnostics()
        _directP2PFailedMessage.value = null
        applicationContext?.let { ctx ->
            KitchenHostService.stop(ctx)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopLanDiscovery()
        stopSimulationAndSync()
        stopRoomP2pAndService()
        heartbeatJob?.cancel()
        heartbeatJob = null
        bgm.release()
        voiceChat.release()
    }

    private companion object {
        const val TAG = "KitchenVM"
    }
}

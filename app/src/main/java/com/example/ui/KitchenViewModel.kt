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
import com.example.network.AndroidWebRtcAdapter
import com.example.network.ConnectionDiagnostics
import com.example.network.KitchenHostService
import com.example.network.KitchenNetworkAdapter
import com.example.network.LoopbackTestNetworkAdapter
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
import com.example.network.ReliableGameEventPacket
import com.example.network.VoiceFramePacket
import com.example.network.WebRtcPacket
import com.example.network.WorldSnapshotPacket
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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

    val realNetworkAdapter: KitchenNetworkAdapter = networkAdapter
        ?: (applicationContext?.let { AndroidWebRtcAdapter(it, repository, viewModelScope) }
            ?: LoopbackTestNetworkAdapter(currentUserId))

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
                if (code != null) {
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

    val activeRoom: StateFlow<MultiplayerRoom?> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null) flowOf(null)
            else repository.observeRoom(code).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val roomPlayers: StateFlow<List<RoomPlayer>> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null) flowOf(emptyList())
            else repository.observeRoomPlayers(code, currentUserId).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val chatMessages: StateFlow<List<ChatMessage>> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null) flowOf(emptyList())
            else repository.observeChatMessages(code, currentUserId).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    init {
        // React to room membership, P2P session lifetime, and status transitions automatically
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

                if (room.memberUids != lastSyncedMemberUids && currentUserId in room.memberUids) {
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
                        KitchenHostService.start(ctx, r.roomCode, players.size.coerceAtLeast(1))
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

    fun hostNewRoom(
        roomName: String,
        worldIndex: Int,
        levelIndex: Int,
        publicRoom: Boolean,
        maxPlayers: Int
    ) {
        val prof = currentProfile()
        viewModelScope.launch {
            _busy.value = true
            repository.hostRoom(
                roomName = roomName,
                hostName = prof.displayName,
                chefSkinId = prof.chefSkinId,
                equippedOutfitId = prof.equippedOutfitId,
                worldIndex = worldIndex,
                levelIndex = levelIndex,
                publicRoom = publicRoom,
                maxPlayers = maxPlayers
            ).fold(
                onSuccess = { code ->
                    lastSyncedMemberUids = listOf(currentUserId)
                    _activeRoomCode.value = code
                    _currentScreen.value = AppScreen.LOBBY
                    bgm.setTrack(BgmTrack.LOBBY)
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Failed to host room"
                }
            )
            _busy.value = false
        }
    }

    fun joinRoomByCode(code: String) {
        val prof = currentProfile()
        viewModelScope.launch {
            _busy.value = true
            repository.joinRoom(
                rawCode = code,
                playerName = prof.displayName,
                chefSkinId = prof.chefSkinId,
                equippedOutfitId = prof.equippedOutfitId
            ).fold(
                onSuccess = { cleanCode ->
                    _activeRoomCode.value = cleanCode
                    _currentScreen.value = AppScreen.LOBBY
                    bgm.setTrack(BgmTrack.LOBBY)
                },
                onFailure = { err ->
                    _statusMessage.value = err.localizedMessage ?: "Could not connect to room"
                }
            )
            _busy.value = false
        }
    }

    fun selectLobbyLevel(worldIndex: Int, levelIndex: Int) {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        viewModelScope.launch {
            repository.updateLobbyConfig(
                roomCode = room.roomCode,
                worldIndex = worldIndex,
                levelIndex = levelIndex,
                memberUids = room.memberUids
            )
        }
    }

    fun toggleReady() {
        val room = activeRoom.value ?: return
        val me = roomPlayers.value.firstOrNull { it.userId == currentUserId }
        val nextReady = !(me?.ready ?: false)
        viewModelScope.launch {
            repository.toggleReady(room.roomCode, nextReady, room.memberUids)
        }
    }

    fun hostStartMatch() {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        localActionSeq++
        realNetworkAdapter.broadcastReliableToClients(
            ReliableGameEventPacket(
                eventSeq = localActionSeq,
                kind = ReliableGameEventPacket.KIND_MATCH_START
            ).toJson()
        )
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

    fun hostReturnToLobby() {
        val room = activeRoom.value ?: return
        if (room.hostId != currentUserId) return
        stopSimulationAndSync()
        localActionSeq++
        realNetworkAdapter.broadcastReliableToClients(
            ReliableGameEventPacket(
                eventSeq = localActionSeq,
                kind = ReliableGameEventPacket.KIND_RETURN_LOBBY
            ).toJson()
        )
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

    fun sendChat(text: String, callout: Boolean = false) {
        val room = activeRoom.value ?: return
        val prof = currentProfile()
        viewModelScope.launch {
            repository.sendChatMessage(
                roomCode = room.roomCode,
                senderName = prof.displayName,
                text = text,
                callout = callout,
                memberUids = room.memberUids
            ).onFailure { err ->
                _statusMessage.value = err.localizedMessage ?: "Chat failed"
            }
        }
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
        stopSimulationAndSync()
        stopRoomP2pAndService()
        heartbeatJob?.cancel()
        heartbeatJob = null
        voiceChat.resetRoomVoiceState()
        _activeRoomCode.value = null
        observedActiveRoomCode = null
        lastSyncedMemberUids = emptyList()
        _currentScreen.value = AppScreen.MULTIPLAYER_HUB
        bgm.setTrack(BgmTrack.LOBBY)
        if (room != null) {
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
                KitchenHostService.start(ctx, room.roomCode, roomPlayers.value.size.coerceAtLeast(1))
            }
            voiceChat.setSessionTransportState(inRoom = true, voiceChannelOpen = false)
            realNetworkAdapter.startHost(
                roomCode = room.roomCode,
                hostUid = currentUserId,
                onClientConnected = { clientUid ->
                    Log.d(TAG, "P2P Client Connected: $clientUid")
                    applicationContext?.let { ctx ->
                        KitchenHostService.start(ctx, room.roomCode, roomPlayers.value.size.coerceAtLeast(1))
                    }
                    // Immediately push current world snapshot if a match is active
                    currentSimulation?.takeIf { !it.isSoloMode && it.isHostAuthoritative }?.let { sim ->
                        realNetworkAdapter.broadcastUnreliableToClients(sim.exportWorldSnapshot(sim.tickCount).toJson())
                    }
                },
                onClientDisconnected = { clientUid ->
                    Log.d(TAG, "P2P Client Disconnected: $clientUid")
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
            voiceChat.setSessionTransportState(inRoom = true, voiceChannelOpen = false)
            realNetworkAdapter.connectClient(
                roomCode = room.roomCode,
                clientUid = currentUserId,
                hostUid = room.hostId,
                onConnected = {
                    Log.d(TAG, "P2P Connected to Host: ${room.hostId}")
                    _directP2PFailedMessage.value = null
                },
                onDisconnected = { reason ->
                    Log.w(TAG, "P2P Disconnected from Host: $reason")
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

    private fun syncVoiceStatusFromDiagnostics(d: ConnectionDiagnostics) {
        val inRoom = _activeRoomCode.value != null
        val vocOpen = d.dataChannelStates.contains("voc:OPEN", ignoreCase = true)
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
        val level = com.example.model.LevelCatalog.get(room.worldIndex.toInt(), room.levelIndex.toInt())
        val isHost = room.hostId == currentUserId
        val localTrail = ChefTrail.fromId(currentProfile().equippedTrailId)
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
        sim.syncRosterFromRoomPlayers(roomPlayers.value, localTrail)
        currentSimulation = sim
        resetHudTracker()
        _hudState.value = sim.buildHudState()
        _currentScreen.value = AppScreen.GAME
        bgm.setTrack(
            if (sim.prepTimerPaused) BgmTrack.PREP_CALM else BgmTrack.forWorldTheme(level.worldTheme),
            isHurryUp = false
        )

        // Ensure direct WebRTC P2P is connected (reuses warm Lobby peer connections when already live)
        ensureRoomP2pConnected(room, forceRestart = false)

        netSyncJob?.cancel()
        netSyncJob = viewModelScope.launch {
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

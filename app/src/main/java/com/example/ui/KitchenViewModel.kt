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
import com.example.model.RoomGameState
import com.example.model.RoomPlayer
import com.example.model.ShiftRewardSummary
import com.example.model.UserProfile
import com.example.model.VoicePacket
import com.example.network.AndroidWebRtcAdapter
import com.example.network.ConnectionDiagnostics
import com.example.network.KitchenHostService
import com.example.network.KitchenNetworkAdapter
import com.example.network.LoopbackTestNetworkAdapter
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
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

    private val _networkDiagnostics = MutableStateFlow(ConnectionDiagnostics())
    val networkDiagnostics = _networkDiagnostics.asStateFlow()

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
    private var localActionSeq = 0L
    private var lastActionType = ""
    private var lastSyncedMemberUids: List<String> = emptyList()
    private var netSyncJob: Job? = null
    private var heartbeatJob: Job? = null
    private var resultSavedForMatch = false

    init {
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

    val voicePackets: StateFlow<List<VoicePacket>> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null) flowOf(emptyList())
            else repository.observeVoicePackets(code, currentUserId).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val remoteGameState: StateFlow<RoomGameState?> = _activeRoomCode
        .flatMapLatest { code ->
            if (code == null) flowOf(null)
            else repository.observeRoomGameState(code).catch { e ->
                if (e is CancellationException && e.cause == null) throw e
                emit(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    init {
        // React to room membership & status transitions automatically
        viewModelScope.launch {
            activeRoom.collect { room ->
                if (room == null) return@collect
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

        // Handle incoming voice chat audio packets
        viewModelScope.launch {
            voicePackets.collect { packets ->
                voiceChat.handleIncomingVoicePackets(currentUserId, packets)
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
        viewModelScope.launch {
            repository.publishGameState(
                roomCode = room.roomCode,
                matchPhase = "lobby",
                worldIndex = room.worldIndex.toInt(),
                levelIndex = room.levelIndex.toInt(),
                tick = 0L,
                remainingSec = 180,
                score = 0,
                combo = 0,
                ordersServed = 0,
                ordersFailed = 0,
                orders = emptyList(),
                stations = emptyList(),
                processedSeqs = emptyMap(),
                chefItems = emptyMap(),
                memberUids = room.memberUids
            )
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
        if (voiceChat.micEnabled.value) {
            voiceChat.stopCapture { seq ->
                repository.publishVoicePacket(
                    roomCode = room.roomCode,
                    displayName = prof.displayName,
                    speaking = false,
                    audioLevel = 0.0,
                    seq = seq,
                    audioData = "",
                    memberUids = activeRoom.value?.memberUids ?: room.memberUids
                )
            }
        } else {
            voiceChat.startCapture { speaking, level, seq, b64 ->
                val members = activeRoom.value?.memberUids ?: room.memberUids
                repository.publishVoicePacket(
                    roomCode = room.roomCode,
                    displayName = prof.displayName,
                    speaking = speaking,
                    audioLevel = level,
                    seq = seq,
                    audioData = b64,
                    memberUids = members
                )
            }
        }
    }

    fun toggleSpeakerMute() {
        voiceChat.setSpeakerMuted(!voiceChat.speakerMuted.value)
    }

    fun leaveCurrentRoom() {
        val room = activeRoom.value
        stopSimulationAndSync()
        voiceChat.stopCapture()
        _activeRoomCode.value = null
        lastSyncedMemberUids = emptyList()
        _currentScreen.value = AppScreen.MULTIPLAYER_HUB
        bgm.setTrack(BgmTrack.LOBBY)
        if (room != null) {
            viewModelScope.launch {
                repository.leaveOrCloseRoom(room)
                repository.cleanupSignaling(room.roomCode)
            }
        }
    }

    private fun leaveRoomLocalCleanup() {
        stopSimulationAndSync()
        voiceChat.stopCapture()
        _activeRoomCode.value = null
        lastSyncedMemberUids = emptyList()
        _currentScreen.value = AppScreen.MULTIPLAYER_HUB
        bgm.setTrack(BgmTrack.LOBBY)
    }

    private fun startOnlineKitchenSession(room: MultiplayerRoom) {
        resultSavedForMatch = false
        gameplayPaused = false
        _lastShiftReward.value = null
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

        // Initialize WebRTC Direct P2P Networking
        if (isHost) {
            applicationContext?.let { ctx ->
                KitchenHostService.start(ctx, room.roomCode, roomPlayers.value.size)
            }
            realNetworkAdapter.startHost(
                roomCode = room.roomCode,
                hostUid = currentUserId,
                onClientConnected = { clientUid ->
                    Log.d(TAG, "Direct P2P Client Connected: $clientUid")
                    applicationContext?.let { ctx ->
                        KitchenHostService.start(ctx, room.roomCode, roomPlayers.value.size)
                    }
                },
                onClientDisconnected = { clientUid ->
                    Log.d(TAG, "Direct P2P Client Disconnected: $clientUid")
                },
                onPacketReceived = { senderUid, packetJson, isReliable ->
                    try {
                        val json = JSONObject(packetJson)
                        when (json.optString("t")) {
                            PlayerInputPacket.TYPE -> {
                                val input = PlayerInputPacket.fromJson(json)
                                if (input != null) sim.receiveClientInput(input)
                            }
                            PlayerActionPacket.TYPE -> {
                                val action = PlayerActionPacket.fromJson(json)
                                if (action != null) sim.receiveClientAction(action)
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error handling client packet", e)
                    }
                },
                onDiagnosticsUpdated = { d ->
                    _networkDiagnostics.value = d
                }
            )
        } else {
            realNetworkAdapter.connectClient(
                roomCode = room.roomCode,
                clientUid = currentUserId,
                hostUid = room.hostId,
                onConnected = {
                    Log.d(TAG, "Direct P2P Connected to Host: ${room.hostId}")
                },
                onDisconnected = { reason ->
                    Log.w(TAG, "Direct P2P Disconnected from Host: $reason")
                    _directP2PFailedMessage.value = reason
                },
                onPacketReceived = { senderUid, packetJson, isReliable ->
                    try {
                        val json = JSONObject(packetJson)
                        if (json.optString("t") == WorldSnapshotPacket.TYPE) {
                            val snap = WorldSnapshotPacket.fromJson(json)
                            if (snap != null) sim.applyWorldSnapshot(snap)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error handling host snapshot packet", e)
                    }
                },
                onDiagnosticsUpdated = { d ->
                    _networkDiagnostics.value = d
                }
            )
        }

        if (!isHost) {
            viewModelScope.launch {
                remoteGameState.collect { state ->
                    if (state != null && currentSimulation?.isHostAuthoritative == false) {
                        currentSimulation?.applyRemoteGameState(state)
                    }
                }
            }
        }

        netSyncJob?.cancel()
        netSyncJob = viewModelScope.launch {
            var hostSnapCounter = 0
            while (isActive && _currentScreen.value == AppScreen.GAME) {
                val r = activeRoom.value ?: break
                val s = currentSimulation ?: break

                if (s.isHostAuthoritative) {
                    // Host broadcasts authoritative world snapshots at ~20Hz (every ~50ms)
                    val snap = s.exportWorldSnapshot(s.tickCount)
                    realNetworkAdapter.broadcastUnreliableToClients(snap.toJson())

                    hostSnapCounter++
                    // Publish authoritative game state to Firestore every ~500ms as reliable sync fallback
                    if (hostSnapCounter % 10 == 0) {
                        repository.publishGameState(
                            roomCode = r.roomCode,
                            matchPhase = if (s.shiftEnded) "results" else "playing",
                            worldIndex = r.worldIndex.toInt(),
                            levelIndex = r.levelIndex.toInt(),
                            tick = s.tickCount,
                            remainingSec = s.remainingSec.toInt(),
                            score = s.score,
                            combo = s.combo,
                            ordersServed = s.ordersServed,
                            ordersFailed = s.ordersFailed,
                            orders = s.exportOrdersPayload(),
                            stations = s.exportStationsPayload(),
                            processedSeqs = s.exportProcessedSeqs(),
                            chefItems = s.exportChefItems(),
                            memberUids = r.memberUids
                        )
                    }

                    // Heartbeat to Firebase every ~10s to keep room valid & prevent ghost servers
                    if (hostSnapCounter % 200 == 0) {
                        repository.sendHeartbeat(r.roomCode)
                    }
                    delay(50)
                } else {
                    // Client transmits input updates at ~30Hz (every ~33ms) and updates player state in Firestore
                    val local = s.getLocalChef()
                    if (local != null) {
                        localActionSeq++
                        val input = PlayerInputPacket(
                            userId = currentUserId,
                            seq = localActionSeq,
                            joyX = joyX,
                            joyY = joyY,
                            chopping = chopHeld,
                            dashing = local.dashing,
                            facingYaw = local.facingYaw
                        )
                        realNetworkAdapter.sendUnreliableToHost(input.toJson())

                        repository.updatePlayerState(
                            roomCode = r.roomCode,
                            posX = local.x.toDouble(),
                            posZ = local.z.toDouble(),
                            facingYaw = local.facingYaw.toDouble(),
                            holdingItem = local.holdingItem?.encode() ?: "",
                            dashing = local.dashing,
                            chopping = local.chopping,
                            actionSeq = localActionSeq,
                            actionType = lastActionType,
                            memberUids = r.memberUids
                        )
                        lastActionType = ""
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
                remotePlayers = if (sim.isSoloMode) emptyList() else roomPlayers.value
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
        lastActionType = actionType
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
        if (_currentScreen.value == AppScreen.GAME) {
            startOnlineKitchenSession(room)
        }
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
        heartbeatJob?.cancel()
        heartbeatJob = null
        realNetworkAdapter.disconnect()
        applicationContext?.let { ctx ->
            KitchenHostService.stop(ctx)
        }
        currentSimulation = null
        gameplayPaused = false
        joyX = 0f
        joyY = 0f
        chopHeld = false
    }

    override fun onCleared() {
        super.onCleared()
        stopSimulationAndSync()
        bgm.release()
        voiceChat.release()
    }

    private companion object {
        const val TAG = "KitchenVM"
    }
}

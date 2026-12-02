package com.example.data

import android.content.Context
import com.example.R
import com.example.model.ChatMessage
import com.example.model.EconomyCatalog
import com.example.model.LevelProgress
import com.example.model.MultiplayerRoom
import com.example.model.RoomGameState
import com.example.model.RoomPlayer
import com.example.model.RoomSignaling
import com.example.model.ShiftRewardSummary
import com.example.model.UserProfile
import com.example.model.VoicePacket
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlin.random.Random

class KitchenRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?,
    private val offlineStore: LocalOfflineStore? = null
) {
    constructor(db: FirebaseFirestore, auth: FirebaseAuth = Firebase.auth) : this(
        db = db,
        auth = auth,
        offlineStore = null
    )

    constructor(context: Context) : this(
        db = if (isFirebaseConfigured(context)) {
            FirebaseFirestore.getInstance(
                context.applicationContext.getString(R.string.firestore_database_id)
            )
        } else null,
        auth = if (isFirebaseConfigured(context)) Firebase.auth else null,
        offlineStore = if (isFirebaseConfigured(context)) null else LocalOfflineStore(context)
    )

    fun isCloudAuthenticated(): Boolean =
        db != null && offlineStore == null && !auth?.currentUser?.uid.isNullOrBlank()

    private fun requireDb(): FirebaseFirestore {
        return db ?: throw IllegalStateException("Firebase Firestore is not configured in this build.")
    }

    private fun requireUserId(): String {
        return auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    private fun <T> Flow<T>.logFirestoreErrors(uid: String, op: OperationType, path: String): Flow<T> =
        this.catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val exceptionToLog = firestoreError ?: (error as? Exception)
            if (exceptionToLog != null && auth?.currentUser?.uid == uid) {
                handleFirestoreError(exceptionToLog, op, path)
            }
            throw error
        }

    // ------------------------------------------------------------------------
    // USER PROFILE, ECONOMY & CAMPAIGN PROGRESS
    // ------------------------------------------------------------------------

    suspend fun ensureUserProfile(defaultName: String): Result<UserProfile> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            return Result.success((local ?: throw IllegalStateException("Offline store missing")).ensureUserProfile(defaultName))
        }
        var path = "users"
        return try {
            val uid = requireUserId()
            val docRef = firestore.collection("users").document(uid)
            path = docRef.path
            val snap = docRef.get().await()
            if (snap.exists()) {
                // Backfill economy & cosmetic fields if this profile was created before the economy update
                val missing = mutableMapOf<String, Any>()
                if (!snap.contains("equippedOutfitId")) missing["equippedOutfitId"] = "classic_apron"
                if (!snap.contains("equippedTrailId")) missing["equippedTrailId"] = "trail_flour"
                if (!snap.contains("unlockedCosmetics")) {
                    missing["unlockedCosmetics"] = listOf("classic_toque", "onion_cap", "classic_apron", "trail_flour")
                }
                if (!snap.contains("coins")) missing["coins"] = 150L
                if (!snap.contains("gems")) missing["gems"] = 10L
                if (!snap.contains("dailyOrdersProgress")) missing["dailyOrdersProgress"] = 0L
                if (!snap.contains("dailyShiftsProgress")) missing["dailyShiftsProgress"] = 0L
                if (!snap.contains("dailyClaimedIds")) missing["dailyClaimedIds"] = emptyList<String>()
                if (missing.isNotEmpty()) {
                    missing["updatedAt"] = FieldValue.serverTimestamp()
                    docRef.update(missing).await()
                    val refreshed = docRef.get().await()
                        .toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    if (refreshed != null) return Result.success(refreshed)
                }
                val existing = snap.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                if (existing != null) {
                    return Result.success(existing)
                }
            }
            val safeName = defaultName.trim().ifBlank { "Chef" }.take(40)
            val starterCosmetics = listOf("classic_toque", "onion_cap", "classic_apron", "trail_flour")
            val payload = mapOf(
                "userId" to uid,
                "displayName" to safeName,
                "chefSkinId" to "classic_toque",
                "equippedOutfitId" to "classic_apron",
                "equippedTrailId" to "trail_flour",
                "unlockedCosmetics" to starterCosmetics,
                "coins" to 150L,
                "gems" to 10L,
                "totalScore" to 0L,
                "totalStars" to 0L,
                "ordersServed" to 0L,
                "gamesPlayed" to 0L,
                "dailyOrdersProgress" to 0L,
                "dailyShiftsProgress" to 0L,
                "dailyClaimedIds" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(UserProfile(id = uid, userId = uid, displayName = safeName))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeUserProfile(uid: String): Flow<UserProfile?> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            return local?.observeUserProfile() ?: flowOf(null)
        }
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "users/$uid"
            emitAll(
                firestore.collection("users").document(uid)
                    .snapshots()
                    .map { it.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .logFirestoreErrors(uid, OperationType.GET, path)
            )
        }
    }

    fun observeLevelProgress(uid: String): Flow<List<LevelProgress>> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            return local?.observeLevelProgress() ?: flowOf(emptyList())
        }
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "users/$uid/progress"
            emitAll(
                firestore.collection("users").document(uid).collection("progress")
                    .snapshots()
                    .map { it.toObjects(LevelProgress::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    suspend fun equipCosmetics(
        skinId: String,
        outfitId: String,
        trailId: String,
        displayName: String
    ): Result<Unit> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            local?.equipCosmetics(skinId, outfitId, trailId, displayName)
            return Result.success(Unit)
        }
        var path = "users"
        return try {
            val uid = requireUserId()
            val cleanSkin = skinId.trim().take(30).ifBlank { "classic_toque" }
            val cleanOutfit = outfitId.trim().take(30).ifBlank { "classic_apron" }
            val cleanTrail = trailId.trim().take(30).ifBlank { "trail_flour" }
            val cleanName = displayName.trim().take(40).ifBlank { "Chef" }
            val docRef = firestore.collection("users").document(uid)
            path = docRef.path
            docRef.update(
                mapOf(
                    "chefSkinId" to cleanSkin,
                    "equippedOutfitId" to cleanOutfit,
                    "equippedTrailId" to cleanTrail,
                    "displayName" to cleanName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun purchaseCosmetic(
        cosmeticId: String,
        coinCost: Int,
        gemCost: Int,
        currentProfile: UserProfile
    ): Result<Unit> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            return local?.purchaseCosmetic(cosmeticId, coinCost, gemCost) ?: Result.failure(IllegalStateException("Offline store missing"))
        }
        if (cosmeticId in currentProfile.unlockedCosmetics) return Result.success(Unit)
        if (currentProfile.coins < coinCost || currentProfile.gems < gemCost) {
            return Result.failure(IllegalStateException("Not enough Coins or Gems!"))
        }
        var path = "users"
        return try {
            val uid = requireUserId()
            val docRef = firestore.collection("users").document(uid)
            path = docRef.path
            val updatedUnlocked = (currentProfile.unlockedCosmetics + cosmeticId).distinct().take(64)
            val updates = mutableMapOf<String, Any>(
                "unlockedCosmetics" to updatedUnlocked,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (coinCost > 0) updates["coins"] = FieldValue.increment(-coinCost.toLong())
            if (gemCost > 0) updates["gems"] = FieldValue.increment(-gemCost.toLong())
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun claimDailyChallenge(
        challengeId: String,
        rewardCoins: Int,
        rewardGems: Int,
        currentProfile: UserProfile
    ): Result<Unit> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            return local?.claimDailyChallenge(challengeId, rewardCoins, rewardGems) ?: Result.failure(IllegalStateException("Offline store missing"))
        }
        if (challengeId in currentProfile.dailyClaimedIds) {
            return Result.failure(IllegalStateException("Reward already claimed!"))
        }
        var path = "users"
        return try {
            val uid = requireUserId()
            val docRef = firestore.collection("users").document(uid)
            path = docRef.path
            val updatedClaimed = (currentProfile.dailyClaimedIds + challengeId).distinct().take(24)
            docRef.update(
                mapOf(
                    "dailyClaimedIds" to updatedClaimed,
                    "coins" to FieldValue.increment(rewardCoins.toLong()),
                    "gems" to FieldValue.increment(rewardGems.toLong()),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun recordShiftResult(
        levelId: String,
        score: Int,
        stars: Int,
        ordersServed: Int,
        isOnlineCoop: Boolean
    ): Result<ShiftRewardSummary> {
        val local = offlineStore
        val firestore = db
        if (local != null || firestore == null) {
            val summary = local?.recordShiftResult(levelId, score, stars, ordersServed)
                ?: return Result.failure(IllegalStateException("Offline store missing"))
            return Result.success(summary)
        }
        var path = "users"
        return try {
            val uid = requireUserId()
            val safeStars = stars.coerceIn(0, 3).toLong()
            val safeScore = score.coerceAtLeast(0).toLong()
            val safeOrders = ordersServed.coerceAtLeast(0).toLong()

            val progRef = firestore.collection("users").document(uid).collection("progress").document(levelId)
            path = progRef.path
            val existingProg = progRef.get().await()
                .toObject(LevelProgress::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)

            val prevBestStars = existingProg?.stars?.toInt() ?: 0
            var starDelta = safeStars
            if (existingProg != null && existingProg.createdAt != null) {
                val bestStars = maxOf(existingProg.stars, safeStars)
                starDelta = (bestStars - existingProg.stars).coerceAtLeast(0L)
                val bestScore = maxOf(existingProg.highScore, safeScore)
                val bestOrders = maxOf(existingProg.ordersCompleted, safeOrders)
                progRef.update(
                    mapOf(
                        "stars" to bestStars,
                        "highScore" to bestScore,
                        "ordersCompleted" to bestOrders,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                progRef.set(
                    mapOf(
                        "userId" to uid,
                        "levelId" to levelId,
                        "stars" to safeStars,
                        "highScore" to safeScore,
                        "ordersCompleted" to safeOrders,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val reward = EconomyCatalog.calculateShiftRewards(
                score = safeScore.toInt(),
                ordersServed = safeOrders.toInt(),
                stars = safeStars.toInt(),
                previousBestStars = prevBestStars,
                isOnlineCoop = isOnlineCoop
            )

            val userRef = requireDb().collection("users").document(uid)
            path = userRef.path
            userRef.update(
                mapOf(
                    "totalScore" to FieldValue.increment(safeScore),
                    "totalStars" to FieldValue.increment(starDelta),
                    "ordersServed" to FieldValue.increment(safeOrders),
                    "gamesPlayed" to FieldValue.increment(1L),
                    "coins" to FieldValue.increment(reward.coinsEarned.toLong()),
                    "gems" to FieldValue.increment(reward.gemsEarned.toLong()),
                    "dailyOrdersProgress" to FieldValue.increment(safeOrders),
                    "dailyShiftsProgress" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(reward)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // ------------------------------------------------------------------------
    // MULTIPLAYER HOST & JOIN ROOMS
    // ------------------------------------------------------------------------

    fun observePublicWaitingRooms(uid: String): Flow<List<MultiplayerRoom>> {
        val firestore = db ?: return flowOf(emptyList())
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "rooms"
            emitAll(
                firestore.collection("rooms")
                    .whereEqualTo("publicRoom", true)
                    .whereEqualTo("status", "waiting")
                    .snapshots()
                    .map { snap ->
                        val nowMs = System.currentTimeMillis()
                        snap.toObjects(MultiplayerRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            .filter { room ->
                                val updatedMs = room.updatedAt?.toDate()?.time
                                updatedMs == null || (nowMs - updatedMs) <= STALE_ROOM_TIMEOUT_MS
                            }
                            .sortedByDescending { it.createdAt?.seconds ?: 0L }
                    }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    fun observeRoom(roomCode: String): Flow<MultiplayerRoom?> {
        val firestore = db ?: return flowOf(null)
        return flow {
            val uid = requireUserId()
            val path = "rooms/$roomCode"
            emitAll(
                firestore.collection("rooms").document(roomCode)
                    .snapshots()
                    .map { it.toObject(MultiplayerRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .logFirestoreErrors(uid, OperationType.GET, path)
            )
        }
    }

    fun observeRoomPlayers(roomCode: String, uid: String): Flow<List<RoomPlayer>> {
        val firestore = db ?: return flowOf(emptyList())
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "rooms/$roomCode/players"
            emitAll(
                firestore.collection("rooms").document(roomCode).collection("players")
                    .whereArrayContains("memberUids", uid)
                    .snapshots()
                    .map { snap ->
                        snap.toObjects(RoomPlayer::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            .sortedBy { it.colorIndex }
                    }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    fun observeChatMessages(roomCode: String, uid: String): Flow<List<ChatMessage>> {
        val firestore = db ?: return flowOf(emptyList())
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "rooms/$roomCode/messages"
            emitAll(
                firestore.collection("rooms").document(roomCode).collection("messages")
                    .whereArrayContains("memberUids", uid)
                    .snapshots()
                    .map { snap ->
                        snap.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            .sortedBy { it.createdAt?.toDate()?.time ?: Long.MAX_VALUE }
                    }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    fun observeVoicePackets(roomCode: String, uid: String): Flow<List<VoicePacket>> {
        val firestore = db ?: return flowOf(emptyList())
        return flow {
            val authedUid = requireUserId()
            check(authedUid == uid)
            val path = "rooms/$roomCode/voice"
            emitAll(
                firestore.collection("rooms").document(roomCode).collection("voice")
                    .whereArrayContains("memberUids", uid)
                    .snapshots()
                    .map { snap ->
                        snap.toObjects(VoicePacket::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    fun observeRoomGameState(roomCode: String): Flow<RoomGameState?> {
        val firestore = db ?: return flowOf(null)
        return flow {
            val uid = requireUserId()
            val path = "rooms/$roomCode/gameState/current"
            emitAll(
                firestore.collection("rooms").document(roomCode).collection("gameState").document("current")
                    .snapshots()
                    .map { snap ->
                        if (!snap.exists()) null
                        else snap.toObject(RoomGameState::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    .logFirestoreErrors(uid, OperationType.GET, path)
            )
        }
    }

    suspend fun hostRoom(
        roomName: String,
        hostName: String,
        chefSkinId: String,
        equippedOutfitId: String = "classic_apron",
        worldIndex: Int,
        levelIndex: Int,
        publicRoom: Boolean,
        maxPlayers: Int
    ): Result<String> {
        var path = "rooms"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val code = generateRoomCode()
            val roomRef = firestore.collection("rooms").document(code)
            path = roomRef.path

            val safeRoomName = roomName.trim().take(50).ifBlank { "Chef's Kitchen" }
            val safeHostName = hostName.trim().take(40).ifBlank { "Chef" }
            val safeSkin = chefSkinId.trim().take(30).ifBlank { "classic_toque" }
            val safeOutfit = equippedOutfitId.trim().take(30).ifBlank { "classic_apron" }
            val safeMax = maxPlayers.coerceIn(2, 4).toLong()
            val safeWorld = worldIndex.coerceIn(0, 5).toLong()
            val safeLevel = levelIndex.coerceIn(0, 3).toLong()
            val members = listOf(uid)

            // CRITICAL: Commit the parent room document FIRST so security rules'
            // exists(/rooms/{code}) & get(/rooms/{code}) checks succeed for subcollections!
            roomRef.set(
                mapOf(
                    "roomCode" to code,
                    "hostId" to uid,
                    "hostName" to safeHostName,
                    "roomName" to safeRoomName,
                    "worldIndex" to safeWorld,
                    "levelIndex" to safeLevel,
                    "status" to "waiting",
                    "publicRoom" to publicRoom,
                    "maxPlayers" to safeMax,
                    "memberUids" to members,
                    "playerCount" to 1L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            path = "${roomRef.path}/players/$uid"
            val batch = requireDb().batch()
            batch.set(
                roomRef.collection("players").document(uid),
                mapOf(
                    "userId" to uid,
                    "displayName" to safeHostName,
                    "chefSkinId" to safeSkin,
                    "equippedOutfitId" to safeOutfit,
                    "colorIndex" to 0L,
                    "ready" to true,
                    "posX" to 4.5,
                    "posZ" to 3.0,
                    "facingYaw" to 0.0,
                    "holdingItem" to "",
                    "dashing" to false,
                    "chopping" to false,
                    "actionSeq" to 0L,
                    "actionType" to "",
                    "memberUids" to members,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.set(
                roomRef.collection("gameState").document("current"),
                RoomGameState.initialMap(uid, safeWorld, safeLevel, members)
            )
            batch.commit().await()
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun joinRoom(
        rawCode: String,
        playerName: String,
        chefSkinId: String,
        equippedOutfitId: String = "classic_apron"
    ): Result<String> {
        val code = rawCode.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
        if (code.length < 4 || code.length > 12) {
            return Result.failure(IllegalArgumentException("Enter a valid 6-character kitchen code."))
        }
        var path = "rooms/$code"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val roomRef = firestore.collection("rooms").document(code)
            val snap = roomRef.get().await()
            val room = snap.toObject(MultiplayerRoom::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?: return Result.failure(IllegalStateException("Kitchen room '$code' not found."))

            if (room.status == "finished") {
                return Result.failure(IllegalStateException("This kitchen shift has already ended."))
            }
            val updatedMs = room.updatedAt?.toDate()?.time
            if (updatedMs != null && (System.currentTimeMillis() - updatedMs) > STALE_ROOM_TIMEOUT_MS) {
                return Result.failure(IllegalStateException("Kitchen room '$code' expired (host timed out)."))
            }

            val updatedMembers = if (uid in room.memberUids) {
                room.memberUids
            } else {
                if (room.status != "waiting") {
                    return Result.failure(IllegalStateException("Match already in progress."))
                }
                if (room.memberUids.size >= room.maxPlayers) {
                    return Result.failure(IllegalStateException("Kitchen is full (${room.maxPlayers}/${room.maxPlayers} chefs)."))
                }
                val newList = room.memberUids + uid
                roomRef.update(
                    mapOf(
                        "memberUids" to newList,
                        "playerCount" to newList.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                newList
            }

            val colorSlot = updatedMembers.indexOf(uid).coerceIn(0, 3).toLong()
            val safeName = playerName.trim().take(40).ifBlank { "Chef" }
            val safeSkin = chefSkinId.trim().take(30).ifBlank { "classic_toque" }
            val safeOutfit = equippedOutfitId.trim().take(30).ifBlank { "classic_apron" }

            val playerRef = roomRef.collection("players").document(uid)
            path = playerRef.path
            val existingPlayer = playerRef.get().await()
            if (existingPlayer.exists()) {
                playerRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "chefSkinId" to safeSkin,
                        "equippedOutfitId" to safeOutfit,
                        "colorIndex" to colorSlot,
                        "memberUids" to updatedMembers,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                playerRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to safeName,
                        "chefSkinId" to safeSkin,
                        "equippedOutfitId" to safeOutfit,
                        "colorIndex" to colorSlot,
                        "ready" to false,
                        "posX" to (4.5 + colorSlot * 1.4),
                        "posZ" to 5.0,
                        "facingYaw" to 0.0,
                        "holdingItem" to "",
                        "dashing" to false,
                        "chopping" to false,
                        "actionSeq" to 0L,
                        "actionType" to "",
                        "memberUids" to updatedMembers,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncPlayerMembership(roomCode: String, memberUids: List<String>): Result<Unit> {
        var path = "rooms/$roomCode/players"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            if (uid !in memberUids) return Result.success(Unit)
            val playerRef = firestore.collection("rooms").document(roomCode).collection("players").document(uid)
            path = playerRef.path
            playerRef.update(
                mapOf(
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateLobbyConfig(
        roomCode: String,
        worldIndex: Int,
        levelIndex: Int,
        status: String? = null,
        memberUids: List<String>? = null
    ): Result<Unit> {
        var path = "rooms/$roomCode"
        return try {
            val firestore = requireDb()
            requireUserId()
            val updates = mutableMapOf<String, Any>(
                "worldIndex" to worldIndex.coerceIn(0, 5).toLong(),
                "levelIndex" to levelIndex.coerceIn(0, 3).toLong(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (status != null) updates["status"] = status
            firestore.collection("rooms").document(roomCode).update(updates).await()

            if (memberUids != null) {
                val gsRef = firestore.collection("rooms").document(roomCode).collection("gameState").document("current")
                path = gsRef.path
                gsRef.update(
                    mapOf(
                        "worldIndex" to worldIndex.coerceIn(0, 5).toLong(),
                        "levelIndex" to levelIndex.coerceIn(0, 3).toLong(),
                        "memberUids" to memberUids,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun toggleReady(roomCode: String, ready: Boolean, memberUids: List<String>): Result<Unit> {
        var path = "rooms/$roomCode/players"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("players").document(uid)
            path = docRef.path
            docRef.update(
                mapOf(
                    "ready" to ready,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun leaveOrCloseRoom(room: MultiplayerRoom): Result<Unit> {
        var path = "rooms/${room.roomCode}"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val roomRef = firestore.collection("rooms").document(room.roomCode)
            if (room.hostId == uid) {
                if (room.status != "finished") {
                    roomRef.update(
                        mapOf(
                            "status" to "finished",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            } else if (uid in room.memberUids && room.status != "finished") {
                val remaining = room.memberUids.filter { it != uid }
                if (remaining.isNotEmpty()) {
                    roomRef.update(
                        mapOf(
                            "memberUids" to remaining,
                            "playerCount" to remaining.size.toLong(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ------------------------------------------------------------------------
    // CHAT & VOICE PACKETS & LIVE SIMULATION SYNC
    // ------------------------------------------------------------------------

    suspend fun sendChatMessage(
        roomCode: String,
        senderName: String,
        text: String,
        callout: Boolean,
        memberUids: List<String>
    ): Result<Unit> {
        val cleanText = text.trim().take(240)
        if (cleanText.isEmpty()) return Result.success(Unit)
        var path = "rooms/$roomCode/messages"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val msgRef = firestore.collection("rooms").document(roomCode).collection("messages").document()
            path = msgRef.path
            msgRef.set(
                mapOf(
                    "senderId" to uid,
                    "senderName" to senderName.trim().take(40).ifBlank { "Chef" },
                    "text" to cleanText,
                    "callout" to callout,
                    "memberUids" to memberUids,
                    "createdAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishVoicePacket(
        roomCode: String,
        displayName: String,
        speaking: Boolean,
        audioLevel: Double,
        seq: Long,
        audioData: String,
        memberUids: List<String>
    ): Result<Unit> {
        var path = "rooms/$roomCode/voice"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val voiceRef = firestore.collection("rooms").document(roomCode).collection("voice").document(uid)
            path = voiceRef.path
            val safeData = audioData.take(12000)
            val safeLevel = audioLevel.coerceIn(0.0, 1.0)
            val safeName = displayName.trim().take(40).ifBlank { "Chef" }
            val snap = voiceRef.get().await()
            if (snap.exists()) {
                voiceRef.update(
                    mapOf(
                        "displayName" to safeName,
                        "speaking" to speaking,
                        "audioLevel" to safeLevel,
                        "seq" to seq,
                        "audioData" to safeData,
                        "memberUids" to memberUids,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                voiceRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to safeName,
                        "speaking" to speaking,
                        "audioLevel" to safeLevel,
                        "seq" to seq,
                        "audioData" to safeData,
                        "memberUids" to memberUids,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePlayerState(
        roomCode: String,
        posX: Double,
        posZ: Double,
        facingYaw: Double,
        holdingItem: String,
        dashing: Boolean,
        chopping: Boolean,
        actionSeq: Long,
        actionType: String,
        memberUids: List<String>
    ): Result<Unit> {
        var path = "rooms/$roomCode/players"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("players").document(uid)
            path = docRef.path
            docRef.update(
                mapOf(
                    "posX" to posX.coerceIn(-15.0, 25.0),
                    "posZ" to posZ.coerceIn(-15.0, 25.0),
                    "facingYaw" to facingYaw,
                    "holdingItem" to holdingItem.take(120),
                    "dashing" to dashing,
                    "chopping" to chopping,
                    "actionSeq" to actionSeq.coerceAtLeast(0L),
                    "actionType" to actionType.take(24),
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendHeartbeat(roomCode: String): Result<Unit> {
        var path = "rooms/$roomCode"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val roomRef = firestore.collection("rooms").document(roomCode)
            path = roomRef.path
            roomRef.update("updatedAt", FieldValue.serverTimestamp()).await()
            val playerRef = roomRef.collection("players").document(uid)
            playerRef.update("updatedAt", FieldValue.serverTimestamp()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    // ------------------------------------------------------------------------
    // WEBRTC DIRECT P2P SIGNALING (OFFER / ANSWER / CANDIDATES)
    // ------------------------------------------------------------------------

    fun observeSignalingForPeer(roomCode: String, peerId: String): Flow<RoomSignaling?> {
        val firestore = db ?: return flowOf(null)
        return flow {
            val uid = requireUserId()
            val path = "rooms/$roomCode/signaling/$peerId"
            emitAll(
                firestore.collection("rooms").document(roomCode)
                    .collection("signaling").document(peerId)
                    .snapshots()
                    .map { it.toObject(RoomSignaling::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) }
                    .logFirestoreErrors(uid, OperationType.GET, path)
            )
        }
    }

    fun observeAllSignalingForRoom(roomCode: String): Flow<List<RoomSignaling>> {
        val firestore = db ?: return flowOf(emptyList())
        return flow {
            val uid = requireUserId()
            val path = "rooms/$roomCode/signaling"
            emitAll(
                firestore.collection("rooms").document(roomCode)
                    .collection("signaling")
                    .snapshots()
                    .map { snap ->
                        snap.toObjects(RoomSignaling::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }
                    .logFirestoreErrors(uid, OperationType.LIST, path)
            )
        }
    }

    suspend fun publishSignalingOffer(
        roomCode: String,
        peerId: String,
        hostId: String,
        offerSdp: String,
        memberUids: List<String>
    ): Result<Unit> {
        var path = "rooms/$roomCode/signaling/$peerId"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("signaling").document(peerId)
            path = docRef.path
            docRef.set(
                mapOf(
                    "peerId" to peerId,
                    "hostId" to hostId,
                    "offer" to offerSdp.take(65000),
                    "answer" to "",
                    "status" to "offering",
                    "hostCandidates" to emptyList<String>(),
                    "clientCandidates" to emptyList<String>(),
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun publishSignalingAnswer(
        roomCode: String,
        peerId: String,
        answerSdp: String
    ): Result<Unit> {
        var path = "rooms/$roomCode/signaling/$peerId"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("signaling").document(peerId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "answer" to answerSdp.take(65000),
                    "status" to "answering",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addClientCandidates(
        roomCode: String,
        peerId: String,
        candidates: List<String>
    ): Result<Unit> {
        if (candidates.isEmpty()) return Result.success(Unit)
        var path = "rooms/$roomCode/signaling/$peerId"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("signaling").document(peerId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "clientCandidates" to FieldValue.arrayUnion(*candidates.take(64).toTypedArray()),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun addHostCandidates(
        roomCode: String,
        peerId: String,
        candidates: List<String>
    ): Result<Unit> {
        if (candidates.isEmpty()) return Result.success(Unit)
        var path = "rooms/$roomCode/signaling/$peerId"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("signaling").document(peerId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "hostCandidates" to FieldValue.arrayUnion(*candidates.take(64).toTypedArray()),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSignalingStatus(
        roomCode: String,
        peerId: String,
        status: String
    ): Result<Unit> {
        var path = "rooms/$roomCode/signaling/$peerId"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("signaling").document(peerId)
            path = docRef.path
            docRef.update(
                mapOf(
                    "status" to status,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun cleanupSignaling(roomCode: String, isHost: Boolean = false): Result<Unit> {
        var path = "rooms/$roomCode/signaling"
        return try {
            val firestore = requireDb()
            val uid = requireUserId()
            val colRef = firestore.collection("rooms").document(roomCode).collection("signaling")
            if (isHost) {
                path = colRef.path
                val docs = colRef.get().await()
                if (!docs.isEmpty) {
                    val batch = firestore.batch()
                    for (d in docs.documents) {
                        batch.delete(d.reference)
                    }
                    batch.commit().await()
                }
            } else {
                val ownRef = colRef.document(uid)
                path = ownRef.path
                ownRef.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun publishGameState(
        roomCode: String,
        matchPhase: String,
        worldIndex: Int,
        levelIndex: Int,
        tick: Long,
        remainingSec: Int,
        score: Int,
        combo: Int,
        ordersServed: Int,
        ordersFailed: Int,
        orders: List<Map<String, Any>>,
        stations: List<Map<String, Any>>,
        processedSeqs: Map<String, Long>,
        chefItems: Map<String, String>,
        memberUids: List<String>
    ): Result<Unit> {
        var path = "rooms/$roomCode/gameState/current"
        return try {
            val firestore = requireDb()
            requireUserId()
            val docRef = firestore.collection("rooms").document(roomCode).collection("gameState").document("current")
            docRef.update(
                mapOf(
                    "matchPhase" to matchPhase,
                    "worldIndex" to worldIndex.coerceIn(0, 5).toLong(),
                    "levelIndex" to levelIndex.coerceIn(0, 3).toLong(),
                    "tick" to tick.coerceAtLeast(0L),
                    "remainingSec" to remainingSec.coerceIn(0, 600).toLong(),
                    "score" to score.coerceAtLeast(0).toLong(),
                    "combo" to combo.coerceIn(0, 50).toLong(),
                    "ordersServed" to ordersServed.coerceAtLeast(0).toLong(),
                    "ordersFailed" to ordersFailed.coerceAtLeast(0).toLong(),
                    "orders" to orders.take(8),
                    "stations" to stations.take(40),
                    "processedSeqs" to processedSeqs,
                    "chefItems" to chefItems,
                    "memberUids" to memberUids,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    private fun generateRoomCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..6).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    }

    companion object {
        const val STALE_ROOM_TIMEOUT_MS = 90_000L
    }
}

package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "Chef",
    val chefSkinId: String = "classic_toque",
    val equippedOutfitId: String = "classic_apron",
    val equippedTrailId: String = "trail_flour",
    val unlockedCosmetics: List<String> = listOf("classic_toque", "onion_cap", "classic_apron", "trail_flour"),
    val coins: Long = 150L,
    val gems: Long = 10L,
    val totalScore: Long = 0L,
    val totalStars: Long = 0L,
    val ordersServed: Long = 0L,
    val gamesPlayed: Long = 0L,
    val dailyOrdersProgress: Long = 0L,
    val dailyShiftsProgress: Long = 0L,
    val dailyClaimedIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class LevelProgress(
    @DocumentId val id: String = "",
    val userId: String = "",
    val levelId: String = "",
    val stars: Long = 0L,
    val highScore: Long = 0L,
    val ordersCompleted: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class MultiplayerRoom(
    @DocumentId val id: String = "",
    val roomCode: String = "",
    val hostId: String = "",
    val hostName: String = "",
    val roomName: String = "",
    val worldIndex: Long = 0L,
    val levelIndex: Long = 0L,
    val status: String = "waiting",
    val publicRoom: Boolean = true,
    val maxPlayers: Long = 4L,
    val memberUids: List<String> = emptyList(),
    val playerCount: Long = 1L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomPlayer(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val chefSkinId: String = "classic_toque",
    val equippedOutfitId: String = "classic_apron",
    val colorIndex: Long = 0L,
    val ready: Boolean = false,
    val posX: Double = 4.0,
    val posZ: Double = 4.0,
    val facingYaw: Double = 0.0,
    val holdingItem: String = "",
    val dashing: Boolean = false,
    val chopping: Boolean = false,
    val actionSeq: Long = 0L,
    val actionType: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val text: String = "",
    val callout: Boolean = false,
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class VoicePacket(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val speaking: Boolean = false,
    val audioLevel: Double = 0.0,
    val seq: Long = 0L,
    val audioData: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomGameState(
    @DocumentId val id: String = "",
    val hostId: String = "",
    val matchPhase: String = "lobby",
    val worldIndex: Long = 0L,
    val levelIndex: Long = 0L,
    val tick: Long = 0L,
    val remainingSec: Long = 180L,
    val score: Long = 0L,
    val combo: Long = 0L,
    val ordersServed: Long = 0L,
    val ordersFailed: Long = 0L,
    val orders: List<Map<String, Any>> = emptyList(),
    val stations: List<Map<String, Any>> = emptyList(),
    val processedSeqs: Map<String, Long> = emptyMap(),
    val chefItems: Map<String, String> = emptyMap(),
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    companion object {
        fun initialMap(
            hostId: String,
            worldIndex: Long,
            levelIndex: Long,
            memberUids: List<String>
        ): Map<String, Any> = mapOf(
            "hostId" to hostId,
            "matchPhase" to "lobby",
            "worldIndex" to worldIndex,
            "levelIndex" to levelIndex,
            "tick" to 0L,
            "remainingSec" to 180L,
            "score" to 0L,
            "combo" to 0L,
            "ordersServed" to 0L,
            "ordersFailed" to 0L,
            "orders" to emptyList<Map<String, Any>>(),
            "stations" to emptyList<Map<String, Any>>(),
            "processedSeqs" to emptyMap<String, Long>(),
            "chefItems" to emptyMap<String, String>(),
            "memberUids" to memberUids,
            "updatedAt" to FieldValue.serverTimestamp()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class AppReleaseConfig(
    @DocumentId val id: String = "",
    val latestVersionCode: Long = 1L,
    val latestVersionName: String = "1.0",
    val minSupportedVersionCode: Long = 1L,
    val releaseTag: String = "v1.0",
    val githubOwner: String = "TS101V2",
    val githubRepo: String = "Kitchen-Chaos-",
    val downloadUrl: String = "https://github.com/TS101V2/Kitchen-Chaos-/releases",
    val releaseNotes: String = "",
    val forceUpdate: Boolean = false,
    val publishedByUid: String = "",
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomSignaling(
    @DocumentId val id: String = "",
    val peerId: String = "",
    val hostId: String = "",
    val offer: String = "",
    val answer: String = "",
    val hostCandidates: List<String> = emptyList(),
    val clientCandidates: List<String> = emptyList(),
    val status: String = "idle",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val updatedAt: Timestamp? = null
)



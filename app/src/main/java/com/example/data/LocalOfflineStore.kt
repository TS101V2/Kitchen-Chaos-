package com.example.data

import android.content.Context
import android.content.SharedPreferences
import com.example.model.EconomyCatalog
import com.example.model.LevelProgress
import com.example.model.ShiftRewardSummary
import com.example.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local fallback store used ONLY when the APK is compiled without a Firebase
 * google-services.json configuration (e.g. a GitHub Actions build without repository secrets),
 * allowing all 24 Solo 3D kitchens, Wardrobe unlocks, and star ratings to work offline without crashing.
 */
class LocalOfflineStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getOrCreateOfflineUid(): String {
        val existing = prefs.getString(KEY_OFFLINE_UID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "local_" + java.util.UUID.randomUUID().toString()
            .replace("-", "")
            .take(8)
        prefs.edit().putString(KEY_OFFLINE_UID, generated).apply()
        return generated
    }

    private val deviceOfflineUid: String by lazy { getOrCreateOfflineUid() }

    private val _profileFlow = MutableStateFlow<UserProfile?>(loadStoredProfileOrNull())
    private val _progressFlow = MutableStateFlow<List<LevelProgress>>(loadProgressList())

    fun observeUserProfile(): Flow<UserProfile?> = _profileFlow.asStateFlow()

    fun observeLevelProgress(): Flow<List<LevelProgress>> = _progressFlow.asStateFlow()

    fun ensureUserProfile(defaultName: String): UserProfile {
        val cleanName = defaultName.trim().take(40).ifBlank { "Chef" }
        val uid = deviceOfflineUid
        val current = _profileFlow.value ?: loadStoredProfileOrNull() ?: UserProfile(
            id = uid,
            userId = uid,
            displayName = cleanName
        )
        saveProfile(current)
        _profileFlow.value = current
        return current
    }

    fun equipCosmetics(
        skinId: String,
        outfitId: String,
        trailId: String,
        displayName: String
    ) {
        val current = ensureUserProfile(displayName)
        val updated = current.copy(
            chefSkinId = skinId.trim().take(30).ifBlank { "classic_toque" },
            equippedOutfitId = outfitId.trim().take(30).ifBlank { "classic_apron" },
            equippedTrailId = trailId.trim().take(30).ifBlank { "trail_flour" },
            displayName = displayName.trim().take(40).ifBlank { "Chef" }
        )
        saveProfile(updated)
        _profileFlow.value = updated
    }

    fun purchaseCosmetic(
        cosmeticId: String,
        coinCost: Int,
        gemCost: Int
    ): Result<Unit> {
        val current = ensureUserProfile("Head Chef")
        if (cosmeticId in current.unlockedCosmetics) return Result.success(Unit)
        if (current.coins < coinCost || current.gems < gemCost) {
            return Result.failure(IllegalStateException("Not enough Coins or Gems!"))
        }
        val updated = current.copy(
            unlockedCosmetics = (current.unlockedCosmetics + cosmeticId).distinct().take(64),
            coins = (current.coins - coinCost).coerceAtLeast(0L),
            gems = (current.gems - gemCost).coerceAtLeast(0L)
        )
        saveProfile(updated)
        _profileFlow.value = updated
        return Result.success(Unit)
    }

    fun claimDailyChallenge(
        challengeId: String,
        rewardCoins: Int,
        rewardGems: Int
    ): Result<Unit> {
        val current = ensureUserProfile("Head Chef")
        if (challengeId in current.dailyClaimedIds) {
            return Result.failure(IllegalStateException("Reward already claimed!"))
        }
        val updated = current.copy(
            dailyClaimedIds = (current.dailyClaimedIds + challengeId).distinct().take(24),
            coins = current.coins + rewardCoins.toLong(),
            gems = current.gems + rewardGems.toLong()
        )
        saveProfile(updated)
        _profileFlow.value = updated
        return Result.success(Unit)
    }

    fun recordShiftResult(
        levelId: String,
        score: Int,
        stars: Int,
        ordersServed: Int
    ): ShiftRewardSummary {
        val safeStars = stars.coerceIn(0, 3)
        val safeScore = score.coerceAtLeast(0)
        val safeOrders = ordersServed.coerceAtLeast(0)

        val currentList = _progressFlow.value.toMutableList()
        val idx = currentList.indexOfFirst { it.levelId == levelId }
        val prev = if (idx >= 0) currentList[idx] else null
        val prevBestStars = prev?.stars?.toInt() ?: 0
        val bestStars = maxOf(prevBestStars, safeStars).toLong()
        val starDelta = (bestStars - prevBestStars).coerceAtLeast(0L)

        val updatedProg = LevelProgress(
            id = levelId,
            userId = deviceOfflineUid,
            levelId = levelId,
            stars = bestStars,
            highScore = maxOf(prev?.highScore ?: 0L, safeScore.toLong()),
            ordersCompleted = maxOf(prev?.ordersCompleted ?: 0L, safeOrders.toLong())
        )
        if (idx >= 0) {
            currentList[idx] = updatedProg
        } else {
            currentList.add(updatedProg)
        }
        saveProgressList(currentList)
        _progressFlow.value = currentList

        val reward = EconomyCatalog.calculateShiftRewards(
            score = safeScore,
            ordersServed = safeOrders,
            stars = safeStars,
            previousBestStars = prevBestStars,
            isOnlineCoop = false
        )

        val currentProfile = ensureUserProfile("Head Chef")
        val updatedProfile = currentProfile.copy(
            totalScore = currentProfile.totalScore + safeScore,
            totalStars = currentProfile.totalStars + starDelta,
            ordersServed = currentProfile.ordersServed + safeOrders,
            gamesPlayed = currentProfile.gamesPlayed + 1L,
            coins = currentProfile.coins + reward.coinsEarned,
            gems = currentProfile.gems + reward.gemsEarned,
            dailyOrdersProgress = currentProfile.dailyOrdersProgress + safeOrders,
            dailyShiftsProgress = currentProfile.dailyShiftsProgress + 1L
        )
        saveProfile(updatedProfile)
        _profileFlow.value = updatedProfile
        return reward
    }

    private fun loadStoredProfileOrNull(): UserProfile? {
        val raw = prefs.getString(KEY_PROFILE, null)
        if (raw.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(raw)
            val unlocked = obj.optJSONArray("unlockedCosmetics").toStringList(
                listOf("classic_toque", "onion_cap", "classic_apron", "trail_flour")
            )
            val claimed = obj.optJSONArray("dailyClaimedIds").toStringList(emptyList())
            UserProfile(
                id = deviceOfflineUid,
                userId = deviceOfflineUid,
                displayName = obj.optString("displayName", "Chef ${deviceOfflineUid.takeLast(4).uppercase()}").ifBlank { "Chef" },
                chefSkinId = obj.optString("chefSkinId", "classic_toque"),
                equippedOutfitId = obj.optString("equippedOutfitId", "classic_apron"),
                equippedTrailId = obj.optString("equippedTrailId", "trail_flour"),
                unlockedCosmetics = unlocked,
                coins = obj.optLong("coins", 150L),
                gems = obj.optLong("gems", 10L),
                totalScore = obj.optLong("totalScore", 0L),
                totalStars = obj.optLong("totalStars", 0L),
                ordersServed = obj.optLong("ordersServed", 0L),
                gamesPlayed = obj.optLong("gamesPlayed", 0L),
                dailyOrdersProgress = obj.optLong("dailyOrdersProgress", 0L),
                dailyShiftsProgress = obj.optLong("dailyShiftsProgress", 0L),
                dailyClaimedIds = claimed
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun saveProfile(profile: UserProfile) {
        val obj = JSONObject().apply {
            put("displayName", profile.displayName)
            put("chefSkinId", profile.chefSkinId)
            put("equippedOutfitId", profile.equippedOutfitId)
            put("equippedTrailId", profile.equippedTrailId)
            put("unlockedCosmetics", JSONArray(profile.unlockedCosmetics))
            put("coins", profile.coins)
            put("gems", profile.gems)
            put("totalScore", profile.totalScore)
            put("totalStars", profile.totalStars)
            put("ordersServed", profile.ordersServed)
            put("gamesPlayed", profile.gamesPlayed)
            put("dailyOrdersProgress", profile.dailyOrdersProgress)
            put("dailyShiftsProgress", profile.dailyShiftsProgress)
            put("dailyClaimedIds", JSONArray(profile.dailyClaimedIds))
        }
        prefs.edit().putString(KEY_PROFILE, obj.toString()).apply()
    }

    private fun loadProgressList(): List<LevelProgress> {
        val raw = prefs.getString(KEY_PROGRESS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val levelId = obj.optString("levelId", "")
                    if (levelId.isNotBlank()) {
                        add(
                            LevelProgress(
                                id = levelId,
                                userId = deviceOfflineUid,
                                levelId = levelId,
                                stars = obj.optLong("stars", 0L),
                                highScore = obj.optLong("highScore", 0L),
                                ordersCompleted = obj.optLong("ordersCompleted", 0L)
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveProgressList(list: List<LevelProgress>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("levelId", p.levelId)
                    put("stars", p.stars)
                    put("highScore", p.highScore)
                    put("ordersCompleted", p.ordersCompleted)
                }
            )
        }
        prefs.edit().putString(KEY_PROGRESS, arr.toString()).apply()
    }

    private fun JSONArray?.toStringList(defaultValue: List<String>): List<String> {
        if (this == null) return defaultValue
        return buildList {
            for (i in 0 until length()) {
                val item = optString(i, "")
                if (item.isNotBlank()) add(item)
            }
        }.ifEmpty { defaultValue }
    }

    companion object {
        const val OFFLINE_UID = "offline_chef"
        private const val PREFS_NAME = "kitchen_chaos_offline_store"
        private const val KEY_OFFLINE_UID = "offline_device_uid"
        private const val KEY_PROFILE = "offline_profile_json"
        private const val KEY_PROGRESS = "offline_progress_json"
    }
}

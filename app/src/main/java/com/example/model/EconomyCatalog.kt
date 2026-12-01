package com.example.model

data class DailyChallenge(
    val id: String,
    val title: String,
    val description: String,
    val targetCount: Int,
    val isOrdersChallenge: Boolean,
    val rewardCoins: Int,
    val rewardGems: Int
)

object EconomyCatalog {

    val dailyChallenges: List<DailyChallenge> = listOf(
        DailyChallenge(
            id = "chal_orders_5",
            title = "Line Cook Rush",
            description = "Serve 5 dishes across any kitchens",
            targetCount = 5,
            isOrdersChallenge = true,
            rewardCoins = 120,
            rewardGems = 4
        ),
        DailyChallenge(
            id = "chal_orders_15",
            title = "Five-Star Banquet",
            description = "Serve 15 total dishes",
            targetCount = 15,
            isOrdersChallenge = true,
            rewardCoins = 260,
            rewardGems = 8
        ),
        DailyChallenge(
            id = "chal_shifts_3",
            title = "Double Shift Hero",
            description = "Complete 3 kitchen shifts",
            targetCount = 3,
            isOrdersChallenge = false,
            rewardCoins = 180,
            rewardGems = 6
        )
    )

    fun calculateShiftRewards(
        score: Int,
        ordersServed: Int,
        stars: Int,
        previousBestStars: Int,
        isOnlineCoop: Boolean
    ): ShiftRewardSummary {
        val baseFromScore = (score / 6).coerceAtLeast(10)
        val dishBonus = ordersServed * 8
        val starBonus = stars * 25
        val coopBonus = if (isOnlineCoop) 40 else 0
        val coins = baseFromScore + dishBonus + starBonus + coopBonus

        val newStarsDelta = (stars - previousBestStars).coerceAtLeast(0)
        val gems = newStarsDelta * 3 + if (stars == 3) 2 else 0
        return ShiftRewardSummary(
            coinsEarned = coins,
            gemsEarned = gems,
            score = score,
            stars = stars
        )
    }
}

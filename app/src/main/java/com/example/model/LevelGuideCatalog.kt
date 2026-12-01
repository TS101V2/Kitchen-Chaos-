package com.example.model

data class KitchenMechanicTip(
    val title: String,
    val detail: String,
    val badgeHex: Long
)

data class KitchenGuideInfo(
    val level: LevelConfig,
    val autoShowOnEntry: Boolean,
    val bannerTitle: String,
    val newRecipes: Set<String>,
    val newIngredients: Set<IngredientType>,
    val mechanicTips: List<KitchenMechanicTip>
)

object LevelGuideCatalog {

    fun guideFor(level: LevelConfig): KitchenGuideInfo {
        val allLevels = LevelCatalog.levels
        val idx = allLevels.indexOfFirst { it.id == level.id }.let { if (it < 0) 0 else it }
        val priorLevels = allLevels.take(idx)

        val priorRecipes = priorLevels.flatMap { l -> l.recipes.map { it.id } }.toSet()
        val priorIngredients = priorLevels.flatMap { l ->
            l.recipes.flatMap { r -> r.requiredIngredients.map { it.type } }
        }.toSet()
        val priorGridChars = priorLevels.flatMap { l -> l.gridRows.flatMap { it.toList() } }.toSet()
        val curGridChars = level.gridRows.flatMap { it.toList() }.toSet()

        val newRecipeIds = level.recipes.map { it.id }.filter { it !in priorRecipes }.toSet()
        val newIngredients = level.recipes
            .flatMap { r -> r.requiredIngredients.map { it.type } }
            .filter { it !in priorIngredients }
            .toSet()

        val tips = mutableListOf<KitchenMechanicTip>()

        // Check newly introduced stations / obstacles
        if ('K' in curGridChars && 'K' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Chopping Board", "Drop raw veggies/meat on the board and hold CHOP until the green bar fills.", 0xFF28965A))
        }
        if ('P' in curGridChars && 'P' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Soup Pot", "Drop chopped ingredients into the pot (up to 3), wait to simmer, then grab a Clean Plate to scoop!", 0xFFD96B27))
        }
        if ('G' in curGridChars && 'G' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Sizzling Grill Pan", "Chop patties or shrimp first, cook in the Grill Pan until done, then plate before it burns!", 0xFFE03E2D))
        }
        if ('O' in curGridChars && 'O' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Brick Pizza Oven", "Bake Pizza Dough in the Oven until golden, then plate it with chopped Tomato, Cheese & toppings!", 0xFF9E3622))
        }
        if ('R' in curGridChars && 'R' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Bamboo Rice Steamer", "Drop Sushi Rice into the Steamer, wait for steam, then plate with Nori & chopped fillings.", 0xFF2EC4B6))
        }
        if (('>' in curGridChars || '<' in curGridChars) && ('>' !in priorGridChars && '<' !in priorGridChars)) {
            tips.add(KitchenMechanicTip("Conveyor Belts", "Items & plates placed on belts glide automatically across the kitchen!", 0xFFF5A623))
        }
        if ('=' in curGridChars && '=' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Moving Bridges", "Watch the glowing bridge cycle—when it flashes amber, step back before it retracts!", 0xFFE69F25))
        }
        if ('I' in curGridChars && 'I' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Slippery Ice Floors", "Chefs carry sliding momentum on frost tiles—feather your joystick to avoid hazards!", 0xFF3FA9F5))
        }
        if (('A' in curGridChars || 'B' in curGridChars) && ('A' !in priorGridChars && 'B' !in priorGridChars)) {
            tips.add(KitchenMechanicTip("Warp Portals A & B", "Step onto cyan Portal A or pink Portal B to teleport straight across the kitchen!", 0xFF8338EC))
        }
        if ('V' in curGridChars && 'V' !in priorGridChars) {
            tips.add(KitchenMechanicTip("Timed Flame Jets", "Vents glow bright orange before erupting—wait for flames to clear before crossing!", 0xFFE63946))
        }

        // Fallback helpful tips when re-opening manual guide on any map
        if (tips.isEmpty() && level.hazardWarning != null) {
            tips.add(KitchenMechanicTip("Kitchen Hazard", level.hazardWarning, level.worldTheme.accentHex))
        }

        val hasNewContent = newRecipeIds.isNotEmpty() || newIngredients.isNotEmpty() || tips.any {
            it.title != "Kitchen Hazard"
        }

        val bannerTitle = when {
            newRecipeIds.isNotEmpty() -> {
                val firstNew = level.recipes.firstOrNull { it.id in newRecipeIds }?.name ?: "New Dish"
                "NEW RECIPE: ${firstNew.uppercase()}"
            }
            tips.any { it.title != "Kitchen Hazard" } -> "NEW MECHANIC: ${tips.first().title.uppercase()}"
            else -> "KITCHEN RECIPE GUIDE"
        }

        return KitchenGuideInfo(
            level = level,
            autoShowOnEntry = hasNewContent,
            bannerTitle = bannerTitle,
            newRecipes = newRecipeIds,
            newIngredients = newIngredients,
            mechanicTips = tips
        )
    }

    fun buildPrepStepsText(recipe: Recipe): String {
        val steps = mutableListOf<String>()
        val needsChop = recipe.requiredIngredients.filter { it.state == ItemPrepState.CHOPPED || (it.state == ItemPrepState.COOKED && it.type.needsChop) }
        val needsCook = recipe.requiredIngredients.filter { it.state == ItemPrepState.COOKED }
        if (needsChop.isNotEmpty()) {
            val names = needsChop.map { it.type.displayName }.distinct().joinToString(", ")
            steps.add("Chop $names")
        }
        if (needsCook.isNotEmpty()) {
            val grouped = needsCook.groupBy { cookStationName(it.type.cookMethod) }
            grouped.forEach { (station, list) ->
                steps.add("Cook ${list.map { it.type.displayName }.distinct().joinToString(" + ")} in $station")
            }
        }
        val rawItems = recipe.requiredIngredients.filter { it.state == ItemPrepState.RAW }
        val plateNote = if (rawItems.isNotEmpty()) {
            "Combine with ${rawItems.map { it.type.displayName }.distinct().joinToString(", ")} on Plate"
        } else {
            "Assemble onto Clean Plate"
        }
        steps.add(plateNote)
        steps.add("Deliver to Serving Window")
        return steps.joinToString("  →  ")
    }

    private fun cookStationName(method: CookMethod): String = when (method) {
        CookMethod.POT, CookMethod.POT_OR_RAW, CookMethod.POT_OR_PAN, CookMethod.POT_OR_OVEN -> "Soup Pot"
        CookMethod.PAN, CookMethod.RAW_OR_PAN -> "Grill Pan"
        CookMethod.OVEN, CookMethod.RAW_OR_OVEN -> "Oven"
        CookMethod.STEAMER -> "Steamer"
        CookMethod.RAW_ONLY -> "Board"
    }
}

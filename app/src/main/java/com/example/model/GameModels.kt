package com.example.model

enum class IngredientType(
    val displayName: String,
    val shortLabel: String,
    val r: Float,
    val g: Float,
    val b: Float,
    val needsChop: Boolean,
    val cookMethod: CookMethod
) {
    TOMATO("Tomato", "TOM", 0.92f, 0.22f, 0.18f, true, CookMethod.POT_OR_RAW),
    LETTUCE("Lettuce", "LET", 0.28f, 0.78f, 0.30f, true, CookMethod.RAW_ONLY),
    ONION("Onion", "ONI", 0.85f, 0.65f, 0.28f, true, CookMethod.POT_OR_PAN),
    BUN("Burger Bun", "BUN", 0.86f, 0.62f, 0.32f, false, CookMethod.RAW_ONLY),
    PATTY("Beef Patty", "PAT", 0.56f, 0.24f, 0.18f, true, CookMethod.PAN),
    CHEESE("Cheddar", "CHE", 0.98f, 0.78f, 0.14f, true, CookMethod.RAW_OR_OVEN),
    FISH("Salmon", "FSH", 0.96f, 0.45f, 0.36f, true, CookMethod.RAW_OR_PAN),
    RICE("Sushi Rice", "RIC", 0.96f, 0.96f, 0.94f, false, CookMethod.STEAMER),
    NORI("Nori Sheet", "NOR", 0.12f, 0.26f, 0.15f, false, CookMethod.RAW_ONLY),
    MUSHROOM("Mushroom", "MSH", 0.68f, 0.54f, 0.42f, true, CookMethod.POT_OR_OVEN),
    PEPPERONI("Pepperoni", "PEP", 0.80f, 0.16f, 0.16f, true, CookMethod.OVEN),
    DOUGH("Pizza Dough", "DGH", 0.94f, 0.84f, 0.62f, false, CookMethod.OVEN),
    PASTA("Pasta", "PST", 0.95f, 0.78f, 0.26f, false, CookMethod.POT),
    SHRIMP("Shrimp", "SHR", 0.98f, 0.52f, 0.45f, true, CookMethod.PAN)
}

enum class CookMethod {
    RAW_ONLY,
    POT,
    PAN,
    OVEN,
    STEAMER,
    POT_OR_RAW,
    POT_OR_PAN,
    POT_OR_OVEN,
    RAW_OR_PAN,
    RAW_OR_OVEN
}

enum class ItemPrepState {
    RAW,
    CHOPPED,
    COOKED,
    BURNT
}

enum class ItemKind {
    INGREDIENT,
    PLATE,
    POT,
    PAN,
    EXTINGUISHER
}

data class IngredientSpec(
    val type: IngredientType,
    val state: ItemPrepState
) {
    fun encode(): String = "${type.name}:${state.name}"

    companion object {
        fun decode(raw: String): IngredientSpec? {
            val parts = raw.split(":")
            if (parts.size != 2) return null
            val t = IngredientType.entries.firstOrNull { it.name == parts[0] } ?: return null
            val s = ItemPrepState.entries.firstOrNull { it.name == parts[1] } ?: return null
            return IngredientSpec(t, s)
        }
    }
}

data class HeldItem(
    val kind: ItemKind,
    val ingredient: IngredientSpec? = null,
    val contents: List<IngredientSpec> = emptyList(),
    val dirty: Boolean = false,
    val cookProgress: Float = 0f,
    val burnProgress: Float = 0f,
    val matchedRecipeId: String? = null
) {
    fun label(): String = when (kind) {
        ItemKind.EXTINGUISHER -> "Extinguisher"
        ItemKind.PLATE -> when {
            dirty -> "Dirty Plate"
            matchedRecipeId != null -> RecipeCatalog.byId(matchedRecipeId)?.name ?: "Plated Dish"
            contents.isEmpty() -> "Clean Plate"
            else -> "Plate (${contents.joinToString("+") { it.type.shortLabel }})"
        }
        ItemKind.POT -> if (contents.isEmpty()) "Soup Pot" else "Pot (${contents.size}/3)"
        ItemKind.PAN -> if (contents.isEmpty()) "Fry Pan" else "Pan (${contents.first().type.shortLabel})"
        ItemKind.INGREDIENT -> {
            val ing = ingredient ?: return "Item"
            val prefix = when (ing.state) {
                ItemPrepState.RAW -> ""
                ItemPrepState.CHOPPED -> "Chopped "
                ItemPrepState.COOKED -> "Cooked "
                ItemPrepState.BURNT -> "Burnt "
            }
            prefix + ing.type.displayName
        }
    }

    fun encode(): String {
        val ingStr = ingredient?.encode() ?: ""
        val contStr = contents.joinToString(",") { it.encode() }
        val dirtyInt = if (dirty) 1 else 0
        val cookInt = (cookProgress * 100f).toInt().coerceIn(0, 100)
        val burnInt = (burnProgress * 100f).toInt().coerceIn(0, 100)
        val recStr = matchedRecipeId ?: ""
        return "${kind.name}|$ingStr|$contStr|$dirtyInt|$cookInt|$burnInt|$recStr"
    }

    companion object {
        fun decode(raw: String): HeldItem? {
            if (raw.isBlank()) return null
            val parts = raw.split("|")
            if (parts.size < 7) return null
            val kind = ItemKind.entries.firstOrNull { it.name == parts[0] } ?: return null
            val ing = if (parts[1].isNotBlank()) IngredientSpec.decode(parts[1]) else null
            val contents = if (parts[2].isNotBlank()) {
                parts[2].split(",").mapNotNull { IngredientSpec.decode(it) }
            } else emptyList()
            val dirty = parts[3] == "1"
            val cook = (parts[4].toIntOrNull() ?: 0) / 100f
            val burn = (parts[5].toIntOrNull() ?: 0) / 100f
            val rec = parts[6].ifBlank { null }
            return HeldItem(kind, ing, contents, dirty, cook, burn, rec)
        }
    }
}

data class Recipe(
    val id: String,
    val name: String,
    val requiredIngredients: List<IngredientSpec>,
    val points: Int,
    val timeLimitSec: Int,
    val badgeColorHex: Long
)

object RecipeCatalog {
    val all: List<Recipe> = listOf(
        Recipe(
            id = "garden_salad",
            name = "Garden Salad",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.LETTUCE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED)
            ),
            points = 60,
            timeLimitSec = 65,
            badgeColorHex = 0xFF28965A
        ),
        Recipe(
            id = "onion_soup",
            name = "Onion Soup",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED)
            ),
            points = 75,
            timeLimitSec = 75,
            badgeColorHex = 0xFFE69F25
        ),
        Recipe(
            id = "tomato_soup",
            name = "Tomato Soup",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.COOKED)
            ),
            points = 75,
            timeLimitSec = 75,
            badgeColorHex = 0xFFD94E28
        ),
        Recipe(
            id = "mushroom_bisque",
            name = "Forest Bisque",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.MUSHROOM, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED)
            ),
            points = 90,
            timeLimitSec = 80,
            badgeColorHex = 0xFF8D6E63
        ),
        Recipe(
            id = "classic_burger",
            name = "Classic Burger",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.BUN, ItemPrepState.RAW),
                IngredientSpec(IngredientType.PATTY, ItemPrepState.COOKED)
            ),
            points = 80,
            timeLimitSec = 75,
            badgeColorHex = 0xFFBC5A2A
        ),
        Recipe(
            id = "cheeseburger",
            name = "Cheeseburger",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.BUN, ItemPrepState.RAW),
                IngredientSpec(IngredientType.PATTY, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED)
            ),
            points = 100,
            timeLimitSec = 85,
            badgeColorHex = 0xFFF5A623
        ),
        Recipe(
            id = "deluxe_burger",
            name = "Deluxe Burger",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.BUN, ItemPrepState.RAW),
                IngredientSpec(IngredientType.PATTY, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.LETTUCE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED)
            ),
            points = 125,
            timeLimitSec = 95,
            badgeColorHex = 0xFFD94E28
        ),
        Recipe(
            id = "salmon_maki",
            name = "Salmon Maki",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.NORI, ItemPrepState.RAW),
                IngredientSpec(IngredientType.RICE, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.FISH, ItemPrepState.CHOPPED)
            ),
            points = 95,
            timeLimitSec = 80,
            badgeColorHex = 0xFFFF6B6B
        ),
        Recipe(
            id = "cucumber_maki",
            name = "Veggie Maki",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.NORI, ItemPrepState.RAW),
                IngredientSpec(IngredientType.RICE, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.LETTUCE, ItemPrepState.CHOPPED)
            ),
            points = 85,
            timeLimitSec = 75,
            badgeColorHex = 0xFF2EC4B6
        ),
        Recipe(
            id = "shrimp_bowl",
            name = "Shrimp Donburi",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.RICE, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.SHRIMP, ItemPrepState.COOKED)
            ),
            points = 90,
            timeLimitSec = 80,
            badgeColorHex = 0xFFFF8C42
        ),
        Recipe(
            id = "dragon_roll",
            name = "Dragon Feast Roll",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.NORI, ItemPrepState.RAW),
                IngredientSpec(IngredientType.RICE, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.FISH, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.SHRIMP, ItemPrepState.COOKED)
            ),
            points = 135,
            timeLimitSec = 95,
            badgeColorHex = 0xFF8338EC
        ),
        Recipe(
            id = "margherita_pizza",
            name = "Margherita Pizza",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.DOUGH, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED)
            ),
            points = 110,
            timeLimitSec = 85,
            badgeColorHex = 0xFFE63946
        ),
        Recipe(
            id = "pepperoni_pizza",
            name = "Pepperoni Pizza",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.DOUGH, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.PEPPERONI, ItemPrepState.CHOPPED)
            ),
            points = 140,
            timeLimitSec = 95,
            badgeColorHex = 0xFFD94E28
        ),
        Recipe(
            id = "mushroom_pizza",
            name = "Truffle Pizza",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.DOUGH, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.MUSHROOM, ItemPrepState.CHOPPED)
            ),
            points = 115,
            timeLimitSec = 85,
            badgeColorHex = 0xFF8D6E63
        ),
        Recipe(
            id = "galactic_pasta",
            name = "Galactic Pasta",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.PASTA, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.MUSHROOM, ItemPrepState.COOKED)
            ),
            points = 130,
            timeLimitSec = 90,
            badgeColorHex = 0xFF3A86FF
        ),
        Recipe(
            id = "scampi_pasta",
            name = "Royal Scampi",
            requiredIngredients = listOf(
                IngredientSpec(IngredientType.PASTA, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.SHRIMP, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED)
            ),
            points = 145,
            timeLimitSec = 95,
            badgeColorHex = 0xFFFF9F1C
        )
    )

    fun byId(id: String): Recipe? = all.firstOrNull { it.id == id }

    fun findExactMatch(contents: List<IngredientSpec>): Recipe? {
        if (contents.isEmpty()) return null
        val sortedCounts = contents.groupingBy { it }.eachCount()
        return all.firstOrNull { recipe ->
            recipe.requiredIngredients.groupingBy { it }.eachCount() == sortedCounts
        }
    }

    fun isPartialMatch(contents: List<IngredientSpec>, candidatePool: List<Recipe>): Boolean {
        if (contents.isEmpty()) return true
        val curCounts = contents.groupingBy { it }.eachCount()
        return candidatePool.any { recipe ->
            val reqCounts = recipe.requiredIngredients.groupingBy { it }.eachCount()
            curCounts.all { (spec, count) -> count <= (reqCounts[spec] ?: 0) }
        }
    }
}

enum class WorldTheme(
    val title: String,
    val subtitle: String,
    val floorColorA: Long,
    val floorColorB: Long,
    val accentHex: Long
) {
    BISTRO("Sunset Bistro", "Mediterranean terraces, wood-fired aromas & classic rush", 0xFFF4E4D1, 0xFFDCC3A8, 0xFFD94E28),
    SUSHI_HARBOUR("Neon Sushi Harbour", "Conveyor counters, bamboo steamers & precision slicing", 0xFF283447, 0xFF1E2838, 0xFF2EC4B6),
    VOLCANO_GRILL("Inferno Volcano Grill", "Shifting lava bridges, blazing pans & kitchen fires", 0xFF382422, 0xFF2A1918, 0xFFFF6B35),
    ZERO_G_DINER("Orbit Zero-G Diner", "Cosmic rotating aisles, gourmet feasts & double rushes", 0xFF1F2745, 0xFF181E36, 0xFF8338EC),
    GLACIER_LODGE("Frostbite Glacier", "Slippery ice floors, alpine portals & sizzling comfort food", 0xFFD9F3FF, 0xFFB3E3FA, 0xFF0096C7),
    CANDY_CASTLE("Sugar Kingdom", "Arcane teleporters, flame vents & royal banquet feasts", 0xFFFFD6EC, 0xFFF8BBD0, 0xFFE91E63)
}

enum class StationType {
    FLOOR,
    ICE_FLOOR,
    TELEPORTER_A,
    TELEPORTER_B,
    FLAME_JET,
    PILLAR_OBSTACLE,
    WALL,
    HAZARD_GAP,
    MOVING_BRIDGE,
    CONVEYOR_RIGHT,
    CONVEYOR_LEFT,
    COUNTER,
    CRATE,
    CHOPPING_BOARD,
    STOVE_POT,
    GRILL_PAN,
    OVEN,
    RICE_STEAMER,
    PLATE_STACK,
    SERVING_WINDOW,
    SINK,
    TRASH,
    EXTINGUISHER
}

data class StationCell(
    val x: Int,
    val z: Int,
    val type: StationType,
    val crateIngredient: IngredientType? = null,
    var item: HeldItem? = null,
    var chopProgress: Float = 0f,
    var cookProgress: Float = 0f,
    var burnProgress: Float = 0f,
    var onFire: Boolean = false,
    var fireTimer: Float = 0f,
    var cleanPlatesAvailable: Int = 0,
    var dirtyPlatesWaiting: Int = 0,
    var washProgress: Float = 0f,
    var burnWarned: Boolean = false
) {
    fun isSolid(): Boolean = when (type) {
        StationType.FLOOR,
        StationType.ICE_FLOOR,
        StationType.TELEPORTER_A,
        StationType.TELEPORTER_B,
        StationType.FLAME_JET,
        StationType.MOVING_BRIDGE,
        StationType.CONVEYOR_RIGHT,
        StationType.CONVEYOR_LEFT -> false
        else -> true
    }
}

data class LevelConfig(
    val id: String,
    val worldIndex: Int,
    val levelIndex: Int,
    val title: String,
    val description: String,
    val worldTheme: WorldTheme,
    val width: Int,
    val height: Int,
    val shiftSeconds: Int,
    val starThresholds: Triple<Int, Int, Int>,
    val recipes: List<Recipe>,
    val gridRows: List<String>,
    val crateOverrides: Map<Pair<Int, Int>, IngredientType> = emptyMap(),
    val hasMovingBridges: Boolean = false,
    val hasFlameJets: Boolean = false,
    val hazardWarning: String? = null
)

enum class ChefSkin(
    val id: String,
    val displayName: String,
    val hatStyle: Int,
    val accentHex: Long,
    val coinCost: Int = 0,
    val gemCost: Int = 0
) {
    CLASSIC_TOQUE("classic_toque", "Master Toque", 0, 0xFFFFFFFF, 0, 0),
    ONION_CAP("onion_cap", "Onion King Cap", 2, 0xFFF5A623, 0, 0),
    CAT_EARS("cat_ears", "Neko Sous-Chef", 1, 0xFFFFB5C2, 180, 0),
    SUSHI_BANDANA("sushi_bandana", "Itamae Headband", 4, 0xFF2EC4B6, 240, 0),
    PIRATE_TRICORN("pirate_tricorn", "Galley Captain", 6, 0xFF3A2E39, 320, 0),
    WIZARD_HAT("wizard_hat", "Sauce Sorcerer", 7, 0xFF6C3CE9, 380, 0),
    ROYAL_CROWN("royal_crown", "Kitchen Monarch", 3, 0xFFFFD166, 460, 0),
    SPACE_VISOR("space_visor", "Astro Helmet", 5, 0xFF70D6FF, 550, 0),
    DINO_HOOD("dino_hood", "Rex Roaster", 8, 0xFF4CAF50, 0, 12),
    HALO_ANGEL("halo_angel", "Michelin Saint", 9, 0xFFFFEA70, 0, 20);

    companion object {
        fun fromId(id: String): ChefSkin = entries.firstOrNull { it.id == id } ?: CLASSIC_TOQUE
    }
}

enum class ChefOutfit(
    val id: String,
    val displayName: String,
    val tunicR: Float,
    val tunicG: Float,
    val tunicB: Float,
    val trimHex: Long,
    val coinCost: Int = 0,
    val gemCost: Int = 0
) {
    CLASSIC_APRON("classic_apron", "Bistro Red", 0.94f, 0.28f, 0.20f, 0xFFE04826, 0, 0),
    OCEAN_SOUS("ocean_sous", "Harbour Blue", 0.20f, 0.54f, 0.96f, 0xFF3A86FF, 150, 0),
    EMERALD_VEST("emerald_vest", "Herb Emerald", 0.16f, 0.72f, 0.44f, 0xFF28965A, 220, 0),
    SAKURA_KIMONO("sakura_kimono", "Sakura Silk", 0.96f, 0.56f, 0.72f, 0xFFFF7AA2, 300, 0),
    ROYAL_TUNIC("royal_tunic", "Saffron Royal", 0.95f, 0.72f, 0.16f, 0xFFFFC833, 400, 0),
    MIDNIGHT_TUX("midnight_tux", "Midnight Chef", 0.20f, 0.22f, 0.28f, 0xFF393E4E, 480, 0),
    VOLCANO_COAT("volcano_coat", "Magma Coat", 0.98f, 0.40f, 0.14f, 0xFFFF6B35, 0, 10),
    ASTRO_SUIT("astro_suit", "Zero-G Suit", 0.54f, 0.34f, 0.94f, 0xFF8338EC, 0, 16);

    companion object {
        fun fromId(id: String): ChefOutfit = entries.firstOrNull { it.id == id } ?: CLASSIC_APRON
    }
}

enum class ChefTrail(
    val id: String,
    val displayName: String,
    val r: Float,
    val g: Float,
    val b: Float,
    val colorHex: Long,
    val coinCost: Int = 0,
    val gemCost: Int = 0
) {
    FLOUR_DUST("trail_flour", "Flour Puffs", 0.98f, 0.95f, 0.88f, 0xFFFFF4DE, 0, 0),
    BLOSSOM_PETALS("trail_blossom", "Sakura Petals", 1.0f, 0.62f, 0.78f, 0xFFFF9EBB, 200, 0),
    BUBBLES("trail_bubbles", "Harbour Bubbles", 0.36f, 0.88f, 1.0f, 0xFF5CE1FF, 280, 0),
    EMBERS("trail_embers", "Grill Embers", 1.0f, 0.45f, 0.12f, 0xFFFF731F, 360, 0),
    STARLIGHT("trail_stars", "Starlight Dust", 0.68f, 0.48f, 1.0f, 0xFFAD7BFF, 0, 8),
    GOLDEN_CONFETTI("trail_gold", "Michelin Gold", 1.0f, 0.84f, 0.20f, 0xFFFFD633, 0, 15);

    companion object {
        fun fromId(id: String): ChefTrail = entries.firstOrNull { it.id == id } ?: FLOUR_DUST
    }
}

data class ChefEntity(
    val id: String,
    val name: String,
    val skin: ChefSkin,
    val outfit: ChefOutfit = ChefOutfit.CLASSIC_APRON,
    val trail: ChefTrail = ChefTrail.FLOUR_DUST,
    val colorIndex: Int,
    var x: Float,
    var z: Float,
    var vx: Float = 0f,
    var vz: Float = 0f,
    var facingYaw: Float = 0f,
    var holdingItem: HeldItem? = null,
    var dashing: Boolean = false,
    var dashTimer: Float = 0f,
    var dashCooldown: Float = 0f,
    var chopping: Boolean = false,
    var walkCycle: Float = 0f,
    var respawnTimer: Float = 0f,
    var teleportCooldown: Float = 0f,
    var knockVx: Float = 0f,
    var knockVz: Float = 0f,
    var bumpCooldown: Float = 0f,
    var remoteTargetX: Float = x,
    var remoteTargetZ: Float = z,
    var remoteTargetYaw: Float = facingYaw,
    var hasRemoteTarget: Boolean = false,
    var lastAckedInputSeq: Long = 0L
)

data class OrderTicket(
    val id: String,
    val recipe: Recipe,
    var remainingSec: Float,
    val maxSec: Float
)

enum class ParticleShape {
    SPHERE,
    SPARK,
    CONFETTI
}

data class Particle3D(
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var r: Float,
    var g: Float,
    var b: Float,
    var size: Float,
    var life: Float,
    var maxLife: Float,
    var shape: ParticleShape = ParticleShape.SPHERE,
    var spin: Float = 0f
)

data class FloorItem(
    val id: Int,
    val item: HeldItem,
    var x: Float,
    var z: Float,
    var vx: Float = 0f,
    var vz: Float = 0f,
    var yOffset: Float = 0f,
    var rotY: Float = 0f,
    var age: Float = 0f,
    var teleportCooldown: Float = 0f
)

data class ShiftRewardSummary(
    val coinsEarned: Int = 0,
    val gemsEarned: Int = 0,
    val score: Int = 0,
    val stars: Int = 0
)

data class GameHudState(
    val levelTitle: String = "",
    val worldTheme: WorldTheme = WorldTheme.BISTRO,
    val remainingSec: Int = 180,
    val prepTimerPaused: Boolean = false,
    val score: Int = 0,
    val combo: Int = 0,
    val ordersServed: Int = 0,
    val ordersFailed: Int = 0,
    val starThresholds: Triple<Int, Int, Int> = Triple(150, 320, 500),
    val orders: List<OrderTicket> = emptyList(),
    val activeChefHolding: String = "",
    val activeChefItem: HeldItem? = null,
    val targetHint: String = "",
    val activeChefIndex: Int = 0,
    val isSoloMode: Boolean = true,
    val shiftEnded: Boolean = false,
    val earnedStars: Int = 0,
    val tipFlashText: String? = null,
    val fireCount: Int = 0,
    val coinsPreview: Int = 0,
    val peakCombo: Int = 0,
    val speedTipsEarned: Int = 0,
    val dishesBurnt: Int = 0
)

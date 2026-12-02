package com.example

import com.example.audio.BgmTrack
import com.example.audio.SoundEffectsEngine
import com.example.audio.VoiceChatManager
import com.example.engine.KitchenSimulation
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.ChefTrail
import com.example.model.EconomyCatalog
import com.example.model.HeldItem
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemKind
import com.example.model.ItemPrepState
import com.example.model.LevelCatalog
import com.example.model.LevelGuideCatalog
import com.example.model.RecipeCatalog
import com.example.model.StationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

class KitchenSimulationTest {

    @Test
    fun `all 24 levels across 6 worlds have complete stations, crates, and appliances for every recipe`() {
        assertEquals(24, LevelCatalog.levels.size)

        var seenIce = false
        var seenPortals = false
        var seenFlameJets = false
        var seenPillars = false

        for (level in LevelCatalog.levels) {
            assertEquals("Height mismatch in ${level.id}", level.height, level.gridRows.size)
            for (row in level.gridRows) {
                assertEquals("Width mismatch in ${level.id}", level.width, row.length)
            }

            val sim = KitchenSimulation(
                level = level,
                isSoloMode = true,
                isHostAuthoritative = true,
                localChefId = "test_chef",
                sfx = SoundEffectsEngine().apply { muted = true }
            )
            sim.initSoloChefs("Tester", ChefSkin.CLASSIC_TOQUE, ChefOutfit.CLASSIC_APRON, ChefTrail.FLOUR_DUST)

            val stations = mutableListOf<StationType>()
            val availableCrates = mutableSetOf<IngredientType>()
            for (z in 0 until level.height) {
                for (x in 0 until level.width) {
                    val cell = sim.grid[z][x]
                    stations.add(cell.type)
                    if (cell.type == StationType.CRATE && cell.crateIngredient != null) {
                        availableCrates.add(cell.crateIngredient)
                    }
                    when (cell.type) {
                        StationType.ICE_FLOOR -> seenIce = true
                        StationType.TELEPORTER_A, StationType.TELEPORTER_B -> seenPortals = true
                        StationType.FLAME_JET -> seenFlameJets = true
                        StationType.PILLAR_OBSTACLE -> seenPillars = true
                        else -> Unit
                    }
                }
            }

            assertTrue("${level.id} missing PLATE_STACK", StationType.PLATE_STACK in stations)
            assertTrue("${level.id} missing SERVING_WINDOW", StationType.SERVING_WINDOW in stations)
            assertTrue("${level.id} missing CHOPPING_BOARD", StationType.CHOPPING_BOARD in stations)

            for (recipe in level.recipes) {
                for (req in recipe.requiredIngredients) {
                    assertTrue(
                        "${level.id} missing crate for ${req.type} required by ${recipe.id}",
                        req.type in availableCrates
                    )
                    if (req.state == ItemPrepState.COOKED) {
                        val hasRequiredCooker = when (req.type) {
                            IngredientType.PASTA -> StationType.STOVE_POT in stations
                            IngredientType.PATTY, IngredientType.SHRIMP -> StationType.GRILL_PAN in stations
                            IngredientType.DOUGH, IngredientType.PEPPERONI -> StationType.OVEN in stations
                            IngredientType.RICE -> StationType.RICE_STEAMER in stations
                            IngredientType.TOMATO, IngredientType.ONION, IngredientType.MUSHROOM ->
                                StationType.STOVE_POT in stations || StationType.OVEN in stations
                            else -> true
                        }
                        assertTrue(
                            "${level.id} missing appliance for ${req.type} in ${recipe.id}",
                            hasRequiredCooker
                        )
                    }
                }
            }
            assertTrue(
                "${level.id} exceeds station snapshot cap",
                sim.exportStationsPayload().size <= 40
            )
        }

        assertTrue("Expected Ice tiles in Glacier Lodge world", seenIce)
        assertTrue("Expected Teleporter tiles in Candy/Space worlds", seenPortals)
        assertTrue("Expected Flame Jet hazards in Volcano/late worlds", seenFlameJets)
        assertTrue("Expected Pillar obstacles in expanded maps", seenPillars)
    }

    @Test
    fun `toss trajectory has controlled short-to-medium arc`() {
        val level = LevelCatalog.levels.first()
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "thrower",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("Thrower", ChefSkin.CLASSIC_TOQUE)
        val chef = sim.getLocalChef()!!
        val startX = chef.x
        val startZ = chef.z
        chef.holdingItem = HeldItem(
            kind = ItemKind.INGREDIENT,
            ingredient = IngredientSpec(IngredientType.TOMATO, ItemPrepState.RAW)
        )
        sim.triggerLocalThrow()
        assertEquals(1, sim.projectiles.size)

        // Advance simulation ~1.5s until projectile lands
        repeat(60) {
            sim.update(0.025f, 0f, 0f, false)
        }
        val dist = hypot(
            (sim.projectiles.firstOrNull()?.x ?: startX) - startX,
            (sim.projectiles.firstOrNull()?.z ?: startZ) - startZ
        )
        assertTrue("Expected controlled toss distance <= 4.5 tiles, got $dist", dist <= 4.5f)
    }

    @Test
    fun `economy shift rewards grant coins and milestone gems`() {
        val solo = EconomyCatalog.calculateShiftRewards(
            score = 360,
            ordersServed = 4,
            stars = 3,
            previousBestStars = 1,
            isOnlineCoop = false
        )
        assertEquals(60 + 32 + 75, solo.coinsEarned)
        assertEquals(8, solo.gemsEarned) // (3-1)*3 + 2 three-star bonus

        val coop = EconomyCatalog.calculateShiftRewards(
            score = 360,
            ordersServed = 4,
            stars = 3,
            previousBestStars = 3,
            isOnlineCoop = true
        )
        assertEquals(solo.coinsEarned + 40, coop.coinsEarned)
        assertEquals(2, coop.gemsEarned) // 3-star repeat bonus
    }

    @Test
    fun `held item encode and decode roundtrip preserves dish contents`() {
        val item = HeldItem(
            kind = ItemKind.PLATE,
            contents = listOf(
                IngredientSpec(IngredientType.DOUGH, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED)
            ),
            matchedRecipeId = "margherita_pizza"
        )
        val decoded = HeldItem.decode(item.encode())
        assertNotNull(decoded)
        assertEquals(item.kind, decoded!!.kind)
        assertEquals(item.contents, decoded.contents)
        assertEquals("margherita_pizza", decoded.matchedRecipeId)
    }

    @Test
    fun `recipe exact match works regardless of ingredient order`() {
        val burger = RecipeCatalog.findExactMatch(
            listOf(
                IngredientSpec(IngredientType.CHEESE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.PATTY, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.BUN, ItemPrepState.RAW)
            )
        )
        assertEquals("cheeseburger", burger?.id)
    }

    @Test
    fun `adpcm voice codec compresses 4 to 1 and reconstructs waveform`() {
        val pcm = ShortArray(2000) { i ->
            (sin(2.0 * PI * 440.0 * i / 8000.0) * 12000.0).toInt().toShort()
        }
        val encoded = VoiceChatManager.encodeAdpcm(pcm, pcm.size)
        assertEquals(1004, encoded.size)
        val decoded = VoiceChatManager.decodeAdpcm(encoded)
        assertEquals(2000, decoded.size)
        assertTrue(decoded.any { it != 0.toShort() })
    }

    @Test
    fun `level guide catalog detects new recipes and mechanics across campaign`() {
        val guides = LevelCatalog.levels.associate { it.id to LevelGuideCatalog.guideFor(it) }
        assertEquals(24, guides.size)

        // First world levels introduce salads, soups, burgers, conveyors
        assertTrue(guides.getValue("w1_l1").autoShowOnEntry)
        assertTrue(guides.getValue("w1_l2").autoShowOnEntry)
        assertTrue(guides.getValue("w1_l3").autoShowOnEntry)
        // Pizza, Sushi, Portals, Ice, Flame Jets introduce new mechanics/dishes
        assertTrue(guides.getValue("w2_l1").autoShowOnEntry)
        assertTrue(guides.getValue("w3_l1").autoShowOnEntry)
        assertTrue(guides.getValue("w5_l1").autoShowOnEntry)
        assertTrue(guides.getValue("w5_l2").autoShowOnEntry)
        assertTrue(guides.getValue("w6_l1").autoShowOnEntry)

        for (level in LevelCatalog.levels) {
            val g = guides.getValue(level.id)
            assertTrue("Missing bannerTitle for ${level.id}", g.bannerTitle.isNotBlank())
            for (recipe in level.recipes) {
                val steps = LevelGuideCatalog.buildPrepStepsText(recipe)
                assertTrue("Empty prep steps for ${recipe.id}", steps.contains("Serving Window"))
            }
        }
    }

    @Test
    fun `chef to chef collisions separate overlapping chefs and dash bumps buddy`() {
        val sim = KitchenSimulation(
            level = LevelCatalog.levels.first(),
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        val c1 = sim.chefs[0]
        val c2 = sim.chefs[1]
        // Place both chefs overlapping on walkable row-5 center
        c1.x = 5.5f; c1.z = 5.5f
        c2.x = 5.6f; c2.z = 5.5f
        sim.triggerLocalDash()

        sim.update(0.02f, 0f, 0f, false)

        val sep = hypot(c2.x - c1.x, c2.z - c1.z)
        assertTrue("Expected chefs separated by >= 0.58f, got $sep", sep >= 0.58f)
        assertTrue("Expected dash bump knockback applied to buddy", hypot(c2.knockVx, c2.knockVz) > 0.5f)
    }

    @Test
    fun `floor items collide, combine on floor plate, and nudge when kicked by chef`() {
        val sim = KitchenSimulation(
            level = LevelCatalog.levels.first(),
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        sim.chefs[0].x = 4.0f; sim.chefs[0].z = 4.0f
        sim.chefs[1].x = 9.0f; sim.chefs[1].z = 5.0f

        // 1. Two non-combinable raw ingredients overlapping on floor -> pushed apart
        sim.addFloorItem(
            HeldItem(ItemKind.INGREDIENT, ingredient = IngredientSpec(IngredientType.TOMATO, ItemPrepState.RAW)),
            x = 6.5f, z = 4.5f
        )
        sim.addFloorItem(
            HeldItem(ItemKind.INGREDIENT, ingredient = IngredientSpec(IngredientType.ONION, ItemPrepState.RAW)),
            x = 6.55f, z = 4.5f
        )
        sim.update(0.03f, 0f, 0f, false)
        assertEquals(2, sim.floorItems.size)
        val itemSep = hypot(sim.floorItems[1].x - sim.floorItems[0].x, sim.floorItems[1].z - sim.floorItems[0].z)
        assertTrue("Expected floor items pushed apart >= 0.35f, got $itemSep", itemSep >= 0.35f)

        // 2. Clean plate + chopped lettuce colliding on floor -> auto-combine into salad plate
        sim.floorItems.clear()
        sim.addFloorItem(HeldItem(ItemKind.PLATE), x = 6.5f, z = 4.5f)
        sim.addFloorItem(
            HeldItem(ItemKind.INGREDIENT, ingredient = IngredientSpec(IngredientType.LETTUCE, ItemPrepState.CHOPPED)),
            x = 6.55f, z = 4.5f
        )
        sim.update(0.03f, 0f, 0f, false)
        assertEquals(1, sim.floorItems.size)
        assertEquals(ItemKind.PLATE, sim.floorItems[0].item.kind)
        assertEquals(1, sim.floorItems[0].item.contents.size)

        // 3. Chef walking into floor item nudges it forward with velocity
        sim.floorItems[0].age = 0.5f
        sim.chefs[0].x = sim.floorItems[0].x - 0.25f
        sim.chefs[0].z = sim.floorItems[0].z
        sim.update(0.03f, 1f, 0f, false)
        assertTrue("Expected floor item kicked with positive velocity", hypot(sim.floorItems[0].vx, sim.floorItems[0].vz) > 0.2f)
    }

    @Test
    fun `prep pause freezes countdown on intro recipe map until first dish served`() {
        val level1 = LevelCatalog.levels.first() // w1_l1 introduces Garden Salad
        val sim = KitchenSimulation(
            level = level1,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        assertTrue(sim.prepTimerPaused)
        val initialSec = sim.remainingSec

        // Tick 2 seconds during prep pause -> timer remains paused
        repeat(80) { sim.update(0.025f, 0f, 0f, false) }
        assertEquals(initialSec, sim.remainingSec, 0.001f)

        // Serve a valid Garden Salad at Serving Window
        val servingCell = (0 until level1.height).flatMap { z ->
            (0 until level1.width).map { x -> sim.grid[z][x] }
        }.first { it.type == StationType.SERVING_WINDOW }
        val chef = sim.getLocalChef()!!
        chef.x = servingCell.x + 0.5f
        chef.z = servingCell.z - 0.8f
        chef.facingYaw = 0f // facing +Z toward serving window
        chef.holdingItem = HeldItem(
            kind = ItemKind.PLATE,
            contents = listOf(
                IngredientSpec(IngredientType.LETTUCE, ItemPrepState.CHOPPED),
                IngredientSpec(IngredientType.TOMATO, ItemPrepState.CHOPPED)
            ),
            matchedRecipeId = "garden_salad"
        )
        sim.triggerLocalInteract()

        assertFalse("Expected prepTimerPaused to clear after 1st valid serve", sim.prepTimerPaused)
        assertTrue("Expected score awarded after 1st serve", sim.score > 0)

        sim.update(1.0f, 0f, 0f, false)
        assertTrue("Expected clock to count down after prep ends", sim.remainingSec < initialSec)
    }

    @Test
    fun `situational bgm tracks cover lobby, wardrobe, prep, danger, hurry up, and results`() {
        val all = BgmTrack.entries
        assertTrue(BgmTrack.LOBBY in all)
        assertTrue(BgmTrack.WARDROBE in all)
        assertTrue(BgmTrack.PREP_CALM in all)
        assertTrue(BgmTrack.DANGER_FIRE in all)
        assertTrue(BgmTrack.HURRY_UP in all)
        assertTrue(BgmTrack.RESULTS_VICTORY in all)
        assertTrue(BgmTrack.RESULTS_DEFEAT in all)
        assertEquals(BgmTrack.WORLD_SUSHI, BgmTrack.forWorldTheme(com.example.model.WorldTheme.SUSHI_HARBOUR))
    }

    @Test
    fun `predictThrowLanding returns bounded forward landing spot only for throwable ingredients`() {
        val level = LevelCatalog.levels.first()
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        val chef = sim.getLocalChef()!!

        // Empty hands or holding plate -> null reticle
        assertEquals(null, sim.predictThrowLanding(chef))
        chef.holdingItem = HeldItem(ItemKind.PLATE)
        assertEquals(null, sim.predictThrowLanding(chef))

        // Holding ingredient -> bounded coordinates ahead of chef along +Z facing
        chef.x = 5.5f
        chef.z = 3.5f
        chef.facingYaw = 0f
        chef.holdingItem = HeldItem(
            kind = ItemKind.INGREDIENT,
            ingredient = IngredientSpec(IngredientType.TOMATO, ItemPrepState.RAW)
        )
        val target = sim.predictThrowLanding(chef)
        assertNotNull(target)
        val (lx, lz) = target!!
        assertTrue("Predicted X out of bounds: $lx", lx in 0f..level.width.toFloat())
        assertTrue("Predicted Z out of bounds: $lz", lz in 0f..level.height.toFloat())
        assertTrue("Expected landing ahead in +Z from 3.5, got $lz", lz > chef.z)
    }

    @Test
    fun `early serve grants speed tip bonus and updates peakCombo`() {
        val level = LevelCatalog.levels.first()
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        val firstOrder = sim.orders.first()
        firstOrder.remainingSec = firstOrder.maxSec * 0.90f // Fresh order (> 55%)

        val servingCell = (0 until level.height).flatMap { z ->
            (0 until level.width).map { x -> sim.grid[z][x] }
        }.first { it.type == StationType.SERVING_WINDOW }
        val chef = sim.getLocalChef()!!
        chef.x = servingCell.x + 0.5f
        chef.z = servingCell.z - 0.8f
        chef.facingYaw = 0f
        chef.holdingItem = HeldItem(
            kind = ItemKind.PLATE,
            contents = firstOrder.recipe.requiredIngredients,
            matchedRecipeId = firstOrder.recipe.id
        )

        sim.triggerLocalInteract()
        val hud = sim.buildHudState()
        assertEquals(1, hud.ordersServed)
        assertEquals(10, hud.speedTipsEarned)
        assertTrue(hud.peakCombo >= 1)
    }

    @Test
    fun `cooked food in pot triggers burn warning before igniting stove fire`() {
        val soupLevel = LevelCatalog.levels.first { it.id == "w1_l2" }
        val sim = KitchenSimulation(
            level = soupLevel,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        sim.prepTimerPaused = false

        val potCell = (0 until soupLevel.height).flatMap { z ->
            (0 until soupLevel.width).map { x -> sim.grid[z][x] }
        }.first { it.type == StationType.STOVE_POT }

        // Place already-cooked onion soup inside pot and verify burnWarned triggers before fire
        potCell.item = HeldItem(
            kind = ItemKind.POT,
            contents = listOf(
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED),
                IngredientSpec(IngredientType.ONION, ItemPrepState.COOKED)
            ),
            cookProgress = 1f
        )

        var sawWarningBeforeFire = false
        repeat(400) {
            sim.update(0.05f, 0f, 0f, false)
            if (potCell.burnWarned && !potCell.onFire) {
                sawWarningBeforeFire = true
            }
            if (potCell.onFire) return@repeat
        }

        assertTrue("Expected burnWarned alarm before fire started", sawWarningBeforeFire)
        assertTrue("Expected pot cell to ignite when left unattended", potCell.onFire)
        assertEquals(1, sim.dishesBurnt)
    }

    @Test
    fun `opt-in sous chef auto assist chops raw item on nearby chopping board`() {
        val level = LevelCatalog.levels.first()
        val sim = KitchenSimulation(
            level = level,
            isSoloMode = true,
            isHostAuthoritative = true,
            localChefId = "p1",
            sfx = SoundEffectsEngine().apply { muted = true }
        )
        sim.initSoloChefs("P1", ChefSkin.CLASSIC_TOQUE)
        sim.autoAssistEnabled = true

        val boardCell = (0 until level.height).flatMap { z ->
            (0 until level.width).map { x -> sim.grid[z][x] }
        }.first { it.type == StationType.CHOPPING_BOARD }

        boardCell.item = HeldItem(
            kind = ItemKind.INGREDIENT,
            ingredient = IngredientSpec(IngredientType.LETTUCE, ItemPrepState.RAW)
        )
        val buddy = sim.chefs[1]
        buddy.holdingItem = null
        buddy.x = boardCell.x + 0.5f
        buddy.z = boardCell.z + 1.1f

        repeat(100) {
            sim.update(0.05f, 0f, 0f, false)
        }

        assertEquals(ItemPrepState.CHOPPED, boardCell.item?.ingredient?.state)
    }
}


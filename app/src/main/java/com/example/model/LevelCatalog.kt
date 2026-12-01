package com.example.model

/**
 * 24 handcrafted Overcooked-style kitchen levels across 6 distinct 3D worlds.
 * Grid legend (14 columns x 9 rows):
 *   '#' = Wall
 *   '.' = Floor
 *   'I' = Slippery Ice Floor
 *   'A' / 'B' = Paired Teleporter Portals
 *   'V' = Timed Flame Jet Vent
 *   'X' = Decorative Obstacle Pillar
 *   '_' = Hazard gap (lava / river / void)
 *   '=' = Moving bridge (alternates solid/open)
 *   '>' = Conveyor Right
 *   '<' = Conveyor Left
 *   'C' = Counter
 *   'K' = Chopping Board
 *   'P' = Stove Pot (Soup/Pasta)
 *   'G' = Grill Pan (Patty/Fish/Shrimp)
 *   'O' = Brick Oven (Pizza)
 *   'R' = Rice Steamer
 *   'D' = Plate Stack (Clean plates)
 *   'S' = Serving Window
 *   'W' = Wash Sink
 *   'T' = Trash Bin
 *   'F' = Fire Extinguisher
 *   '0'..'9' = Ingredient Crates (mapped via crateOverrides)
 */
object LevelCatalog {

    private fun r(id: String): Recipe = RecipeCatalog.byId(id)!!

    val levels: List<LevelConfig> = listOf(
        // ============================================================
        // WORLD 1: SUNSET BISTRO
        // ============================================================
        LevelConfig(
            id = "w1_l1",
            worldIndex = 0,
            levelIndex = 0,
            title = "1-1 Sunny Patio",
            description = "Chop crisp lettuce & tomatoes to plate fresh Garden Salads.",
            worldTheme = WorldTheme.BISTRO,
            width = 14,
            height = 9,
            shiftSeconds = 150,
            starThresholds = Triple(120, 260, 420),
            recipes = listOf(r("garden_salad")),
            gridRows = listOf(
                "##############",
                "#C1CCKCCKCC2C#",
                "#............#",
                "#..CCC..CCC..#",
                "#..C.C..C.C..#",
                "#............#",
                "#CDCCCTCCWCCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                2 to 1 to IngredientType.LETTUCE,
                11 to 1 to IngredientType.TOMATO
            )
        ),
        LevelConfig(
            id = "w1_l2",
            worldIndex = 0,
            levelIndex = 1,
            title = "1-2 Simmering Pots",
            description = "Boil Onion & Tomato Soups—watch the stove so nothing burns!",
            worldTheme = WorldTheme.BISTRO,
            width = 14,
            height = 9,
            shiftSeconds = 165,
            starThresholds = Triple(160, 320, 500),
            recipes = listOf(r("onion_soup"), r("tomato_soup"), r("garden_salad")),
            gridRows = listOf(
                "##############",
                "#1CCKCCPPCCK2#",
                "#............#",
                "#..C......C..#",
                "#..C..FC..C..#",
                "#............#",
                "#3CDCCWCCCTCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.ONION,
                12 to 1 to IngredientType.TOMATO,
                1 to 6 to IngredientType.LETTUCE
            )
        ),
        LevelConfig(
            id = "w1_l3",
            worldIndex = 0,
            levelIndex = 2,
            title = "1-3 Burger Boulevard",
            description = "Split counter aisles! Pass patties & buns across the center bench.",
            worldTheme = WorldTheme.BISTRO,
            width = 14,
            height = 9,
            shiftSeconds = 180,
            starThresholds = Triple(200, 380, 580),
            recipes = listOf(r("classic_burger"), r("cheeseburger"), r("deluxe_burger")),
            gridRows = listOf(
                "##############",
                "#1C2CKCKCCGCC#",
                "#......C.....#",
                "#......C.....#",
                "#......C.....#",
                "#......C.....#",
                "#3C4CDCWCTSF5#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PATTY,
                3 to 1 to IngredientType.CHEESE,
                1 to 6 to IngredientType.BUN,
                3 to 6 to IngredientType.LETTUCE,
                12 to 6 to IngredientType.TOMATO
            )
        ),
        LevelConfig(
            id = "w1_l4",
            worldIndex = 0,
            levelIndex = 3,
            title = "1-4 Bistro Rush",
            description = "Full Mediterranean dinner service with burgers, salads & soups!",
            worldTheme = WorldTheme.BISTRO,
            width = 14,
            height = 9,
            shiftSeconds = 195,
            starThresholds = Triple(240, 440, 680),
            recipes = listOf(r("classic_burger"), r("cheeseburger"), r("deluxe_burger"), r("tomato_soup")),
            gridRows = listOf(
                "##############",
                "#1C2CKCPCGCK3#",
                "#............#",
                "#..CCC..CCC..#",
                "#......F.....#",
                "#..CCC..CCC..#",
                "#4C5CDCWCTSCC#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PATTY,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.LETTUCE,
                1 to 6 to IngredientType.BUN,
                3 to 6 to IngredientType.CHEESE
            )
        ),

        // ============================================================
        // WORLD 2: NEON SUSHI HARBOUR
        // ============================================================
        LevelConfig(
            id = "w2_l1",
            worldIndex = 1,
            levelIndex = 0,
            title = "2-1 Conveyor Rollers",
            description = "Ride the sushi conveyor belt! Steam rice, slice salmon & roll maki.",
            worldTheme = WorldTheme.SUSHI_HARBOUR,
            width = 14,
            height = 9,
            shiftSeconds = 175,
            starThresholds = Triple(180, 360, 540),
            recipes = listOf(r("salmon_maki"), r("cucumber_maki")),
            gridRows = listOf(
                "##############",
                "#1C2CRCRCKCKC#",
                "#............#",
                "#..>>>>>>>>..#",
                "#..<<<<<<<<..#",
                "#............#",
                "#3C4CDCWCTCCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.RICE,
                3 to 1 to IngredientType.FISH,
                1 to 6 to IngredientType.NORI,
                3 to 6 to IngredientType.LETTUCE
            )
        ),
        LevelConfig(
            id = "w2_l2",
            worldIndex = 1,
            levelIndex = 1,
            title = "2-2 Harbour Pier",
            description = "Toss ingredients across the pier gap and fry crispy shrimp!",
            worldTheme = WorldTheme.SUSHI_HARBOUR,
            width = 14,
            height = 9,
            shiftSeconds = 180,
            starThresholds = Triple(200, 400, 600),
            recipes = listOf(r("shrimp_bowl"), r("salmon_maki")),
            gridRows = listOf(
                "##############",
                "#1C2CKCRCGCKC#",
                "#......_.....#",
                "#......_.....#",
                "#......C.....#",
                "#......_.....#",
                "#3C4CDCWCTSFC#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.RICE,
                3 to 1 to IngredientType.SHRIMP,
                1 to 6 to IngredientType.NORI,
                3 to 6 to IngredientType.FISH
            ),
            hazardWarning = "Don't dash into the harbour water!"
        ),
        LevelConfig(
            id = "w2_l3",
            worldIndex = 1,
            levelIndex = 2,
            title = "2-3 Lantern Express",
            description = "Dual conveyor lanes feed the plating station at breakneck speed.",
            worldTheme = WorldTheme.SUSHI_HARBOUR,
            width = 14,
            height = 9,
            shiftSeconds = 190,
            starThresholds = Triple(240, 460, 700),
            recipes = listOf(r("salmon_maki"), r("cucumber_maki"), r("shrimp_bowl"), r("dragon_roll")),
            gridRows = listOf(
                "##############",
                "#1C2CRCGCKCKC#",
                "#..>>>>>>>>..#",
                "#............#",
                "#..CCC..CCC..#",
                "#..<<<<<<<<..#",
                "#3C4CDCWCTSF5#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.RICE,
                3 to 1 to IngredientType.SHRIMP,
                1 to 6 to IngredientType.NORI,
                3 to 6 to IngredientType.FISH,
                12 to 6 to IngredientType.LETTUCE
            )
        ),
        LevelConfig(
            id = "w2_l4",
            worldIndex = 1,
            levelIndex = 3,
            title = "2-4 Dragon Dockyard",
            description = "Master Dragon Feast Rolls under pressure across twin docks!",
            worldTheme = WorldTheme.SUSHI_HARBOUR,
            width = 14,
            height = 9,
            shiftSeconds = 200,
            starThresholds = Triple(280, 520, 780),
            recipes = listOf(r("dragon_roll"), r("shrimp_bowl"), r("salmon_maki")),
            gridRows = listOf(
                "##############",
                "#1C2CRCRCGCK3#",
                "#.....__.....#",
                "#..>>>>>>>>..#",
                "#.....CC.....#",
                "#.....__.....#",
                "#4C5CDCWCTSFC#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.RICE,
                3 to 1 to IngredientType.SHRIMP,
                12 to 1 to IngredientType.FISH,
                1 to 6 to IngredientType.NORI,
                3 to 6 to IngredientType.LETTUCE
            ),
            hazardWarning = "Pass cooked bowls across the center counter!"
        ),

        // ============================================================
        // WORLD 3: INFERNO VOLCANO GRILL
        // ============================================================
        LevelConfig(
            id = "w3_l1",
            worldIndex = 2,
            levelIndex = 0,
            title = "3-1 Wood-Fired Ridge",
            description = "Bake Margherita & Truffle Pizzas in blazing stone ovens!",
            worldTheme = WorldTheme.VOLCANO_GRILL,
            width = 14,
            height = 9,
            shiftSeconds = 180,
            starThresholds = Triple(210, 420, 640),
            recipes = listOf(r("margherita_pizza"), r("mushroom_pizza")),
            gridRows = listOf(
                "##############",
                "#1C2CKCOOCCK3#",
                "#............#",
                "#..CCC..CCC..#",
                "#......F.....#",
                "#............#",
                "#4CDCCWCCCTCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.DOUGH,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.CHEESE,
                1 to 6 to IngredientType.MUSHROOM
            )
        ),
        LevelConfig(
            id = "w3_l2",
            worldIndex = 2,
            levelIndex = 1,
            title = "3-2 Lava Drawbridge",
            description = "Cross the shifting magma bridge before it retracts!",
            worldTheme = WorldTheme.VOLCANO_GRILL,
            width = 14,
            height = 9,
            shiftSeconds = 190,
            starThresholds = Triple(240, 460, 700),
            recipes = listOf(r("margherita_pizza"), r("pepperoni_pizza")),
            gridRows = listOf(
                "##############",
                "#1C2CKCOOCKC3#",
                "#.....__.....#",
                "#.....==.....#",
                "#.....==.....#",
                "#.....__.....#",
                "#4C5CDCWCTSFC#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.DOUGH,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.PEPPERONI,
                1 to 6 to IngredientType.CHEESE,
                3 to 6 to IngredientType.MUSHROOM
            ),
            hasMovingBridges = true,
            hazardWarning = "Shifting magma bridges retract every 8 seconds!"
        ),
        LevelConfig(
            id = "w3_l3",
            worldIndex = 2,
            levelIndex = 2,
            title = "3-3 Magma Kitchen",
            description = "Double grills, double ovens, and sizzling fires if you lose focus!",
            worldTheme = WorldTheme.VOLCANO_GRILL,
            width = 14,
            height = 9,
            shiftSeconds = 200,
            starThresholds = Triple(270, 520, 780),
            recipes = listOf(r("pepperoni_pizza"), r("mushroom_pizza"), r("cheeseburger")),
            gridRows = listOf(
                "##############",
                "#1C2CKCOOGCK3#",
                "#.._......_..#",
                "#..=..FC..=..#",
                "#.._......_..#",
                "#............#",
                "#4C5CDCWCTS67#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.DOUGH,
                3 to 1 to IngredientType.PEPPERONI,
                12 to 1 to IngredientType.PATTY,
                1 to 6 to IngredientType.CHEESE,
                3 to 6 to IngredientType.TOMATO,
                11 to 6 to IngredientType.MUSHROOM,
                12 to 6 to IngredientType.BUN
            ),
            hasMovingBridges = true
        ),
        LevelConfig(
            id = "w3_l4",
            worldIndex = 2,
            levelIndex = 3,
            title = "3-4 Caldera Inferno",
            description = "Volcano finale! Keep the extinguisher close and combos blazing!",
            worldTheme = WorldTheme.VOLCANO_GRILL,
            width = 14,
            height = 9,
            shiftSeconds = 210,
            starThresholds = Triple(320, 600, 900),
            recipes = listOf(r("pepperoni_pizza"), r("cheeseburger"), r("margherita_pizza"), r("mushroom_pizza")),
            gridRows = listOf(
                "##############",
                "#1C2CKCOOGCK3#",
                "#.....__.....#",
                "#..>>.==.<<..#",
                "#..F..==.....#",
                "#.....__.....#",
                "#4C5CDCWCTS67#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.DOUGH,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.PEPPERONI,
                1 to 6 to IngredientType.CHEESE,
                3 to 6 to IngredientType.PATTY,
                11 to 6 to IngredientType.BUN,
                12 to 6 to IngredientType.MUSHROOM
            ),
            hasMovingBridges = true
        ),

        // ============================================================
        // WORLD 4: ORBIT ZERO-G DINER
        // ============================================================
        LevelConfig(
            id = "w4_l1",
            worldIndex = 3,
            levelIndex = 0,
            title = "4-1 Nebula Noodles",
            description = "Simmer Galactic Pasta across orbital conveyor belts!",
            worldTheme = WorldTheme.ZERO_G_DINER,
            width = 14,
            height = 9,
            shiftSeconds = 190,
            starThresholds = Triple(240, 480, 720),
            recipes = listOf(r("galactic_pasta"), r("tomato_soup")),
            gridRows = listOf(
                "##############",
                "#1C2CKCPPPCK3#",
                "#..>>>>>>>>..#",
                "#............#",
                "#.....FC.....#",
                "#..<<<<<<<<..#",
                "#4CDCCWCCCTCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.MUSHROOM,
                1 to 6 to IngredientType.ONION
            )
        ),
        LevelConfig(
            id = "w4_l2",
            worldIndex = 3,
            levelIndex = 1,
            title = "4-2 Airlock Bridges",
            description = "Coordinate across retracting airlocks for Dragon Rolls & Pasta!",
            worldTheme = WorldTheme.ZERO_G_DINER,
            width = 14,
            height = 9,
            shiftSeconds = 200,
            starThresholds = Triple(280, 540, 820),
            recipes = listOf(r("galactic_pasta"), r("dragon_roll"), r("shrimp_bowl")),
            gridRows = listOf(
                "##############",
                "#1C2CPRCGCK37#",
                "#.....__.....#",
                "#.....==.....#",
                "#..CCC==CCC..#",
                "#.....__.....#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.RICE,
                11 to 1 to IngredientType.SHRIMP,
                12 to 1 to IngredientType.MUSHROOM,
                1 to 6 to IngredientType.FISH,
                3 to 6 to IngredientType.TOMATO,
                11 to 6 to IngredientType.NORI,
                12 to 6 to IngredientType.LETTUCE
            ),
            hasMovingBridges = true
        ),
        LevelConfig(
            id = "w4_l3",
            worldIndex = 3,
            levelIndex = 2,
            title = "4-3 Starlight Buffet",
            description = "Every station in the galaxy! Pizzas, burgers, and cosmic pasta.",
            worldTheme = WorldTheme.ZERO_G_DINER,
            width = 14,
            height = 9,
            shiftSeconds = 210,
            starThresholds = Triple(320, 620, 940),
            recipes = listOf(r("galactic_pasta"), r("pepperoni_pizza"), r("cheeseburger")),
            gridRows = listOf(
                "##############",
                "#1C2CKPOGCK37#",
                "#..>>>>>>>>..#",
                "#.._..FC.._..#",
                "#..=......=..#",
                "#..<<<<<<<<..#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.DOUGH,
                11 to 1 to IngredientType.PATTY,
                12 to 1 to IngredientType.BUN,
                1 to 6 to IngredientType.TOMATO,
                3 to 6 to IngredientType.CHEESE,
                11 to 6 to IngredientType.PEPPERONI,
                12 to 6 to IngredientType.MUSHROOM
            ),
            hasMovingBridges = true
        ),
        LevelConfig(
            id = "w4_l4",
            worldIndex = 3,
            levelIndex = 3,
            title = "4-4 Grand Cosmic Feast",
            description = "The ultimate culinary trial—master every appliance & conveyor!",
            worldTheme = WorldTheme.ZERO_G_DINER,
            width = 14,
            height = 9,
            shiftSeconds = 225,
            starThresholds = Triple(380, 720, 1100),
            recipes = listOf(
                r("galactic_pasta"),
                r("shrimp_bowl"),
                r("pepperoni_pizza"),
                r("cheeseburger")
            ),
            gridRows = listOf(
                "##############",
                "#1C20KPOGRCK3#",
                "#.....__.....#",
                "#..>>.==.<<..#",
                "#..7..FC..8..#",
                "#.....__.....#",
                "#4C5CDCWCTS69#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.DOUGH,
                4 to 1 to IngredientType.MUSHROOM,
                12 to 1 to IngredientType.RICE,
                3 to 4 to IngredientType.BUN,
                10 to 4 to IngredientType.SHRIMP,
                1 to 6 to IngredientType.TOMATO,
                3 to 6 to IngredientType.PATTY,
                11 to 6 to IngredientType.CHEESE,
                12 to 6 to IngredientType.PEPPERONI
            ),
            hasMovingBridges = true,
            hazardWarning = "Cosmic Finale: Watch conveyors, airlocks, and fires!"
        ),

        // ============================================================
        // WORLD 5: FROSTBITE GLACIER LODGE
        // ============================================================
        LevelConfig(
            id = "w5_l1",
            worldIndex = 4,
            levelIndex = 0,
            title = "5-1 Slippery Chalet",
            description = "Slide across frozen ice tiles to simmer hot Forest Bisque & Onion Soup!",
            worldTheme = WorldTheme.GLACIER_LODGE,
            width = 14,
            height = 9,
            shiftSeconds = 185,
            starThresholds = Triple(220, 440, 680),
            recipes = listOf(r("mushroom_bisque"), r("onion_soup"), r("tomato_soup")),
            gridRows = listOf(
                "##############",
                "#1C2CKCPPPCK3#",
                "#..IIIIIIII..#",
                "#..I.X..X.I..#",
                "#..IIIIIIII..#",
                "#.....FC.....#",
                "#4CDCCWCCCTCS#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.MUSHROOM,
                3 to 1 to IngredientType.ONION,
                12 to 1 to IngredientType.TOMATO,
                1 to 6 to IngredientType.LETTUCE
            ),
            hazardWarning = "Watch your footing—ice floors carry momentum!"
        ),
        LevelConfig(
            id = "w5_l2",
            worldIndex = 4,
            levelIndex = 1,
            title = "5-2 Portal Glacier",
            description = "Step onto glowing Portal Pads A & B to cross the glacial chasm!",
            worldTheme = WorldTheme.GLACIER_LODGE,
            width = 14,
            height = 9,
            shiftSeconds = 195,
            starThresholds = Triple(260, 500, 760),
            recipes = listOf(r("scampi_pasta"), r("mushroom_bisque")),
            gridRows = listOf(
                "##############",
                "#1C2CKCPGCKC3#",
                "#.....__.....#",
                "#.AII.__.IIB.#",
                "#.....CC.....#",
                "#.....__.....#",
                "#4C5CDCWCTS6F#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.SHRIMP,
                12 to 1 to IngredientType.CHEESE,
                1 to 6 to IngredientType.MUSHROOM,
                3 to 6 to IngredientType.ONION,
                11 to 6 to IngredientType.TOMATO
            ),
            hazardWarning = "Use Portals A & B to warp across the glacial gap!"
        ),
        LevelConfig(
            id = "w5_l3",
            worldIndex = 4,
            levelIndex = 2,
            title = "5-3 Frozen Conveyor",
            description = "Icy walkways meet fast conveyor lanes and shifting ice bridges!",
            worldTheme = WorldTheme.GLACIER_LODGE,
            width = 14,
            height = 9,
            shiftSeconds = 205,
            starThresholds = Triple(290, 560, 850),
            recipes = listOf(r("scampi_pasta"), r("cheeseburger"), r("tomato_soup")),
            gridRows = listOf(
                "##############",
                "#1C2CKCPGCK37#",
                "#.I>>>>>>>>I.#",
                "#.._..==.._..#",
                "#..I..FC..I..#",
                "#.I<<<<<<<<I.#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.SHRIMP,
                11 to 1 to IngredientType.CHEESE,
                12 to 1 to IngredientType.PATTY,
                1 to 6 to IngredientType.BUN,
                3 to 6 to IngredientType.TOMATO,
                11 to 6 to IngredientType.ONION,
                12 to 6 to IngredientType.MUSHROOM
            ),
            hasMovingBridges = true
        ),
        LevelConfig(
            id = "w5_l4",
            worldIndex = 4,
            levelIndex = 3,
            title = "5-4 Avalanche Peak",
            description = "Master ice drift, twin warp portals, and pillar mazes!",
            worldTheme = WorldTheme.GLACIER_LODGE,
            width = 14,
            height = 9,
            shiftSeconds = 215,
            starThresholds = Triple(340, 640, 960),
            recipes = listOf(r("scampi_pasta"), r("mushroom_bisque"), r("deluxe_burger")),
            gridRows = listOf(
                "##############",
                "#1C29KCPGCK37#",
                "#..IX.==.XI..#",
                "#.AII.==.IIB.#",
                "#.....FC.....#",
                "#..I..__..I..#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.SHRIMP,
                4 to 1 to IngredientType.ONION,
                11 to 1 to IngredientType.CHEESE,
                12 to 1 to IngredientType.PATTY,
                1 to 6 to IngredientType.BUN,
                3 to 6 to IngredientType.LETTUCE,
                11 to 6 to IngredientType.TOMATO,
                12 to 6 to IngredientType.MUSHROOM
            ),
            hasMovingBridges = true,
            hazardWarning = "Portals + shifting bridges + ice floors!"
        ),

        // ============================================================
        // WORLD 6: SUGAR KINGDOM CASTLE
        // ============================================================
        LevelConfig(
            id = "w6_l1",
            worldIndex = 5,
            levelIndex = 0,
            title = "6-1 Courtyard Jets",
            description = "Dodge erupting castle flame vents while baking Royal Pizzas!",
            worldTheme = WorldTheme.CANDY_CASTLE,
            width = 14,
            height = 9,
            shiftSeconds = 195,
            starThresholds = Triple(280, 540, 820),
            recipes = listOf(r("pepperoni_pizza"), r("mushroom_pizza"), r("margherita_pizza")),
            gridRows = listOf(
                "##############",
                "#1C2CKCOOCKC3#",
                "#...V....V...#",
                "#..X.CCFC.X..#",
                "#...V....V...#",
                "#............#",
                "#4C5CDCWCTS6F#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.DOUGH,
                3 to 1 to IngredientType.TOMATO,
                12 to 1 to IngredientType.CHEESE,
                1 to 6 to IngredientType.PEPPERONI,
                3 to 6 to IngredientType.MUSHROOM,
                11 to 6 to IngredientType.ONION
            ),
            hasFlameJets = true,
            hazardWarning = "Floor vents erupt every 6 seconds—dodge the glow!"
        ),
        LevelConfig(
            id = "w6_l2",
            worldIndex = 5,
            levelIndex = 1,
            title = "6-2 Arcane Banquet",
            description = "Warp between Sugar Towers A & B while dodging turret flames!",
            worldTheme = WorldTheme.CANDY_CASTLE,
            width = 14,
            height = 9,
            shiftSeconds = 205,
            starThresholds = Triple(310, 600, 900),
            recipes = listOf(r("dragon_roll"), r("scampi_pasta"), r("shrimp_bowl")),
            gridRows = listOf(
                "##############",
                "#1C2CRCPGCK37#",
                "#..V..__..V..#",
                "#.A...==...B.#",
                "#..X..FC..X..#",
                "#.....__.....#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.RICE,
                11 to 1 to IngredientType.SHRIMP,
                12 to 1 to IngredientType.CHEESE,
                1 to 6 to IngredientType.FISH,
                3 to 6 to IngredientType.NORI,
                11 to 6 to IngredientType.TOMATO,
                12 to 6 to IngredientType.LETTUCE
            ),
            hasMovingBridges = true,
            hasFlameJets = true
        ),
        LevelConfig(
            id = "w6_l3",
            worldIndex = 5,
            levelIndex = 2,
            title = "6-3 Candy Carousel",
            description = "Conveyors, slippery icing tiles, and flame jets in royal chaos!",
            worldTheme = WorldTheme.CANDY_CASTLE,
            width = 14,
            height = 9,
            shiftSeconds = 215,
            starThresholds = Triple(350, 680, 1020),
            recipes = listOf(r("pepperoni_pizza"), r("cheeseburger"), r("scampi_pasta")),
            gridRows = listOf(
                "##############",
                "#1C2CKPOGCK37#",
                "#.I>>>>>>>>I.#",
                "#..V..FC..V..#",
                "#.A.XX==XX.B.#",
                "#.I<<<<<<<<I.#",
                "#4C5CDCWCTS68#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.DOUGH,
                11 to 1 to IngredientType.PATTY,
                12 to 1 to IngredientType.BUN,
                1 to 6 to IngredientType.TOMATO,
                3 to 6 to IngredientType.CHEESE,
                11 to 6 to IngredientType.SHRIMP,
                12 to 6 to IngredientType.PEPPERONI
            ),
            hasMovingBridges = true,
            hasFlameJets = true,
            hazardWarning = "Everything at once: conveyors, ice, portals, and vents!"
        ),
        LevelConfig(
            id = "w6_l4",
            worldIndex = 5,
            levelIndex = 3,
            title = "6-4 Royal Grand Finale",
            description = "The ultimate Overcooked-style gauntlet across every hazard!",
            worldTheme = WorldTheme.CANDY_CASTLE,
            width = 14,
            height = 9,
            shiftSeconds = 230,
            starThresholds = Triple(420, 780, 1200),
            recipes = listOf(
                r("scampi_pasta"),
                r("pepperoni_pizza"),
                r("dragon_roll"),
                r("deluxe_burger")
            ),
            gridRows = listOf(
                "##############",
                "#1C20KPOGRCK3#",
                "#.A.V.==.V.B.#",
                "#..>>.FC.<<..#",
                "#..79I==I58..#",
                "#..X..__..X..#",
                "#4C5CDCWCTS69#",
                "#............#",
                "##############"
            ),
            crateOverrides = mapOf(
                1 to 1 to IngredientType.PASTA,
                3 to 1 to IngredientType.DOUGH,
                4 to 1 to IngredientType.RICE,
                12 to 1 to IngredientType.SHRIMP,
                3 to 4 to IngredientType.BUN,
                4 to 4 to IngredientType.FISH,
                9 to 4 to IngredientType.LETTUCE,
                10 to 4 to IngredientType.NORI,
                1 to 6 to IngredientType.TOMATO,
                3 to 6 to IngredientType.PATTY,
                11 to 6 to IngredientType.CHEESE,
                12 to 6 to IngredientType.PEPPERONI
            ),
            hasMovingBridges = true,
            hasFlameJets = true,
            hazardWarning = "Grand Finale: Master every appliance, portal, and hazard!"
        )
    )

    fun get(worldIndex: Int, levelIndex: Int): LevelConfig {
        return levels.firstOrNull { it.worldIndex == worldIndex && it.levelIndex == levelIndex }
            ?: levels.first()
    }

    fun forWorld(worldIndex: Int): List<LevelConfig> = levels.filter { it.worldIndex == worldIndex }
}

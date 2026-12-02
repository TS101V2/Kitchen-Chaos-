package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.engine.GlbParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlbModelLoaderTest {

    private val expectedRuntimeModels = listOf(
        "models/chef_playable.glb",
        "models/station_counter.glb",
        "models/station_stove.glb",
        "models/station_serving_counter.glb",
        "models/utensil_plate_clean.glb",
        "models/utensil_cooking_pot.glb",
        "models/utensil_frying_pan.glb",
        "models/ing_tomato_whole.glb",
        "models/ing_tomato_sliced.glb",
        "models/ing_lettuce_whole.glb",
        "models/ing_onion_whole.glb",
        "models/ing_mushroom_whole.glb",
        "models/ing_cheese_wedge.glb",
        "models/ing_fish_fillet.glb",
        "models/ing_shrimp_cooked.glb",
        "models/ing_patty_cooked.glb"
    )

    @Test
    fun `all 16 runtime glb models parse cleanly with valid geometry ground pivots and png textures`() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        val actualFiles = assets.list("models")?.toSet().orEmpty()
        assertEquals(expectedRuntimeModels.size, actualFiles.size)

        for (assetPath in expectedRuntimeModels) {
            val model = assets.open(assetPath).use { GlbParser.parse(it, assetPath) }
            assertTrue("Expected parts in $assetPath", model.parts.isNotEmpty())
            assertTrue("Expected triangles in $assetPath", model.totalTriangles > 0)
            assertTrue("Expected materials in $assetPath", model.materials.isNotEmpty())

            // Every model is centered and grounded flush near Y = 0
            assertTrue(
                "$assetPath minY=${model.bounds.minY} must sit near 0",
                abs(model.bounds.minY) < 0.02f
            )
            assertTrue(
                "$assetPath height=${model.bounds.height} must be positive",
                model.bounds.height > 0.03f
            )
            assertTrue(
                "$assetPath footprint ${model.bounds.width}x${model.bounds.depth} fits tile grid",
                model.bounds.width <= 1.25f && model.bounds.depth <= 1.25f
            )

            // Every part has valid indices, finite coordinates/normals, and OpenGL ES 2.0 compatible vertex count
            for (part in model.parts) {
                assertTrue("${part.name} empty indices", part.indices.isNotEmpty())
                assertTrue("${part.name} non-triangular index count", part.indices.size % 3 == 0)
                assertTrue("${part.name} exceeds ES2 vertex limit", part.vertexCount < 65535)
                assertEquals(part.vertexCount * 3, part.normals.size)
                assertEquals(part.vertexCount * 2, part.uvs.size)

                for (pos in part.positions) {
                    assertTrue("${part.name} has non-finite position", pos.isFinite())
                }
                for (uv in part.uvs) {
                    assertTrue("${part.name} has invalid UV $uv", uv.isFinite() && uv in -0.05f..1.05f)
                }
                for (rawIdx in part.indices) {
                    val idx = rawIdx.toInt() and 0xFFFF
                    assertTrue("${part.name} index $idx >= ${part.vertexCount}", idx < part.vertexCount)
                }
            }

            // Embedded PNG textures must have valid PNG header bytes
            val texturedMats = model.materials.filter { it.texturePngBytes != null }
            for (mat in texturedMats) {
                val png = mat.texturePngBytes!!
                assertTrue("${mat.name} PNG too small", png.size > 32)
                assertEquals(0x89.toByte(), png[0])
                assertEquals(0x50.toByte(), png[1]) // 'P'
                assertEquals(0x4E.toByte(), png[2]) // 'N'
                assertEquals(0x47.toByte(), png[3]) // 'G'
            }
        }
    }

    @Test
    fun `chef counter and stove glb assets expose required named subparts for runtime animation and tinting`() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets

        val chef = assets.open("models/chef_playable.glb").use { GlbParser.parse(it, "chef_playable.glb") }
        val chefPartNames = chef.parts.map { it.name }.toSet()
        assertTrue(chefPartNames.contains("ChefToque"))
        assertTrue(chefPartNames.contains("ChefApronScarf"))
        assertTrue(chefPartNames.contains("ChefArms"))
        assertTrue(chefPartNames.contains("ChefHands"))
        assertTrue(chefPartNames.contains("ChefEyes"))
        assertTrue(chefPartNames.contains("ChefEyeGlint"))

        val stove = assets.open("models/station_stove.glb").use { GlbParser.parse(it, "station_stove.glb") }
        val stovePartNames = stove.parts.map { it.name }.toSet()
        assertTrue(stovePartNames.contains("CopperPotOnStove"))
        assertTrue(stovePartNames.contains("BurnerAndOvenGlow"))
        assertNotNull(stove.materials.firstOrNull { it.emissive.any { e -> e > 0.1f } })

        val counter = assets.open("models/station_counter.glb").use { GlbParser.parse(it, "station_counter.glb") }
        val counterPartNames = counter.parts.map { it.name }.toSet()
        assertTrue(counterPartNames.contains("CounterTop"))
        assertTrue(counterPartNames.contains("CabinetBody"))
        assertTrue(counterPartNames.contains("CabinetDrawerFront"))
        assertTrue(counterPartNames.contains("BrassPulls"))
        assertTrue(counterPartNames.contains("CornerFeet"))
        assertTrue("station_counter.glb should remain mobile-optimized (<= 3000 tris)", counter.totalTriangles <= 3000)
    }

    @Test
    fun `glb parser rejects invalid or truncated binaries`() {
        try {
            GlbParser.parse(byteArrayOf(1, 2, 3, 4), "bad.glb")
            fail("Expected truncated GLB to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        val badMagic = ByteArray(24) { 0x41 }
        try {
            GlbParser.parse(badMagic, "bad_magic.glb")
            fail("Expected invalid magic GLB to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}

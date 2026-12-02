package com.example.engine

import android.content.res.AssetManager
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.ChefTrail
import com.example.model.HeldItem
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemKind
import com.example.model.ItemPrepState
import com.example.model.ParticleShape
import com.example.model.StationCell
import com.example.model.StationType
import com.example.model.WorldTheme
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

import com.example.data.ResolvedRenderProfile

class Kitchen3DRenderer(
    private val assetManager: AssetManager? = null,
    private val simulationProvider: () -> KitchenSimulation?,
    private val onFrameTick: (dt: Float) -> Unit
) : GLSurfaceView.Renderer {

    private val gl = StudioGlContext()
    private val meshes: MeshBundle
        get() = gl.meshes

    private var lastFrameNs = System.nanoTime()
    private var animTime = 0f

    @Volatile
    var renderProfile: ResolvedRenderProfile = ResolvedRenderProfile(
        fpsLimit = 60,
        resolutionScale = 1.0f,
        shadowQuality = 2,
        ambientOcclusion = true,
        outlinesEnabled = true,
        lightingQuality = 1,
        textureDetail = 2,
        particleQuality = 2
    )

    @Volatile
    var cameraFollowEnabled: Boolean = true

    @Volatile
    var currentFps: Int = 60
        private set

    @Volatile
    var avgFrameMs: Float = 16.6f
        private set

    private var fpsAccumNs: Long = 0L
    private var fpsFrames: Int = 0

    // Zero-allocation reusable style & cached GLB lambdas
    private val styleScratch = GlbPartStyle()
    private var curCounterR = 0.80f
    private var curCounterG = 0.32f
    private var curCounterB = 0.22f
    private var curCounterRecolor = 0f
    private var curCounterTargetBoost = 0f

    private var curStoveGlow = false
    private var curStoveTargetBoost = 0f

    private val heldItemCallback: (HeldItem, Float, Float, Float, Float) -> Unit = { item, ix, iy, iz, yawDeg ->
        drawHeldItem(item, ix, iy, iz, yawDeg, simmering = false)
    }

    private val dirtyPlateStyleOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle = { _, _ ->
        styleScratch.set(tintR = 0.72f, tintG = 0.64f, tintB = 0.52f, recolorMix = 0.68f)
    }

    private val burntIngredientStyleOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle = { _, _ ->
        styleScratch.set(tintR = 0.20f, tintG = 0.17f, tintB = 0.16f, recolorMix = 0.88f)
    }

    private val rawPattyStyleOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle = { _, _ ->
        styleScratch.set(tintR = 0.96f, tintG = 0.50f, tintB = 0.48f, recolorMix = 0.72f)
    }

    private val rawShrimpStyleOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle = { _, _ ->
        styleScratch.set(tintR = 0.74f, tintG = 0.76f, tintB = 0.82f, recolorMix = 0.62f)
    }

    private val counterMaterialOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle? = { part, _ ->
        when (part.name) {
            "CabinetDrawerFront" -> styleScratch.set(
                tintR = curCounterR,
                tintG = curCounterG,
                tintB = curCounterB,
                recolorMix = curCounterRecolor
            )
            "CounterTop" -> if (curCounterTargetBoost > 0f) {
                styleScratch.set(emissiveBoost = curCounterTargetBoost * 0.6f)
            } else null
            else -> null
        }
    }

    private val stovePartFilter: (GlbGpuPart) -> Boolean = { it.name != "CopperPotOnStove" }

    private val stoveMaterialOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle? = { part, _ ->
        when (part.name) {
            "BurnerAndOvenGlow" -> styleScratch.set(
                emissiveBoost = if (curStoveGlow) 0.55f else -0.02f,
                tintR = if (curStoveGlow) 1.0f else 0.58f,
                tintG = if (curStoveGlow) 0.75f else 0.42f,
                tintB = if (curStoveGlow) 0.45f else 0.36f,
                outlineWidth = 0f
            )
            "StoveCooktop" -> if (curStoveTargetBoost > 0f) {
                styleScratch.set(emissiveBoost = curStoveTargetBoost * 0.5f)
            } else null
            else -> null
        }
    }

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        gl.updateRenderProfile(renderProfile)
        gl.initGl(config, assetManager)
        lastFrameNs = System.nanoTime()
        fpsAccumNs = 0L
        fpsFrames = 0
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
        val ratio = width.toFloat() / height.coerceAtLeast(1).toFloat()
        val fov = when {
            ratio >= 1.9f -> 31f
            ratio >= 1.5f -> 34f
            else -> 42f
        }
        gl.setPerspective(width, height, fov, near = 0.5f, far = 70f)
    }

    override fun onDrawFrame(unused: GL10?) {
        val now = System.nanoTime()
        val elapsedNs = (now - lastFrameNs).coerceAtLeast(1_000_000L)
        val dt = (elapsedNs / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = now
        animTime += dt

        fpsAccumNs += elapsedNs
        fpsFrames++
        if (fpsAccumNs >= 450_000_000L && fpsFrames > 0) {
            val sec = fpsAccumNs / 1_000_000_000.0
            currentFps = (fpsFrames / sec).toInt().coerceIn(1, 240)
            avgFrameMs = ((fpsAccumNs / fpsFrames.toDouble()) / 1_000_000.0).toFloat()
            fpsAccumNs = 0L
            fpsFrames = 0
        }

        val profile = renderProfile
        gl.updateRenderProfile(profile)

        onFrameTick(dt)

        val sim = simulationProvider()
        val theme = sim?.level?.worldTheme ?: WorldTheme.BISTRO
        setWorldBackdropColor(theme)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (sim != null) {
            gl.useMainProgram(GLES20.GL_BACK)
            setWorldBounceLight(theme)

            val centerX = sim.level.width * 0.5f
            val centerZ = sim.level.height * 0.5f
            val localChef = sim.getLocalChef()
            val followWeight = if (cameraFollowEnabled) 0.14f else 0f
            val targetX = centerX + ((localChef?.x ?: centerX) - centerX) * followWeight
            val targetZ = centerZ + ((localChef?.z ?: centerZ) - centerZ) * followWeight * 0.85f

            val shakeX = if (sim.screenShake > 0f) (Random.nextFloat() - 0.5f) * sim.screenShake * 0.4f else 0f
            val shakeY = if (sim.screenShake > 0f) (Random.nextFloat() - 0.5f) * sim.screenShake * 0.3f else 0f

            gl.updateViewProjection(
                eyeX = targetX + shakeX,
                eyeY = 11.8f + shakeY,
                eyeZ = targetZ + 8.8f,
                centerX = targetX,
                centerY = 0.20f,
                centerZ = targetZ + 0.15f
            )

            drawWorldEnvironmentBase(sim)

            for (z in 0 until sim.level.height) {
                for (x in 0 until sim.level.width) {
                    val cell = sim.grid[z][x]
                    val isTargeted = (x == sim.highlightedX && z == sim.highlightedZ)
                    drawStationCell(sim, cell, isTargeted)
                }
            }

            // Throw landing arc + reticle preview when holding a throwable ingredient
            if (localChef != null && localChef.respawnTimer <= 0f && localChef.holdingItem?.kind == ItemKind.INGREDIENT) {
                drawThrowArcPreview(sim, localChef)
            }

            for (proj in sim.projectiles) {
                drawHeldItem(proj.item, proj.x, proj.y, proj.z, animTime * 240f, simmering = false)
            }

            val showShadows = profile.shadowQuality > 0
            for (fi in sim.floorItems) {
                if (showShadows) {
                    gl.drawMesh(meshes.cylinder, fi.x + 0.03f, 0.015f, fi.z + 0.03f, 0.42f, 0.018f, 0.42f, 0f, 0.06f, 0.05f, 0.05f, 0.30f, 0f, 0f)
                }
                drawHeldItem(fi.item, fi.x, 0.05f + fi.yOffset, fi.z, fi.rotY, simmering = false)
            }

            for (chef in sim.chefs) {
                if (chef.respawnTimer <= 0f) {
                    gl.drawChefBody(chef, animTime, isActive = (chef == localChef), drawHeldItemFn = heldItemCallback)
                }
            }

            for (p in sim.particles) {
                val alpha = (p.life / p.maxLife).coerceIn(0f, 1f)
                val rot = animTime * 200f + p.spin
                when (p.shape) {
                    ParticleShape.SPHERE -> gl.drawMesh(
                        meshes.sphere,
                        p.x, p.y, p.z,
                        p.size * alpha, p.size * alpha, p.size * alpha,
                        0f, p.r, p.g, p.b, alpha * 0.92f, 0.35f, 0.10f
                    )
                    ParticleShape.SPARK -> gl.drawMesh(
                        meshes.spark,
                        p.x, p.y, p.z,
                        p.size * alpha * 1.15f, p.size * alpha * 1.4f, p.size * alpha * 1.15f,
                        rot, p.r, p.g, p.b, alpha, 0.55f, 0.35f
                    )
                    ParticleShape.CONFETTI -> gl.drawMesh(
                        meshes.bevelBox,
                        p.x, p.y, p.z,
                        p.size * 1.4f, p.size * 0.35f, p.size * 0.9f,
                        rot * 1.4f, p.r, p.g, p.b, alpha, 0.45f, 0.30f
                    )
                }
            }
        }

        // Frame-rate pacing when FPS cap is active (30 or 60 FPS)
        val cap = profile.fpsLimit
        if (cap > 0) {
            val targetNs = 1_000_000_000L / cap
            val workNs = System.nanoTime() - now
            val remainMs = (targetNs - workNs - 1_200_000L) / 1_000_000L
            if (remainMs in 1..34) {
                try {
                    Thread.sleep(remainMs)
                } catch (_: InterruptedException) {
                }
            }
        }
    }

    private fun drawThrowArcPreview(sim: KitchenSimulation, chef: com.example.model.ChefEntity) {
        val landing = sim.predictThrowLanding(chef) ?: return
        val lx = landing.first
        val lz = landing.second
        val gx = lx.toInt().coerceIn(0, sim.level.width - 1)
        val gz = lz.toInt().coerceIn(0, sim.level.height - 1)
        val targetCell = sim.grid[gz][gx]
        val endY = if (targetCell.isSolid() && targetCell.type != StationType.HAZARD_GAP) 0.84f else 0.06f

        val startX = chef.x + sin(chef.facingYaw) * 0.45f
        val startZ = chef.z + cos(chef.facingYaw) * 0.45f
        val startY = 0.72f

        for (step in 1..4) {
            val t = step / 5f
            val px = startX + (lx - startX) * t
            val pz = startZ + (lz - startZ) * t
            val arcLift = sin(t * Math.PI.toFloat()) * 0.85f
            val py = startY + (endY - startY) * t + arcLift
            val dotScale = 0.09f + 0.02f * sin(animTime * 10f - step)
            gl.drawMesh(meshes.sphere, px, py, pz, dotScale, dotScale, dotScale, 0f, 0.40f, 0.96f, 1.0f, 0.88f, 0.65f, 0.1f)
        }

        val pulse = 0.52f + 0.08f * sin(animTime * 9f)
        gl.drawMesh(meshes.ring, lx, endY + 0.01f, lz, pulse, 0.03f, pulse, animTime * 70f, 0.35f, 0.96f, 1.0f, 0.90f, 0.72f, 0.1f)
        gl.drawMesh(meshes.dome, lx, endY + 0.01f, lz, 0.16f, 0.06f, 0.16f, 0f, 1.0f, 0.90f, 0.28f, 0.92f, 0.75f, 0.1f)
    }

    private fun setWorldBounceLight(theme: WorldTheme) {
        when (theme) {
            WorldTheme.BISTRO -> gl.setBounceLight(0.90f, 0.72f, 0.58f)
            WorldTheme.SUSHI_HARBOUR -> gl.setBounceLight(0.38f, 0.78f, 0.96f)
            WorldTheme.VOLCANO_GRILL -> gl.setBounceLight(1.0f, 0.48f, 0.24f)
            WorldTheme.ZERO_G_DINER -> gl.setBounceLight(0.46f, 0.70f, 1.0f)
            WorldTheme.GLACIER_LODGE -> gl.setBounceLight(0.58f, 0.88f, 1.0f)
            WorldTheme.CANDY_CASTLE -> gl.setBounceLight(0.96f, 0.68f, 0.88f)
        }
    }

    private fun setWorldBackdropColor(theme: WorldTheme) {
        when (theme) {
            WorldTheme.BISTRO -> GLES20.glClearColor(0.32f, 0.64f, 0.86f, 1f)
            WorldTheme.SUSHI_HARBOUR -> GLES20.glClearColor(0.08f, 0.22f, 0.38f, 1f)
            WorldTheme.VOLCANO_GRILL -> GLES20.glClearColor(0.24f, 0.08f, 0.06f, 1f)
            WorldTheme.ZERO_G_DINER -> GLES20.glClearColor(0.08f, 0.09f, 0.24f, 1f)
            WorldTheme.GLACIER_LODGE -> GLES20.glClearColor(0.52f, 0.82f, 0.96f, 1f)
            WorldTheme.CANDY_CASTLE -> GLES20.glClearColor(0.92f, 0.64f, 0.84f, 1f)
        }
    }

    private fun drawWorldEnvironmentBase(sim: KitchenSimulation) {
        val w = sim.level.width.toFloat()
        val h = sim.level.height.toFloat()
        // Dark grout bed directly beneath tiles so beveled floor slabs have crisp tile lines
        gl.drawMesh(meshes.cube, w * 0.5f, -0.09f, h * 0.5f, w - 0.1f, 0.06f, h - 0.1f, 0f, 0.20f, 0.16f, 0.15f, 1f, 0.02f, 0.02f)

        when (sim.level.worldTheme) {
            WorldTheme.BISTRO -> {
                gl.drawMesh(meshes.bevelBox, w * 0.5f, -0.35f, h * 0.5f, w + 1.4f, 0.50f, h + 1.4f, 0f, 0.74f, 0.44f, 0.26f, 1f, 0.02f, 0.06f)
                gl.drawMesh(meshes.cube, w * 0.5f, -0.62f, h * 0.5f, w + 18f, 0.16f, h + 16f, 0f, 0.52f, 0.74f, 0.34f, 1f, 0.02f, 0.04f)
                drawBistroPottedTree(-1.1f, 1.5f)
                drawBistroPottedTree(w + 1.1f, 1.5f)
                drawBistroPottedTree(-1.1f, h - 1.5f)
                drawBistroPottedTree(w + 1.1f, h - 1.5f)
                // Bistro string light poles along deck corners
                drawBistroStringLight(-1.0f, h * 0.5f)
                drawBistroStringLight(w + 1.0f, h * 0.5f)
            }
            WorldTheme.SUSHI_HARBOUR -> {
                val wave = sin(animTime * 2.0f) * 0.05f
                gl.drawMesh(meshes.cube, w * 0.5f, -0.45f + wave, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.10f, 0.46f, 0.68f, 1f, 0.18f, 0.35f)
                val ripple = 1.6f + ((animTime * 0.8f) % 1.4f)
                gl.drawMesh(meshes.ring, -1.5f, -0.22f + wave, h * 0.5f, ripple, 0.02f, ripple, 0f, 0.55f, 0.88f, 1.0f, 0.45f, 0.28f)
                gl.drawMesh(meshes.ring, w + 1.5f, -0.22f + wave, h * 0.5f, ripple, 0.02f, ripple, 0f, 0.55f, 0.88f, 1.0f, 0.45f, 0.28f)
                drawHarbourLanternPost(-0.8f, 1.5f)
                drawHarbourLanternPost(-0.8f, 4.5f)
                drawHarbourLanternPost(-0.8f, 7.5f)
                drawHarbourLanternPost(w + 0.8f, 1.5f)
                drawHarbourLanternPost(w + 0.8f, 4.5f)
                drawHarbourLanternPost(w + 0.8f, 7.5f)
            }
            WorldTheme.VOLCANO_GRILL -> {
                val pulse = 0.35f + 0.15f * sin(animTime * 3.5f)
                gl.drawMesh(meshes.cube, w * 0.5f, -0.45f, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.98f, 0.36f, 0.06f, 1f, pulse, 0.22f)
                gl.drawMesh(meshes.cone, -1.2f, 0.65f, 2.0f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                gl.drawMesh(meshes.cone, -1.4f, 0.65f, 7.0f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                gl.drawMesh(meshes.cone, w + 1.2f, 0.65f, 2.5f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                gl.drawMesh(meshes.cone, w + 1.3f, 0.65f, 6.5f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                val crystalHover = sin(animTime * 2.4f) * 0.08f
                gl.drawMesh(meshes.spark, -1.0f, 0.58f + crystalHover, 4.5f, 0.48f, 0.92f, 0.48f, animTime * 22f, 0.20f, 0.96f, 0.48f, 1f, 0.55f, 0.45f)
                gl.drawMesh(meshes.spark, w + 1.0f, 0.58f - crystalHover, 4.5f, 0.48f, 0.92f, 0.48f, -animTime * 22f, 0.26f, 0.68f, 1.0f, 1f, 0.55f, 0.45f)
            }
            WorldTheme.ZERO_G_DINER -> {
                gl.drawMesh(meshes.cube, w * 0.5f, -0.58f, h * 0.5f, w + 18f, 0.20f, h + 16f, 0f, 0.06f, 0.28f, 0.32f, 1f, 0.24f)
                gl.drawMesh(meshes.bevelBox, w * 0.5f, -0.42f, h * 0.5f, w + 1.2f, 0.46f, h + 1.2f, 0f, 0.24f, 0.28f, 0.48f, 1f, 0.14f)
                val bob = sin(animTime * 1.4f) * 0.2f
                gl.drawMesh(meshes.sphere, -2.0f, 1.8f + bob, 2.5f, 1.4f, 1.4f, 1.4f, animTime * 15f, 0.68f, 0.42f, 0.98f, 1f, 0.22f)
                gl.drawMesh(meshes.torus, -2.0f, 1.8f + bob, 2.5f, 2.4f, 0.4f, 2.4f, 22f + animTime * 18f, 0.38f, 0.88f, 1.0f, 0.88f, 0.35f)
                gl.drawMesh(meshes.sphere, w + 2.0f, 1.6f - bob, 5.5f, 1.1f, 1.1f, 1.1f, 0f, 0.98f, 0.68f, 0.28f, 1f, 0.25f)
                // Spinning radar beacon
                gl.drawMesh(meshes.cylinder, w + 1.1f, 0.3f, 2.0f, 0.36f, 0.7f, 0.36f, 0f, 0.45f, 0.50f, 0.72f, 1f, 0.10f)
                gl.drawMesh(meshes.dome, w + 1.1f, 0.85f, 2.0f, 0.68f, 0.36f, 0.68f, animTime * 45f, 0.36f, 0.92f, 1.0f, 1f, 0.32f)
            }
            WorldTheme.GLACIER_LODGE -> {
                val bob = sin(animTime * 1.3f) * 0.04f
                gl.drawMesh(meshes.cube, w * 0.5f, -0.48f + bob, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.30f, 0.74f, 0.94f, 1f, 0.22f, 0.40f)
                gl.drawMesh(meshes.bevelBox, w * 0.5f, -0.34f, h * 0.5f, w + 1.2f, 0.45f, h + 1.2f, 0f, 0.86f, 0.95f, 1.0f, 1f, 0.08f)
                drawGlacierPine(-1.2f, 1.8f)
                drawGlacierPine(w + 1.2f, 1.8f)
                drawGlacierPine(-1.2f, h - 1.8f)
                drawGlacierPine(w + 1.2f, h - 1.8f)
                gl.drawMesh(meshes.spark, -1.1f, 0.5f, h * 0.5f, 0.52f, 0.95f, 0.52f, 18f, 0.68f, 0.94f, 1.0f, 0.92f, 0.36f, 0.50f)
                gl.drawMesh(meshes.spark, w + 1.1f, 0.5f, h * 0.5f, 0.52f, 0.95f, 0.52f, -18f, 0.68f, 0.94f, 1.0f, 0.92f, 0.36f, 0.50f)
            }
            WorldTheme.CANDY_CASTLE -> {
                gl.drawMesh(meshes.bevelBox, w * 0.5f, -0.34f, h * 0.5f, w + 1.4f, 0.50f, h + 1.4f, 0f, 0.96f, 0.54f, 0.76f, 1f, 0.06f)
                gl.drawMesh(meshes.cube, w * 0.5f, -0.62f, h * 0.5f, w + 18f, 0.16f, h + 16f, 0f, 0.74f, 0.92f, 0.72f, 1f, 0.06f)
                drawCandyLollipop(-1.2f, 1.5f)
                drawCandyLollipop(w + 1.2f, 1.5f)
                drawCandyLollipop(-1.2f, h - 1.5f)
                drawCandyLollipop(w + 1.2f, h - 1.5f)
                // Cupcake turrets mid-sides
                gl.drawMesh(meshes.cylinder, -1.1f, 0.4f, h * 0.5f, 0.72f, 0.68f, 0.72f, 0f, 0.95f, 0.78f, 0.56f, 1f, 0.06f)
                gl.drawMesh(meshes.dome, -1.1f, 0.74f, h * 0.5f, 0.84f, 0.65f, 0.84f, 0f, 1.0f, 0.62f, 0.82f, 1f, 0.12f)
                gl.drawMesh(meshes.cylinder, w + 1.1f, 0.4f, h * 0.5f, 0.72f, 0.68f, 0.72f, 0f, 0.95f, 0.78f, 0.56f, 1f, 0.06f)
                gl.drawMesh(meshes.dome, w + 1.1f, 0.74f, h * 0.5f, 0.84f, 0.65f, 0.84f, 0f, 0.62f, 0.92f, 1.0f, 1f, 0.12f)
            }
        }
    }

    private fun drawBistroPottedTree(px: Float, pz: Float) {
        gl.drawMesh(meshes.cylinder, px, 0.25f, pz, 0.75f, 0.55f, 0.75f, 0f, 0.82f, 0.42f, 0.24f, 1f, 0.02f)
        gl.drawMesh(meshes.cone, px, 1.35f, pz, 0.85f, 1.8f, 0.85f, 0f, 0.24f, 0.62f, 0.28f, 1f, 0.06f)
    }

    private fun drawBistroStringLight(px: Float, pz: Float) {
        gl.drawMesh(meshes.cylinder, px, 0.70f, pz, 0.16f, 1.5f, 0.16f, 0f, 0.34f, 0.26f, 0.24f, 1f, 0.02f)
        gl.drawMesh(meshes.sphere, px, 1.50f, pz, 0.28f, 0.28f, 0.28f, 0f, 1.0f, 0.86f, 0.42f, 1f, 0.70f)
    }

    private fun drawHarbourLanternPost(px: Float, pz: Float) {
        gl.drawMesh(meshes.cylinder, px, 0.20f, pz, 0.42f, 1.4f, 0.42f, 0f, 0.48f, 0.32f, 0.22f, 1f, 0.02f)
        gl.drawMesh(meshes.sphere, px, 1.05f, pz, 0.28f, 0.34f, 0.28f, 0f, 1.0f, 0.58f, 0.22f, 1f, 0.48f)
    }

    private fun drawGlacierPine(px: Float, pz: Float) {
        gl.drawMesh(meshes.cone, px, 0.95f, pz, 1.0f, 2.0f, 1.0f, 0f, 0.16f, 0.50f, 0.46f, 1f, 0.04f)
        gl.drawMesh(meshes.cone, px, 1.48f, pz, 0.62f, 0.95f, 0.62f, 0f, 0.94f, 0.98f, 1.0f, 1f, 0.12f)
    }

    private fun drawCandyLollipop(px: Float, pz: Float) {
        gl.drawMesh(meshes.cylinder, px, 0.65f, pz, 0.34f, 1.4f, 0.34f, 0f, 0.98f, 0.94f, 0.96f, 1f, 0.08f)
        gl.drawMesh(meshes.sphere, px, 1.55f, pz, 0.82f, 0.82f, 0.82f, animTime * 35f, 0.98f, 0.32f, 0.62f, 1f, 0.16f)
    }

    private fun drawStationCell(sim: KitchenSimulation, cell: StationCell, isTargeted: Boolean) {
        val cx = cell.x + 0.5f
        val cz = cell.z + 0.5f
        val isEven = (cell.x + cell.z) % 2 == 0
        val theme = sim.level.worldTheme
        val targetBoost = if (isTargeted) 0.18f else 0f

        when (cell.type) {
            StationType.HAZARD_GAP -> Unit
            StationType.MOVING_BRIDGE -> {
                if (sim.bridgeOpen) {
                    val blink = if (sim.bridgeCycleTimer > 6.0f && ((animTime * 9).toInt() % 2 == 0)) 0.45f else 0f
                    gl.drawMesh(meshes.bevelBox, cx, -0.04f, cz, 0.94f, 0.16f, 0.94f, 0f, 0.82f, 0.56f, 0.28f, 1f, blink)
                    gl.drawMesh(meshes.cube, cx, 0.05f, cz, 0.72f, 0.03f, 0.72f, 0f, 0.98f, 0.78f, 0.32f, 1f, blink)
                } else {
                    gl.drawMesh(meshes.cube, cx, -0.14f, cz, 0.94f, 0.05f, 0.12f, 0f, 0.42f, 0.30f, 0.28f, 1f, 0f)
                }
            }
            StationType.CONVEYOR_RIGHT, StationType.CONVEYOR_LEFT -> {
                drawFloorTile(theme, cx, cz, isEven)
                gl.drawMesh(meshes.bevelBox, cx, 0.35f, cz, 0.98f, 0.70f, 0.94f, 0f, 0.26f, 0.30f, 0.38f, 1f, targetBoost)
                val dir = if (cell.type == StationType.CONVEYOR_RIGHT) 1f else -1f
                val stripeOffset = ((animTime * 0.9f * dir) % 0.32f)
                for (i in -1..1) {
                    val sx = cx + (i * 0.32f + stripeOffset).coerceIn(-0.42f, 0.42f)
                    gl.drawMesh(meshes.cube, sx, 0.72f, cz, 0.10f, 0.04f, 0.78f, 0f, 0.98f, 0.78f, 0.22f, 1f, 0.28f)
                }
                if (isTargeted) drawTargetHighlight(cx, 0.75f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.90f, cz, 0f, simmering = false) }
            }
            StationType.ICE_FLOOR -> {
                gl.drawMesh(meshes.bevelBox, cx, -0.05f, cz, 0.95f, 0.11f, 0.95f, 0f, 0.70f, 0.92f, 1.0f, 1f, 0.24f, 0.45f)
                gl.drawMesh(meshes.cube, cx, 0.01f, cz, 0.62f, 0.02f, 0.12f, 35f, 0.96f, 0.99f, 1.0f, 0.75f, 0.38f, 0.50f)
            }
            StationType.TELEPORTER_A, StationType.TELEPORTER_B -> {
                drawFloorTile(theme, cx, cz, isEven)
                val isA = cell.type == StationType.TELEPORTER_A
                val pr = if (isA) 0.12f else 0.96f
                val pg = if (isA) 0.86f else 0.32f
                val pb = if (isA) 1.0f else 0.78f
                gl.drawOutlinedMesh(meshes.cylinder, cx, 0.04f, cz, 0.86f, 0.08f, 0.86f, 0f, 0.96f, 0.76f, 0.24f, 1f, 0.14f, 0.012f)
                gl.drawMesh(meshes.cylinder, cx - 0.34f, 0.44f, cz - 0.22f, 0.11f, 0.80f, 0.11f, 0f, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.35f)
                gl.drawMesh(meshes.cylinder, cx + 0.34f, 0.44f, cz - 0.22f, 0.11f, 0.80f, 0.11f, 0f, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.35f)
                gl.drawMesh(meshes.torus, cx, 0.11f + sin(animTime * 4f) * 0.04f, cz, 0.72f, 0.16f, 0.72f, animTime * 120f, pr, pg, pb, 0.96f, 0.68f, 0.40f)
                gl.drawMesh(meshes.sphere, cx, 0.48f, cz - 0.22f, 0.46f, 0.64f, 0.14f, animTime * 40f, pr, pg, pb, 0.82f, 0.75f, 0.45f)
            }
            StationType.FLAME_JET -> {
                drawFloorTile(theme, cx, cz, isEven)
                gl.drawMesh(meshes.bevelBox, cx, 0.02f, cz, 0.84f, 0.06f, 0.84f, 0f, 0.34f, 0.32f, 0.36f, 1f, 0.04f)
                when (sim.flameJetState) {
                    0 -> gl.drawMesh(meshes.ring, cx, 0.06f, cz, 0.56f, 0.03f, 0.56f, 0f, 0.85f, 0.35f, 0.10f, 0.85f, 0.25f)
                    1 -> {
                        val flash = if (((animTime * 12f).toInt() % 2) == 0) 0.85f else 0.38f
                        gl.drawMesh(meshes.ring, cx, 0.07f, cz, 0.78f, 0.04f, 0.78f, animTime * 90f, 1.0f, 0.62f, 0.08f, 0.96f, flash)
                    }
                    else -> {
                        val fScale = 0.72f + 0.16f * sin(animTime * 18f)
                        gl.drawMesh(meshes.cone, cx, 0.72f, cz, fScale, 1.40f, fScale, animTime * 180f, 1.0f, 0.32f, 0.05f, 0.90f, 0.75f)
                        gl.drawMesh(meshes.cone, cx, 0.65f, cz, fScale * 0.58f, 1.05f, fScale * 0.58f, -animTime * 220f, 1.0f, 0.88f, 0.22f, 0.95f, 0.85f)
                    }
                }
            }
            StationType.FLOOR -> drawFloorTile(theme, cx, cz, isEven)
            StationType.PILLAR_OBSTACLE -> {
                drawFloorTile(theme, cx, cz, isEven)
                var pr = 0.92f; var pg = 0.84f; var pb = 0.72f
                when (theme) {
                    WorldTheme.GLACIER_LODGE -> { pr = 0.68f; pg = 0.90f; pb = 1.0f }
                    WorldTheme.CANDY_CASTLE -> { pr = 0.98f; pg = 0.44f; pb = 0.68f }
                    WorldTheme.VOLCANO_GRILL -> { pr = 0.36f; pg = 0.28f; pb = 0.28f }
                    else -> Unit
                }
                gl.drawOutlinedMesh(meshes.bevelBox, cx, 0.12f, cz, 0.84f, 0.24f, 0.84f, 0f, pr * 0.85f, pg * 0.85f, pb * 0.85f, 1f, 0.04f, 0.013f)
                gl.drawOutlinedMesh(meshes.cylinder, cx, 0.68f, cz, 0.62f, 0.98f, 0.62f, 0f, pr, pg, pb, 1f, 0.06f, 0.013f)
                gl.drawOutlinedMesh(meshes.bevelBox, cx, 1.22f, cz, 0.84f, 0.20f, 0.84f, 0f, pr * 0.92f, pg * 0.92f, pb * 0.92f, 1f, 0.06f, 0.013f)
            }
            StationType.WALL -> {
                drawFloorTile(theme, cx, cz, isEven)
                var wr = 0.90f; var wg = 0.74f; var wb = 0.58f
                when (theme) {
                    WorldTheme.BISTRO -> { wr = 0.90f; wg = 0.74f; wb = 0.58f }
                    WorldTheme.SUSHI_HARBOUR -> { wr = 0.24f; wg = 0.30f; wb = 0.44f }
                    WorldTheme.VOLCANO_GRILL -> { wr = 0.40f; wg = 0.28f; wb = 0.28f }
                    WorldTheme.ZERO_G_DINER -> { wr = 0.28f; wg = 0.32f; wb = 0.54f }
                    WorldTheme.GLACIER_LODGE -> { wr = 0.76f; wg = 0.90f; wb = 0.98f }
                    WorldTheme.CANDY_CASTLE -> { wr = 0.98f; wg = 0.74f; wb = 0.86f }
                }
                gl.drawMesh(meshes.bevelBox, cx, 0.56f, cz, 1.0f, 1.12f, 1.0f, 0f, wr, wg, wb, 1f, 0.03f, 0.06f)
                gl.drawMesh(meshes.bevelBox, cx, 1.16f, cz, 1.04f, 0.14f, 1.04f, 0f, wr * 0.80f, wg * 0.80f, wb * 0.80f, 1f, 0.03f, 0.08f)
                if ((theme == WorldTheme.BISTRO || theme == WorldTheme.CANDY_CASTLE) && cell.z == 0 && cell.x in 2..11) {
                    val isStripeAccent = cell.x % 2 == 0
                    val sr: Float; val sg: Float; val sb: Float
                    if (theme == WorldTheme.CANDY_CASTLE) {
                        if (isStripeAccent) { sr = 0.96f; sg = 0.30f; sb = 0.60f }
                        else { sr = 0.99f; sg = 0.96f; sb = 0.98f }
                    } else {
                        if (isStripeAccent) { sr = 0.90f; sg = 0.24f; sb = 0.18f }
                        else { sr = 0.98f; sg = 0.94f; sb = 0.86f }
                    }
                    gl.drawMesh(meshes.wedge, cx, 1.24f, cz + 0.58f, 0.98f, 0.28f, 0.42f, 0f, sr, sg, sb, 1f, 0.06f)
                } else if (theme == WorldTheme.SUSHI_HARBOUR && cell.z == 0 && cell.x % 3 == 1) {
                    gl.drawMesh(meshes.sphere, cx, 1.32f, cz + 0.52f, 0.34f, 0.42f, 0.34f, 0f, 1.0f, 0.58f, 0.24f, 1f, 0.5f)
                } else if ((theme == WorldTheme.VOLCANO_GRILL || theme == WorldTheme.ZERO_G_DINER) && cell.z == 0 && cell.x % 4 == 2) {
                    val tr = if (theme == WorldTheme.VOLCANO_GRILL) 1.0f else 0.28f
                    val tg = if (theme == WorldTheme.VOLCANO_GRILL) 0.54f else 0.92f
                    val tb = if (theme == WorldTheme.VOLCANO_GRILL) 0.14f else 1.0f
                    gl.drawMesh(meshes.cone, cx, 1.28f, cz + 0.54f, 0.22f, 0.34f, 0.22f, 0f, tr, tg, tb, 1f, 0.65f)
                }
            }
            StationType.COUNTER -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 1.0f)
                val topY = if (gl.glbModels.stationCounter != null) 0.855f else 0.78f
                if (isTargeted) drawTargetHighlight(cx, topY - 0.02f, cz)
                cell.item?.let { drawHeldItem(it, cx, topY, cz, 0f, simmering = false) }
            }
            StationType.CRATE -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                gl.drawMesh(meshes.bevelBox, cx, 0.80f, cz, 0.88f, 0.12f, 0.88f, 0f, 0.60f, 0.39f, 0.20f, 1f, targetBoost)
                gl.drawMesh(meshes.cube, cx, 0.86f, cz, 0.68f, 0.04f, 0.68f, 0f, 0.24f, 0.15f, 0.10f, 1f, 0.02f)
                val ing = cell.crateIngredient
                if (ing != null) {
                    val spec = IngredientSpec(ing, ItemPrepState.RAW)
                    drawIngredientMesh(spec, cx - 0.13f, 0.88f, cz - 0.08f, 0.88f, outline = false)
                    drawIngredientMesh(spec, cx + 0.14f, 0.88f, cz + 0.06f, 0.88f, outline = false)
                    drawIngredientMesh(spec, cx, 0.96f, cz, 1.08f, outline = true)
                }
                if (isTargeted) drawTargetHighlight(cx, 0.88f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.12f, cz, 0f, simmering = false) }
            }
            StationType.CHOPPING_BOARD -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                gl.drawMesh(meshes.bevelBox, cx, 0.80f, cz, 0.78f, 0.08f, 0.68f, 0f, 0.88f, 0.68f, 0.42f, 1f, targetBoost, 0.12f)
                val chopBounce = if (cell.chopProgress > 0f) abs(sin(animTime * 22f)) * 0.22f else 0f
                val knifeTilt = if (cell.chopProgress > 0f) sin(animTime * 22f) * 16f else 0f
                gl.drawMesh(meshes.bevelBox, cx + 0.26f, 0.87f + chopBounce, cz - 0.06f, 0.06f, 0.08f, 0.34f, knifeTilt, 0.92f, 0.95f, 0.98f, 1f, 0.12f, 0.45f)
                gl.drawMesh(meshes.bevelBox, cx + 0.26f, 0.87f + chopBounce, cz + 0.17f, 0.07f, 0.07f, 0.15f, knifeTilt, 0.32f, 0.20f, 0.16f, 1f, 0.02f)
                if (isTargeted) drawTargetHighlight(cx, 0.86f, cz)
                cell.item?.let { drawHeldItem(it, cx - 0.06f, 0.84f, cz, 0f, simmering = false) }
                if (cell.chopProgress > 0f) {
                    drawProgressBar3D(cx, 1.50f, cz, cell.chopProgress, 0.20f, 0.88f, 0.38f)
                }
            }
            StationType.STOVE_POT -> {
                drawFloorTile(theme, cx, cz, isEven)
                val isSimmering = cell.item?.contents?.isNotEmpty() == true && !cell.onFire
                drawStoveBase(cx, cz, glow = isSimmering, targetBoost = targetBoost)
                val topY = if (gl.glbModels.stationStove != null) 0.87f else 0.80f
                if (isTargeted) drawTargetHighlight(cx, topY - 0.02f, cz)
                cell.item?.let { drawHeldItem(it, cx, topY, cz, 0f, simmering = isSimmering) }
                drawCookAndFireIndicators(cell, cx, cz)
            }
            StationType.GRILL_PAN -> {
                drawFloorTile(theme, cx, cz, isEven)
                val isSizzling = cell.item?.contents?.isNotEmpty() == true && !cell.onFire
                drawStoveBase(cx, cz, glow = isSizzling, targetBoost = targetBoost)
                val topY = if (gl.glbModels.stationStove != null) 0.88f else 0.82f
                gl.drawMesh(meshes.bevelBox, cx, topY - 0.02f, cz, 0.82f, 0.045f, 0.82f, 0f, 0.24f, 0.25f, 0.28f, 1f, 0.04f, 0.32f)
                if (isTargeted) drawTargetHighlight(cx, topY, cz)
                cell.item?.let { drawHeldItem(it, cx, topY, cz, 0f, simmering = isSizzling) }
                drawCookAndFireIndicators(cell, cx, cz)
            }
            StationType.OVEN -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                gl.drawMesh(meshes.bevelBox, cx, 0.98f, cz, 0.92f, 0.44f, 0.88f, 0f, 0.80f, 0.38f, 0.24f, 1f, targetBoost)
                gl.drawMesh(meshes.dome, cx, 1.18f, cz, 0.82f, 0.42f, 0.78f, 0f, 0.72f, 0.32f, 0.20f, 1f, targetBoost)
                gl.drawMesh(meshes.cylinder, cx - 0.26f, 1.42f, cz - 0.22f, 0.22f, 0.38f, 0.22f, 0f, 0.46f, 0.28f, 0.24f, 1f, 0.02f)
                val flicker = 0.52f + 0.22f * sin(animTime * 15f)
                gl.drawMesh(meshes.bevelBox, cx, 0.92f, cz + 0.42f, 0.50f, 0.26f, 0.08f, 0f, 1.0f, 0.54f, 0.14f, 1f, flicker)
                if (isTargeted) drawTargetHighlight(cx, 1.32f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.34f, cz, 0f, simmering = cell.cookProgress > 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }
            StationType.RICE_STEAMER -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                gl.drawMesh(meshes.cylinder, cx, 0.91f, cz, 0.72f, 0.24f, 0.72f, 0f, 0.88f, 0.74f, 0.44f, 1f, targetBoost)
                gl.drawMesh(meshes.cylinder, cx, 1.07f, cz, 0.68f, 0.16f, 0.68f, 0f, 0.92f, 0.78f, 0.48f, 1f, targetBoost)
                gl.drawMesh(meshes.torus, cx, 1.12f, cz, 0.68f, 0.09f, 0.68f, 0f, 0.66f, 0.48f, 0.26f, 1f, 0.04f)
                if (isTargeted) drawTargetHighlight(cx, 1.18f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.15f, cz, 0f, simmering = cell.cookProgress > 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }
            StationType.PLATE_STACK -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
                val count = cell.cleanPlatesAvailable.coerceIn(0, 4)
                val plateGlb = gl.glbModels.utensilPlate
                for (i in 0 until count) {
                    val isTop = (i == count - 1)
                    if (plateGlb != null) {
                        gl.drawGlbModel(
                            model = plateGlb,
                            tx = cx,
                            ty = 0.775f + i * 0.072f,
                            tz = cz,
                            sx = 1.08f,
                            sy = 1.08f,
                            sz = 1.08f,
                            emissiveBoost = if (isTop) 0.08f else 0.05f,
                            outlineWidth = if (isTop) 0.009f else 0f
                        )
                    } else if (isTop) {
                        gl.drawOutlinedMesh(meshes.plateMesh, cx, 0.82f + i * 0.075f, cz, 0.60f, 0.72f, 0.60f, 0f, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.011f, 0.36f)
                    } else {
                        gl.drawMesh(meshes.plateMesh, cx, 0.82f + i * 0.075f, cz, 0.60f, 0.72f, 0.60f, 0f, 0.95f, 0.95f, 0.96f, 1f, 0.08f, 0.35f)
                    }
                }
            }
            StationType.SERVING_WINDOW -> {
                drawFloorTile(theme, cx, cz, isEven)
                val servingGlb = gl.glbModels.stationServing
                if (servingGlb != null) {
                    gl.drawGlbModel(
                        model = servingGlb,
                        tx = cx,
                        ty = 0f,
                        tz = cz,
                        sx = 1.0f,
                        sy = 1.0f,
                        sz = 1.0f,
                        emissiveBoost = 0.06f + targetBoost * 0.5f,
                        outlineWidth = 0.009f
                    )
                    val beltOff = ((animTime * 0.85f) % 0.34f)
                    for (i in -1..1) {
                        val bx = cx + (i * 0.34f + beltOff).coerceIn(-0.36f, 0.36f)
                        gl.drawMesh(meshes.cube, bx, 0.865f, cz + 0.06f, 0.08f, 0.025f, 0.52f, 0f, 0.98f, 0.84f, 0.26f, 1f, 0.35f)
                    }
                    if (isTargeted) drawTargetHighlight(cx, 0.88f, cz)
                } else {
                    gl.drawMesh(meshes.bevelBox, cx, 0.37f, cz, 0.98f, 0.74f, 0.98f, 0f, 0.98f, 0.72f, 0.18f, 1f, 0.12f + targetBoost)
                    gl.drawMesh(meshes.bevelBox, cx, 0.76f, cz, 0.88f, 0.06f, 0.76f, 0f, 0.28f, 0.28f, 0.34f, 1f, 0.04f)
                    val beltOff = ((animTime * 0.85f) % 0.34f)
                    for (i in -1..1) {
                        val bx = cx + (i * 0.34f + beltOff).coerceIn(-0.36f, 0.36f)
                        gl.drawMesh(meshes.cube, bx, 0.80f, cz, 0.09f, 0.03f, 0.62f, 0f, 0.98f, 0.84f, 0.26f, 1f, 0.35f)
                    }
                    gl.drawOutlinedMesh(meshes.cone, cx + 0.30f, 0.88f, cz + 0.24f, 0.24f, 0.16f, 0.24f, 0f, 1.0f, 0.86f, 0.22f, 1f, 0.26f, 0.012f)
                    if (isTargeted) drawTargetHighlight(cx, 0.82f, cz)
                }
            }
            StationType.SINK -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                gl.drawMesh(meshes.bevelBox, cx, 0.79f, cz, 0.78f, 0.08f, 0.72f, 0f, 0.28f, 0.80f, 1.0f, 1f, 0.22f, 0.45f)
                gl.drawMesh(meshes.cylinder, cx, 0.98f, cz - 0.32f, 0.10f, 0.34f, 0.10f, 0f, 0.88f, 0.90f, 0.94f, 1f, 0.14f, 0.45f)
                gl.drawMesh(meshes.cylinder, cx, 1.14f, cz - 0.22f, 0.09f, 0.09f, 0.22f, 0f, 0.88f, 0.90f, 0.94f, 1f, 0.14f, 0.45f)
                if (cell.dirtyPlatesWaiting > 0) {
                    val plateGlb = gl.glbModels.utensilPlate
                    for (i in 0 until cell.dirtyPlatesWaiting.coerceAtMost(3)) {
                        if (plateGlb != null) {
                            gl.drawGlbModel(
                                model = plateGlb,
                                tx = cx,
                                ty = 0.825f + i * 0.068f,
                                tz = cz,
                                sx = 0.98f,
                                sy = 0.98f,
                                sz = 0.98f,
                                emissiveBoost = 0.04f,
                                materialOverride = dirtyPlateStyleOverride
                            )
                        } else {
                            gl.drawMesh(meshes.plateMesh, cx, 0.86f + i * 0.075f, cz, 0.56f, 0.70f, 0.56f, 0f, 0.70f, 0.62f, 0.50f, 1f, 0.06f)
                        }
                    }
                }
                if (isTargeted) drawTargetHighlight(cx, 0.84f, cz)
                if (cell.washProgress > 0f) {
                    drawProgressBar3D(cx, 1.46f, cz, cell.washProgress, 0.22f, 0.80f, 1.0f)
                }
            }
            StationType.TRASH -> {
                drawFloorTile(theme, cx, cz, isEven)
                gl.drawOutlinedMesh(meshes.bevelBox, cx, 0.36f, cz, 0.84f, 0.70f, 0.84f, 0f, 0.34f, 0.36f, 0.42f, 1f, 0.04f + targetBoost, 0.012f)
                gl.drawMesh(meshes.bevelBox, cx, 0.73f, cz, 0.88f, 0.07f, 0.88f, 0f, 0.98f, 0.76f, 0.18f, 1f, 0.16f)
                gl.drawMesh(meshes.cube, cx, 0.77f, cz, 0.64f, 0.03f, 0.64f, 0f, 0.14f, 0.14f, 0.16f, 1f, 0.02f)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
            }
            StationType.EXTINGUISHER -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawCounterBase(theme, cx, cz, targetBoost, scaleY = 0.91f)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.80f, cz, 0f, simmering = false) }
            }
        }
    }

    private fun drawTargetHighlight(cx: Float, cy: Float, cz: Float) {
        val pulse = 0.88f + 0.08f * sin(animTime * 8f)
        gl.drawMesh(meshes.ring, cx, cy, cz, pulse, 0.04f, pulse, animTime * 25f, 1.0f, 0.96f, 0.45f, 0.92f, 0.65f)
    }

    private fun drawFloorTile(theme: WorldTheme, cx: Float, cz: Float, isEven: Boolean) {
        val hex = if (isEven) theme.floorColorA else theme.floorColorB
        val r = ((hex shr 16) and 0xFF) / 255f
        val g = ((hex shr 8) and 0xFF) / 255f
        val b = (hex and 0xFF) / 255f
        gl.drawMesh(meshes.bevelBox, cx, -0.05f, cz, 0.94f, 0.105f, 0.94f, 0f, r, g, b, 1f, 0.045f, 0.18f)
    }

    private fun drawCounterBase(theme: WorldTheme, cx: Float, cz: Float, targetBoost: Float, scaleY: Float = 1.0f) {
        val br: Float; val bg: Float; val bb: Float
        when (theme) {
            WorldTheme.BISTRO -> { br = 0.80f; bg = 0.32f; bb = 0.22f }
            WorldTheme.SUSHI_HARBOUR -> { br = 0.24f; bg = 0.48f; bb = 0.56f }
            WorldTheme.VOLCANO_GRILL -> { br = 0.46f; bg = 0.26f; bb = 0.22f }
            WorldTheme.ZERO_G_DINER -> { br = 0.28f; bg = 0.36f; bb = 0.66f }
            WorldTheme.GLACIER_LODGE -> { br = 0.36f; bg = 0.62f; bb = 0.82f }
            WorldTheme.CANDY_CASTLE -> { br = 0.92f; bg = 0.46f; bb = 0.70f }
        }
        val counterGlb = gl.glbModels.stationCounter
        if (counterGlb != null) {
            curCounterR = br
            curCounterG = bg
            curCounterB = bb
            curCounterRecolor = if (theme == WorldTheme.BISTRO) 0f else 0.86f
            curCounterTargetBoost = targetBoost
            gl.drawGlbModel(
                model = counterGlb,
                tx = cx,
                ty = 0f,
                tz = cz,
                sx = 1.0f,
                sy = scaleY,
                sz = 1.0f,
                emissiveBoost = 0.04f + targetBoost * 0.45f,
                outlineWidth = 0.008f,
                materialOverride = counterMaterialOverride
            )
            return
        }
        gl.drawMesh(meshes.bevelBox, cx, 0.34f * scaleY, cz, 0.96f, 0.68f * scaleY, 0.96f, 0f, br, bg, bb, 1f, 0.03f + targetBoost * 0.5f, 0.12f)
        gl.drawMesh(meshes.bevelBox, cx, 0.32f * scaleY, cz + 0.46f, 0.72f, 0.44f * scaleY, 0.06f, 0f, br * 0.84f, bg * 0.84f, bb * 0.84f, 1f, 0.02f, 0.10f)
        gl.drawMesh(meshes.sphere, cx + 0.18f, 0.34f * scaleY, cz + 0.50f, 0.08f, 0.08f, 0.08f, 0f, 0.98f, 0.82f, 0.28f, 1f, 0.16f, 0.45f)
        gl.drawMesh(meshes.bevelBox, cx, 0.72f * scaleY, cz, 1.02f, 0.10f * scaleY, 1.02f, 0f, 0.96f, 0.92f, 0.85f, 1f, 0.05f + targetBoost, 0.28f)
    }

    private fun drawStoveBase(cx: Float, cz: Float, glow: Boolean, targetBoost: Float) {
        val stoveGlb = gl.glbModels.stationStove
        if (stoveGlb != null) {
            curStoveGlow = glow
            curStoveTargetBoost = targetBoost
            gl.drawGlbModel(
                model = stoveGlb,
                tx = cx,
                ty = 0f,
                tz = cz,
                sx = 1.0f,
                sy = 1.0f,
                sz = 1.0f,
                emissiveBoost = 0.04f + targetBoost * 0.4f,
                outlineWidth = 0.009f,
                partFilter = stovePartFilter,
                materialOverride = stoveMaterialOverride
            )
            return
        }
        gl.drawMesh(meshes.bevelBox, cx, 0.35f, cz, 0.96f, 0.70f, 0.96f, 0f, 0.82f, 0.22f, 0.18f, 1f, 0.04f + targetBoost * 0.4f, 0.20f)
        gl.drawMesh(meshes.bevelBox, cx, 0.73f, cz, 1.02f, 0.10f, 1.02f, 0f, 0.32f, 0.34f, 0.40f, 1f, 0.04f + targetBoost, 0.36f)
        val gr = if (glow) 1.0f else 0.55f
        val gg = if (glow) 0.42f else 0.16f
        gl.drawMesh(meshes.ring, cx, 0.79f, cz, 0.64f, 0.05f, 0.64f, 0f, gr, gg, 0.10f, 1f, if (glow) 0.65f else 0.12f)
    }

    private fun drawCookAndFireIndicators(cell: StationCell, cx: Float, cz: Float) {
        if (cell.onFire) {
            val fScale = 0.68f + 0.18f * sin(animTime * 14f)
            gl.drawMesh(meshes.cone, cx, 1.15f, cz, fScale, fScale * 1.35f, fScale, animTime * 3f, 1.0f, 0.35f, 0.05f, 0.92f, 0.65f)
            gl.drawMesh(meshes.cone, cx, 1.18f, cz, fScale * 0.6f, fScale * 0.95f, fScale * 0.6f, -animTime * 4f, 1.0f, 0.82f, 0.16f, 0.95f, 0.75f)
            return
        }
        if (cell.cookProgress > 0f && cell.cookProgress < 1f) {
            drawProgressBar3D(cx, 1.54f, cz, cell.cookProgress, 0.22f, 0.90f, 0.38f)
        } else if (cell.cookProgress >= 1f && cell.burnProgress > 0.12f) {
            val flash = if (cell.burnProgress > 0.55f && ((animTime * 10).toInt() % 2 == 0)) 0.7f else 0.18f
            drawProgressBar3D(cx, 1.54f, cz, cell.burnProgress, 0.98f, 0.20f, 0.16f, flash)
        }
    }

    private fun drawProgressBar3D(cx: Float, cy: Float, cz: Float, progress: Float, r: Float, g: Float, b: Float, emissive: Float = 0.25f) {
        val p = progress.coerceIn(0.05f, 1f)
        gl.drawMesh(meshes.bevelBox, cx, cy, cz, 0.82f, 0.13f, 0.12f, 0f, 0.18f, 0.14f, 0.12f, 1f, 0.04f)
        val fillW = 0.74f * p
        gl.drawMesh(meshes.cube, cx - (0.74f - fillW) * 0.5f, cy, cz + 0.02f, fillW, 0.08f, 0.13f, 0f, r, g, b, 1f, emissive)
    }

    private fun drawHeldItem(item: HeldItem, x: Float, y: Float, z: Float, rotY: Float, simmering: Boolean) {
        when (item.kind) {
            ItemKind.EXTINGUISHER -> {
                gl.drawOutlinedMesh(meshes.cylinder, x, y + 0.26f, z, 0.28f, 0.52f, 0.28f, rotY, 0.94f, 0.20f, 0.18f, 1f, 0.10f, 0.012f)
                gl.drawMesh(meshes.cone, x + 0.14f, y + 0.48f, z, 0.14f, 0.22f, 0.14f, rotY + 90f, 0.26f, 0.26f, 0.30f, 1f, 0.04f)
                gl.drawMesh(meshes.cube, x, y + 0.56f, z, 0.16f, 0.08f, 0.10f, rotY, 0.28f, 0.28f, 0.30f, 1f, 0.04f)
            }
            ItemKind.POT -> {
                val jiggle = if (simmering) sin(animTime * 28f) * 0.012f else 0f
                val potGlb = gl.glbModels.utensilPot
                if (potGlb != null) {
                    gl.drawGlbModel(
                        model = potGlb,
                        tx = x,
                        ty = y + abs(jiggle),
                        tz = z,
                        sx = 1.12f,
                        sy = 1.12f,
                        sz = 1.12f,
                        rotYDeg = rotY,
                        emissiveBoost = 0.07f,
                        outlineWidth = 0.010f
                    )
                } else {
                    gl.drawOutlinedMesh(meshes.cylinder, x, y + 0.16f + abs(jiggle), z, 0.54f, 0.34f, 0.54f, rotY, 0.84f, 0.48f, 0.26f, 1f, 0.08f, 0.012f)
                    gl.drawMesh(meshes.torus, x, y + 0.33f + abs(jiggle), z, 0.52f, 0.10f, 0.52f, rotY, 0.92f, 0.92f, 0.94f, 1f, 0.08f, 0.45f)
                    gl.drawMesh(meshes.capsule, x - 0.30f, y + 0.24f, z, 0.14f, 0.12f, 0.24f, rotY + 90f, 0.28f, 0.26f, 0.28f, 1f, 0.04f)
                    gl.drawMesh(meshes.capsule, x + 0.30f, y + 0.24f, z, 0.14f, 0.12f, 0.24f, rotY + 90f, 0.28f, 0.26f, 0.28f, 1f, 0.04f)
                }
                if (item.contents.isNotEmpty()) {
                    val first = item.contents.first()
                    val sr = if (first.state == ItemPrepState.BURNT) 0.18f else first.type.r
                    val sg = if (first.state == ItemPrepState.BURNT) 0.14f else first.type.g
                    val sb = if (first.state == ItemPrepState.BURNT) 0.14f else first.type.b
                    gl.drawMesh(meshes.cylinder, x, y + 0.24f + abs(jiggle), z, 0.44f, 0.07f, 0.44f, rotY, sr, sg, sb, 1f, 0.24f, 0.42f)
                    if (simmering && first.state != ItemPrepState.BURNT) {
                        val b1 = ((animTime * 2.2f) % 1f) * 0.08f
                        val b2 = (((animTime * 2.2f) + 0.5f) % 1f) * 0.08f
                        gl.drawMesh(meshes.sphere, x - 0.10f, y + 0.29f + b1, z + 0.06f, 0.09f, 0.07f, 0.09f, 0f, 1f, 0.95f, 0.85f, 0.88f, 0.30f)
                        gl.drawMesh(meshes.sphere, x + 0.11f, y + 0.29f + b2, z - 0.07f, 0.07f, 0.06f, 0.07f, 0f, 1f, 0.95f, 0.85f, 0.88f, 0.30f)
                    }
                }
            }
            ItemKind.PAN -> {
                val sizzle = if (simmering) sin(animTime * 34f) * 0.015f else 0f
                val panGlb = gl.glbModels.utensilPan
                if (panGlb != null) {
                    gl.drawGlbModel(
                        model = panGlb,
                        tx = x,
                        ty = y,
                        tz = z,
                        sx = 1.12f,
                        sy = 1.12f,
                        sz = 1.12f,
                        rotYDeg = rotY - 90f,
                        emissiveBoost = 0.06f,
                        outlineWidth = 0.010f
                    )
                } else {
                    gl.drawOutlinedMesh(meshes.cylinder, x, y + 0.07f, z, 0.56f, 0.13f, 0.56f, rotY, 0.28f, 0.30f, 0.35f, 1f, 0.06f, 0.012f)
                    gl.drawMesh(meshes.capsule, x + 0.38f, y + 0.10f, z, 0.38f, 0.12f, 0.16f, rotY, 0.26f, 0.26f, 0.30f, 1f, 0.04f)
                }
                item.contents.firstOrNull()?.let {
                    drawIngredientMesh(it, x + sizzle, y + 0.04f + abs(sizzle), z, 0.95f, outline = true)
                }
            }
            ItemKind.PLATE -> {
                val plateGlb = gl.glbModels.utensilPlate
                if (plateGlb != null) {
                    gl.drawGlbModel(
                        model = plateGlb,
                        tx = x,
                        ty = y,
                        tz = z,
                        sx = 1.14f,
                        sy = 1.14f,
                        sz = 1.14f,
                        rotYDeg = rotY,
                        emissiveBoost = 0.07f,
                        outlineWidth = 0.010f,
                        materialOverride = if (item.dirty) dirtyPlateStyleOverride else null
                    )
                } else {
                    val pr = if (item.dirty) 0.70f else 0.99f
                    val pg = if (item.dirty) 0.62f else 0.99f
                    val pb = if (item.dirty) 0.50f else 0.99f
                    gl.drawOutlinedMesh(meshes.plateMesh, x, y + 0.04f, z, 0.64f, 0.78f, 0.64f, rotY, pr, pg, pb, 1f, 0.10f, 0.011f, 0.40f)
                }
                drawPlatedContents(item, x, y + 0.04f, z)
            }
            ItemKind.INGREDIENT -> {
                item.ingredient?.let { drawIngredientMesh(it, x, y, z, 1.05f, outline = true) }
            }
        }
    }

    private fun drawPlatedContents(item: HeldItem, x: Float, baseY: Float, z: Float) {
        if (item.contents.isEmpty()) return
        val hasBun = item.contents.any { it.type == IngredientType.BUN }
        val hasDough = item.contents.any { it.type == IngredientType.DOUGH }

        if (hasDough) {
            val doughBaked = item.contents.firstOrNull { it.type == IngredientType.DOUGH }?.state == ItemPrepState.COOKED
            val dr = if (doughBaked) 0.92f else 0.98f
            val dg = if (doughBaked) 0.70f else 0.90f
            val db = if (doughBaked) 0.36f else 0.70f
            gl.drawMesh(meshes.cylinder, x, baseY, z, 0.48f, 0.05f, 0.48f, 0f, dr, dg, db, 1f, 0.08f)
            gl.drawMesh(meshes.torus, x, baseY + 0.02f, z, 0.48f, 0.06f, 0.48f, 0f, dr * 0.92f, dg * 0.92f, db * 0.92f, 1f, 0.08f)
            if (item.contents.any { it.type == IngredientType.TOMATO }) {
                gl.drawMesh(meshes.cylinder, x, baseY + 0.03f, z, 0.40f, 0.03f, 0.40f, 0f, 0.92f, 0.24f, 0.18f, 1f, 0.08f)
            }
            if (item.contents.any { it.type == IngredientType.CHEESE }) {
                gl.drawMesh(meshes.cylinder, x, baseY + 0.05f, z, 0.37f, 0.025f, 0.37f, 0f, 1.0f, 0.84f, 0.24f, 1f, 0.10f)
            }
            if (item.contents.any { it.type == IngredientType.PEPPERONI }) {
                gl.drawMesh(meshes.cylinder, x - 0.10f, baseY + 0.07f, z - 0.08f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
                gl.drawMesh(meshes.cylinder, x + 0.10f, baseY + 0.07f, z - 0.06f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
                gl.drawMesh(meshes.cylinder, x, baseY + 0.07f, z + 0.11f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
            }
            if (item.contents.any { it.type == IngredientType.MUSHROOM }) {
                gl.drawMesh(meshes.dome, x - 0.08f, baseY + 0.06f, z + 0.06f, 0.12f, 0.09f, 0.12f, 0f, 0.70f, 0.54f, 0.42f, 1f, 0.06f)
                gl.drawMesh(meshes.dome, x + 0.09f, baseY + 0.06f, z + 0.04f, 0.12f, 0.09f, 0.12f, 0f, 0.70f, 0.54f, 0.42f, 1f, 0.06f)
            }
            return
        }

        if (hasBun) {
            var curY = baseY
            gl.drawMesh(meshes.cylinder, x, curY, z, 0.40f, 0.06f, 0.40f, 0f, 0.90f, 0.66f, 0.36f, 1f, 0.08f)
            curY += 0.05f
            for (spec in item.contents) {
                if (spec.type != IngredientType.BUN) {
                    drawIngredientMesh(spec, x, curY, z, 0.82f, outline = false)
                    curY += 0.065f
                }
            }
            gl.drawMesh(meshes.dome, x, curY - 0.01f, z, 0.42f, 0.24f, 0.42f, 0f, 0.92f, 0.66f, 0.32f, 1f, 0.08f)
            gl.drawMesh(meshes.sphere, x - 0.08f, curY + 0.10f, z - 0.05f, 0.04f, 0.03f, 0.04f, 0f, 0.99f, 0.95f, 0.80f, 1f, 0.12f)
            gl.drawMesh(meshes.sphere, x + 0.07f, curY + 0.10f, z + 0.04f, 0.04f, 0.03f, 0.04f, 0f, 0.99f, 0.95f, 0.80f, 1f, 0.12f)
            return
        }

        for (idx in item.contents.indices) {
            drawIngredientMesh(item.contents[idx], x, baseY + idx * 0.075f, z, 0.84f, outline = false)
        }
    }

    private fun drawIngredientMesh(spec: IngredientSpec, x: Float, y: Float, z: Float, scale: Float, outline: Boolean) {
        val burnt = spec.state == ItemPrepState.BURNT
        val cooked = spec.state == ItemPrepState.COOKED
        val chopped = spec.state == ItemPrepState.CHOPPED
        val r = when {
            burnt -> 0.16f
            cooked && spec.type == IngredientType.DOUGH -> 0.92f
            cooked && spec.type == IngredientType.PATTY -> 0.38f
            else -> spec.type.r
        }
        val g = when {
            burnt -> 0.14f
            cooked && spec.type == IngredientType.DOUGH -> 0.68f
            cooked && spec.type == IngredientType.PATTY -> 0.20f
            else -> spec.type.g
        }
        val b = when {
            burnt -> 0.14f
            cooked && spec.type == IngredientType.DOUGH -> 0.34f
            cooked && spec.type == IngredientType.PATTY -> 0.15f
            else -> spec.type.b
        }
        val sy = (if (chopped) 0.12f else 0.25f) * scale
        val sx = 0.34f * scale

        val glbIngredient: GlbGpuModel? = when (spec.type) {
            IngredientType.TOMATO -> if (chopped) gl.glbModels.ingTomatoSliced else gl.glbModels.ingTomatoWhole
            IngredientType.LETTUCE -> gl.glbModels.ingLettuceWhole
            IngredientType.ONION -> gl.glbModels.ingOnionWhole
            IngredientType.MUSHROOM -> gl.glbModels.ingMushroomWhole
            IngredientType.CHEESE -> gl.glbModels.ingCheeseWedge
            IngredientType.FISH -> gl.glbModels.ingFishFillet
            IngredientType.SHRIMP -> gl.glbModels.ingShrimpCooked
            IngredientType.PATTY -> gl.glbModels.ingPattyCooked
            else -> null
        }

        if (glbIngredient != null) {
            val s = 1.04f * scale
            val burntStyle: ((GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle?)? = when {
                burnt -> burntIngredientStyleOverride
                spec.type == IngredientType.PATTY && !cooked -> rawPattyStyleOverride
                spec.type == IngredientType.SHRIMP && !cooked -> rawShrimpStyleOverride
                else -> null
            }
            if (chopped && spec.type != IngredientType.TOMATO) {
                gl.drawGlbModel(
                    model = glbIngredient,
                    tx = x - 0.07f * scale,
                    ty = y,
                    tz = z - 0.03f * scale,
                    sx = s * 0.68f,
                    sy = s * 0.54f,
                    sz = s * 0.68f,
                    rotYDeg = 18f,
                    emissiveBoost = 0.06f,
                    outlineWidth = if (outline) 0.008f else 0f,
                    materialOverride = burntStyle
                )
                gl.drawGlbModel(
                    model = glbIngredient,
                    tx = x + 0.08f * scale,
                    ty = y + 0.02f * scale,
                    tz = z + 0.04f * scale,
                    sx = s * 0.64f,
                    sy = s * 0.54f,
                    sz = s * 0.64f,
                    rotYDeg = -28f,
                    emissiveBoost = 0.06f,
                    outlineWidth = if (outline) 0.008f else 0f,
                    materialOverride = burntStyle
                )
            } else {
                gl.drawGlbModel(
                    model = glbIngredient,
                    tx = x,
                    ty = y,
                    tz = z,
                    sx = s,
                    sy = s,
                    sz = s,
                    rotYDeg = if (spec.type == IngredientType.CHEESE) 20f else 0f,
                    emissiveBoost = 0.06f,
                    outlineWidth = if (outline) 0.009f else 0f,
                    materialOverride = burntStyle
                )
            }
            return
        }

        val pyOffset = 0.11f * scale
        fun drawPart(mesh: Mesh3D, px: Float, py: Float, pz: Float, w: Float, h: Float, d: Float, pr: Float, pg: Float, pb: Float, rotY: Float = 0f) {
            if (outline) gl.drawOutlinedMesh(mesh, px, py + pyOffset, pz, w, h, d, rotY, pr, pg, pb, 1f, 0.08f, 0.011f)
            else gl.drawMesh(mesh, px, py + pyOffset, pz, w, h, d, rotY, pr, pg, pb, 1f, 0.08f, 0.30f)
        }

        if (burnt) {
            drawPart(meshes.sphere, x, y, z, sx * 0.95f, sy * 0.72f, sx * 0.95f, r, g, b)
            gl.drawMesh(meshes.sphere, x + sx * 0.14f, y + pyOffset + sy * 0.32f, z, sx * 0.36f, sy * 0.36f, sx * 0.36f, 0f, 0.28f, 0.22f, 0.20f, 0.85f, 0.04f)
            return
        }

        when (spec.type) {
            IngredientType.TOMATO -> {
                if (chopped) {
                    drawPart(meshes.cylinder, x - sx * 0.18f, y - 0.02f, z - sx * 0.10f, sx * 0.56f, sy * 0.45f, sx * 0.56f, r, g, b)
                    drawPart(meshes.cylinder, x + sx * 0.18f, y + 0.01f, z + sx * 0.12f, sx * 0.54f, sy * 0.45f, sx * 0.54f, r * 0.92f, g, b)
                    drawPart(meshes.cylinder, x, y + 0.04f, z - sx * 0.02f, sx * 0.50f, sy * 0.45f, sx * 0.50f, 1.0f, 0.34f, 0.26f)
                } else {
                    drawPart(meshes.sphere, x, y, z, sx, sy * 1.1f, sx, r, g, b)
                    gl.drawMesh(meshes.cone, x, y + sy * 0.55f, z, sx * 0.4f, sy * 0.35f, sx * 0.4f, 0f, 0.24f, 0.80f, 0.26f, 1f, 0.08f)
                }
            }
            IngredientType.LETTUCE -> {
                if (chopped) {
                    drawPart(meshes.dome, x - sx * 0.18f, y - 0.02f, z, sx * 0.55f, sy * 0.7f, sx * 0.55f, r, g, b)
                    drawPart(meshes.dome, x + sx * 0.18f, y - 0.02f, z + 0.04f, sx * 0.52f, sy * 0.7f, sx * 0.52f, r * 0.88f, (g * 1.08f).coerceAtMost(1f), b)
                } else {
                    drawPart(meshes.dome, x, y - sy * 0.3f, z, sx * 1.05f, sy * 1.3f, sx * 1.05f, r, g, b)
                    gl.drawMesh(meshes.sphere, x + sx * 0.22f, y + sy * 0.12f, z + sx * 0.12f, sx * 0.62f, sy * 0.72f, sx * 0.62f, 0f, r * 0.85f, (g * 1.1f).coerceAtMost(1f), b, 1f, 0.08f)
                    gl.drawMesh(meshes.sphere, x - sx * 0.20f, y + sy * 0.10f, z - sx * 0.14f, sx * 0.58f, sy * 0.68f, sx * 0.58f, 0f, r * 0.76f, g * 0.90f, b * 0.90f, 1f, 0.06f)
                }
            }
            IngredientType.ONION -> {
                if (chopped) {
                    drawPart(meshes.torus, x - sx * 0.15f, y, z, sx * 0.52f, sy * 0.55f, sx * 0.52f, 0.96f, 0.90f, 0.72f)
                    drawPart(meshes.torus, x + sx * 0.16f, y + 0.03f, z + 0.05f, sx * 0.46f, sy * 0.55f, sx * 0.46f, 0.98f, 0.94f, 0.82f)
                } else {
                    drawPart(meshes.sphere, x, y, z, sx * 0.95f, sy * 1.15f, sx * 0.95f, r, g, b)
                    gl.drawMesh(meshes.cone, x, y + sy * 0.62f, z, sx * 0.24f, sy * 0.45f, sx * 0.24f, 0f, 0.32f, 0.82f, 0.30f, 1f, 0.08f)
                }
            }
            IngredientType.BUN -> {
                drawPart(meshes.dome, x, y - sy * 0.10f, z, sx * 1.22f, sy * 1.25f, sx * 1.22f, r, g, b)
                gl.drawMesh(meshes.cylinder, x, y - sy * 0.24f, z, sx * 1.18f, sy * 0.40f, sx * 1.18f, 0f, r * 0.90f, g * 0.90f, b * 0.90f, 1f, 0.06f)
            }
            IngredientType.PATTY -> {
                drawPart(meshes.cylinder, x, y, z, sx * 1.18f, sy * 0.95f, sx * 1.18f, r, g, b)
                if (cooked) {
                    gl.drawMesh(meshes.cube, x, y + sy * 0.46f, z - sx * 0.14f, sx * 0.80f, 0.02f, 0.04f, 20f, 0.16f, 0.09f, 0.08f, 1f, 0.02f)
                    gl.drawMesh(meshes.cube, x, y + sy * 0.46f, z + sx * 0.14f, sx * 0.80f, 0.02f, 0.04f, 20f, 0.16f, 0.09f, 0.08f, 1f, 0.02f)
                }
            }
            IngredientType.DOUGH -> {
                drawPart(meshes.dome, x, y - sy * 0.22f, z, sx * 1.25f, sy * 1.15f, sx * 1.25f, r, g, b)
            }
            IngredientType.RICE -> {
                drawPart(meshes.dome, x, y - sy * 0.20f, z, sx * 1.15f, sy * 1.35f, sx * 1.15f, r, g, b)
            }
            IngredientType.CHEESE -> {
                if (chopped) {
                    drawPart(meshes.prism3, x - 0.06f, y, z - 0.04f, sx * 0.60f, sy * 0.65f, sx * 0.60f, r, g, b, 25f)
                    drawPart(meshes.prism3, x + 0.07f, y + 0.02f, z + 0.05f, sx * 0.56f, sy * 0.65f, sx * 0.56f, r, g, b, -40f)
                } else {
                    drawPart(meshes.prism3, x, y, z, sx * 1.15f, sy * 0.95f, sx * 1.15f, r, g, b, 15f)
                }
            }
            IngredientType.FISH -> {
                if (chopped) {
                    drawPart(meshes.bevelBox, x - sx * 0.18f, y, z, sx * 0.44f, sy * 0.80f, sx * 0.34f, r, g, b)
                    drawPart(meshes.bevelBox, x + sx * 0.18f, y + 0.02f, z + 0.04f, sx * 0.44f, sy * 0.80f, sx * 0.34f, r, g, b)
                } else {
                    drawPart(meshes.capsule, x, y, z, sx * 1.30f, sy * 1.05f, sx * 0.92f, r, g, b, 20f)
                    if (cooked) {
                        gl.drawMesh(meshes.cube, x, y + sy * 0.24f, z, sx * 0.66f, 0.02f, 0.035f, 60f, 0.26f, 0.14f, 0.10f, 1f, 0.02f)
                    }
                }
            }
            IngredientType.NORI -> {
                drawPart(meshes.bevelBox, x, y, z, sx * 1.18f, sy * 0.38f, sx * 1.18f, r, g, b, 12f)
            }
            IngredientType.MUSHROOM -> {
                if (chopped) {
                    drawPart(meshes.dome, x - 0.08f, y, z, sx * 0.62f, sy * 0.72f, sx * 0.52f, r, g, b)
                    drawPart(meshes.dome, x + 0.08f, y + 0.02f, z + 0.04f, sx * 0.58f, sy * 0.72f, sx * 0.48f, r, g, b)
                } else {
                    gl.drawMesh(meshes.cylinder, x, y - sy * 0.2f, z, sx * 0.44f, sy * 0.7f, sx * 0.44f, 0f, 0.96f, 0.92f, 0.84f, 1f, 0.06f)
                    drawPart(meshes.dome, x, y + sy * 0.02f, z, sx * 1.12f, sy * 1.15f, sx * 1.12f, r, g, b)
                }
            }
            IngredientType.PEPPERONI -> {
                if (chopped) {
                    drawPart(meshes.cylinder, x - 0.08f, y - 0.01f, z - 0.06f, sx * 0.48f, sy * 0.38f, sx * 0.48f, r, g, b)
                    drawPart(meshes.cylinder, x + 0.08f, y + 0.01f, z + 0.05f, sx * 0.48f, sy * 0.38f, sx * 0.48f, r, g, b)
                } else {
                    drawPart(meshes.capsule, x, y, z, sx * 1.24f, sy * 0.95f, sx * 0.90f, r, g, b, -15f)
                }
            }
            IngredientType.PASTA -> {
                drawPart(meshes.torus, x, y, z, sx * 1.1f, sy * 0.9f, sx * 1.1f, r, g, b)
                gl.drawMesh(meshes.torus, x, y + sy * 0.2f, z, sx * 0.82f, sy * 0.7f, sx * 0.82f, 35f, r, g * 0.94f, b, 1f, 0.08f)
            }
            IngredientType.SHRIMP -> {
                val sr = if (cooked) 1.0f else r
                val sg = if (cooked) 0.46f else g
                val sb = if (cooked) 0.24f else b
                drawPart(meshes.torus, x, y, z, sx * 0.95f, sy * 0.80f, sx * 0.95f, sr, sg, sb, 25f)
                gl.drawMesh(meshes.cone, x + sx * 0.22f, y + sy * 0.1f, z, sx * 0.28f, sy * 0.38f, sx * 0.24f, 65f, sr * 0.92f, sg * 0.85f, sb, 1f, 0.08f)
            }
        }
    }
}

/**
 * Live interactive 3D rotating Chef Preview Renderer for WardrobeScreen.
 * Shares StudioGlContext + hat/body drawer with Kitchen3DRenderer (no duplicated GL shader code).
 */
class ChefPreviewRenderer(
    private val assetManager: AssetManager? = null,
    private val skinProvider: () -> ChefSkin,
    private val outfitProvider: () -> ChefOutfit = { ChefOutfit.CLASSIC_APRON },
    private val trailProvider: () -> ChefTrail = { ChefTrail.FLOUR_DUST }
) : GLSurfaceView.Renderer {
    private val gl = StudioGlContext()
    private val meshes: MeshBundle
        get() = gl.meshes

    @Volatile
    var userSpinOffsetDeg: Float = 0f

    private var autoAngle = 0f
    private var animTime = 0f

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        gl.initGl(config, assetManager)
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) {
        gl.setPerspective(width, height, fov = 32f, near = 0.5f, far = 30f)
    }

    override fun onDrawFrame(unused: GL10?) {
        autoAngle = (autoAngle + 0.75f) % 360f
        animTime += 0.016f
        val angle = (autoAngle + userSpinOffsetDeg) % 360f

        GLES20.glClearColor(0.95f, 0.85f, 0.72f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        gl.setBounceLight(0.94f, 0.78f, 0.64f)
        gl.updateViewProjection(0f, 1.40f, 3.05f, 0f, 0.76f, 0f)

        val rad = Math.toRadians(angle.toDouble()).toFloat()
        val outfit = outfitProvider()
        val trail = trailProvider()

        // Studio pedestal + orbiting trail sparkles
        gl.drawOutlinedMesh(meshes.cylinder, 0f, 0.05f, 0f, 1.32f, 0.14f, 1.32f, angle, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.011f)
        for (i in 0 until 3) {
            val a = rad * 1.8f + (i * 2.09f)
            val tx = cos(a) * 0.62f
            val tz = sin(a) * 0.62f
            val ty = 0.25f + (i * 0.18f) + sin(animTime * 3.5f + i) * 0.07f
            gl.drawMesh(meshes.spark, tx, ty, tz, 0.13f, 0.16f, 0.13f, angle * 2f, trail.r, trail.g, trail.b, 0.95f, 0.50f)
        }

        gl.drawChefBody(
            cx = 0f,
            baseY = 0.05f,
            cz = 0f,
            yawRad = rad,
            outfit = outfit,
            skin = skinProvider(),
            colorIndex = 0,
            walkCycle = animTime * 2.2f,
            dashing = false,
            chopping = false,
            hasHeldItem = false,
            animTime = animTime,
            isActive = false,
            drawGroundRing = false
        )
    }
}

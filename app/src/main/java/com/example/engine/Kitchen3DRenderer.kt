package com.example.engine

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.example.model.ChefEntity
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class Kitchen3DRenderer(
    private val simulationProvider: () -> KitchenSimulation?,
    private val onFrameTick: (dt: Float) -> Unit
) : GLSurfaceView.Renderer {

    private lateinit var meshes: MeshBundle

    private var program = 0
    private var mvpHandle = 0
    private var modelHandle = 0
    private var posHandle = 0
    private var normHandle = 0
    private var colorHandle = 0
    private var emissiveHandle = 0
    private var bounceColorHandle = 0
    private var specStrengthHandle = 0

    private var outlineProgram = 0
    private var outVpHandle = 0
    private var outModelHandle = 0
    private var outWidthHandle = 0
    private var outColorHandle = 0
    private var outPosHandle = 0
    private var outNormHandle = 0

    private var activeProgram = -1
    private var currentCullMode = -1

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    private var lastFrameNs = System.nanoTime()
    private var animTime = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glFrontFace(GLES20.GL_CCW)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        currentCullMode = GLES20.GL_BACK
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        meshes = MeshBundle()

        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, Kitchen3DPrimitives.VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, Kitchen3DPrimitives.FRAGMENT_SHADER)
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
        }
        mvpHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        modelHandle = GLES20.glGetUniformLocation(program, "uModelMatrix")
        posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        normHandle = GLES20.glGetAttribLocation(program, "aNormal")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        emissiveHandle = GLES20.glGetUniformLocation(program, "uEmissive")
        bounceColorHandle = GLES20.glGetUniformLocation(program, "uBounceColor")
        specStrengthHandle = GLES20.glGetUniformLocation(program, "uSpecStrength")

        val ovShader = compileShader(GLES20.GL_VERTEX_SHADER, Kitchen3DPrimitives.OUTLINE_VERTEX_SHADER)
        val ofShader = compileShader(GLES20.GL_FRAGMENT_SHADER, Kitchen3DPrimitives.OUTLINE_FRAGMENT_SHADER)
        outlineProgram = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, ovShader)
            GLES20.glAttachShader(it, ofShader)
            GLES20.glLinkProgram(it)
        }
        outVpHandle = GLES20.glGetUniformLocation(outlineProgram, "uVPMatrix")
        outModelHandle = GLES20.glGetUniformLocation(outlineProgram, "uModelMatrix")
        outWidthHandle = GLES20.glGetUniformLocation(outlineProgram, "uOutlineWidth")
        outColorHandle = GLES20.glGetUniformLocation(outlineProgram, "uOutlineColor")
        outPosHandle = GLES20.glGetAttribLocation(outlineProgram, "aPosition")
        outNormHandle = GLES20.glGetAttribLocation(outlineProgram, "aNormal")

        activeProgram = -1
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1).toFloat()
        val fov = when {
            ratio >= 1.9f -> 31f
            ratio >= 1.5f -> 34f
            else -> 42f
        }
        Matrix.perspectiveM(projMatrix, 0, fov, ratio, 0.5f, 70f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = now
        animTime += dt

        onFrameTick(dt)

        val sim = simulationProvider()
        val theme = sim?.level?.worldTheme ?: WorldTheme.BISTRO
        setWorldBackdropColor(theme)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (sim == null) return

        useMainProgram(GLES20.GL_BACK)
        setWorldBounceLight(theme)

        val centerX = sim.level.width * 0.5f
        val centerZ = sim.level.height * 0.5f
        val localChef = sim.getLocalChef()
        val targetX = centerX + ((localChef?.x ?: centerX) - centerX) * 0.14f
        val targetZ = centerZ + ((localChef?.z ?: centerZ) - centerZ) * 0.12f

        val shakeX = if (sim.screenShake > 0f) (Random.nextFloat() - 0.5f) * sim.screenShake * 0.4f else 0f
        val shakeY = if (sim.screenShake > 0f) (Random.nextFloat() - 0.5f) * sim.screenShake * 0.3f else 0f

        Matrix.setLookAtM(
            viewMatrix, 0,
            targetX + shakeX, 11.8f + shakeY, targetZ + 8.8f,
            targetX, 0.20f, targetZ + 0.15f,
            0f, 1f, 0f
        )
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        drawWorldEnvironmentBase(sim)

        for (z in 0 until sim.level.height) {
            for (x in 0 until sim.level.width) {
                val cell = sim.grid[z][x]
                val isTargeted = (x == sim.highlightedX && z == sim.highlightedZ)
                drawStationCell(sim, cell, isTargeted)
            }
        }

        for (proj in sim.projectiles) {
            drawHeldItem(proj.item, proj.x, proj.y, proj.z, animTime * 220f)
        }

        for (fi in sim.floorItems) {
            drawMesh(meshes.cylinder, fi.x, 0.015f, fi.z, 0.42f, 0.018f, 0.42f, 0f, 0.06f, 0.05f, 0.05f, 0.30f, 0f)
            drawHeldItem(fi.item, fi.x, 0.20f + fi.yOffset, fi.z, fi.rotY)
        }

        for (chef in sim.chefs) {
            if (chef.respawnTimer <= 0f) {
                drawChef3D(chef, isActive = (chef == localChef))
            }
        }

        for (p in sim.particles) {
            val alpha = (p.life / p.maxLife).coerceIn(0f, 1f)
            val rot = animTime * 200f + p.spin
            when (p.shape) {
                ParticleShape.SPHERE -> drawMesh(
                    meshes.sphere,
                    p.x, p.y, p.z,
                    p.size * alpha, p.size * alpha, p.size * alpha,
                    0f, p.r, p.g, p.b, alpha * 0.92f, 0.35f, 0.10f
                )
                ParticleShape.SPARK -> drawMesh(
                    meshes.spark,
                    p.x, p.y, p.z,
                    p.size * alpha * 1.15f, p.size * alpha * 1.4f, p.size * alpha * 1.15f,
                    rot, p.r, p.g, p.b, alpha, 0.55f, 0.35f
                )
                ParticleShape.CONFETTI -> drawMesh(
                    meshes.bevelBox,
                    p.x, p.y, p.z,
                    p.size * 1.4f, p.size * 0.35f, p.size * 0.9f,
                    rot * 1.4f, p.r, p.g, p.b, alpha, 0.45f, 0.30f
                )
            }
        }
    }

    private fun useMainProgram(cullFace: Int) {
        if (activeProgram != program) {
            GLES20.glUseProgram(program)
            activeProgram = program
        }
        if (currentCullMode != cullFace) {
            GLES20.glCullFace(cullFace)
            currentCullMode = cullFace
        }
    }

    private fun useOutlineProgram() {
        if (activeProgram != outlineProgram) {
            GLES20.glUseProgram(outlineProgram)
            activeProgram = outlineProgram
        }
        if (currentCullMode != GLES20.GL_FRONT) {
            GLES20.glCullFace(GLES20.GL_FRONT)
            currentCullMode = GLES20.GL_FRONT
        }
    }

    private fun setWorldBounceLight(theme: WorldTheme) {
        when (theme) {
            WorldTheme.BISTRO -> GLES20.glUniform3f(bounceColorHandle, 0.90f, 0.72f, 0.58f)
            WorldTheme.SUSHI_HARBOUR -> GLES20.glUniform3f(bounceColorHandle, 0.38f, 0.78f, 0.96f)
            WorldTheme.VOLCANO_GRILL -> GLES20.glUniform3f(bounceColorHandle, 1.0f, 0.48f, 0.24f)
            WorldTheme.ZERO_G_DINER -> GLES20.glUniform3f(bounceColorHandle, 0.46f, 0.70f, 1.0f)
            WorldTheme.GLACIER_LODGE -> GLES20.glUniform3f(bounceColorHandle, 0.58f, 0.88f, 1.0f)
            WorldTheme.CANDY_CASTLE -> GLES20.glUniform3f(bounceColorHandle, 0.96f, 0.68f, 0.88f)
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
        drawMesh(meshes.cube, w * 0.5f, -0.09f, h * 0.5f, w - 0.1f, 0.06f, h - 0.1f, 0f, 0.20f, 0.16f, 0.15f, 1f, 0.02f, 0.02f)

        when (sim.level.worldTheme) {
            WorldTheme.BISTRO -> {
                drawMesh(meshes.bevelBox, w * 0.5f, -0.35f, h * 0.5f, w + 1.4f, 0.50f, h + 1.4f, 0f, 0.74f, 0.44f, 0.26f, 1f, 0.02f, 0.06f)
                drawMesh(meshes.cube, w * 0.5f, -0.62f, h * 0.5f, w + 18f, 0.16f, h + 16f, 0f, 0.52f, 0.74f, 0.34f, 1f, 0.02f, 0.04f)
                drawBistroPottedTree(-1.1f, 1.5f)
                drawBistroPottedTree(w + 1.1f, 1.5f)
                drawBistroPottedTree(-1.1f, h - 1.5f)
                drawBistroPottedTree(w + 1.1f, h - 1.5f)
            }
            WorldTheme.SUSHI_HARBOUR -> {
                val wave = sin(animTime * 2.0f) * 0.05f
                drawMesh(meshes.cube, w * 0.5f, -0.45f + wave, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.10f, 0.46f, 0.68f, 1f, 0.18f, 0.35f)
                drawHarbourLanternPost(-0.8f, 1.5f)
                drawHarbourLanternPost(-0.8f, 4.5f)
                drawHarbourLanternPost(-0.8f, 7.5f)
                drawHarbourLanternPost(w + 0.8f, 1.5f)
                drawHarbourLanternPost(w + 0.8f, 4.5f)
                drawHarbourLanternPost(w + 0.8f, 7.5f)
            }
            WorldTheme.VOLCANO_GRILL -> {
                val pulse = 0.35f + 0.15f * sin(animTime * 3.5f)
                drawMesh(meshes.cube, w * 0.5f, -0.45f, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.98f, 0.36f, 0.06f, 1f, pulse, 0.22f)
                drawMesh(meshes.cone, -1.2f, 0.65f, 2.0f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                drawMesh(meshes.cone, -1.4f, 0.65f, 7.0f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                drawMesh(meshes.cone, w + 1.2f, 0.65f, 2.5f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                drawMesh(meshes.cone, w + 1.3f, 0.65f, 6.5f, 1.1f, 2.2f, 1.1f, 15f, 0.26f, 0.20f, 0.22f, 1f, 0.04f)
                drawMesh(meshes.spark, -1.0f, 0.55f, 4.5f, 0.45f, 0.85f, 0.45f, 15f, 0.20f, 0.96f, 0.48f, 1f, 0.55f, 0.45f)
                drawMesh(meshes.spark, w + 1.0f, 0.55f, 4.5f, 0.45f, 0.85f, 0.45f, -20f, 0.26f, 0.68f, 1.0f, 1f, 0.55f, 0.45f)
            }
            WorldTheme.ZERO_G_DINER -> {
                drawMesh(meshes.cube, w * 0.5f, -0.58f, h * 0.5f, w + 18f, 0.20f, h + 16f, 0f, 0.06f, 0.28f, 0.32f, 1f, 0.24f)
                drawMesh(meshes.bevelBox, w * 0.5f, -0.42f, h * 0.5f, w + 1.2f, 0.46f, h + 1.2f, 0f, 0.24f, 0.28f, 0.48f, 1f, 0.14f)
                val bob = sin(animTime * 1.4f) * 0.2f
                drawMesh(meshes.sphere, -2.0f, 1.8f + bob, 2.5f, 1.4f, 1.4f, 1.4f, animTime * 15f, 0.68f, 0.42f, 0.98f, 1f, 0.22f)
                drawMesh(meshes.torus, -2.0f, 1.8f + bob, 2.5f, 2.4f, 0.4f, 2.4f, 22f, 0.38f, 0.88f, 1.0f, 0.88f, 0.35f)
                drawMesh(meshes.sphere, w + 2.0f, 1.6f - bob, 5.5f, 1.1f, 1.1f, 1.1f, 0f, 0.98f, 0.68f, 0.28f, 1f, 0.25f)
            }
            WorldTheme.GLACIER_LODGE -> {
                val bob = sin(animTime * 1.3f) * 0.04f
                drawMesh(meshes.cube, w * 0.5f, -0.48f + bob, h * 0.5f, w + 18f, 0.4f, h + 16f, 0f, 0.30f, 0.74f, 0.94f, 1f, 0.22f, 0.40f)
                drawMesh(meshes.bevelBox, w * 0.5f, -0.34f, h * 0.5f, w + 1.2f, 0.45f, h + 1.2f, 0f, 0.86f, 0.95f, 1.0f, 1f, 0.08f)
                drawGlacierPine(-1.2f, 1.8f)
                drawGlacierPine(w + 1.2f, 1.8f)
                drawGlacierPine(-1.2f, h - 1.8f)
                drawGlacierPine(w + 1.2f, h - 1.8f)
            }
            WorldTheme.CANDY_CASTLE -> {
                drawMesh(meshes.bevelBox, w * 0.5f, -0.34f, h * 0.5f, w + 1.4f, 0.50f, h + 1.4f, 0f, 0.96f, 0.54f, 0.76f, 1f, 0.06f)
                drawMesh(meshes.cube, w * 0.5f, -0.62f, h * 0.5f, w + 18f, 0.16f, h + 16f, 0f, 0.74f, 0.92f, 0.72f, 1f, 0.06f)
                drawCandyLollipop(-1.2f, 1.5f)
                drawCandyLollipop(w + 1.2f, 1.5f)
                drawCandyLollipop(-1.2f, h - 1.5f)
                drawCandyLollipop(w + 1.2f, h - 1.5f)
            }
        }
    }

    private fun drawBistroPottedTree(px: Float, pz: Float) {
        drawMesh(meshes.cylinder, px, 0.25f, pz, 0.75f, 0.55f, 0.75f, 0f, 0.82f, 0.42f, 0.24f, 1f, 0.02f)
        drawMesh(meshes.cone, px, 1.35f, pz, 0.85f, 1.8f, 0.85f, 0f, 0.24f, 0.62f, 0.28f, 1f, 0.06f)
    }

    private fun drawHarbourLanternPost(px: Float, pz: Float) {
        drawMesh(meshes.cylinder, px, 0.20f, pz, 0.42f, 1.4f, 0.42f, 0f, 0.48f, 0.32f, 0.22f, 1f, 0.02f)
        drawMesh(meshes.sphere, px, 1.05f, pz, 0.28f, 0.34f, 0.28f, 0f, 1.0f, 0.58f, 0.22f, 1f, 0.48f)
    }

    private fun drawGlacierPine(px: Float, pz: Float) {
        drawMesh(meshes.cone, px, 0.95f, pz, 1.0f, 2.0f, 1.0f, 0f, 0.16f, 0.50f, 0.46f, 1f, 0.04f)
        drawMesh(meshes.cone, px, 1.48f, pz, 0.62f, 0.95f, 0.62f, 0f, 0.94f, 0.98f, 1.0f, 1f, 0.12f)
    }

    private fun drawCandyLollipop(px: Float, pz: Float) {
        drawMesh(meshes.cylinder, px, 0.65f, pz, 0.34f, 1.4f, 0.34f, 0f, 0.98f, 0.94f, 0.96f, 1f, 0.08f)
        drawMesh(meshes.sphere, px, 1.55f, pz, 0.82f, 0.82f, 0.82f, animTime * 35f, 0.98f, 0.32f, 0.62f, 1f, 0.16f)
    }

    private fun drawStationCell(sim: KitchenSimulation, cell: StationCell, isTargeted: Boolean) {
        val cx = cell.x + 0.5f
        val cz = cell.z + 0.5f
        val isEven = (cell.x + cell.z) % 2 == 0
        val theme = sim.level.worldTheme
        val targetBoost = if (isTargeted) 0.18f else 0f

        when (cell.type) {
            StationType.HAZARD_GAP -> return
            StationType.MOVING_BRIDGE -> {
                if (sim.bridgeOpen) {
                    val blink = if (sim.bridgeCycleTimer > 6.0f && ((animTime * 9).toInt() % 2 == 0)) 0.45f else 0f
                    drawMesh(meshes.bevelBox, cx, -0.04f, cz, 0.94f, 0.16f, 0.94f, 0f, 0.82f, 0.56f, 0.28f, 1f, blink)
                    drawMesh(meshes.cube, cx, 0.05f, cz, 0.72f, 0.03f, 0.72f, 0f, 0.98f, 0.78f, 0.32f, 1f, blink)
                } else {
                    drawMesh(meshes.cube, cx, -0.14f, cz, 0.94f, 0.05f, 0.12f, 0f, 0.42f, 0.30f, 0.28f, 1f, 0f)
                }
                return
            }
            StationType.CONVEYOR_RIGHT, StationType.CONVEYOR_LEFT -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawMesh(meshes.bevelBox, cx, 0.35f, cz, 0.98f, 0.70f, 0.94f, 0f, 0.26f, 0.30f, 0.38f, 1f, targetBoost)
                val dir = if (cell.type == StationType.CONVEYOR_RIGHT) 1f else -1f
                val stripeOffset = ((animTime * 0.9f * dir) % 0.32f)
                for (i in -1..1) {
                    val sx = cx + (i * 0.32f + stripeOffset).coerceIn(-0.42f, 0.42f)
                    drawMesh(meshes.cube, sx, 0.72f, cz, 0.10f, 0.04f, 0.78f, 0f, 0.98f, 0.78f, 0.22f, 1f, 0.28f)
                }
                if (isTargeted) drawTargetHighlight(cx, 0.75f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.90f, cz, 0f) }
                return
            }
            StationType.ICE_FLOOR -> {
                drawMesh(meshes.bevelBox, cx, -0.05f, cz, 0.95f, 0.11f, 0.95f, 0f, 0.70f, 0.92f, 1.0f, 1f, 0.24f, 0.45f)
                drawMesh(meshes.cube, cx, 0.01f, cz, 0.62f, 0.02f, 0.12f, 35f, 0.96f, 0.99f, 1.0f, 0.75f, 0.38f, 0.50f)
                return
            }
            StationType.TELEPORTER_A, StationType.TELEPORTER_B -> {
                drawFloorTile(theme, cx, cz, isEven)
                val isA = cell.type == StationType.TELEPORTER_A
                val pr = if (isA) 0.12f else 0.96f
                val pg = if (isA) 0.86f else 0.32f
                val pb = if (isA) 1.0f else 0.78f
                // Ornate Overcooked 2-style Golden Portal Pad + Glowing Arch
                drawOutlinedMesh(meshes.cylinder, cx, 0.04f, cz, 0.86f, 0.08f, 0.86f, 0f, 0.96f, 0.76f, 0.24f, 1f, 0.14f, 0.012f)
                drawMesh(meshes.cylinder, cx - 0.34f, 0.44f, cz - 0.22f, 0.11f, 0.80f, 0.11f, 0f, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.35f)
                drawMesh(meshes.cylinder, cx + 0.34f, 0.44f, cz - 0.22f, 0.11f, 0.80f, 0.11f, 0f, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.35f)
                drawMesh(meshes.torus, cx, 0.11f + sin(animTime * 4f) * 0.04f, cz, 0.72f, 0.16f, 0.72f, animTime * 120f, pr, pg, pb, 0.96f, 0.68f, 0.40f)
                drawMesh(meshes.sphere, cx, 0.48f, cz - 0.22f, 0.46f, 0.64f, 0.14f, animTime * 40f, pr, pg, pb, 0.82f, 0.75f, 0.45f)
                return
            }
            StationType.FLAME_JET -> {
                drawFloorTile(theme, cx, cz, isEven)
                drawMesh(meshes.bevelBox, cx, 0.02f, cz, 0.84f, 0.06f, 0.84f, 0f, 0.34f, 0.32f, 0.36f, 1f, 0.04f)
                when (sim.flameJetState) {
                    0 -> {
                        drawMesh(meshes.ring, cx, 0.06f, cz, 0.56f, 0.03f, 0.56f, 0f, 0.85f, 0.35f, 0.10f, 0.85f, 0.25f)
                    }
                    1 -> {
                        val flash = if (((animTime * 12f).toInt() % 2) == 0) 0.85f else 0.38f
                        drawMesh(meshes.ring, cx, 0.07f, cz, 0.78f, 0.04f, 0.78f, animTime * 90f, 1.0f, 0.62f, 0.08f, 0.96f, flash)
                    }
                    else -> {
                        val fScale = 0.72f + 0.16f * sin(animTime * 18f)
                        drawMesh(meshes.cone, cx, 0.72f, cz, fScale, 1.40f, fScale, animTime * 180f, 1.0f, 0.32f, 0.05f, 0.90f, 0.75f)
                        drawMesh(meshes.cone, cx, 0.65f, cz, fScale * 0.58f, 1.05f, fScale * 0.58f, -animTime * 220f, 1.0f, 0.88f, 0.22f, 0.95f, 0.85f)
                    }
                }
                return
            }
            else -> drawFloorTile(theme, cx, cz, isEven)
        }

        when (cell.type) {
            StationType.FLOOR -> Unit

            StationType.PILLAR_OBSTACLE -> {
                var pr = 0.92f; var pg = 0.84f; var pb = 0.72f
                when (theme) {
                    WorldTheme.GLACIER_LODGE -> { pr = 0.68f; pg = 0.90f; pb = 1.0f }
                    WorldTheme.CANDY_CASTLE -> { pr = 0.98f; pg = 0.44f; pb = 0.68f }
                    WorldTheme.VOLCANO_GRILL -> { pr = 0.36f; pg = 0.28f; pb = 0.28f }
                    else -> Unit
                }
                drawOutlinedMesh(meshes.bevelBox, cx, 0.12f, cz, 0.84f, 0.24f, 0.84f, 0f, pr * 0.85f, pg * 0.85f, pb * 0.85f, 1f, 0.04f, 0.013f)
                drawOutlinedMesh(meshes.cylinder, cx, 0.68f, cz, 0.62f, 0.98f, 0.62f, 0f, pr, pg, pb, 1f, 0.06f, 0.013f)
                drawOutlinedMesh(meshes.bevelBox, cx, 1.22f, cz, 0.84f, 0.20f, 0.84f, 0f, pr * 0.92f, pg * 0.92f, pb * 0.92f, 1f, 0.06f, 0.013f)
            }

            StationType.WALL -> {
                var wr = 0.90f; var wg = 0.74f; var wb = 0.58f
                when (theme) {
                    WorldTheme.BISTRO -> { wr = 0.90f; wg = 0.74f; wb = 0.58f }
                    WorldTheme.SUSHI_HARBOUR -> { wr = 0.24f; wg = 0.30f; wb = 0.44f }
                    WorldTheme.VOLCANO_GRILL -> { wr = 0.40f; wg = 0.28f; wb = 0.28f }
                    WorldTheme.ZERO_G_DINER -> { wr = 0.28f; wg = 0.32f; wb = 0.54f }
                    WorldTheme.GLACIER_LODGE -> { wr = 0.76f; wg = 0.90f; wb = 0.98f }
                    WorldTheme.CANDY_CASTLE -> { wr = 0.98f; wg = 0.74f; wb = 0.86f }
                }
                drawMesh(meshes.bevelBox, cx, 0.56f, cz, 1.0f, 1.12f, 1.0f, 0f, wr, wg, wb, 1f, 0.03f, 0.06f)
                drawMesh(meshes.bevelBox, cx, 1.16f, cz, 1.04f, 0.14f, 1.04f, 0f, wr * 0.80f, wg * 0.80f, wb * 0.80f, 1f, 0.03f, 0.08f)
                if ((theme == WorldTheme.BISTRO || theme == WorldTheme.CANDY_CASTLE) && cell.z == 0 && cell.x in 2..11) {
                    val isStripeAccent = cell.x % 2 == 0
                    val sr: Float; val sg: Float; val sb: Float
                    if (theme == WorldTheme.CANDY_CASTLE) {
                        if (isStripeAccent) { sr = 0.96f; sg = 0.30f; sb = 0.60f } else { sr = 0.99f; sg = 0.96f; sb = 0.98f }
                    } else {
                        if (isStripeAccent) { sr = 0.90f; sg = 0.24f; sb = 0.18f } else { sr = 0.98f; sg = 0.94f; sb = 0.86f }
                    }
                    drawMesh(meshes.wedge, cx, 1.24f, cz + 0.58f, 0.98f, 0.28f, 0.42f, 0f, sr, sg, sb, 1f, 0.06f)
                } else if (theme == WorldTheme.SUSHI_HARBOUR && cell.z == 0 && cell.x % 3 == 1) {
                    drawMesh(meshes.sphere, cx, 1.32f, cz + 0.52f, 0.34f, 0.42f, 0.34f, 0f, 1.0f, 0.58f, 0.24f, 1f, 0.5f)
                } else if ((theme == WorldTheme.VOLCANO_GRILL || theme == WorldTheme.ZERO_G_DINER) && cell.z == 0 && cell.x % 4 == 2) {
                    val tr = if (theme == WorldTheme.VOLCANO_GRILL) 1.0f else 0.28f
                    val tg = if (theme == WorldTheme.VOLCANO_GRILL) 0.54f else 0.92f
                    val tb = if (theme == WorldTheme.VOLCANO_GRILL) 0.14f else 1.0f
                    drawMesh(meshes.cone, cx, 1.28f, cz + 0.54f, 0.22f, 0.34f, 0.22f, 0f, tr, tg, tb, 1f, 0.65f)
                }
            }

            StationType.COUNTER -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.92f, cz, 0f) }
            }

            StationType.CRATE -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                // Sunken wooden crate rim & glowing recessed interior
                drawMesh(meshes.bevelBox, cx, 0.80f, cz, 0.88f, 0.12f, 0.88f, 0f, 0.60f, 0.39f, 0.20f, 1f, targetBoost)
                drawMesh(meshes.cube, cx, 0.86f, cz, 0.68f, 0.04f, 0.68f, 0f, 0.24f, 0.15f, 0.10f, 1f, 0.02f)
                val ing = cell.crateIngredient
                if (ing != null) {
                    val spec = IngredientSpec(ing, ItemPrepState.RAW)
                    drawIngredientMesh(spec, cx - 0.13f, 0.97f, cz - 0.08f, 0.88f, outline = false)
                    drawIngredientMesh(spec, cx + 0.14f, 0.97f, cz + 0.06f, 0.88f, outline = false)
                    drawIngredientMesh(spec, cx, 1.07f, cz, 1.08f, outline = true)
                }
                if (isTargeted) drawTargetHighlight(cx, 0.88f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.22f, cz, 0f) }
            }

            StationType.CHOPPING_BOARD -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                drawMesh(meshes.bevelBox, cx, 0.80f, cz, 0.78f, 0.08f, 0.68f, 0f, 0.88f, 0.68f, 0.42f, 1f, targetBoost, 0.12f)
                val chopBounce = if (cell.chopProgress > 0f) abs(sin(animTime * 20f)) * 0.20f else 0f
                drawMesh(meshes.bevelBox, cx + 0.26f, 0.87f + chopBounce, cz - 0.06f, 0.06f, 0.08f, 0.34f, 0.15f, 0.92f, 0.95f, 0.98f, 1f, 0.12f, 0.45f)
                drawMesh(meshes.bevelBox, cx + 0.26f, 0.87f + chopBounce, cz + 0.17f, 0.07f, 0.07f, 0.15f, 0.15f, 0.32f, 0.20f, 0.16f, 1f, 0.02f)
                if (isTargeted) drawTargetHighlight(cx, 0.86f, cz)
                cell.item?.let { drawHeldItem(it, cx - 0.06f, 0.95f, cz, 0f) }
                if (cell.chopProgress > 0f) {
                    drawProgressBar3D(cx, 1.50f, cz, cell.chopProgress, 0.20f, 0.88f, 0.38f)
                }
            }

            StationType.STOVE_POT -> {
                drawStoveBase(cx, cz, glow = cell.item?.contents?.isNotEmpty() == true, targetBoost = targetBoost)
                if (isTargeted) drawTargetHighlight(cx, 0.82f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.92f, cz, 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }

            StationType.GRILL_PAN -> {
                drawStoveBase(cx, cz, glow = cell.item?.contents?.isNotEmpty() == true, targetBoost = targetBoost)
                drawMesh(meshes.bevelBox, cx, 0.79f, cz, 0.84f, 0.05f, 0.84f, 0f, 0.26f, 0.26f, 0.28f, 1f, 0.04f, 0.30f)
                if (isTargeted) drawTargetHighlight(cx, 0.83f, cz)
                cell.item?.let { drawHeldItem(it, cx, 0.92f, cz, 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }

            StationType.OVEN -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                drawMesh(meshes.bevelBox, cx, 0.98f, cz, 0.92f, 0.44f, 0.88f, 0f, 0.80f, 0.38f, 0.24f, 1f, targetBoost)
                drawMesh(meshes.sphere, cx, 1.18f, cz, 0.82f, 0.40f, 0.78f, 0f, 0.72f, 0.32f, 0.20f, 1f, targetBoost)
                drawMesh(meshes.cylinder, cx - 0.26f, 1.42f, cz - 0.22f, 0.22f, 0.38f, 0.22f, 0f, 0.46f, 0.28f, 0.24f, 1f, 0.02f)
                drawMesh(meshes.bevelBox, cx, 0.92f, cz + 0.42f, 0.50f, 0.26f, 0.08f, 0f, 1.0f, 0.54f, 0.14f, 1f, 0.60f)
                if (isTargeted) drawTargetHighlight(cx, 1.32f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.40f, cz, 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }

            StationType.RICE_STEAMER -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                drawMesh(meshes.cylinder, cx, 0.91f, cz, 0.72f, 0.24f, 0.72f, 0f, 0.88f, 0.74f, 0.44f, 1f, targetBoost)
                drawMesh(meshes.cylinder, cx, 1.07f, cz, 0.68f, 0.16f, 0.68f, 0f, 0.92f, 0.78f, 0.48f, 1f, targetBoost)
                drawMesh(meshes.torus, cx, 1.12f, cz, 0.68f, 0.09f, 0.68f, 0f, 0.66f, 0.48f, 0.26f, 1f, 0.04f)
                if (isTargeted) drawTargetHighlight(cx, 1.18f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.24f, cz, 0f) }
                drawCookAndFireIndicators(cell, cx, cz)
            }

            StationType.PLATE_STACK -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
                val count = cell.cleanPlatesAvailable.coerceIn(0, 4)
                for (i in 0 until count) {
                    val isTop = (i == count - 1)
                    if (isTop) {
                        drawOutlinedMesh(meshes.cylinder, cx, 0.81f + i * 0.075f, cz, 0.58f, 0.055f, 0.58f, 0f, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.012f)
                    } else {
                        drawMesh(meshes.cylinder, cx, 0.81f + i * 0.075f, cz, 0.58f, 0.055f, 0.58f, 0f, 0.95f, 0.95f, 0.96f, 1f, 0.08f, 0.35f)
                    }
                }
            }

            StationType.SERVING_WINDOW -> {
                drawMesh(meshes.bevelBox, cx, 0.37f, cz, 0.98f, 0.74f, 0.98f, 0f, 0.98f, 0.72f, 0.18f, 1f, 0.12f + targetBoost)
                drawMesh(meshes.bevelBox, cx, 0.76f, cz, 0.88f, 0.06f, 0.76f, 0f, 0.28f, 0.28f, 0.34f, 1f, 0.04f)
                val beltOff = ((animTime * 0.85f) % 0.34f)
                for (i in -1..1) {
                    val bx = cx + (i * 0.34f + beltOff).coerceIn(-0.36f, 0.36f)
                    drawMesh(meshes.cube, bx, 0.80f, cz, 0.09f, 0.03f, 0.62f, 0f, 0.98f, 0.84f, 0.26f, 1f, 0.35f)
                }
                drawOutlinedMesh(meshes.cone, cx + 0.30f, 0.88f, cz + 0.24f, 0.24f, 0.16f, 0.24f, 0f, 1.0f, 0.86f, 0.22f, 1f, 0.26f, 0.012f)
                if (isTargeted) drawTargetHighlight(cx, 0.82f, cz)
            }

            StationType.SINK -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                drawMesh(meshes.bevelBox, cx, 0.79f, cz, 0.78f, 0.08f, 0.72f, 0f, 0.28f, 0.80f, 1.0f, 1f, 0.22f, 0.45f)
                drawMesh(meshes.cylinder, cx, 0.98f, cz - 0.32f, 0.10f, 0.34f, 0.10f, 0f, 0.88f, 0.90f, 0.94f, 1f, 0.14f, 0.45f)
                drawMesh(meshes.cylinder, cx, 1.14f, cz - 0.22f, 0.09f, 0.09f, 0.22f, 0f, 0.88f, 0.90f, 0.94f, 1f, 0.14f, 0.45f)
                if (cell.dirtyPlatesWaiting > 0) {
                    for (i in 0 until cell.dirtyPlatesWaiting.coerceAtMost(3)) {
                        drawMesh(meshes.cylinder, cx, 0.86f + i * 0.075f, cz, 0.52f, 0.055f, 0.52f, 0f, 0.70f, 0.62f, 0.50f, 1f, 0.06f)
                    }
                }
                if (isTargeted) drawTargetHighlight(cx, 0.84f, cz)
                if (cell.washProgress > 0f) {
                    drawProgressBar3D(cx, 1.46f, cz, cell.washProgress, 0.22f, 0.80f, 1.0f)
                }
            }

            StationType.TRASH -> {
                drawOutlinedMesh(meshes.bevelBox, cx, 0.36f, cz, 0.84f, 0.70f, 0.84f, 0f, 0.34f, 0.36f, 0.42f, 1f, 0.04f + targetBoost, 0.012f)
                drawMesh(meshes.bevelBox, cx, 0.73f, cz, 0.88f, 0.07f, 0.88f, 0f, 0.98f, 0.76f, 0.18f, 1f, 0.16f)
                drawMesh(meshes.cube, cx, 0.77f, cz, 0.64f, 0.03f, 0.64f, 0f, 0.14f, 0.14f, 0.16f, 1f, 0.02f)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
            }

            StationType.EXTINGUISHER -> {
                drawCounterBase(theme, cx, cz, targetBoost)
                if (isTargeted) drawTargetHighlight(cx, 0.80f, cz)
                cell.item?.let { drawHeldItem(it, cx, 1.0f, cz, 0f) }
            }

            else -> Unit
        }
    }

    private fun drawTargetHighlight(cx: Float, cy: Float, cz: Float) {
        val pulse = 0.88f + 0.08f * sin(animTime * 8f)
        drawMesh(meshes.ring, cx, cy, cz, pulse, 0.04f, pulse, animTime * 25f, 1.0f, 0.96f, 0.45f, 0.92f, 0.65f)
    }

    private fun drawFloorTile(theme: WorldTheme, cx: Float, cz: Float, isEven: Boolean) {
        val hex = if (isEven) theme.floorColorA else theme.floorColorB
        val r = ((hex shr 16) and 0xFF) / 255f
        val g = ((hex shr 8) and 0xFF) / 255f
        val b = (hex and 0xFF) / 255f
        // Beveled 0.95 tile leaves clean 0.05 recessed grout lines like Overcooked's grid!
        drawMesh(meshes.bevelBox, cx, -0.05f, cz, 0.95f, 0.10f, 0.95f, 0f, r, g, b, 1f, 0.04f, 0.16f)
    }

    private fun drawCounterBase(theme: WorldTheme, cx: Float, cz: Float, targetBoost: Float) {
        val br: Float; val bg: Float; val bb: Float
        when (theme) {
            WorldTheme.BISTRO -> { br = 0.68f; bg = 0.44f; bb = 0.26f }
            WorldTheme.SUSHI_HARBOUR -> { br = 0.38f; bg = 0.30f; bb = 0.26f }
            WorldTheme.VOLCANO_GRILL -> { br = 0.42f; bg = 0.30f; bb = 0.26f }
            WorldTheme.ZERO_G_DINER -> { br = 0.32f; bg = 0.38f; bb = 0.58f }
            WorldTheme.GLACIER_LODGE -> { br = 0.42f; bg = 0.60f; bb = 0.76f }
            WorldTheme.CANDY_CASTLE -> { br = 0.92f; bg = 0.52f; bb = 0.72f }
        }
        drawMesh(meshes.bevelBox, cx, 0.34f, cz, 0.96f, 0.68f, 0.96f, 0f, br, bg, bb, 1f, 0.03f + targetBoost * 0.5f, 0.12f)
        drawMesh(meshes.bevelBox, cx, 0.32f, cz + 0.46f, 0.72f, 0.44f, 0.06f, 0f, br * 0.84f, bg * 0.84f, bb * 0.84f, 1f, 0.02f, 0.10f)
        drawMesh(meshes.sphere, cx + 0.18f, 0.34f, cz + 0.50f, 0.08f, 0.08f, 0.08f, 0f, 0.98f, 0.82f, 0.28f, 1f, 0.16f, 0.45f)
        drawMesh(meshes.bevelBox, cx, 0.72f, cz, 1.02f, 0.10f, 1.02f, 0f, 0.96f, 0.92f, 0.85f, 1f, 0.05f + targetBoost, 0.28f)
    }

    private fun drawStoveBase(cx: Float, cz: Float, glow: Boolean, targetBoost: Float) {
        // Signature bright-red Overcooked stove unit with metallic trim + glowing induction coil
        drawMesh(meshes.bevelBox, cx, 0.35f, cz, 0.96f, 0.70f, 0.96f, 0f, 0.82f, 0.22f, 0.18f, 1f, 0.04f + targetBoost * 0.4f, 0.20f)
        drawMesh(meshes.bevelBox, cx, 0.73f, cz, 1.02f, 0.10f, 1.02f, 0f, 0.32f, 0.34f, 0.40f, 1f, 0.04f + targetBoost, 0.36f)
        val gr = if (glow) 1.0f else 0.55f
        val gg = if (glow) 0.42f else 0.16f
        drawMesh(meshes.ring, cx, 0.79f, cz, 0.64f, 0.05f, 0.64f, 0f, gr, gg, 0.10f, 1f, if (glow) 0.65f else 0.12f)
    }

    private fun drawCookAndFireIndicators(cell: StationCell, cx: Float, cz: Float) {
        if (cell.onFire) {
            val fScale = 0.68f + 0.18f * sin(animTime * 14f)
            drawMesh(meshes.cone, cx, 1.15f, cz, fScale, fScale * 1.35f, fScale, animTime * 3f, 1.0f, 0.35f, 0.05f, 0.92f, 0.65f)
            drawMesh(meshes.cone, cx, 1.18f, cz, fScale * 0.6f, fScale * 0.95f, fScale * 0.6f, -animTime * 4f, 1.0f, 0.82f, 0.16f, 0.95f, 0.75f)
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
        drawMesh(meshes.bevelBox, cx, cy, cz, 0.82f, 0.13f, 0.12f, 0f, 0.18f, 0.14f, 0.12f, 1f, 0.04f)
        val fillW = 0.74f * p
        drawMesh(meshes.cube, cx - (0.74f - fillW) * 0.5f, cy, cz + 0.02f, fillW, 0.08f, 0.13f, 0f, r, g, b, 1f, emissive)
    }

    private fun drawHeldItem(item: HeldItem, x: Float, y: Float, z: Float, rotY: Float) {
        when (item.kind) {
            ItemKind.EXTINGUISHER -> {
                drawOutlinedMesh(meshes.cylinder, x, y + 0.12f, z, 0.28f, 0.52f, 0.28f, rotY, 0.94f, 0.20f, 0.18f, 1f, 0.10f, 0.012f)
                drawMesh(meshes.cone, x + 0.14f, y + 0.34f, z, 0.14f, 0.22f, 0.14f, rotY + 90f, 0.26f, 0.26f, 0.30f, 1f, 0.04f)
                drawMesh(meshes.cube, x, y + 0.42f, z, 0.16f, 0.08f, 0.10f, rotY, 0.28f, 0.28f, 0.30f, 1f, 0.04f)
            }
            ItemKind.POT -> {
                drawOutlinedMesh(meshes.cylinder, x, y + 0.09f, z, 0.54f, 0.34f, 0.54f, rotY, 0.84f, 0.48f, 0.26f, 1f, 0.08f, 0.012f)
                drawMesh(meshes.torus, x, y + 0.26f, z, 0.52f, 0.10f, 0.52f, rotY, 0.92f, 0.92f, 0.94f, 1f, 0.08f, 0.45f)
                // Side ear handles
                drawMesh(meshes.cube, x - 0.31f, y + 0.18f, z, 0.12f, 0.05f, 0.12f, rotY, 0.28f, 0.26f, 0.28f, 1f, 0.04f)
                drawMesh(meshes.cube, x + 0.31f, y + 0.18f, z, 0.12f, 0.05f, 0.12f, rotY, 0.28f, 0.26f, 0.28f, 1f, 0.04f)
                if (item.contents.isNotEmpty()) {
                    val first = item.contents.first()
                    val sr = if (first.state == ItemPrepState.BURNT) 0.18f else first.type.r
                    val sg = if (first.state == ItemPrepState.BURNT) 0.14f else first.type.g
                    val sb = if (first.state == ItemPrepState.BURNT) 0.14f else first.type.b
                    drawMesh(meshes.cylinder, x, y + 0.23f, z, 0.45f, 0.08f, 0.45f, rotY, sr, sg, sb, 1f, 0.20f, 0.40f)
                }
            }
            ItemKind.PAN -> {
                drawOutlinedMesh(meshes.cylinder, x, y, z, 0.56f, 0.13f, 0.56f, rotY, 0.28f, 0.30f, 0.35f, 1f, 0.06f, 0.012f)
                drawMesh(meshes.cube, x + 0.38f, y + 0.03f, z, 0.38f, 0.05f, 0.09f, rotY, 0.26f, 0.26f, 0.30f, 1f, 0.04f)
                item.contents.firstOrNull()?.let { drawIngredientMesh(it, x, y + 0.11f, z, 0.95f, outline = true) }
            }
            ItemKind.PLATE -> {
                val pr = if (item.dirty) 0.70f else 0.99f
                val pg = if (item.dirty) 0.62f else 0.99f
                val pb = if (item.dirty) 0.50f else 0.99f
                drawOutlinedMesh(meshes.cylinder, x, y - 0.04f, z, 0.62f, 0.06f, 0.62f, rotY, pr, pg, pb, 1f, 0.10f, 0.011f)
                drawMesh(meshes.torus, x, y - 0.01f, z, 0.56f, 0.04f, 0.56f, rotY, pr * 0.94f, pg * 0.94f, pb * 0.94f, 1f, 0.08f, 0.40f)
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
            drawMesh(meshes.cylinder, x, baseY, z, 0.48f, 0.05f, 0.48f, 0f, dr, dg, db, 1f, 0.08f)
            drawMesh(meshes.torus, x, baseY + 0.02f, z, 0.48f, 0.06f, 0.48f, 0f, dr * 0.92f, dg * 0.92f, db * 0.92f, 1f, 0.08f)
            if (item.contents.any { it.type == IngredientType.TOMATO }) {
                drawMesh(meshes.cylinder, x, baseY + 0.03f, z, 0.40f, 0.03f, 0.40f, 0f, 0.92f, 0.24f, 0.18f, 1f, 0.08f)
            }
            if (item.contents.any { it.type == IngredientType.CHEESE }) {
                drawMesh(meshes.cylinder, x, baseY + 0.05f, z, 0.37f, 0.025f, 0.37f, 0f, 1.0f, 0.84f, 0.24f, 1f, 0.10f)
            }
            if (item.contents.any { it.type == IngredientType.PEPPERONI }) {
                drawMesh(meshes.cylinder, x - 0.10f, baseY + 0.07f, z - 0.08f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
                drawMesh(meshes.cylinder, x + 0.10f, baseY + 0.07f, z - 0.06f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
                drawMesh(meshes.cylinder, x, baseY + 0.07f, z + 0.11f, 0.12f, 0.02f, 0.12f, 0f, 0.86f, 0.18f, 0.18f, 1f, 0.08f)
            }
            if (item.contents.any { it.type == IngredientType.MUSHROOM }) {
                drawMesh(meshes.sphere, x - 0.08f, baseY + 0.08f, z + 0.06f, 0.11f, 0.06f, 0.11f, 0f, 0.70f, 0.54f, 0.42f, 1f, 0.06f)
                drawMesh(meshes.sphere, x + 0.09f, baseY + 0.08f, z + 0.04f, 0.11f, 0.06f, 0.11f, 0f, 0.70f, 0.54f, 0.42f, 1f, 0.06f)
            }
            return
        }

        if (hasBun) {
            var curY = baseY
            drawMesh(meshes.cylinder, x, curY, z, 0.40f, 0.06f, 0.40f, 0f, 0.90f, 0.66f, 0.36f, 1f, 0.08f)
            curY += 0.05f
            for (spec in item.contents) {
                if (spec.type != IngredientType.BUN) {
                    drawIngredientMesh(spec, x, curY, z, 0.82f, outline = false)
                    curY += 0.065f
                }
            }
            drawMesh(meshes.sphere, x, curY + 0.02f, z, 0.42f, 0.16f, 0.42f, 0f, 0.92f, 0.66f, 0.32f, 1f, 0.08f)
            drawMesh(meshes.sphere, x - 0.08f, curY + 0.09f, z - 0.05f, 0.04f, 0.03f, 0.04f, 0f, 0.99f, 0.95f, 0.80f, 1f, 0.12f)
            drawMesh(meshes.sphere, x + 0.07f, curY + 0.09f, z + 0.04f, 0.04f, 0.03f, 0.04f, 0f, 0.99f, 0.95f, 0.80f, 1f, 0.12f)
            return
        }

        for (idx in item.contents.indices) {
            drawIngredientMesh(item.contents[idx], x, baseY + idx * 0.075f, z, 0.84f, outline = false)
        }
    }

    private fun drawIngredientMesh(spec: IngredientSpec, x: Float, y: Float, z: Float, scale: Float, outline: Boolean) {
        val burnt = spec.state == ItemPrepState.BURNT
        val r = if (burnt) 0.18f else spec.type.r
        val g = if (burnt) 0.15f else spec.type.g
        val b = if (burnt) 0.15f else spec.type.b
        val chopped = spec.state == ItemPrepState.CHOPPED
        val sy = (if (chopped) 0.12f else 0.25f) * scale
        val sx = 0.34f * scale

        fun drawPart(mesh: Mesh3D, px: Float, py: Float, pz: Float, w: Float, h: Float, d: Float, pr: Float, pg: Float, pb: Float) {
            if (outline) drawOutlinedMesh(mesh, px, py, pz, w, h, d, 0f, pr, pg, pb, 1f, 0.08f, 0.011f)
            else drawMesh(mesh, px, py, pz, w, h, d, 0f, pr, pg, pb, 1f, 0.08f, 0.30f)
        }

        when (spec.type) {
            IngredientType.TOMATO -> {
                drawPart(meshes.sphere, x, y, z, sx, sy * 1.1f, sx, r, g, b)
                if (!chopped && !burnt) {
                    drawMesh(meshes.cone, x, y + sy * 0.55f, z, sx * 0.4f, sy * 0.35f, sx * 0.4f, 0f, 0.24f, 0.80f, 0.26f, 1f, 0.08f)
                }
            }
            IngredientType.LETTUCE -> {
                // Multi-lobe leafy green head
                drawPart(meshes.sphere, x, y, z, sx * 1.02f, sy * 1.05f, sx * 1.02f, r, g, b)
                drawMesh(meshes.sphere, x + sx * 0.22f, y + sy * 0.12f, z + sx * 0.12f, sx * 0.62f, sy * 0.72f, sx * 0.62f, 0f, r * 0.85f, (g * 1.1f).coerceAtMost(1f), b, 1f, 0.08f)
                drawMesh(meshes.sphere, x - sx * 0.20f, y + sy * 0.10f, z - sx * 0.14f, sx * 0.58f, sy * 0.68f, sx * 0.58f, 0f, r * 0.76f, g * 0.90f, b * 0.90f, 1f, 0.06f)
            }
            IngredientType.ONION -> {
                drawPart(meshes.sphere, x, y, z, sx * 0.95f, sy * 1.15f, sx * 0.95f, r, g, b)
                if (!chopped && !burnt) {
                    drawMesh(meshes.cone, x, y + sy * 0.62f, z, sx * 0.24f, sy * 0.45f, sx * 0.24f, 0f, 0.32f, 0.82f, 0.30f, 1f, 0.08f)
                }
            }
            IngredientType.BUN -> {
                drawPart(meshes.sphere, x, y + sy * 0.15f, z, sx * 1.2f, sy * 0.95f, sx * 1.2f, r, g, b)
                drawMesh(meshes.cylinder, x, y - sy * 0.2f, z, sx * 1.18f, sy * 0.4f, sx * 1.18f, 0f, r * 0.90f, g * 0.90f, b * 0.90f, 1f, 0.06f)
            }
            IngredientType.PATTY, IngredientType.DOUGH, IngredientType.RICE -> {
                drawPart(meshes.cylinder, x, y, z, sx * 1.18f, sy * 0.95f, sx * 1.18f, r, g, b)
            }
            IngredientType.CHEESE -> {
                drawPart(meshes.wedge, x, y, z, sx * 1.1f, sy, sx * 1.1f, r, g, b)
            }
            IngredientType.NORI -> {
                drawPart(meshes.cube, x, y, z, sx * 1.15f, sy * 0.45f, sx * 1.15f, r, g, b)
            }
            IngredientType.MUSHROOM -> {
                drawMesh(meshes.cylinder, x, y - sy * 0.2f, z, sx * 0.44f, sy * 0.7f, sx * 0.44f, 0f, 0.96f, 0.92f, 0.84f, 1f, 0.06f)
                drawPart(meshes.sphere, x, y + sy * 0.22f, z, sx * 1.1f, sy * 0.75f, sx * 1.1f, r, g, b)
            }
            IngredientType.PASTA -> {
                drawPart(meshes.torus, x, y, z, sx * 1.1f, sy * 0.9f, sx * 1.1f, r, g, b)
            }
            IngredientType.SHRIMP -> {
                drawPart(meshes.torus, x, y, z, sx * 0.95f, sy * 0.75f, sx * 0.95f, r, g, b)
            }
            else -> {
                drawPart(meshes.sphere, x, y, z, sx, sy * 1.15f, sx, r, g, b)
            }
        }
    }

    private fun drawChef3D(chef: ChefEntity, isActive: Boolean) {
        val outfit = chef.outfit
        val ar: Float; val ag: Float; val ab: Float
        if (chef.colorIndex == 0 || outfit != ChefOutfit.CLASSIC_APRON) {
            ar = outfit.tunicR; ag = outfit.tunicG; ab = outfit.tunicB
        } else when (chef.colorIndex % 4) {
            1 -> { ar = 0.24f; ag = 0.56f; ab = 0.98f }
            2 -> { ar = 0.18f; ag = 0.80f; ab = 0.54f }
            else -> { ar = 0.60f; ag = 0.30f; ab = 0.96f }
        }

        val cx = chef.x
        val cz = chef.z
        val yawDeg = (chef.facingYaw * 180.0 / PI).toFloat()
        val bob = abs(sin(chef.walkCycle)) * 0.08f
        val fwdX = sin(chef.facingYaw)
        val fwdZ = cos(chef.facingYaw)
        val sideX = cos(chef.facingYaw)
        val sideZ = -sin(chef.facingYaw)

        // Ground shadow + signature Overcooked glowing player ring & facing indicator
        drawMesh(meshes.cylinder, cx, 0.02f, cz, 0.76f, 0.02f, 0.76f, 0f, 0.08f, 0.06f, 0.06f, 0.34f, 0f)
        val ringR = if (isActive) 1.0f else ar
        val ringG = if (isActive) 0.86f else ag
        val ringB = if (isActive) 0.20f else ab
        val pulse = if (isActive) 0.92f + 0.07f * sin(animTime * 6f) else 0.84f
        drawMesh(meshes.ring, cx, 0.04f, cz, pulse, 0.02f, pulse, animTime * 35f, ringR, ringG, ringB, 0.95f, 0.55f)
        drawMesh(meshes.cone, cx + fwdX * 0.48f, 0.05f, cz + fwdZ * 0.48f, 0.16f, 0.06f, 0.18f, yawDeg, ringR, ringG, ringB, 0.95f, 0.60f)

        // Sculpted chibi boots
        val stride = sin(chef.walkCycle) * 0.14f
        drawOutlinedMesh(meshes.sphere, cx + sideX * 0.13f + fwdX * stride, 0.10f, cz + sideZ * 0.13f + fwdZ * stride, 0.19f, 0.14f, 0.24f, yawDeg, 0.32f, 0.22f, 0.20f, 1f, 0.05f, 0.010f)
        drawOutlinedMesh(meshes.sphere, cx - sideX * 0.13f - fwdX * stride, 0.10f, cz - sideZ * 0.13f - fwdZ * stride, 0.19f, 0.14f, 0.24f, yawDeg, 0.32f, 0.22f, 0.20f, 1f, 0.05f, 0.010f)

        // Chibi Rounded Torso + Apron Bib + Belt Sash
        drawOutlinedMesh(meshes.sphere, cx, 0.42f + bob, cz, 0.56f, 0.48f, 0.52f, yawDeg, ar, ag, ab, 1f, 0.10f, 0.013f)
        drawOutlinedMesh(meshes.bevelBox, cx + fwdX * 0.08f, 0.44f + bob, cz + fwdZ * 0.08f, 0.36f, 0.34f, 0.42f, yawDeg, 0.99f, 0.98f, 0.96f, 1f, 0.08f, 0.009f)
        drawMesh(meshes.cylinder, cx, 0.36f + bob, cz, 0.52f, 0.07f, 0.48f, yawDeg, ar * 0.80f, ag * 0.80f, ab * 0.80f, 1f, 0.06f)
        drawMesh(meshes.cube, cx + fwdX * 0.25f, 0.36f + bob, cz + fwdZ * 0.25f, 0.10f, 0.09f, 0.05f, yawDeg, 1.0f, 0.84f, 0.24f, 1f, 0.24f)

        // Plump Chibi Head with rosy cheeks & catchlight eyes
        drawOutlinedMesh(meshes.sphere, cx, 0.90f + bob, cz, 0.50f, 0.46f, 0.50f, yawDeg, 1.0f, 0.86f, 0.72f, 1f, 0.10f, 0.013f)
        drawMesh(meshes.sphere, cx + fwdX * 0.22f + sideX * 0.095f, 0.93f + bob, cz + fwdZ * 0.22f + sideZ * 0.095f, 0.075f, 0.095f, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f, 0.45f)
        drawMesh(meshes.sphere, cx + fwdX * 0.22f - sideX * 0.095f, 0.93f + bob, cz + fwdZ * 0.22f - sideZ * 0.095f, 0.075f, 0.095f, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f, 0.45f)
        drawMesh(meshes.sphere, cx + fwdX * 0.25f + sideX * 0.105f, 0.955f + bob, cz + fwdZ * 0.25f + sideZ * 0.105f, 0.025f, 0.025f, 0.025f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.55f)
        drawMesh(meshes.sphere, cx + fwdX * 0.25f - sideX * 0.085f, 0.955f + bob, cz + fwdZ * 0.25f - sideZ * 0.085f, 0.025f, 0.025f, 0.025f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.55f)
        drawMesh(meshes.sphere, cx + fwdX * 0.20f + sideX * 0.15f, 0.86f + bob, cz + fwdZ * 0.20f + sideZ * 0.15f, 0.08f, 0.05f, 0.05f, 0f, 1.0f, 0.58f, 0.62f, 0.90f, 0.16f)
        drawMesh(meshes.sphere, cx + fwdX * 0.20f - sideX * 0.15f, 0.86f + bob, cz + fwdZ * 0.20f - sideZ * 0.15f, 0.08f, 0.05f, 0.05f, 0f, 1.0f, 0.58f, 0.62f, 0.90f, 0.16f)

        // Cute hands / mitts
        val armSwing = sin(chef.walkCycle) * 0.13f
        val handFwdL = if (chef.holdingItem != null) 0.30f else 0.14f + armSwing
        val handFwdR = if (chef.holdingItem != null) 0.30f else 0.14f - armSwing
        drawOutlinedMesh(meshes.sphere, cx + fwdX * handFwdL + sideX * 0.28f, 0.55f + bob, cz + fwdZ * handFwdL + sideZ * 0.28f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)
        drawOutlinedMesh(meshes.sphere, cx + fwdX * handFwdR - sideX * 0.28f, 0.55f + bob, cz + fwdZ * handFwdR - sideZ * 0.28f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)

        // Sculpted 3D Hat
        drawChefHat3D(chef.skin, cx, 1.15f + bob, cz, yawDeg, fwdX, fwdZ, sideX, sideZ)

        // Held item
        chef.holdingItem?.let { held ->
            drawHeldItem(held, cx + fwdX * 0.54f, 0.65f + bob, cz + fwdZ * 0.54f, yawDeg)
        }
    }

    private fun drawChefHat3D(
        skin: ChefSkin,
        cx: Float,
        hy: Float,
        cz: Float,
        yawDeg: Float,
        fwdX: Float,
        fwdZ: Float,
        sideX: Float,
        sideZ: Float
    ) {
        when (skin) {
            ChefSkin.CLASSIC_TOQUE -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy, cz, 0.40f, 0.20f, 0.40f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.011f)
                // Billowy Overcooked 3-puff toque crown
                drawOutlinedMesh(meshes.sphere, cx, hy + 0.22f, cz, 0.46f, 0.30f, 0.46f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.12f, 0.011f)
                drawMesh(meshes.sphere, cx + sideX * 0.14f, hy + 0.18f, cz + sideZ * 0.14f, 0.32f, 0.24f, 0.32f, yawDeg, 0.98f, 0.98f, 0.99f, 1f, 0.12f)
                drawMesh(meshes.sphere, cx - sideX * 0.14f, hy + 0.18f, cz - sideZ * 0.14f, 0.32f, 0.24f, 0.32f, yawDeg, 0.98f, 0.98f, 0.99f, 1f, 0.12f)
            }
            ChefSkin.CAT_EARS -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy - 0.02f, cz, 0.44f, 0.10f, 0.44f, yawDeg, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
                drawOutlinedMesh(meshes.cone, cx + sideX * 0.16f, hy + 0.15f, cz + sideZ * 0.16f, 0.18f, 0.27f, 0.18f, yawDeg, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
                drawOutlinedMesh(meshes.cone, cx - sideX * 0.16f, hy + 0.15f, cz - sideZ * 0.16f, 0.18f, 0.27f, 0.18f, yawDeg, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
            }
            ChefSkin.ONION_CAP -> {
                drawOutlinedMesh(meshes.sphere, cx, hy + 0.08f, cz, 0.48f, 0.34f, 0.48f, yawDeg, 0.98f, 0.72f, 0.22f, 1f, 0.10f, 0.011f)
                drawOutlinedMesh(meshes.cone, cx, hy + 0.32f, cz, 0.14f, 0.24f, 0.14f, yawDeg, 0.26f, 0.86f, 0.34f, 1f, 0.12f, 0.009f)
            }
            ChefSkin.ROYAL_CROWN -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy + 0.04f, cz, 0.42f, 0.18f, 0.42f, yawDeg, 1.0f, 0.86f, 0.22f, 1f, 0.24f, 0.010f)
                drawOutlinedMesh(meshes.cone, cx + sideX * 0.14f, hy + 0.21f, cz + sideZ * 0.14f, 0.13f, 0.20f, 0.13f, yawDeg, 1.0f, 0.88f, 0.28f, 1f, 0.28f, 0.009f)
                drawOutlinedMesh(meshes.cone, cx - sideX * 0.14f, hy + 0.21f, cz - sideZ * 0.14f, 0.13f, 0.20f, 0.13f, yawDeg, 1.0f, 0.88f, 0.28f, 1f, 0.28f, 0.009f)
                drawMesh(meshes.sphere, cx + fwdX * 0.20f, hy + 0.09f, cz + fwdZ * 0.20f, 0.08f, 0.08f, 0.08f, 0f, 0.96f, 0.18f, 0.28f, 1f, 0.40f)
            }
            ChefSkin.SUSHI_BANDANA -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy - 0.04f, cz, 0.48f, 0.12f, 0.48f, yawDeg, 0.20f, 0.82f, 0.76f, 1f, 0.12f, 0.010f)
                drawOutlinedMesh(meshes.sphere, cx, hy + 0.08f, cz, 0.42f, 0.16f, 0.42f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
            }
            ChefSkin.SPACE_VISOR -> {
                drawMesh(meshes.sphere, cx, hy - 0.16f, cz, 0.60f, 0.54f, 0.60f, yawDeg, 0.48f, 0.90f, 1.0f, 0.42f, 0.30f, 0.50f)
                drawMesh(meshes.cone, cx, hy + 0.24f, cz, 0.07f, 0.24f, 0.07f, yawDeg, 0.98f, 0.36f, 0.26f, 1f, 0.35f)
            }
            ChefSkin.PIRATE_TRICORN -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy + 0.01f, cz, 0.62f, 0.07f, 0.56f, yawDeg, 0.28f, 0.22f, 0.28f, 1f, 0.08f, 0.010f)
                drawOutlinedMesh(meshes.cylinder, cx, hy + 0.14f, cz, 0.38f, 0.22f, 0.38f, yawDeg, 0.32f, 0.26f, 0.34f, 1f, 0.08f, 0.010f)
                drawMesh(meshes.sphere, cx + fwdX * 0.20f, hy + 0.14f, cz + fwdZ * 0.20f, 0.10f, 0.10f, 0.06f, 0f, 1.0f, 0.84f, 0.24f, 1f, 0.32f)
            }
            ChefSkin.WIZARD_HAT -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy - 0.01f, cz, 0.66f, 0.06f, 0.66f, yawDeg, 0.46f, 0.26f, 0.88f, 1f, 0.14f, 0.010f)
                drawOutlinedMesh(meshes.cone, cx, hy + 0.24f, cz, 0.40f, 0.48f, 0.40f, yawDeg, 0.52f, 0.30f, 0.94f, 1f, 0.16f, 0.011f)
                drawMesh(meshes.cylinder, cx, hy + 0.06f, cz, 0.40f, 0.07f, 0.40f, yawDeg, 1.0f, 0.84f, 0.24f, 1f, 0.25f)
            }
            ChefSkin.DINO_HOOD -> {
                drawOutlinedMesh(meshes.sphere, cx, hy + 0.04f, cz, 0.50f, 0.28f, 0.50f, yawDeg, 0.32f, 0.80f, 0.38f, 1f, 0.10f, 0.011f)
                drawOutlinedMesh(meshes.cone, cx - fwdX * 0.04f, hy + 0.26f, cz - fwdZ * 0.04f, 0.14f, 0.20f, 0.14f, yawDeg, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
                drawOutlinedMesh(meshes.cone, cx - fwdX * 0.18f, hy + 0.18f, cz - fwdZ * 0.18f, 0.12f, 0.16f, 0.12f, yawDeg, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
            }
            ChefSkin.HALO_ANGEL -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy, cz, 0.38f, 0.18f, 0.38f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
                drawMesh(meshes.torus, cx, hy + 0.28f + sin(animTime * 4f) * 0.03f, cz, 0.48f, 0.14f, 0.48f, animTime * 90f, 1.0f, 0.90f, 0.32f, 1f, 0.65f)
            }
        }
    }

    private fun drawOutlinedMesh(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float,
        outlineWidth: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        if (a >= 0.95f && outlineWidth > 0f) {
            useOutlineProgram()
            GLES20.glUniformMatrix4fv(outVpHandle, 1, false, vpMatrix, 0)
            GLES20.glUniformMatrix4fv(outModelHandle, 1, false, modelMatrix, 0)
            GLES20.glUniform1f(outWidthHandle, outlineWidth)
            GLES20.glUniform4f(outColorHandle, 0.18f, 0.10f, 0.08f, 1f)
            mesh.draw(outPosHandle, outNormHandle)
        }

        useMainProgram(GLES20.GL_BACK)
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniform1f(emissiveHandle, emissive)
        GLES20.glUniform1f(specStrengthHandle, 0.26f)
        mesh.draw(posHandle, normHandle)
    }

    private fun drawMesh(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float,
        specStrength: Float = 0.20f
    ) {
        useMainProgram(GLES20.GL_BACK)
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniform1f(emissiveHandle, emissive)
        GLES20.glUniform1f(specStrengthHandle, specStrength)
        mesh.draw(posHandle, normHandle)
    }

    private fun compileShader(type: Int, code: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
        }
    }
}

/**
 * Live 3D rotating Chef Preview Renderer for the Chef Shop & Style screen.
 * Uses per-EGL-context MeshBundle VBOs and Overcooked studio lighting.
 */
class ChefPreviewRenderer(
    private val skinProvider: () -> ChefSkin,
    private val outfitProvider: () -> ChefOutfit = { ChefOutfit.CLASSIC_APRON },
    private val trailProvider: () -> ChefTrail = { ChefTrail.FLOUR_DUST }
) : GLSurfaceView.Renderer {
    private lateinit var meshes: MeshBundle

    private var program = 0
    private var mvpHandle = 0
    private var modelHandle = 0
    private var posHandle = 0
    private var normHandle = 0
    private var colorHandle = 0
    private var emissiveHandle = 0
    private var bounceColorHandle = 0
    private var specStrengthHandle = 0

    private var outlineProgram = 0
    private var outVpHandle = 0
    private var outModelHandle = 0
    private var outWidthHandle = 0
    private var outColorHandle = 0
    private var outPosHandle = 0
    private var outNormHandle = 0

    private var activeProgram = -1
    private var currentCullMode = -1

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private var angle = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glFrontFace(GLES20.GL_CCW)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        currentCullMode = GLES20.GL_BACK
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        meshes = MeshBundle()

        val vShader = GLES20.glCreateShader(GLES20.GL_VERTEX_SHADER).also {
            GLES20.glShaderSource(it, Kitchen3DPrimitives.VERTEX_SHADER)
            GLES20.glCompileShader(it)
        }
        val fShader = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER).also {
            GLES20.glShaderSource(it, Kitchen3DPrimitives.FRAGMENT_SHADER)
            GLES20.glCompileShader(it)
        }
        program = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
        }
        mvpHandle = GLES20.glGetUniformLocation(program, "uMVPMatrix")
        modelHandle = GLES20.glGetUniformLocation(program, "uModelMatrix")
        posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        normHandle = GLES20.glGetAttribLocation(program, "aNormal")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        emissiveHandle = GLES20.glGetUniformLocation(program, "uEmissive")
        bounceColorHandle = GLES20.glGetUniformLocation(program, "uBounceColor")
        specStrengthHandle = GLES20.glGetUniformLocation(program, "uSpecStrength")

        val ovShader = GLES20.glCreateShader(GLES20.GL_VERTEX_SHADER).also {
            GLES20.glShaderSource(it, Kitchen3DPrimitives.OUTLINE_VERTEX_SHADER)
            GLES20.glCompileShader(it)
        }
        val ofShader = GLES20.glCreateShader(GLES20.GL_FRAGMENT_SHADER).also {
            GLES20.glShaderSource(it, Kitchen3DPrimitives.OUTLINE_FRAGMENT_SHADER)
            GLES20.glCompileShader(it)
        }
        outlineProgram = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, ovShader)
            GLES20.glAttachShader(it, ofShader)
            GLES20.glLinkProgram(it)
        }
        outVpHandle = GLES20.glGetUniformLocation(outlineProgram, "uVPMatrix")
        outModelHandle = GLES20.glGetUniformLocation(outlineProgram, "uModelMatrix")
        outWidthHandle = GLES20.glGetUniformLocation(outlineProgram, "uOutlineWidth")
        outColorHandle = GLES20.glGetUniformLocation(outlineProgram, "uOutlineColor")
        outPosHandle = GLES20.glGetAttribLocation(outlineProgram, "aPosition")
        outNormHandle = GLES20.glGetAttribLocation(outlineProgram, "aNormal")
        activeProgram = -1
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(projMatrix, 0, 32f, ratio, 0.5f, 30f)
    }

    override fun onDrawFrame(gl: GL10?) {
        angle = (angle + 1.15f) % 360f
        GLES20.glClearColor(0.95f, 0.85f, 0.72f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        useMainProgram()
        GLES20.glUniform3f(bounceColorHandle, 0.94f, 0.78f, 0.64f)

        Matrix.setLookAtM(viewMatrix, 0, 0f, 1.40f, 3.05f, 0f, 0.76f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val rad = Math.toRadians(angle.toDouble()).toFloat()
        val fwdX = sin(rad); val fwdZ = cos(rad)
        val sideX = cos(rad); val sideZ = -sin(rad)

        val outfit = outfitProvider()
        val trail = trailProvider()

        // Studio pedestal + orbiting trail sparkles
        drawOutlined(meshes.cylinder, 0f, 0.05f, 0f, 1.32f, 0.14f, 1.32f, angle, 0.98f, 0.78f, 0.26f, 1f, 0.12f, 0.011f)
        for (i in 0 until 3) {
            val a = rad * 2f + (i * 2.09f)
            val tx = cos(a) * 0.62f
            val tz = sin(a) * 0.62f
            val ty = 0.25f + (i * 0.18f) + sin(rad * 3f + i) * 0.07f
            draw(meshes.spark, tx, ty, tz, 0.13f, 0.16f, 0.13f, angle * 2f, trail.r, trail.g, trail.b, 0.95f, 0.50f)
        }

        // Boots
        drawOutlined(meshes.sphere, sideX * 0.13f, 0.17f, sideZ * 0.13f, 0.20f, 0.14f, 0.24f, angle, 0.32f, 0.22f, 0.20f, 1f, 0.06f, 0.010f)
        drawOutlined(meshes.sphere, -sideX * 0.13f, 0.17f, -sideZ * 0.13f, 0.20f, 0.14f, 0.24f, angle, 0.32f, 0.22f, 0.20f, 1f, 0.06f, 0.010f)

        // Tunic + Apron + Belt
        drawOutlined(meshes.sphere, 0f, 0.45f, 0f, 0.56f, 0.48f, 0.52f, angle, outfit.tunicR, outfit.tunicG, outfit.tunicB, 1f, 0.12f, 0.013f)
        drawOutlined(meshes.bevelBox, fwdX * 0.08f, 0.47f, fwdZ * 0.08f, 0.36f, 0.34f, 0.42f, angle, 0.99f, 0.98f, 0.96f, 1f, 0.08f, 0.009f)
        draw(meshes.cylinder, 0f, 0.39f, 0f, 0.52f, 0.07f, 0.48f, angle, outfit.tunicR * 0.80f, outfit.tunicG * 0.80f, outfit.tunicB * 0.80f, 1f, 0.06f)

        // Head + Catchlight Eyes + Rosy Cheeks
        drawOutlined(meshes.sphere, 0f, 0.93f, 0f, 0.50f, 0.46f, 0.50f, angle, 1.0f, 0.86f, 0.72f, 1f, 0.10f, 0.013f)
        draw(meshes.sphere, fwdX * 0.22f + sideX * 0.095f, 0.96f, fwdZ * 0.22f + sideZ * 0.095f, 0.075f, 0.095f, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f)
        draw(meshes.sphere, fwdX * 0.22f - sideX * 0.095f, 0.96f, fwdZ * 0.22f - sideZ * 0.095f, 0.075f, 0.095f, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f)
        draw(meshes.sphere, fwdX * 0.25f + sideX * 0.105f, 0.985f, fwdZ * 0.25f + sideZ * 0.105f, 0.025f, 0.025f, 0.025f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.55f)
        draw(meshes.sphere, fwdX * 0.25f - sideX * 0.085f, 0.985f, fwdZ * 0.25f - sideZ * 0.085f, 0.025f, 0.025f, 0.025f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.55f)
        draw(meshes.sphere, fwdX * 0.20f + sideX * 0.15f, 0.89f, fwdZ * 0.20f + sideZ * 0.15f, 0.08f, 0.05f, 0.05f, 0f, 1.0f, 0.58f, 0.62f, 0.92f, 0.16f)
        draw(meshes.sphere, fwdX * 0.20f - sideX * 0.15f, 0.89f, fwdZ * 0.20f - sideZ * 0.15f, 0.08f, 0.05f, 0.05f, 0f, 1.0f, 0.58f, 0.62f, 0.92f, 0.16f)

        // Hands
        drawOutlined(meshes.sphere, sideX * 0.28f + fwdX * 0.14f, 0.56f, sideZ * 0.28f + fwdZ * 0.14f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)
        drawOutlined(meshes.sphere, -sideX * 0.28f + fwdX * 0.14f, 0.56f, -sideZ * 0.28f + fwdZ * 0.14f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)

        val hy = 1.18f
        when (skinProvider()) {
            ChefSkin.CLASSIC_TOQUE -> {
                drawOutlined(meshes.cylinder, 0f, hy, 0f, 0.40f, 0.20f, 0.40f, angle, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.011f)
                drawOutlined(meshes.sphere, 0f, hy + 0.22f, 0f, 0.46f, 0.30f, 0.46f, angle, 0.99f, 0.99f, 0.99f, 1f, 0.12f, 0.011f)
                draw(meshes.sphere, sideX * 0.14f, hy + 0.18f, sideZ * 0.14f, 0.32f, 0.24f, 0.32f, angle, 0.98f, 0.98f, 0.99f, 1f, 0.12f)
                draw(meshes.sphere, -sideX * 0.14f, hy + 0.18f, -sideZ * 0.14f, 0.32f, 0.24f, 0.32f, angle, 0.98f, 0.98f, 0.99f, 1f, 0.12f)
            }
            ChefSkin.CAT_EARS -> {
                drawOutlined(meshes.cylinder, 0f, hy - 0.02f, 0f, 0.44f, 0.10f, 0.44f, angle, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
                drawOutlined(meshes.cone, sideX * 0.16f, hy + 0.15f, sideZ * 0.16f, 0.18f, 0.27f, 0.18f, angle, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
                drawOutlined(meshes.cone, -sideX * 0.16f, hy + 0.15f, -sideZ * 0.16f, 0.18f, 0.27f, 0.18f, angle, 1.0f, 0.72f, 0.82f, 1f, 0.10f, 0.010f)
            }
            ChefSkin.ONION_CAP -> {
                drawOutlined(meshes.sphere, 0f, hy + 0.08f, 0f, 0.48f, 0.34f, 0.48f, angle, 0.98f, 0.72f, 0.22f, 1f, 0.10f, 0.011f)
                drawOutlined(meshes.cone, 0f, hy + 0.32f, 0f, 0.14f, 0.24f, 0.14f, angle, 0.26f, 0.86f, 0.34f, 1f, 0.12f, 0.009f)
            }
            ChefSkin.ROYAL_CROWN -> {
                drawOutlined(meshes.cylinder, 0f, hy + 0.04f, 0f, 0.42f, 0.18f, 0.42f, angle, 1.0f, 0.86f, 0.22f, 1f, 0.24f, 0.010f)
                drawOutlined(meshes.cone, sideX * 0.14f, hy + 0.21f, sideZ * 0.14f, 0.13f, 0.20f, 0.13f, angle, 1.0f, 0.88f, 0.28f, 1f, 0.28f, 0.009f)
                drawOutlined(meshes.cone, -sideX * 0.14f, hy + 0.21f, -sideZ * 0.14f, 0.13f, 0.20f, 0.13f, angle, 1.0f, 0.88f, 0.28f, 1f, 0.28f, 0.009f)
                draw(meshes.sphere, fwdX * 0.20f, hy + 0.09f, fwdZ * 0.20f, 0.08f, 0.08f, 0.08f, 0f, 0.96f, 0.18f, 0.28f, 1f, 0.40f)
            }
            ChefSkin.SUSHI_BANDANA -> {
                drawOutlined(meshes.cylinder, 0f, hy - 0.04f, 0f, 0.48f, 0.12f, 0.48f, angle, 0.20f, 0.82f, 0.76f, 1f, 0.12f, 0.010f)
                drawOutlined(meshes.sphere, 0f, hy + 0.08f, 0f, 0.42f, 0.16f, 0.42f, angle, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
            }
            ChefSkin.SPACE_VISOR -> {
                draw(meshes.sphere, 0f, hy - 0.16f, 0f, 0.60f, 0.54f, 0.60f, angle, 0.48f, 0.90f, 1.0f, 0.42f, 0.30f)
                draw(meshes.cone, 0f, hy + 0.24f, 0f, 0.07f, 0.24f, 0.07f, angle, 0.98f, 0.36f, 0.26f, 1f, 0.35f)
            }
            ChefSkin.PIRATE_TRICORN -> {
                drawOutlined(meshes.cylinder, 0f, hy + 0.01f, 0f, 0.62f, 0.07f, 0.56f, angle, 0.28f, 0.22f, 0.28f, 1f, 0.08f, 0.010f)
                drawOutlined(meshes.cylinder, 0f, hy + 0.14f, 0f, 0.38f, 0.22f, 0.38f, angle, 0.32f, 0.26f, 0.34f, 1f, 0.08f, 0.010f)
                draw(meshes.sphere, fwdX * 0.20f, hy + 0.14f, fwdZ * 0.20f, 0.10f, 0.10f, 0.06f, 0f, 1.0f, 0.84f, 0.24f, 1f, 0.32f)
            }
            ChefSkin.WIZARD_HAT -> {
                drawOutlined(meshes.cylinder, 0f, hy - 0.01f, 0f, 0.66f, 0.06f, 0.66f, angle, 0.46f, 0.26f, 0.88f, 1f, 0.14f, 0.010f)
                drawOutlined(meshes.cone, 0f, hy + 0.24f, 0f, 0.40f, 0.48f, 0.40f, angle, 0.52f, 0.30f, 0.94f, 1f, 0.16f, 0.011f)
                draw(meshes.cylinder, 0f, hy + 0.06f, 0f, 0.40f, 0.07f, 0.40f, angle, 1.0f, 0.84f, 0.24f, 1f, 0.25f)
            }
            ChefSkin.DINO_HOOD -> {
                drawOutlined(meshes.sphere, 0f, hy + 0.04f, 0f, 0.50f, 0.28f, 0.50f, angle, 0.32f, 0.80f, 0.38f, 1f, 0.10f, 0.011f)
                drawOutlined(meshes.cone, -fwdX * 0.04f, hy + 0.26f, -fwdZ * 0.04f, 0.14f, 0.20f, 0.14f, angle, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
                drawOutlined(meshes.cone, -fwdX * 0.18f, hy + 0.18f, -fwdZ * 0.18f, 0.12f, 0.16f, 0.12f, angle, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
            }
            ChefSkin.HALO_ANGEL -> {
                drawOutlined(meshes.cylinder, 0f, hy, 0f, 0.38f, 0.18f, 0.38f, angle, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
                draw(meshes.torus, 0f, hy + 0.28f, 0f, 0.48f, 0.14f, 0.48f, angle * 2f, 1.0f, 0.90f, 0.32f, 1f, 0.65f)
            }
        }
    }

    private fun useMainProgram() {
        if (activeProgram != program) {
            GLES20.glUseProgram(program)
            activeProgram = program
        }
        if (currentCullMode != GLES20.GL_BACK) {
            GLES20.glCullFace(GLES20.GL_BACK)
            currentCullMode = GLES20.GL_BACK
        }
    }

    private fun useOutlineProgram() {
        if (activeProgram != outlineProgram) {
            GLES20.glUseProgram(outlineProgram)
            activeProgram = outlineProgram
        }
        if (currentCullMode != GLES20.GL_FRONT) {
            GLES20.glCullFace(GLES20.GL_FRONT)
            currentCullMode = GLES20.GL_FRONT
        }
    }

    private fun drawOutlined(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float,
        outlineWidth: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        useOutlineProgram()
        GLES20.glUniformMatrix4fv(outVpHandle, 1, false, vpMatrix, 0)
        GLES20.glUniformMatrix4fv(outModelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform1f(outWidthHandle, outlineWidth)
        GLES20.glUniform4f(outColorHandle, 0.18f, 0.10f, 0.08f, 1f)
        mesh.draw(outPosHandle, outNormHandle)

        useMainProgram()
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniform1f(emissiveHandle, emissive)
        GLES20.glUniform1f(specStrengthHandle, 0.28f)
        mesh.draw(posHandle, normHandle)
    }

    private fun draw(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float
    ) {
        useMainProgram()
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniform1f(emissiveHandle, emissive)
        GLES20.glUniform1f(specStrengthHandle, 0.24f)
        mesh.draw(posHandle, normHandle)
    }
}

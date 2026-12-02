package com.example.engine

import android.content.res.AssetManager
import android.opengl.GLES20
import android.opengl.Matrix
import com.example.model.ChefEntity
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.HeldItem
import java.nio.ByteBuffer
import javax.microedition.khronos.egl.EGLConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

import com.example.data.ResolvedRenderProfile

data class GlbPartStyle(
    var tintR: Float = 1f,
    var tintG: Float = 1f,
    var tintB: Float = 1f,
    var tintA: Float = 1f,
    var recolorMix: Float = 0f,
    var emissiveBoost: Float = 0f,
    var outlineWidth: Float = -1f // < 0 inherits model-level outlineWidth
) {
    fun reset(): GlbPartStyle {
        tintR = 1f; tintG = 1f; tintB = 1f; tintA = 1f
        recolorMix = 0f; emissiveBoost = 0f; outlineWidth = -1f
        return this
    }

    fun set(
        tintR: Float = 1f,
        tintG: Float = 1f,
        tintB: Float = 1f,
        tintA: Float = 1f,
        recolorMix: Float = 0f,
        emissiveBoost: Float = 0f,
        outlineWidth: Float = -1f
    ): GlbPartStyle {
        this.tintR = tintR
        this.tintG = tintG
        this.tintB = tintB
        this.tintA = tintA
        this.recolorMix = recolorMix
        this.emissiveBoost = emissiveBoost
        this.outlineWidth = outlineWidth
        return this
    }
}

/**
 * Shared OpenGL ES 2.0 studio shader pipeline, outline pass, textured GLB model renderer,
 * and expressive 3D Chef character drawer reused across Kitchen3DRenderer and ChefPreviewRenderer.
 */
class StudioGlContext {
    lateinit var meshes: MeshBundle
        private set

    val glbModels = GlbModelLibrary()

    private var program = 0
    private var mvpHandle = 0
    private var modelHandle = 0
    private var posHandle = 0
    private var normHandle = 0
    private var uvHandle = -1
    private var colorHandle = 0
    private var tintColorHandle = 0
    private var recolorMixHandle = 0
    private var useTextureHandle = 0
    private var textureHandle = 0
    private var emissiveHandle = 0
    private var emissiveVecHandle = 0
    private var bounceColorHandle = 0
    private var specStrengthHandle = 0
    private var metallicHandle = 0
    private var aoEnabledHandle = 0
    private var lightingQualityHandle = 0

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
        private set

    private var appliedAoFlag: Float = -1f
    private var appliedLightingQuality: Float = -1f

    // Reusable scratch state for zero-allocation GLB chef drawing
    private val chefStyleScratch = GlbPartStyle()
    private var curChefSkin: ChefSkin = ChefSkin.CLASSIC_TOQUE
    private var curChefBlinking: Boolean = false
    private var curChefArmRaiseDeg: Float = 0f
    private var curChefWalkWobble: Float = 0f
    private var curChefApronR: Float = 1f
    private var curChefApronG: Float = 1f
    private var curChefApronB: Float = 1f
    private var curChefIsClassicApron: Boolean = true

    private val chefPartFilter: (GlbGpuPart) -> Boolean = { part ->
        when (part.name) {
            "ChefToque" -> curChefSkin == ChefSkin.CLASSIC_TOQUE
            "ChefEyeGlint" -> !curChefBlinking
            else -> true
        }
    }

    private val chefPartTransform: (GlbGpuPart, FloatArray) -> Unit = { part, mat ->
        when (part.name) {
            "ChefArms", "ChefHands" -> {
                Matrix.translateM(mat, 0, 0f, 0.50f, 0f)
                Matrix.rotateM(mat, 0, curChefArmRaiseDeg, 1f, 0f, 0f)
                Matrix.translateM(mat, 0, 0f, -0.50f, 0f)
            }
            "ChefEyes" -> if (curChefBlinking) {
                Matrix.translateM(mat, 0, 0f, 0.825f, 0f)
                Matrix.scaleM(mat, 0, 1f, 0.16f, 1f)
                Matrix.translateM(mat, 0, 0f, -0.825f, 0f)
            }
            else -> if (curChefWalkWobble != 0f && part.name != "ChefHairAndBoots") {
                Matrix.rotateM(mat, 0, curChefWalkWobble, 0f, 0f, 1f)
            }
        }
    }

    private val chefMaterialOverride: (GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle? = { part, _ ->
        when (part.name) {
            "ChefApronScarf" -> chefStyleScratch.set(
                tintR = curChefApronR,
                tintG = curChefApronG,
                tintB = curChefApronB,
                recolorMix = 0.92f
            )
            "ChefCoat", "ChefArms" -> if (!curChefIsClassicApron) {
                chefStyleScratch.set(
                    tintR = (0.76f + curChefApronR * 0.24f),
                    tintG = (0.76f + curChefApronG * 0.24f),
                    tintB = (0.76f + curChefApronB * 0.24f),
                    recolorMix = 0.30f
                )
            } else null
            "ChefEyes", "ChefEyeGlint" -> chefStyleScratch.set(outlineWidth = 0f)
            else -> null
        }
    }

    private var outlineProgram = 0
    private var outVpHandle = 0
    private var outModelHandle = 0
    private var outWidthHandle = 0
    private var outColorHandle = 0
    private var outPosHandle = 0
    private var outNormHandle = 0

    private var fallbackWhiteTex = 0
    private var activeProgram = -1
    private var currentCullMode = -1

    val viewMatrix = FloatArray(16)
    val projMatrix = FloatArray(16)
    val vpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val partModelMatrix = FloatArray(16)
    private val partMvpMatrix = FloatArray(16)

    @Suppress("UNUSED_PARAMETER")
    fun initGl(config: EGLConfig?, assetManager: AssetManager? = null) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glFrontFace(GLES20.GL_CCW)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        currentCullMode = GLES20.GL_BACK
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        meshes = MeshBundle()
        fallbackWhiteTex = createWhiteFallbackTexture()
        glbModels.loadAll(assetManager)
        glbModels.applyTextureDetail(renderProfile.textureDetail)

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
        uvHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        colorHandle = GLES20.glGetUniformLocation(program, "uColor")
        tintColorHandle = GLES20.glGetUniformLocation(program, "uTintColor")
        recolorMixHandle = GLES20.glGetUniformLocation(program, "uRecolorMix")
        useTextureHandle = GLES20.glGetUniformLocation(program, "uUseTexture")
        textureHandle = GLES20.glGetUniformLocation(program, "uTexture")
        emissiveHandle = GLES20.glGetUniformLocation(program, "uEmissive")
        emissiveVecHandle = GLES20.glGetUniformLocation(program, "uEmissiveVec")
        bounceColorHandle = GLES20.glGetUniformLocation(program, "uBounceColor")
        specStrengthHandle = GLES20.glGetUniformLocation(program, "uSpecStrength")
        metallicHandle = GLES20.glGetUniformLocation(program, "uMetallic")
        aoEnabledHandle = GLES20.glGetUniformLocation(program, "uAoEnabled")
        lightingQualityHandle = GLES20.glGetUniformLocation(program, "uLightingQuality")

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
        appliedAoFlag = -1f
        appliedLightingQuality = -1f
    }

    fun updateRenderProfile(profile: ResolvedRenderProfile) {
        renderProfile = profile
        glbModels.applyTextureDetail(profile.textureDetail)
    }

    private fun createWhiteFallbackTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        if (id != 0) {
            val px = ByteBuffer.allocateDirect(4).apply {
                put(0xFF.toByte()); put(0xFF.toByte()); put(0xFF.toByte()); put(0xFF.toByte())
                position(0)
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        return id
    }

    fun setPerspective(width: Int, height: Int, fov: Float, near: Float = 0.5f, far: Float = 70f) {
        GLES20.glViewport(0, 0, width, height)
        val ratio = width.toFloat() / height.coerceAtLeast(1).toFloat()
        Matrix.perspectiveM(projMatrix, 0, fov, ratio, near, far)
    }

    fun updateViewProjection(
        eyeX: Float, eyeY: Float, eyeZ: Float,
        centerX: Float, centerY: Float, centerZ: Float
    ) {
        Matrix.setLookAtM(viewMatrix, 0, eyeX, eyeY, eyeZ, centerX, centerY, centerZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)
    }

    fun useMainProgram(cullFace: Int = GLES20.GL_BACK) {
        if (activeProgram != program) {
            GLES20.glUseProgram(program)
            activeProgram = program
        }
        if (currentCullMode != cullFace) {
            GLES20.glCullFace(cullFace)
            currentCullMode = cullFace
        }
        val aoFlag = if (renderProfile.ambientOcclusion) 1.0f else 0.0f
        if (aoFlag != appliedAoFlag && aoEnabledHandle >= 0) {
            GLES20.glUniform1f(aoEnabledHandle, aoFlag)
            appliedAoFlag = aoFlag
        }
        val lightQ = renderProfile.lightingQuality.toFloat()
        if (lightQ != appliedLightingQuality && lightingQualityHandle >= 0) {
            GLES20.glUniform1f(lightingQualityHandle, lightQ)
            appliedLightingQuality = lightQ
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

    fun setBounceLight(r: Float, g: Float, b: Float) {
        useMainProgram(GLES20.GL_BACK)
        GLES20.glUniform3f(bounceColorHandle, r, g, b)
    }

    private fun bindUntexturedDefaults() {
        if (uvHandle >= 0) {
            GLES20.glDisableVertexAttribArray(uvHandle)
            GLES20.glVertexAttrib2f(uvHandle, 0.5f, 0.5f)
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fallbackWhiteTex)
        GLES20.glUniform1i(textureHandle, 0)
        GLES20.glUniform1f(useTextureHandle, 0f)
        GLES20.glUniform4f(tintColorHandle, 1f, 1f, 1f, 1f)
        GLES20.glUniform1f(recolorMixHandle, 0f)
        GLES20.glUniform3f(emissiveVecHandle, 0f, 0f, 0f)
        GLES20.glUniform1f(metallicHandle, 0f)
    }

    fun drawOutlinedMesh(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float,
        outlineWidth: Float,
        specStrength: Float = 0.28f
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        if (renderProfile.outlinesEnabled && a >= 0.95f && outlineWidth > 0f) {
            useOutlineProgram()
            GLES20.glUniformMatrix4fv(outVpHandle, 1, false, vpMatrix, 0)
            GLES20.glUniformMatrix4fv(outModelHandle, 1, false, modelMatrix, 0)
            GLES20.glUniform1f(outWidthHandle, outlineWidth)
            GLES20.glUniform4f(outColorHandle, 0.16f, 0.09f, 0.07f, 1f)
            mesh.draw(outPosHandle, outNormHandle)
        }

        useMainProgram(GLES20.GL_BACK)
        bindUntexturedDefaults()
        GLES20.glUniformMatrix4fv(mvpHandle, 1, false, mvpMatrix, 0)
        GLES20.glUniformMatrix4fv(modelHandle, 1, false, modelMatrix, 0)
        GLES20.glUniform4f(colorHandle, r, g, b, a)
        GLES20.glUniform1f(emissiveHandle, emissive)
        GLES20.glUniform1f(specStrengthHandle, specStrength)
        mesh.draw(posHandle, normHandle)
    }

    fun drawMesh(
        mesh: Mesh3D,
        tx: Float, ty: Float, tz: Float,
        sx: Float, sy: Float, sz: Float,
        rotYDeg: Float,
        r: Float, g: Float, b: Float, a: Float,
        emissive: Float,
        specStrength: Float = 0.22f
    ) {
        useMainProgram(GLES20.GL_BACK)
        bindUntexturedDefaults()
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

    fun drawGlbModel(
        model: GlbGpuModel,
        tx: Float, ty: Float, tz: Float,
        sx: Float = 1f, sy: Float = 1f, sz: Float = 1f,
        rotYDeg: Float = 0f,
        rotXDeg: Float = 0f,
        emissiveBoost: Float = 0.05f,
        outlineWidth: Float = 0f,
        partFilter: ((GlbGpuPart) -> Boolean)? = null,
        partTransformModifier: ((GlbGpuPart, FloatArray) -> Unit)? = null,
        materialOverride: ((GlbGpuPart, GlbGpuMaterial) -> GlbPartStyle?)? = null
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, tx, ty, tz)
        if (rotYDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotYDeg, 0f, 1f, 0f)
        if (rotXDeg != 0f) Matrix.rotateM(modelMatrix, 0, rotXDeg, 1f, 0f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)

        for (part in model.parts) {
            if (partFilter != null && !partFilter(part)) continue
            val mat = model.materials[part.materialIndex.coerceIn(0, model.materials.lastIndex)]
            val style = materialOverride?.invoke(part, mat)

            System.arraycopy(modelMatrix, 0, partModelMatrix, 0, 16)
            partTransformModifier?.invoke(part, partModelMatrix)
            Matrix.multiplyMM(partMvpMatrix, 0, vpMatrix, 0, partModelMatrix, 0)

            val tintA = (style?.tintA ?: 1f) * mat.baseColor[3]
            val partOutline = style?.outlineWidth?.takeIf { it >= 0f } ?: outlineWidth
            if (renderProfile.outlinesEnabled && tintA >= 0.95f && partOutline > 0f) {
                useOutlineProgram()
                GLES20.glUniformMatrix4fv(outVpHandle, 1, false, vpMatrix, 0)
                GLES20.glUniformMatrix4fv(outModelHandle, 1, false, partModelMatrix, 0)
                GLES20.glUniform1f(outWidthHandle, partOutline)
                GLES20.glUniform4f(outColorHandle, 0.16f, 0.09f, 0.07f, 1f)
                part.draw(outPosHandle, outNormHandle, -1)
            }

            useMainProgram(GLES20.GL_BACK)
            GLES20.glUniformMatrix4fv(mvpHandle, 1, false, partMvpMatrix, 0)
            GLES20.glUniformMatrix4fv(modelHandle, 1, false, partModelMatrix, 0)
            GLES20.glUniform4f(
                colorHandle,
                mat.baseColor[0],
                mat.baseColor[1],
                mat.baseColor[2],
                mat.baseColor[3]
            )
            GLES20.glUniform4f(
                tintColorHandle,
                style?.tintR ?: 1f,
                style?.tintG ?: 1f,
                style?.tintB ?: 1f,
                style?.tintA ?: 1f
            )
            GLES20.glUniform1f(recolorMixHandle, style?.recolorMix ?: 0f)

            val hasTex = mat.textureId != 0
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (hasTex) mat.textureId else fallbackWhiteTex)
            GLES20.glUniform1i(textureHandle, 0)
            GLES20.glUniform1f(useTextureHandle, if (hasTex) 1f else 0f)

            val totalEmissive = emissiveBoost + (style?.emissiveBoost ?: 0f)
            GLES20.glUniform1f(emissiveHandle, totalEmissive)
            GLES20.glUniform3f(emissiveVecHandle, mat.emissive[0], mat.emissive[1], mat.emissive[2])
            val spec = ((1.0f - mat.roughness) * 0.56f).coerceIn(0.08f, 0.65f)
            GLES20.glUniform1f(specStrengthHandle, spec)
            GLES20.glUniform1f(metallicHandle, mat.metallic)

            part.draw(posHandle, normHandle, uvHandle)
        }
    }

    fun drawChefBody(
        cx: Float,
        baseY: Float,
        cz: Float,
        yawRad: Float,
        outfit: ChefOutfit,
        skin: ChefSkin,
        colorIndex: Int,
        walkCycle: Float,
        dashing: Boolean,
        chopping: Boolean,
        hasHeldItem: Boolean,
        animTime: Float,
        isActive: Boolean,
        drawGroundRing: Boolean,
        drawHeldItemFn: ((HeldItem, Float, Float, Float, Float) -> Unit)? = null,
        heldItem: HeldItem? = null
    ) {
        val ar: Float; val ag: Float; val ab: Float
        if (colorIndex == 0 || outfit != ChefOutfit.CLASSIC_APRON) {
            ar = outfit.tunicR; ag = outfit.tunicG; ab = outfit.tunicB
        } else when (colorIndex % 4) {
            1 -> { ar = 0.24f; ag = 0.56f; ab = 0.98f }
            2 -> { ar = 0.18f; ag = 0.80f; ab = 0.54f }
            else -> { ar = 0.60f; ag = 0.30f; ab = 0.96f }
        }

        val yawDeg = (yawRad * 180.0 / PI).toFloat()
        val dashBoost = if (dashing) 0.08f else 0f
        val bob = abs(sin(walkCycle)) * (if (dashing) 0.11f else 0.08f) + dashBoost
        val squashY = if (dashing) 0.92f else 1.0f
        val stretchXZ = if (dashing) 1.08f else 1.0f
        val fwdX = sin(yawRad)
        val fwdZ = cos(yawRad)
        val sideX = cos(yawRad)
        val sideZ = -sin(yawRad)

        if (drawGroundRing) {
            if (renderProfile.shadowQuality > 0) {
                drawMesh(meshes.cylinder, cx + 0.04f, baseY + 0.018f, cz + 0.05f, 0.80f, 0.02f, 0.80f, 0f, 0.06f, 0.05f, 0.05f, 0.34f, 0f, 0f)
            }
            val ringR = if (isActive) 1.0f else ar
            val ringG = if (isActive) 0.86f else ag
            val ringB = if (isActive) 0.20f else ab
            val pulse = if (isActive) 0.94f + 0.08f * sin(animTime * 6f) else 0.84f
            if (isActive && renderProfile.shadowQuality >= 2) {
                drawMesh(meshes.cylinder, cx, baseY + 0.015f, cz, 1.04f, 0.01f, 1.04f, 0f, 1.0f, 0.88f, 0.32f, 0.20f, 0.55f, 0f)
            }
            drawMesh(meshes.ring, cx, baseY + 0.04f, cz, pulse, 0.02f, pulse, animTime * 38f, ringR, ringG, ringB, 0.96f, 0.60f)
            drawMesh(meshes.cone, cx + fwdX * 0.49f, baseY + 0.05f, cz + fwdZ * 0.49f, 0.16f, 0.06f, 0.19f, yawDeg, ringR, ringG, ringB, 0.96f, 0.62f)
        }

        val glbChef = glbModels.chefPlayable
        if (glbChef != null) {
            val headX = cx + fwdX * (if (dashing) 0.10f else 0f)
            val headZ = cz + fwdZ * (if (dashing) 0.10f else 0f)
            val blinkPhase = (animTime * 0.8f + colorIndex * 1.37f) % 4.4f
            val isBlinking = !dashing && blinkPhase > 4.24f
            val chopSwing = if (chopping) sin(animTime * 22f) * 28f else 0f
            val walkWobble = sin(walkCycle) * 4.5f
            val armRaiseDeg = when {
                hasHeldItem -> -52f
                chopping -> -36f + chopSwing
                else -> sin(walkCycle) * 14f
            }

            curChefSkin = skin
            curChefBlinking = isBlinking
            curChefArmRaiseDeg = armRaiseDeg
            curChefWalkWobble = walkWobble
            curChefApronR = ar
            curChefApronG = ag
            curChefApronB = ab
            curChefIsClassicApron = (outfit == ChefOutfit.CLASSIC_APRON)

            drawGlbModel(
                model = glbChef,
                tx = cx,
                ty = baseY + bob,
                tz = cz,
                sx = 1.08f * stretchXZ,
                sy = 1.08f * squashY,
                sz = 1.08f * stretchXZ,
                rotYDeg = yawDeg,
                rotXDeg = if (dashing) 8f else 0f,
                emissiveBoost = 0.07f,
                outlineWidth = 0.011f,
                partFilter = chefPartFilter,
                partTransformModifier = chefPartTransform,
                materialOverride = chefMaterialOverride
            )

            val chopMotion = if (chopping) abs(sin(animTime * 22f)) * 0.22f else 0f
            if (chopping && !hasHeldItem) {
                drawMesh(meshes.bevelBox, cx + fwdX * 0.42f - sideX * 0.25f, baseY + 0.54f + bob + chopMotion, cz + fwdZ * 0.42f - sideZ * 0.25f, 0.06f, 0.10f, 0.28f, yawDeg, 0.92f, 0.95f, 0.99f, 1f, 0.12f, 0.45f)
            }

            if (skin != ChefSkin.CLASSIC_TOQUE) {
                drawChefHat3D(skin, headX, baseY + 1.12f * squashY + bob, headZ, yawDeg, fwdX, fwdZ, sideX, sideZ, animTime)
            }

            if (heldItem != null && drawHeldItemFn != null) {
                drawHeldItemFn(heldItem, cx + fwdX * 0.54f, baseY + 0.52f + bob, cz + fwdZ * 0.54f, yawDeg)
            }
            return
        }

        // Procedural primitive fallback when GLB assets are unavailable (e.g. headless unit tests)
        val stride = sin(walkCycle) * 0.15f
        drawOutlinedMesh(meshes.capsule, cx + sideX * 0.13f + fwdX * stride, baseY + 0.09f, cz + sideZ * 0.13f + fwdZ * stride, 0.24f, 0.22f, 0.26f, yawDeg + 90f, 0.30f, 0.20f, 0.18f, 1f, 0.05f, 0.010f)
        drawOutlinedMesh(meshes.capsule, cx - sideX * 0.13f - fwdX * stride, baseY + 0.09f, cz - sideZ * 0.13f - fwdZ * stride, 0.24f, 0.22f, 0.26f, yawDeg + 90f, 0.30f, 0.20f, 0.18f, 1f, 0.05f, 0.010f)

        val leanFwd = if (dashing) 0.09f else 0f
        drawOutlinedMesh(meshes.sphere, cx + fwdX * leanFwd, baseY + 0.42f + bob, cz + fwdZ * leanFwd, 0.56f * stretchXZ, 0.48f * squashY, 0.52f * stretchXZ, yawDeg, ar, ag, ab, 1f, 0.10f, 0.013f)
        drawOutlinedMesh(meshes.bevelBox, cx + fwdX * (0.09f + leanFwd), baseY + 0.44f + bob, cz + fwdZ * (0.09f + leanFwd), 0.36f, 0.34f * squashY, 0.42f, yawDeg, 0.99f, 0.98f, 0.96f, 1f, 0.08f, 0.009f)
        drawMesh(meshes.cylinder, cx + fwdX * leanFwd, baseY + 0.36f + bob, cz + fwdZ * leanFwd, 0.52f * stretchXZ, 0.07f, 0.48f * stretchXZ, yawDeg, ar * 0.78f, ag * 0.78f, ab * 0.78f, 1f, 0.06f)
        drawMesh(meshes.bevelBox, cx + fwdX * (0.26f + leanFwd), baseY + 0.36f + bob, cz + fwdZ * (0.26f + leanFwd), 0.11f, 0.09f, 0.05f, yawDeg, 1.0f, 0.84f, 0.24f, 1f, 0.26f, 0.35f)

        val headX = cx + fwdX * (leanFwd * 1.4f)
        val headZ = cz + fwdZ * (leanFwd * 1.4f)
        val headY = baseY + 0.90f + bob
        drawOutlinedMesh(meshes.sphere, headX, headY, headZ, 0.51f, 0.47f, 0.51f, yawDeg, 1.0f, 0.86f, 0.72f, 1f, 0.10f, 0.013f)

        val blinkPhase = (animTime * 0.8f + colorIndex * 1.37f) % 4.4f
        val isBlinking = !dashing && blinkPhase > 4.24f
        val eyeH = when {
            isBlinking -> 0.022f
            dashing -> 0.115f
            else -> 0.095f
        }
        drawMesh(meshes.sphere, headX + fwdX * 0.225f + sideX * 0.095f, headY + 0.03f, headZ + fwdZ * 0.225f + sideZ * 0.095f, 0.075f, eyeH, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f, 0.48f)
        drawMesh(meshes.sphere, headX + fwdX * 0.225f - sideX * 0.095f, headY + 0.03f, headZ + fwdZ * 0.225f - sideZ * 0.095f, 0.075f, eyeH, 0.065f, 0f, 0.10f, 0.07f, 0.07f, 1f, 0.04f, 0.48f)
        if (!isBlinking) {
            drawMesh(meshes.sphere, headX + fwdX * 0.255f + sideX * 0.105f, headY + 0.055f, headZ + fwdZ * 0.255f + sideZ * 0.105f, 0.026f, 0.026f, 0.026f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.58f)
            drawMesh(meshes.sphere, headX + fwdX * 0.255f - sideX * 0.085f, headY + 0.055f, headZ + fwdZ * 0.255f - sideZ * 0.085f, 0.026f, 0.026f, 0.026f, 0f, 1.0f, 1.0f, 1.0f, 1f, 0.58f)
        }
        drawMesh(meshes.sphere, headX + fwdX * 0.205f + sideX * 0.155f, headY - 0.04f, headZ + fwdZ * 0.205f + sideZ * 0.155f, 0.085f, 0.052f, 0.052f, 0f, 1.0f, 0.54f, 0.60f, 0.92f, 0.16f)
        drawMesh(meshes.sphere, headX + fwdX * 0.205f - sideX * 0.155f, headY - 0.04f, headZ + fwdZ * 0.205f - sideZ * 0.155f, 0.085f, 0.052f, 0.052f, 0f, 1.0f, 0.54f, 0.60f, 0.92f, 0.16f)

        val armSwing = sin(walkCycle) * 0.14f
        val chopMotion = if (chopping) abs(sin(animTime * 22f)) * 0.22f else 0f
        val handFwdL = if (hasHeldItem) 0.30f else 0.14f + armSwing
        val handFwdR = if (hasHeldItem) 0.30f else if (chopping) 0.28f else 0.14f - armSwing
        drawOutlinedMesh(meshes.sphere, cx + fwdX * handFwdL + sideX * 0.28f, baseY + 0.55f + bob, cz + fwdZ * handFwdL + sideZ * 0.28f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)
        drawOutlinedMesh(meshes.sphere, cx + fwdX * handFwdR - sideX * 0.28f, baseY + 0.55f + bob + chopMotion, cz + fwdZ * handFwdR - sideZ * 0.28f, 0.16f, 0.16f, 0.16f, 0f, 1.0f, 0.86f, 0.72f, 1f, 0.08f, 0.010f)

        if (chopping && !hasHeldItem) {
            drawMesh(meshes.bevelBox, cx + fwdX * 0.42f - sideX * 0.25f, baseY + 0.56f + bob + chopMotion, cz + fwdZ * 0.42f - sideZ * 0.25f, 0.06f, 0.10f, 0.28f, yawDeg, 0.92f, 0.95f, 0.99f, 1f, 0.12f, 0.45f)
        }

        drawChefHat3D(skin, headX, headY + 0.25f, headZ, yawDeg, fwdX, fwdZ, sideX, sideZ, animTime)

        if (heldItem != null && drawHeldItemFn != null) {
            drawHeldItemFn(heldItem, cx + fwdX * 0.54f, baseY + 0.65f + bob, cz + fwdZ * 0.54f, yawDeg)
        }
    }

    fun drawChefBody(chef: ChefEntity, animTime: Float, isActive: Boolean, drawHeldItemFn: (HeldItem, Float, Float, Float, Float) -> Unit) {
        drawChefBody(
            cx = chef.x,
            baseY = 0f,
            cz = chef.z,
            yawRad = chef.facingYaw,
            outfit = chef.outfit,
            skin = chef.skin,
            colorIndex = chef.colorIndex,
            walkCycle = chef.walkCycle,
            dashing = chef.dashing,
            chopping = chef.chopping,
            hasHeldItem = chef.holdingItem != null,
            animTime = animTime,
            isActive = isActive,
            drawGroundRing = true,
            drawHeldItemFn = drawHeldItemFn,
            heldItem = chef.holdingItem
        )
    }

    fun drawChefHat3D(
        skin: ChefSkin,
        cx: Float,
        hy: Float,
        cz: Float,
        yawDeg: Float,
        fwdX: Float,
        fwdZ: Float,
        sideX: Float,
        sideZ: Float,
        animTime: Float
    ) {
        when (skin) {
            ChefSkin.CLASSIC_TOQUE -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy, cz, 0.40f, 0.20f, 0.40f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.011f)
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
                drawOutlinedMesh(meshes.dome, cx, hy - 0.02f, cz, 0.44f, 0.36f, 0.44f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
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
                drawOutlinedMesh(meshes.dome, cx, hy - 0.02f, cz, 0.52f, 0.44f, 0.52f, yawDeg, 0.32f, 0.80f, 0.38f, 1f, 0.10f, 0.011f)
                drawOutlinedMesh(meshes.cone, cx - fwdX * 0.04f, hy + 0.26f, cz - fwdZ * 0.04f, 0.14f, 0.20f, 0.14f, yawDeg, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
                drawOutlinedMesh(meshes.cone, cx - fwdX * 0.18f, hy + 0.18f, cz - fwdZ * 0.18f, 0.12f, 0.16f, 0.12f, yawDeg, 1.0f, 0.56f, 0.20f, 1f, 0.18f, 0.009f)
            }
            ChefSkin.HALO_ANGEL -> {
                drawOutlinedMesh(meshes.cylinder, cx, hy, cz, 0.38f, 0.18f, 0.38f, yawDeg, 0.99f, 0.99f, 0.99f, 1f, 0.10f, 0.010f)
                drawMesh(meshes.torus, cx, hy + 0.28f + sin(animTime * 4f) * 0.03f, cz, 0.48f, 0.14f, 0.48f, animTime * 90f, 1.0f, 0.90f, 0.32f, 1f, 0.65f)
            }
        }
    }

    private fun compileShader(type: Int, code: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
        }
    }
}

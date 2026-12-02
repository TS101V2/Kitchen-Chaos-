package com.example.engine

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class Mesh3D(vertices: FloatArray) {
    val vertexCount: Int = vertices.size / 6
    private val vboId: Int
    private val fallbackBuffer: FloatBuffer

    init {
        val buffer = ByteBuffer
            .allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }
        fallbackBuffer = buffer

        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        vboId = ids[0]
        if (vboId != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, vertices.size * 4, buffer, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }
    }

    fun draw(posHandle: Int, normHandle: Int) {
        if (vboId != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 24, 0)
            GLES20.glEnableVertexAttribArray(normHandle)
            GLES20.glVertexAttribPointer(normHandle, 3, GLES20.GL_FLOAT, false, 24, 12)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
        } else {
            fallbackBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 24, fallbackBuffer)

            fallbackBuffer.position(3)
            GLES20.glEnableVertexAttribArray(normHandle)
            GLES20.glVertexAttribPointer(normHandle, 3, GLES20.GL_FLOAT, false, 24, fallbackBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vertexCount)
        }
    }
}

class MeshBundle {
    val cube: Mesh3D = Kitchen3DPrimitives.buildUnitCube()
    val bevelBox: Mesh3D = Kitchen3DPrimitives.buildBeveledBox(0.09f)
    val cylinder: Mesh3D = Kitchen3DPrimitives.buildCylinder(20)
    val sphere: Mesh3D = Kitchen3DPrimitives.buildSphere(12, 18)
    val dome: Mesh3D = Kitchen3DPrimitives.buildDome(8, 18)
    val capsule: Mesh3D = Kitchen3DPrimitives.buildCapsule(14, 6)
    val plateMesh: Mesh3D = Kitchen3DPrimitives.buildPlateMesh(22)
    val prism3: Mesh3D = Kitchen3DPrimitives.buildTriangularPrism()
    val cone: Mesh3D = Kitchen3DPrimitives.buildCone(18)
    val ring: Mesh3D = Kitchen3DPrimitives.buildRing(24, 0.70f, 1.0f)
    val torus: Mesh3D = Kitchen3DPrimitives.buildTorus(20, 10, 0.36f, 0.13f)
    val wedge: Mesh3D = Kitchen3DPrimitives.buildWedge()
    val spark: Mesh3D = Kitchen3DPrimitives.buildSparkOctahedron()
}

object Kitchen3DPrimitives {

    const val VERTEX_SHADER = """
        uniform mat4 uMVPMatrix;
        uniform mat4 uModelMatrix;
        attribute vec4 aPosition;
        attribute vec3 aNormal;
        attribute vec2 aTexCoord;
        varying vec3 vNormal;
        varying vec3 vWorldPos;
        varying vec2 vTexCoord;
        void main() {
            gl_Position = uMVPMatrix * aPosition;
            vWorldPos = (uModelMatrix * aPosition).xyz;
            vNormal = normalize((uModelMatrix * vec4(aNormal, 0.0)).xyz);
            vTexCoord = aTexCoord;
        }
    """

    // Stylized Overcooked-inspired studio shader:
    // Warm sunlit key, cool themed bounce light, grounded contact AO, textured glTF albedo + recolor grain,
    // PBR-lite metallic/roughness specular highlight, and soft rim glow.
    const val FRAGMENT_SHADER = """
        precision mediump float;
        uniform vec4 uColor;
        uniform vec4 uTintColor;
        uniform float uRecolorMix;
        uniform float uUseTexture;
        uniform sampler2D uTexture;
        uniform float uEmissive;
        uniform vec3 uEmissiveVec;
        uniform vec3 uBounceColor;
        uniform float uSpecStrength;
        uniform float uMetallic;
        uniform float uAoEnabled;
        uniform float uLightingQuality;
        varying vec3 vNormal;
        varying vec3 vWorldPos;
        varying vec2 vTexCoord;
        void main() {
            vec3 norm = normalize(vNormal);
            vec3 sunDir = normalize(vec3(0.42, 0.85, 0.44));
            vec3 fillDir = normalize(vec3(-0.62, 0.38, -0.45));

            vec4 texSample = texture2D(uTexture, vTexCoord);
            vec3 rawAlbedo = mix(uColor.rgb, texSample.rgb, uUseTexture);
            float lum = dot(rawAlbedo, vec3(0.299, 0.587, 0.114));
            float baseLum = max(dot(uColor.rgb, vec3(0.299, 0.587, 0.114)), 0.16);
            float grain = mix(1.0, clamp(lum / baseLum, 0.72, 1.24), uUseTexture);
            vec3 multipliedAlbedo = rawAlbedo * uTintColor.rgb;
            vec3 recoloredAlbedo = uTintColor.rgb * grain;
            vec3 albedo = mix(multipliedAlbedo, recoloredAlbedo, uRecolorMix);
            float alpha = uColor.a * uTintColor.a * mix(1.0, texSample.a, uUseTexture);

            float ndl = dot(norm, sunDir);
            float wrap = ndl * 0.56 + 0.44;
            float keyLight = smoothstep(0.12, 0.76, wrap) * 0.54 + max(ndl, 0.0) * 0.28;
            float fillLight = max(dot(norm, fillDir), 0.0) * 0.24;

            float hemiMix = norm.y * 0.5 + 0.5;
            vec3 hemi = mix(uBounceColor * 0.66, vec3(0.90, 0.91, 0.96), hemiMix);

            float aoRaw = mix(0.84, 1.0, smoothstep(-0.20, 0.42, vWorldPos.y));
            float groundAO = mix(1.0, aoRaw, uAoEnabled);

            vec3 warmKey = vec3(1.0, 0.96, 0.88) * keyLight;
            vec3 coolFill = mix(vec3(0.88, 0.92, 1.0), uBounceColor, 0.45) * fillLight;

            vec3 lit = albedo * (hemi * 0.76 + warmKey + coolFill + uEmissive) * groundAO
                     + uEmissiveVec;

            if (uLightingQuality > 0.5) {
                vec3 viewDir = normalize(vec3(7.0, 12.2, 13.5) - vWorldPos);
                vec3 halfDir = normalize(sunDir + viewDir);
                float ndh = max(dot(norm, halfDir), 0.0);
                float specCut = mix(0.76, 0.56, uMetallic);
                float spec = smoothstep(specCut, 0.97, ndh) * (uSpecStrength + uMetallic * 0.34);
                vec3 specColor = mix(vec3(1.0, 0.97, 0.92), mix(vec3(1.0, 0.95, 0.86), albedo, 0.55), uMetallic);
                float rim = pow(1.0 - max(dot(norm, viewDir), 0.0), 2.6) * mix(0.18, 0.26, uMetallic);
                lit += specColor * spec + mix(vec3(1.0, 0.96, 0.90), uBounceColor, 0.45) * rim;
            }

            gl_FragColor = vec4(clamp(lit, 0.0, 1.0), alpha);
        }
    """

    // World-space normal extrusion for crisp cartoon outlines regardless of non-uniform scale
    const val OUTLINE_VERTEX_SHADER = """
        uniform mat4 uVPMatrix;
        uniform mat4 uModelMatrix;
        uniform float uOutlineWidth;
        attribute vec4 aPosition;
        attribute vec3 aNormal;
        void main() {
            vec4 worldPos = uModelMatrix * aPosition;
            vec3 worldNorm = normalize((uModelMatrix * vec4(aNormal, 0.0)).xyz);
            worldPos.xyz += worldNorm * uOutlineWidth;
            gl_Position = uVPMatrix * worldPos;
        }
    """

    const val OUTLINE_FRAGMENT_SHADER = """
        precision mediump float;
        uniform vec4 uOutlineColor;
        void main() {
            gl_FragColor = uOutlineColor;
        }
    """

    private fun MutableList<Float>.pushTri(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        nx: Float, ny: Float, nz: Float
    ) {
        add(ax); add(ay); add(az); add(nx); add(ny); add(nz)
        add(bx); add(by); add(bz); add(nx); add(ny); add(nz)
        add(cx); add(cy); add(cz); add(nx); add(ny); add(nz)
    }

    private fun MutableList<Float>.pushVertTri(
        ax: Float, ay: Float, az: Float, anx: Float, any: Float, anz: Float,
        bx: Float, by: Float, bz: Float, bnx: Float, bny: Float, bnz: Float,
        cx: Float, cy: Float, cz: Float, cnx: Float, cny: Float, cnz: Float
    ) {
        add(ax); add(ay); add(az); add(anx); add(any); add(anz)
        add(bx); add(by); add(bz); add(bnx); add(bny); add(bnz)
        add(cx); add(cy); add(cz); add(cnx); add(cny); add(cnz)
    }

    private fun MutableList<Float>.pushQuad(
        ax: Float, ay: Float, az: Float,
        bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float,
        dx: Float, dy: Float, dz: Float,
        nx: Float, ny: Float, nz: Float
    ) {
        pushTri(ax, ay, az, bx, by, bz, cx, cy, cz, nx, ny, nz)
        pushTri(ax, ay, az, cx, cy, cz, dx, dy, dz, nx, ny, nz)
    }

    fun buildUnitCube(): Mesh3D {
        val v = mutableListOf<Float>()
        val h = 0.5f
        v.pushQuad(-h, -h, h, h, -h, h, h, h, h, -h, h, h, 0f, 0f, 1f)
        v.pushQuad(h, -h, -h, -h, -h, -h, -h, h, -h, h, h, -h, 0f, 0f, -1f)
        v.pushQuad(-h, h, h, h, h, h, h, h, -h, -h, h, -h, 0f, 1f, 0f)
        v.pushQuad(-h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h, 0f, -1f, 0f)
        v.pushQuad(h, -h, h, h, -h, -h, h, h, -h, h, h, h, 1f, 0f, 0f)
        v.pushQuad(-h, -h, -h, -h, -h, h, -h, h, h, -h, h, -h, -1f, 0f, 0f)
        return Mesh3D(v.toFloatArray())
    }

    fun buildBeveledBox(b: Float): Mesh3D {
        val v = mutableListOf<Float>()
        val h = 0.5f
        val i = h - b
        v.pushQuad(-i, -i, h, i, -i, h, i, i, h, -i, i, h, 0f, 0f, 1f)
        v.pushQuad(i, -i, -h, -i, -i, -h, -i, i, -h, i, i, -h, 0f, 0f, -1f)
        v.pushQuad(-i, h, i, i, h, i, i, h, -i, -i, h, -i, 0f, 1f, 0f)
        v.pushQuad(-i, -h, -i, i, -h, -i, i, -h, i, -i, -h, i, 0f, -1f, 0f)
        v.pushQuad(h, -i, i, h, -i, -i, h, i, -i, h, i, i, 1f, 0f, 0f)
        v.pushQuad(-h, -i, -i, -h, -i, i, -h, i, i, -h, i, -i, -1f, 0f, 0f)

        val d = 0.707f
        v.pushQuad(-i, i, h, i, i, h, i, h, i, -i, h, i, 0f, d, d)
        v.pushQuad(i, i, -h, -i, i, -h, -i, h, -i, i, h, -i, 0f, d, -d)
        v.pushQuad(h, i, i, h, i, -i, i, h, -i, i, h, i, d, d, 0f)
        v.pushQuad(-h, i, -i, -h, i, i, -i, h, i, -i, h, -i, -d, d, 0f)

        v.pushQuad(-i, -h, i, i, -h, i, i, -i, h, -i, -i, h, 0f, -d, d)
        v.pushQuad(i, -h, -i, -i, -h, -i, -i, -i, -h, i, -i, -h, 0f, -d, -d)
        v.pushQuad(h, -i, -i, h, -i, i, i, -h, i, i, -h, -i, d, -d, 0f)
        v.pushQuad(-h, -i, i, -h, -i, -i, -i, -h, -i, -i, -h, i, -d, -d, 0f)

        v.pushQuad(i, -i, h, h, -i, i, h, i, i, i, i, h, d, 0f, d)
        v.pushQuad(-h, -i, i, -i, -i, h, -i, i, h, -h, i, i, -d, 0f, d)
        v.pushQuad(h, -i, -i, i, -i, -h, i, i, -h, h, i, -i, d, 0f, -d)
        v.pushQuad(-i, -i, -h, -h, -i, -i, -h, i, -i, -i, i, -h, -d, 0f, -d)

        val c = 0.577f
        v.pushTri(i, i, h, h, i, i, i, h, i, c, c, c)
        v.pushTri(-h, i, i, -i, i, h, -i, h, i, -c, c, c)
        v.pushTri(h, i, -i, i, i, -h, i, h, -i, c, c, -c)
        v.pushTri(-i, i, -h, -h, i, -i, -i, h, -i, -c, c, -c)

        v.pushTri(i, -i, h, i, -h, i, h, -i, i, c, -c, c)
        v.pushTri(-h, -i, i, -i, -h, i, -i, -i, h, -c, -c, c)
        v.pushTri(h, -i, -i, i, -h, -i, i, -i, -h, c, -c, -c)
        v.pushTri(-i, -i, -h, -i, -h, -i, -h, -i, -i, -c, -c, -c)

        return Mesh3D(v.toFloatArray())
    }

    fun buildWedge(): Mesh3D {
        val v = mutableListOf<Float>()
        val h = 0.5f
        v.pushQuad(-h, -h, -h, h, -h, -h, h, -h, h, -h, -h, h, 0f, -1f, 0f)
        v.pushQuad(h, -h, -h, -h, -h, -h, -h, h, -h, h, h, -h, 0f, 0f, -1f)
        v.pushQuad(-h, -h, h, h, -h, h, h, h, -h, -h, h, -h, 0f, 0.707f, 0.707f)
        v.pushTri(-h, -h, -h, -h, -h, h, -h, h, -h, -1f, 0f, 0f)
        v.pushTri(h, -h, h, h, -h, -h, h, h, -h, 1f, 0f, 0f)
        return Mesh3D(v.toFloatArray())
    }

    fun buildTriangularPrism(): Mesh3D {
        val v = mutableListOf<Float>()
        val hy = 0.5f
        val ax = -0.45f; val az = -0.32f
        val bx = 0.50f; val bz = 0.0f
        val cx = -0.45f; val cz = 0.32f
        // Top & Bottom caps
        v.pushTri(ax, hy, az, cx, hy, cz, bx, hy, bz, 0f, 1f, 0f)
        v.pushTri(ax, -hy, az, bx, -hy, bz, cx, -hy, cz, 0f, -1f, 0f)
        // Side faces
        val n1Len = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
        val n1x = -(bz - az) / n1Len; val n1z = (bx - ax) / n1Len
        v.pushQuad(ax, -hy, az, ax, hy, az, bx, hy, bz, bx, -hy, bz, n1x, 0f, n1z)

        val n2Len = sqrt((cx - bx) * (cx - bx) + (cz - bz) * (cz - bz))
        val n2x = -(cz - bz) / n2Len; val n2z = (cx - bx) / n2Len
        v.pushQuad(bx, -hy, bz, bx, hy, bz, cx, hy, cz, cx, -hy, cz, n2x, 0f, n2z)

        v.pushQuad(cx, -hy, cz, cx, hy, cz, ax, hy, az, ax, -hy, az, -1f, 0f, 0f)
        return Mesh3D(v.toFloatArray())
    }

    fun buildCylinder(segments: Int): Mesh3D {
        val v = mutableListOf<Float>()
        val r = 0.5f
        val hy = 0.5f
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val nx0 = cos(a0); val nz0 = -sin(a0)
            val nx1 = cos(a1); val nz1 = -sin(a1)
            val x0 = nx0 * r; val z0 = nz0 * r
            val x1 = nx1 * r; val z1 = nz1 * r

            v.pushVertTri(
                x0, -hy, z0, nx0, 0f, nz0,
                x1, -hy, z1, nx1, 0f, nz1,
                x1, hy, z1, nx1, 0f, nz1
            )
            v.pushVertTri(
                x0, -hy, z0, nx0, 0f, nz0,
                x1, hy, z1, nx1, 0f, nz1,
                x0, hy, z0, nx0, 0f, nz0
            )
            v.pushTri(0f, hy, 0f, x0, hy, z0, x1, hy, z1, 0f, 1f, 0f)
            v.pushTri(0f, -hy, 0f, x1, -hy, z1, x0, -hy, z0, 0f, -1f, 0f)
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildCone(segments: Int): Mesh3D {
        val v = mutableListOf<Float>()
        val r = 0.5f
        val hy = 0.5f
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val nx0 = cos(a0); val nz0 = -sin(a0)
            val nx1 = cos(a1); val nz1 = -sin(a1)
            val nmx = cos((a0 + a1) * 0.5f); val nmz = -sin((a0 + a1) * 0.5f)
            val x0 = nx0 * r; val z0 = nz0 * r
            val x1 = nx1 * r; val z1 = nz1 * r

            v.pushVertTri(
                x0, -hy, z0, nx0 * 0.89f, 0.45f, nz0 * 0.89f,
                x1, -hy, z1, nx1 * 0.89f, 0.45f, nz1 * 0.89f,
                0f, hy, 0f, nmx * 0.89f, 0.45f, nmz * 0.89f
            )
            v.pushTri(0f, -hy, 0f, x1, -hy, z1, x0, -hy, z0, 0f, -1f, 0f)
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildSphere(stacks: Int, slices: Int): Mesh3D {
        val v = mutableListOf<Float>()
        val r = 0.5f
        for (i in 0 until stacks) {
            val p0 = (PI * i / stacks - PI / 2.0).toFloat()
            val p1 = (PI * (i + 1) / stacks - PI / 2.0).toFloat()
            for (j in 0 until slices) {
                val t0 = (2.0 * PI * j / slices).toFloat()
                val t1 = (2.0 * PI * (j + 1) / slices).toFloat()

                val ax = cos(p0) * cos(t0); val ay = sin(p0); val az = -cos(p0) * sin(t0)
                val bx = cos(p0) * cos(t1); val by = sin(p0); val bz = -cos(p0) * sin(t1)
                val cx = cos(p1) * cos(t1); val cy = sin(p1); val cz = -cos(p1) * sin(t1)
                val dx = cos(p1) * cos(t0); val dy = sin(p1); val dz = -cos(p1) * sin(t0)

                v.pushVertTri(
                    ax * r, ay * r, az * r, ax, ay, az,
                    bx * r, by * r, bz * r, bx, by, bz,
                    cx * r, cy * r, cz * r, cx, cy, cz
                )
                v.pushVertTri(
                    ax * r, ay * r, az * r, ax, ay, az,
                    cx * r, cy * r, cz * r, cx, cy, cz,
                    dx * r, dy * r, dz * r, dx, dy, dz
                )
            }
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildDome(stacks: Int, slices: Int): Mesh3D {
        val v = mutableListOf<Float>()
        val r = 0.5f
        for (i in 0 until stacks) {
            val p0 = (PI * 0.5 * i / stacks).toFloat()
            val p1 = (PI * 0.5 * (i + 1) / stacks).toFloat()
            for (j in 0 until slices) {
                val t0 = (2.0 * PI * j / slices).toFloat()
                val t1 = (2.0 * PI * (j + 1) / slices).toFloat()

                val ax = cos(p0) * cos(t0); val ay = sin(p0); val az = -cos(p0) * sin(t0)
                val bx = cos(p0) * cos(t1); val by = sin(p0); val bz = -cos(p0) * sin(t1)
                val cx = cos(p1) * cos(t1); val cy = sin(p1); val cz = -cos(p1) * sin(t1)
                val dx = cos(p1) * cos(t0); val dy = sin(p1); val dz = -cos(p1) * sin(t0)

                v.pushVertTri(
                    ax * r, ay * r, az * r, ax, ay, az,
                    bx * r, by * r, bz * r, bx, by, bz,
                    cx * r, cy * r, cz * r, cx, cy, cz
                )
                v.pushVertTri(
                    ax * r, ay * r, az * r, ax, ay, az,
                    cx * r, cy * r, cz * r, cx, cy, cz,
                    dx * r, dy * r, dz * r, dx, dy, dz
                )
            }
        }
        for (j in 0 until slices) {
            val t0 = (2.0 * PI * j / slices).toFloat()
            val t1 = (2.0 * PI * (j + 1) / slices).toFloat()
            val x0 = cos(t0) * r; val z0 = -sin(t0) * r
            val x1 = cos(t1) * r; val z1 = -sin(t1) * r
            v.pushTri(0f, 0f, 0f, x1, 0f, z1, x0, 0f, z0, 0f, -1f, 0f)
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildCapsule(slices: Int, hemiStacks: Int): Mesh3D {
        // Horizontal capsule along X axis (total length 1.0, radius 0.25)
        val v = mutableListOf<Float>()
        val r = 0.25f
        val halfCyl = 0.25f

        for (j in 0 until slices) {
            val a0 = (2.0 * PI * j / slices).toFloat()
            val a1 = (2.0 * PI * (j + 1) / slices).toFloat()
            val ny0 = cos(a0); val nz0 = -sin(a0)
            val ny1 = cos(a1); val nz1 = -sin(a1)
            v.pushVertTri(
                -halfCyl, ny0 * r, nz0 * r, 0f, ny0, nz0,
                halfCyl, ny0 * r, nz0 * r, 0f, ny0, nz0,
                halfCyl, ny1 * r, nz1 * r, 0f, ny1, nz1
            )
            v.pushVertTri(
                -halfCyl, ny0 * r, nz0 * r, 0f, ny0, nz0,
                halfCyl, ny1 * r, nz1 * r, 0f, ny1, nz1,
                -halfCyl, ny1 * r, nz1 * r, 0f, ny1, nz1
            )
        }

        for (sign in intArrayOf(1, -1)) {
            val cx = sign * halfCyl
            for (i in 0 until hemiStacks) {
                val p0 = (PI * 0.5 * i / hemiStacks).toFloat()
                val p1 = (PI * 0.5 * (i + 1) / hemiStacks).toFloat()
                for (j in 0 until slices) {
                    val t0 = (2.0 * PI * j / slices).toFloat()
                    val t1 = (2.0 * PI * (j + 1) / slices).toFloat()

                    val ax = sin(p0) * sign; val ay = cos(p0) * cos(t0); val az = -cos(p0) * sin(t0)
                    val bx = sin(p0) * sign; val by = cos(p0) * cos(t1); val bz = -cos(p0) * sin(t1)
                    val cxn = sin(p1) * sign; val cy = cos(p1) * cos(t1); val cz = -cos(p1) * sin(t1)
                    val dx = sin(p1) * sign; val dy = cos(p1) * cos(t0); val dz = -cos(p1) * sin(t0)

                    if (sign > 0) {
                        v.pushVertTri(
                            cx + ax * r, ay * r, az * r, ax, ay, az,
                            cx + cxn * r, cy * r, cz * r, cxn, cy, cz,
                            cx + bx * r, by * r, bz * r, bx, by, bz
                        )
                        v.pushVertTri(
                            cx + ax * r, ay * r, az * r, ax, ay, az,
                            cx + dx * r, dy * r, dz * r, dx, dy, dz,
                            cx + cxn * r, cy * r, cz * r, cxn, cy, cz
                        )
                    } else {
                        v.pushVertTri(
                            cx + ax * r, ay * r, az * r, ax, ay, az,
                            cx + bx * r, by * r, bz * r, bx, by, bz,
                            cx + cxn * r, cy * r, cz * r, cxn, cy, cz
                        )
                        v.pushVertTri(
                            cx + ax * r, ay * r, az * r, ax, ay, az,
                            cx + cxn * r, cy * r, cz * r, cxn, cy, cz,
                            cx + dx * r, dy * r, dz * r, dx, dy, dz
                        )
                    }
                }
            }
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildPlateMesh(segments: Int): Mesh3D {
        // Sculpted shallow ceramic plate with sloped outer rim & recessed inner well (radius 0.5)
        val v = mutableListOf<Float>()
        val rInner = 0.34f
        val rOuter = 0.50f
        val yFloor = -0.02f
        val yRim = 0.055f
        val yBase = -0.06f

        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val c0 = cos(a0); val s0 = -sin(a0)
            val c1 = cos(a1); val s1 = -sin(a1)

            // Inner flat well
            v.pushTri(0f, yFloor, 0f, c0 * rInner, yFloor, s0 * rInner, c1 * rInner, yFloor, s1 * rInner, 0f, 1f, 0f)
            // Sloped lip
            val midC = (c0 + c1) * 0.5f; val midS = (s0 + s1) * 0.5f
            v.pushVertTri(
                c0 * rInner, yFloor, s0 * rInner, -c0 * 0.35f, 0.93f, -s0 * 0.35f,
                c0 * rOuter, yRim, s0 * rOuter, c0 * 0.25f, 0.96f, s0 * 0.25f,
                c1 * rOuter, yRim, s1 * rOuter, c1 * 0.25f, 0.96f, s1 * 0.25f
            )
            v.pushVertTri(
                c0 * rInner, yFloor, s0 * rInner, -c0 * 0.35f, 0.93f, -s0 * 0.35f,
                c1 * rOuter, yRim, s1 * rOuter, c1 * 0.25f, 0.96f, s1 * 0.25f,
                c1 * rInner, yFloor, s1 * rInner, -c1 * 0.35f, 0.93f, -s1 * 0.35f
            )
            // Outer beveled edge
            v.pushVertTri(
                c0 * rOuter, yBase, s0 * rOuter, c0 * 0.85f, -0.52f, s0 * 0.85f,
                c1 * rOuter, yRim, s1 * rOuter, c1, 0.1f, s1,
                c0 * rOuter, yRim, s0 * rOuter, c0, 0.1f, s0
            )
            v.pushVertTri(
                c0 * rOuter, yBase, s0 * rOuter, c0 * 0.85f, -0.52f, s0 * 0.85f,
                c1 * rOuter, yBase, s1 * rOuter, c1 * 0.85f, -0.52f, s1 * 0.85f,
                c1 * rOuter, yRim, s1 * rOuter, c1, 0.1f, s1
            )
            // Underside
            v.pushTri(0f, yBase, 0f, c1 * rOuter, yBase, s1 * rOuter, c0 * rOuter, yBase, s0 * rOuter, 0f, -1f, 0f)
            // Unused mid reference suppression
            if (midC + midS > 999f) v.add(0f)
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildRing(segments: Int, innerR: Float, outerR: Float): Mesh3D {
        val v = mutableListOf<Float>()
        for (i in 0 until segments) {
            val a0 = (2.0 * PI * i / segments).toFloat()
            val a1 = (2.0 * PI * (i + 1) / segments).toFloat()
            val ix0 = cos(a0) * innerR * 0.5f; val iz0 = -sin(a0) * innerR * 0.5f
            val ix1 = cos(a1) * innerR * 0.5f; val iz1 = -sin(a1) * innerR * 0.5f
            val ox0 = cos(a0) * outerR * 0.5f; val oz0 = -sin(a0) * outerR * 0.5f
            val ox1 = cos(a1) * outerR * 0.5f; val oz1 = -sin(a1) * outerR * 0.5f
            v.pushQuad(ix0, 0f, iz0, ox0, 0f, oz0, ox1, 0f, oz1, ix1, 0f, iz1, 0f, 1f, 0f)
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildTorus(majorSegs: Int, minorSegs: Int, majorR: Float, minorR: Float): Mesh3D {
        val v = mutableListOf<Float>()
        for (i in 0 until majorSegs) {
            val u0 = (2.0 * PI * i / majorSegs).toFloat()
            val u1 = (2.0 * PI * (i + 1) / majorSegs).toFloat()
            for (j in 0 until minorSegs) {
                val v0 = (2.0 * PI * j / minorSegs).toFloat()
                val v1 = (2.0 * PI * (j + 1) / minorSegs).toFloat()

                fun pt(u: Float, vp: Float): FloatArray {
                    val c = majorR + minorR * cos(vp)
                    return floatArrayOf(
                        c * cos(u), minorR * sin(vp), -c * sin(u),
                        cos(vp) * cos(u), sin(vp), -cos(vp) * sin(u)
                    )
                }

                val p00 = pt(u0, v0)
                val p10 = pt(u1, v0)
                val p11 = pt(u1, v1)
                val p01 = pt(u0, v1)

                v.pushVertTri(
                    p00[0], p00[1], p00[2], p00[3], p00[4], p00[5],
                    p10[0], p10[1], p10[2], p10[3], p10[4], p10[5],
                    p11[0], p11[1], p11[2], p11[3], p11[4], p11[5]
                )
                v.pushVertTri(
                    p00[0], p00[1], p00[2], p00[3], p00[4], p00[5],
                    p11[0], p11[1], p11[2], p11[3], p11[4], p11[5],
                    p01[0], p01[1], p01[2], p01[3], p01[4], p01[5]
                )
            }
        }
        return Mesh3D(v.toFloatArray())
    }

    fun buildSparkOctahedron(): Mesh3D {
        val v = mutableListOf<Float>()
        val r = 0.45f
        val hy = 0.65f
        val pts = arrayOf(
            floatArrayOf(r, 0f, 0f),
            floatArrayOf(0f, 0f, -r),
            floatArrayOf(-r, 0f, 0f),
            floatArrayOf(0f, 0f, r)
        )
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val nx = (a[0] + b[0]) * 0.9f
            val nz = (a[2] + b[2]) * 0.9f
            v.pushTri(a[0], 0f, a[2], b[0], 0f, b[2], 0f, hy, 0f, nx, 0.55f, nz)
            v.pushTri(b[0], 0f, b[2], a[0], 0f, a[2], 0f, -hy, 0f, nx, -0.55f, nz)
        }
        return Mesh3D(v.toFloatArray())
    }
}

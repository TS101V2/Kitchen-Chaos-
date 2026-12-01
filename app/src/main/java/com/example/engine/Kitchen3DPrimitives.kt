package com.example.engine

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
    val cylinder: Mesh3D = Kitchen3DPrimitives.buildCylinder(18)
    val sphere: Mesh3D = Kitchen3DPrimitives.buildSphere(10, 16)
    val cone: Mesh3D = Kitchen3DPrimitives.buildCone(16)
    val ring: Mesh3D = Kitchen3DPrimitives.buildRing(20, 0.70f, 1.0f)
    val torus: Mesh3D = Kitchen3DPrimitives.buildTorus(18, 10, 0.36f, 0.13f)
    val wedge: Mesh3D = Kitchen3DPrimitives.buildWedge()
    val spark: Mesh3D = Kitchen3DPrimitives.buildSparkOctahedron()
}

object Kitchen3DPrimitives {

    const val VERTEX_SHADER = """
        uniform mat4 uMVPMatrix;
        uniform mat4 uModelMatrix;
        attribute vec4 aPosition;
        attribute vec3 aNormal;
        varying vec3 vNormal;
        varying vec3 vWorldPos;
        void main() {
            gl_Position = uMVPMatrix * aPosition;
            vWorldPos = (uModelMatrix * aPosition).xyz;
            vNormal = normalize((uModelMatrix * vec4(aNormal, 0.0)).xyz);
        }
    """

    // Overcooked-inspired stylized studio shader:
    // Warm sunlit key, cool themed chasm/sky bounce, grounded contact AO, glossy clay specular & rim light
    const val FRAGMENT_SHADER = """
        precision mediump float;
        uniform vec4 uColor;
        uniform float uEmissive;
        uniform vec3 uBounceColor;
        uniform float uSpecStrength;
        varying vec3 vNormal;
        varying vec3 vWorldPos;
        void main() {
            vec3 norm = normalize(vNormal);
            vec3 sunDir = normalize(vec3(0.42, 0.85, 0.44));
            vec3 fillDir = normalize(vec3(-0.62, 0.38, -0.45));

            float ndl = dot(norm, sunDir);
            float wrap = ndl * 0.5 + 0.5;
            float keyLight = smoothstep(0.16, 0.74, wrap) * 0.48 + max(ndl, 0.0) * 0.24;
            float fillLight = max(dot(norm, fillDir), 0.0) * 0.22;

            float hemiMix = norm.y * 0.5 + 0.5;
            vec3 hemi = mix(uBounceColor * 0.62, vec3(0.84, 0.86, 0.92), hemiMix);

            // Subtle floor contact grounding
            float groundAO = mix(0.86, 1.0, smoothstep(-0.20, 0.40, vWorldPos.y));

            vec3 viewDir = normalize(vec3(7.0, 12.2, 13.5) - vWorldPos);
            vec3 halfDir = normalize(sunDir + viewDir);
            float ndh = max(dot(norm, halfDir), 0.0);
            float spec = smoothstep(0.76, 0.96, ndh) * uSpecStrength;
            float rim = pow(1.0 - max(dot(norm, viewDir), 0.0), 2.8) * 0.16;

            vec3 warmKey = vec3(1.0, 0.96, 0.88) * keyLight;
            vec3 coolFill = mix(vec3(0.85, 0.90, 1.0), uBounceColor, 0.45) * fillLight;

            vec3 lit = uColor.rgb * (hemi * 0.76 + warmKey + coolFill + uEmissive) * groundAO
                     + vec3(1.0, 0.97, 0.91) * spec
                     + mix(vec3(1.0, 0.96, 0.90), uBounceColor, 0.5) * rim;
            gl_FragColor = vec4(clamp(lit, 0.0, 1.0), uColor.a);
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

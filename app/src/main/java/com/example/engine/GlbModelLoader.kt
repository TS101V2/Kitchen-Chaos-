package com.example.engine

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import org.json.JSONObject
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.max
import kotlin.math.min

data class GlbMaterialData(
    val name: String,
    val baseColor: FloatArray,
    val metallic: Float,
    val roughness: Float,
    val emissive: FloatArray,
    val texturePngBytes: ByteArray?
)

data class GlbBounds(
    val minX: Float,
    val minY: Float,
    val minZ: Float,
    val maxX: Float,
    val maxY: Float,
    val maxZ: Float
) {
    val width: Float get() = maxX - minX
    val height: Float get() = maxY - minY
    val depth: Float get() = maxZ - minZ
}

data class GlbPartData(
    val name: String,
    val materialIndex: Int,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: ShortArray
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3
}

data class GlbModelData(
    val name: String,
    val parts: List<GlbPartData>,
    val materials: List<GlbMaterialData>,
    val bounds: GlbBounds
) {
    val totalTriangles: Int get() = parts.sumOf { it.triangleCount }
    val totalVertices: Int get() = parts.sumOf { it.vertexCount }
}

/**
 * Pure Kotlin binary glTF 2.0 (.glb) parser.
 * Intentionally decoupled from GLES20 so every asset in assets/models/ can be strictly verified on JVM.
 */
object GlbParser {
    private const val GLB_MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A // "JSON"
    private const val CHUNK_BIN = 0x004E4942  // "BIN\0"

    private const val COMPONENT_UNSIGNED_BYTE = 5121
    private const val COMPONENT_UNSIGNED_SHORT = 5123
    private const val COMPONENT_UNSIGNED_INT = 5125
    private const val COMPONENT_FLOAT = 5126

    fun parse(stream: InputStream, name: String): GlbModelData {
        val bytes = stream.use { it.readBytes() }
        return parse(bytes, name)
    }

    fun parse(bytes: ByteArray, name: String): GlbModelData {
        require(bytes.size >= 20) { "GLB '$name' truncated (${bytes.size} bytes)" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        val magic = buf.int
        val version = buf.int
        val declaredLength = buf.int
        require(magic == GLB_MAGIC) { "Invalid GLB magic 0x${magic.toString(16)} in '$name'" }
        require(version == 2) { "Unsupported glTF version $version in '$name'" }
        require(declaredLength <= bytes.size) { "GLB '$name' header length $declaredLength > actual ${bytes.size}" }

        var jsonBytes: ByteArray? = null
        var binBytes: ByteArray? = null

        while (buf.position() + 8 <= declaredLength) {
            val chunkLen = buf.int
            val chunkType = buf.int
            require(chunkLen >= 0 && buf.position() + chunkLen <= bytes.size) {
                "Invalid chunk length $chunkLen in '$name'"
            }
            val chunkData = ByteArray(chunkLen)
            buf.get(chunkData)
            when (chunkType) {
                CHUNK_JSON -> if (jsonBytes == null) jsonBytes = chunkData
                CHUNK_BIN -> if (binBytes == null) binBytes = chunkData
            }
        }

        val jsonStr = String(requireNotNull(jsonBytes) { "Missing JSON chunk in '$name'" }, Charsets.UTF_8)
        val bin = requireNotNull(binBytes) { "Missing BIN chunk in '$name'" }
        val root = JSONObject(jsonStr)

        val bufferViews = root.getJSONArray("bufferViews")
        val accessors = root.getJSONArray("accessors")
        val imagesArr = root.optJSONArray("images")
        val texturesArr = root.optJSONArray("textures")
        val materialsArr = root.optJSONArray("materials")
        val meshesArr = root.getJSONArray("meshes")

        fun sliceBufferView(bvIndex: Int): ByteArray {
            val bv = bufferViews.getJSONObject(bvIndex)
            val offset = bv.optInt("byteOffset", 0)
            val length = bv.getInt("byteLength")
            return bin.copyOfRange(offset, offset + length)
        }

        fun readAccessorFloats(accIndex: Int, components: Int): FloatArray {
            val acc = accessors.getJSONObject(accIndex)
            require(acc.getInt("componentType") == COMPONENT_FLOAT) {
                "Expected FLOAT accessor at $accIndex in '$name'"
            }
            val count = acc.getInt("count")
            val accOffset = acc.optInt("byteOffset", 0)
            val bvIndex = acc.getInt("bufferView")
            val bv = bufferViews.getJSONObject(bvIndex)
            val bvOffset = bv.optInt("byteOffset", 0)
            val stride = bv.optInt("byteStride", components * 4).coerceAtLeast(components * 4)

            val out = FloatArray(count * components)
            val bb = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until count) {
                val base = bvOffset + accOffset + i * stride
                for (c in 0 until components) {
                    out[i * components + c] = bb.getFloat(base + c * 4)
                }
            }
            return out
        }

        fun readAccessorIndices(accIndex: Int): ShortArray {
            val acc = accessors.getJSONObject(accIndex)
            val count = acc.getInt("count")
            val compType = acc.getInt("componentType")
            val accOffset = acc.optInt("byteOffset", 0)
            val bvIndex = acc.getInt("bufferView")
            val bv = bufferViews.getJSONObject(bvIndex)
            val bvOffset = bv.optInt("byteOffset", 0)

            val bb = ByteBuffer.wrap(bin).order(ByteOrder.LITTLE_ENDIAN)
            val out = ShortArray(count)
            val base = bvOffset + accOffset
            when (compType) {
                COMPONENT_UNSIGNED_SHORT -> {
                    for (i in 0 until count) {
                        out[i] = bb.getShort(base + i * 2)
                    }
                }
                COMPONENT_UNSIGNED_BYTE -> {
                    for (i in 0 until count) {
                        out[i] = (bb.get(base + i).toInt() and 0xFF).toShort()
                    }
                }
                COMPONENT_UNSIGNED_INT -> {
                    for (i in 0 until count) {
                        val v = bb.getInt(base + i * 4)
                        require(v in 0..65534) { "Index $v overflows ES2 UNSIGNED_SHORT in '$name'" }
                        out[i] = v.toShort()
                    }
                }
                else -> error("Unsupported index componentType $compType in '$name'")
            }
            return out
        }

        val parsedMaterials = mutableListOf<GlbMaterialData>()
        if (materialsArr != null) {
            for (m in 0 until materialsArr.length()) {
                val matObj = materialsArr.getJSONObject(m)
                val pbr = matObj.optJSONObject("pbrMetallicRoughness")
                val baseArr = pbr?.optJSONArray("baseColorFactor")
                val baseColor = if (baseArr != null && baseArr.length() >= 4) {
                    floatArrayOf(
                        baseArr.getDouble(0).toFloat(),
                        baseArr.getDouble(1).toFloat(),
                        baseArr.getDouble(2).toFloat(),
                        baseArr.getDouble(3).toFloat()
                    )
                } else {
                    floatArrayOf(1f, 1f, 1f, 1f)
                }
                val metallic = pbr?.optDouble("metallicFactor", 0.0)?.toFloat() ?: 0f
                val roughness = pbr?.optDouble("roughnessFactor", 0.55)?.toFloat() ?: 0.55f

                val emArr = matObj.optJSONArray("emissiveFactor")
                val emissive = if (emArr != null && emArr.length() >= 3) {
                    floatArrayOf(
                        emArr.getDouble(0).toFloat(),
                        emArr.getDouble(1).toFloat(),
                        emArr.getDouble(2).toFloat()
                    )
                } else {
                    floatArrayOf(0f, 0f, 0f)
                }

                var texBytes: ByteArray? = null
                val texInfo = pbr?.optJSONObject("baseColorTexture")
                if (texInfo != null && texturesArr != null && imagesArr != null) {
                    val texIdx = texInfo.getInt("index")
                    val srcIdx = texturesArr.getJSONObject(texIdx).getInt("source")
                    val imgObj = imagesArr.getJSONObject(srcIdx)
                    if (imgObj.has("bufferView")) {
                        texBytes = sliceBufferView(imgObj.getInt("bufferView"))
                    }
                }

                parsedMaterials.add(
                    GlbMaterialData(
                        name = matObj.optString("name", "Mat_$m"),
                        baseColor = baseColor,
                        metallic = metallic,
                        roughness = roughness,
                        emissive = emissive,
                        texturePngBytes = texBytes
                    )
                )
            }
        }
        if (parsedMaterials.isEmpty()) {
            parsedMaterials.add(
                GlbMaterialData(
                    name = "Default",
                    baseColor = floatArrayOf(1f, 1f, 1f, 1f),
                    metallic = 0f,
                    roughness = 0.55f,
                    emissive = floatArrayOf(0f, 0f, 0f),
                    texturePngBytes = null
                )
            )
        }

        val parsedParts = mutableListOf<GlbPartData>()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        for (i in 0 until meshesArr.length()) {
            val meshObj = meshesArr.getJSONObject(i)
            val meshName = meshObj.optString("name", "Mesh_$i")
            val prims = meshObj.getJSONArray("primitives")
            for (p in 0 until prims.length()) {
                val prim = prims.getJSONObject(p)
                val attrs = prim.getJSONObject("attributes")
                val positions = readAccessorFloats(attrs.getInt("POSITION"), 3)
                val vertCount = positions.size / 3
                val normals = if (attrs.has("NORMAL")) {
                    readAccessorFloats(attrs.getInt("NORMAL"), 3)
                } else {
                    FloatArray(vertCount * 3).also { arr ->
                        for (v in 0 until vertCount) arr[v * 3 + 1] = 1f
                    }
                }
                val uvs = if (attrs.has("TEXCOORD_0")) {
                    readAccessorFloats(attrs.getInt("TEXCOORD_0"), 2)
                } else {
                    FloatArray(vertCount * 2)
                }
                val indices = if (prim.has("indices")) {
                    readAccessorIndices(prim.getInt("indices"))
                } else {
                    ShortArray(vertCount) { it.toShort() }
                }

                for (v in 0 until vertCount) {
                    val x = positions[v * 3]
                    val y = positions[v * 3 + 1]
                    val z = positions[v * 3 + 2]
                    minX = min(minX, x)
                    minY = min(minY, y)
                    minZ = min(minZ, z)
                    maxX = max(maxX, x)
                    maxY = max(maxY, y)
                    maxZ = max(maxZ, z)
                }

                val partName = if (prims.length() == 1) meshName else "${meshName}_$p"
                parsedParts.add(
                    GlbPartData(
                        name = partName,
                        materialIndex = prim.optInt("material", 0).coerceIn(0, parsedMaterials.lastIndex),
                        positions = positions,
                        normals = normals,
                        uvs = uvs,
                        indices = indices
                    )
                )
            }
        }

        val bounds = if (parsedParts.isEmpty()) {
            GlbBounds(0f, 0f, 0f, 0f, 0f, 0f)
        } else {
            GlbBounds(minX, minY, minZ, maxX, maxY, maxZ)
        }

        return GlbModelData(
            name = name,
            parts = parsedParts,
            materials = parsedMaterials,
            bounds = bounds
        )
    }
}

class GlbGpuMaterial(
    val name: String,
    val baseColor: FloatArray,
    val metallic: Float,
    val roughness: Float,
    val emissive: FloatArray,
    val textureId: Int
)

class GlbGpuPart(
    val name: String,
    val materialIndex: Int,
    val indexCount: Int,
    private val posVbo: Int,
    private val normVbo: Int,
    private val uvVbo: Int,
    private val idxVbo: Int,
    private val posFallback: FloatBuffer,
    private val normFallback: FloatBuffer,
    private val uvFallback: FloatBuffer,
    private val idxFallback: ShortBuffer
) {
    fun draw(posHandle: Int, normHandle: Int, uvHandle: Int) {
        if (posVbo != 0 && normVbo != 0 && uvVbo != 0 && idxVbo != 0) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posVbo)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 12, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, normVbo)
            GLES20.glEnableVertexAttribArray(normHandle)
            GLES20.glVertexAttribPointer(normHandle, 3, GLES20.GL_FLOAT, false, 12, 0)

            if (uvHandle >= 0) {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, uvVbo)
                GLES20.glEnableVertexAttribArray(uvHandle)
                GLES20.glVertexAttribPointer(uvHandle, 2, GLES20.GL_FLOAT, false, 8, 0)
            }

            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, idxVbo)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
        } else {
            posFallback.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 3, GLES20.GL_FLOAT, false, 12, posFallback)

            normFallback.position(0)
            GLES20.glEnableVertexAttribArray(normHandle)
            GLES20.glVertexAttribPointer(normHandle, 3, GLES20.GL_FLOAT, false, 12, normFallback)

            if (uvHandle >= 0) {
                uvFallback.position(0)
                GLES20.glEnableVertexAttribArray(uvHandle)
                GLES20.glVertexAttribPointer(uvHandle, 2, GLES20.GL_FLOAT, false, 8, uvFallback)
            }

            idxFallback.position(0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, idxFallback)
        }
    }

    fun release() {
        val buffers = intArrayOf(posVbo, normVbo, uvVbo, idxVbo).filter { it != 0 }.toIntArray()
        if (buffers.isNotEmpty()) {
            GLES20.glDeleteBuffers(buffers.size, buffers, 0)
        }
    }
}

class GlbGpuModel(
    val name: String,
    val parts: List<GlbGpuPart>,
    val materials: List<GlbGpuMaterial>,
    val bounds: GlbBounds
) {
    fun release() {
        parts.forEach { it.release() }
        val texIds = materials.map { it.textureId }.filter { it != 0 }.toIntArray()
        if (texIds.isNotEmpty()) {
            GLES20.glDeleteTextures(texIds.size, texIds, 0)
        }
    }
}

object GlbGpuUploader {
    fun upload(data: GlbModelData): GlbGpuModel {
        val gpuMaterials = data.materials.map { mat ->
            val texId = mat.texturePngBytes?.let { uploadPngTexture(it) } ?: 0
            GlbGpuMaterial(
                name = mat.name,
                baseColor = mat.baseColor,
                metallic = mat.metallic,
                roughness = mat.roughness,
                emissive = mat.emissive,
                textureId = texId
            )
        }

        val gpuParts = data.parts.map { part ->
            val posBuf = toDirectFloatBuffer(part.positions)
            val normBuf = toDirectFloatBuffer(part.normals)
            val uvBuf = toDirectFloatBuffer(part.uvs)
            val idxBuf = toDirectShortBuffer(part.indices)

            val vboIds = IntArray(4)
            GLES20.glGenBuffers(4, vboIds, 0)

            if (vboIds[0] != 0) {
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboIds[0])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, part.positions.size * 4, posBuf, GLES20.GL_STATIC_DRAW)

                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboIds[1])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, part.normals.size * 4, normBuf, GLES20.GL_STATIC_DRAW)

                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboIds[2])
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, part.uvs.size * 4, uvBuf, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, vboIds[3])
                GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, part.indices.size * 2, idxBuf, GLES20.GL_STATIC_DRAW)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            }

            GlbGpuPart(
                name = part.name,
                materialIndex = part.materialIndex,
                indexCount = part.indices.size,
                posVbo = vboIds[0],
                normVbo = vboIds[1],
                uvVbo = vboIds[2],
                idxVbo = vboIds[3],
                posFallback = posBuf,
                normFallback = normBuf,
                uvFallback = uvBuf,
                idxFallback = idxBuf
            )
        }

        return GlbGpuModel(
            name = data.name,
            parts = gpuParts,
            materials = gpuMaterials,
            bounds = data.bounds
        )
    }

    private fun uploadPngTexture(pngBytes: ByteArray): Int {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val bmp = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts) ?: return 0
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        if (texId != 0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        }
        bmp.recycle()
        return texId
    }

    private fun toDirectFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    private fun toDirectShortBuffer(data: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(data.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(data)
                position(0)
            }
}

/**
 * Loads and manages the bundled Overcooked-style .glb runtime assets per OpenGL context.
 */
class GlbModelLibrary {
    private val models = mutableMapOf<String, GlbGpuModel>()

    var chefPlayable: GlbGpuModel? = null; private set
    var stationCounter: GlbGpuModel? = null; private set
    var stationStove: GlbGpuModel? = null; private set
    var stationServing: GlbGpuModel? = null; private set
    var utensilPlate: GlbGpuModel? = null; private set
    var utensilPot: GlbGpuModel? = null; private set
    var utensilPan: GlbGpuModel? = null; private set

    var ingTomatoWhole: GlbGpuModel? = null; private set
    var ingTomatoSliced: GlbGpuModel? = null; private set
    var ingLettuceWhole: GlbGpuModel? = null; private set
    var ingOnionWhole: GlbGpuModel? = null; private set
    var ingMushroomWhole: GlbGpuModel? = null; private set
    var ingCheeseWedge: GlbGpuModel? = null; private set
    var ingFishFillet: GlbGpuModel? = null; private set
    var ingShrimpCooked: GlbGpuModel? = null; private set
    var ingPattyCooked: GlbGpuModel? = null; private set

    fun loadAll(assets: AssetManager?) {
        if (assets == null) return
        release()
        chefPlayable = loadOne(assets, "models/chef_playable.glb")
        stationCounter = loadOne(assets, "models/station_counter.glb")
        stationStove = loadOne(assets, "models/station_stove.glb")
        stationServing = loadOne(assets, "models/station_serving_counter.glb")
        utensilPlate = loadOne(assets, "models/utensil_plate_clean.glb")
        utensilPot = loadOne(assets, "models/utensil_cooking_pot.glb")
        utensilPan = loadOne(assets, "models/utensil_frying_pan.glb")

        ingTomatoWhole = loadOne(assets, "models/ing_tomato_whole.glb")
        ingTomatoSliced = loadOne(assets, "models/ing_tomato_sliced.glb")
        ingLettuceWhole = loadOne(assets, "models/ing_lettuce_whole.glb")
        ingOnionWhole = loadOne(assets, "models/ing_onion_whole.glb")
        ingMushroomWhole = loadOne(assets, "models/ing_mushroom_whole.glb")
        ingCheeseWedge = loadOne(assets, "models/ing_cheese_wedge.glb")
        ingFishFillet = loadOne(assets, "models/ing_fish_fillet.glb")
        ingShrimpCooked = loadOne(assets, "models/ing_shrimp_cooked.glb")
        ingPattyCooked = loadOne(assets, "models/ing_patty_cooked.glb")
    }

    private fun loadOne(assets: AssetManager, path: String): GlbGpuModel? {
        return try {
            val parsed = assets.open(path).use { GlbParser.parse(it, path) }
            GlbGpuUploader.upload(parsed).also { models[path] = it }
        } catch (t: Throwable) {
            Log.w("GlbModelLibrary", "Failed loading GLB '$path': ${t.message}")
            null
        }
    }

    private var currentTextureDetail: Int = -1

    fun applyTextureDetail(detail: Int) {
        val clamped = detail.coerceIn(0, 2)
        if (clamped == currentTextureDetail) return
        currentTextureDetail = clamped
        val minFilter = when (clamped) {
            0 -> GLES20.GL_LINEAR
            1 -> GLES20.GL_LINEAR_MIPMAP_NEAREST
            else -> GLES20.GL_LINEAR_MIPMAP_LINEAR
        }
        val magFilter = if (clamped == 0) GLES20.GL_NEAREST else GLES20.GL_LINEAR
        for (model in models.values) {
            for (mat in model.materials) {
                if (mat.textureId != 0) {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mat.textureId)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, minFilter)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, magFilter)
                }
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun release() {
        currentTextureDetail = -1
        models.values.forEach { it.release() }
        models.clear()
        chefPlayable = null
        stationCounter = null
        stationStove = null
        stationServing = null
        utensilPlate = null
        utensilPot = null
        utensilPan = null
        ingTomatoWhole = null
        ingTomatoSliced = null
        ingLettuceWhole = null
        ingOnionWhole = null
        ingMushroomWhole = null
        ingCheeseWedge = null
        ingFishFillet = null
        ingShrimpCooked = null
        ingPattyCooked = null
    }
}

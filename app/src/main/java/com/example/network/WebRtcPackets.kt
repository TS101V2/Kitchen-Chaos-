package com.example.network

import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

sealed interface WebRtcPacket {
    val type: String

    companion object {
        const val MAX_PACKET_BYTES = 65536
    }
}

@Keep
data class PlayerInputPacket(
    val userId: String,
    val seq: Long,
    val joyX: Float,
    val joyY: Float,
    val chopping: Boolean,
    val dashing: Boolean,
    val facingYaw: Float,
    val dt: Float = 0.016f,
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("uid", userId)
        o.put("seq", seq)
        o.put("jx", (joyX.coerceIn(-1f, 1f) * 1000f).toInt())
        o.put("jy", (joyY.coerceIn(-1f, 1f) * 1000f).toInt())
        o.put("ch", chopping)
        o.put("da", dashing)
        o.put("yaw", (facingYaw * 1000f).toInt())
        o.put("dt", (dt.coerceIn(0.001f, 0.1f) * 1000f).toInt())
        o.put("ts", timestamp)
        return o.toString()
    }

    companion object {
        const val TYPE = "input"

        fun fromJson(json: JSONObject): PlayerInputPacket? {
            return try {
                val uid = json.getString("uid")
                if (uid.isBlank()) return null
                PlayerInputPacket(
                    userId = uid,
                    seq = json.getLong("seq"),
                    joyX = (json.getInt("jx") / 1000f).coerceIn(-1f, 1f),
                    joyY = (json.getInt("jy") / 1000f).coerceIn(-1f, 1f),
                    chopping = json.optBoolean("ch", false),
                    dashing = json.optBoolean("da", false),
                    facingYaw = json.getInt("yaw") / 1000f,
                    dt = (json.optInt("dt", 16) / 1000f).coerceIn(0.001f, 0.1f),
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

@Keep
data class PlayerActionPacket(
    val userId: String,
    val seq: Long,
    val actionType: String, // "interact", "throw", "dash"
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("uid", userId)
        o.put("seq", seq)
        o.put("act", actionType)
        o.put("ts", timestamp)
        return o.toString()
    }

    companion object {
        const val TYPE = "action"

        fun fromJson(json: JSONObject): PlayerActionPacket? {
            return try {
                val uid = json.getString("uid")
                val act = json.getString("act")
                if (uid.isBlank() || act.isBlank()) return null
                PlayerActionPacket(
                    userId = uid,
                    seq = json.getLong("seq"),
                    actionType = act,
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

@Keep
data class ChefSnapshot(
    val id: String,
    val x: Float,
    val z: Float,
    val facingYaw: Float,
    val dashing: Boolean,
    val chopping: Boolean,
    val holdingItem: String,
    val name: String = "",
    val skinId: String = "classic_toque",
    val outfitId: String = "classic_apron",
    val trailId: String = "trail_flour",
    val colorIndex: Int = 0,
    val vx: Float = 0f,
    val vz: Float = 0f,
    val respawnTimer: Float = 0f,
    val knockVx: Float = 0f,
    val knockVz: Float = 0f,
    val lastInputSeq: Long = 0L
)

@Keep
data class FloorItemSnapshot(
    val id: Int,
    val x: Float,
    val z: Float,
    val rotY: Float,
    val item: String
)

@Keep
data class ProjectileSnapshot(
    val x: Float,
    val y: Float,
    val z: Float,
    val vx: Float,
    val vy: Float,
    val vz: Float,
    val item: String
)

@Keep
data class WorldSnapshotPacket(
    val tick: Long,
    val remainingSec: Float,
    val score: Int,
    val combo: Int,
    val ordersServed: Int,
    val ordersFailed: Int,
    val prepTimerPaused: Boolean,
    val shiftEnded: Boolean,
    val chefs: List<ChefSnapshot>,
    val orders: List<Map<String, Any>>,
    val stations: List<Map<String, Any>>,
    val processedSeqs: Map<String, Long>,
    val timestamp: Long = System.currentTimeMillis(),
    val peakCombo: Int = 0,
    val speedTipsEarned: Int = 0,
    val dishesBurnt: Int = 0,
    val bridgeOpen: Boolean = true,
    val flameJetState: Int = 0,
    val tipFlashText: String? = null,
    val floorItems: List<FloorItemSnapshot> = emptyList(),
    val projectiles: List<ProjectileSnapshot> = emptyList()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("tk", tick)
        o.put("sec", (remainingSec * 10f).toInt())
        o.put("sc", score)
        o.put("cb", combo)
        o.put("pc", peakCombo)
        o.put("st", speedTipsEarned)
        o.put("db", dishesBurnt)
        o.put("os", ordersServed)
        o.put("of", ordersFailed)
        o.put("pp", prepTimerPaused)
        o.put("se", shiftEnded)
        o.put("bo", bridgeOpen)
        o.put("fj", flameJetState)
        if (!tipFlashText.isNullOrBlank()) {
            o.put("tf", tipFlashText)
        }
        o.put("ts", timestamp)

        val chefsArr = JSONArray()
        for (c in chefs) {
            val co = JSONObject()
            co.put("id", c.id)
            co.put("nm", c.name)
            co.put("sk", c.skinId)
            co.put("of", c.outfitId)
            co.put("tr", c.trailId)
            co.put("ci", c.colorIndex)
            co.put("x", (c.x * 1000f).toInt())
            co.put("z", (c.z * 1000f).toInt())
            co.put("vx", (c.vx * 1000f).toInt())
            co.put("vz", (c.vz * 1000f).toInt())
            co.put("y", (c.facingYaw * 1000f).toInt())
            co.put("d", c.dashing)
            co.put("c", c.chopping)
            co.put("rt", (c.respawnTimer * 100f).toInt())
            co.put("kx", (c.knockVx * 100f).toInt())
            co.put("kz", (c.knockVz * 100f).toInt())
            co.put("h", c.holdingItem)
            co.put("ls", c.lastInputSeq)
            chefsArr.put(co)
        }
        o.put("chefs", chefsArr)

        val ordersArr = JSONArray()
        for (ord in orders) {
            val oo = JSONObject()
            ord.forEach { (k, v) -> oo.put(k, v) }
            ordersArr.put(oo)
        }
        o.put("orders", ordersArr)

        val stationsArr = JSONArray()
        for (st in stations) {
            val so = JSONObject()
            st.forEach { (k, v) -> so.put(k, v) }
            stationsArr.put(so)
        }
        o.put("stations", stationsArr)

        val floorArr = JSONArray()
        for (fi in floorItems) {
            val fo = JSONObject()
            fo.put("id", fi.id)
            fo.put("x", (fi.x * 1000f).toInt())
            fo.put("z", (fi.z * 1000f).toInt())
            fo.put("ry", (fi.rotY * 10f).toInt())
            fo.put("it", fi.item)
            floorArr.put(fo)
        }
        o.put("floors", floorArr)

        val projArr = JSONArray()
        for (p in projectiles) {
            val po = JSONObject()
            po.put("x", (p.x * 1000f).toInt())
            po.put("y", (p.y * 1000f).toInt())
            po.put("z", (p.z * 1000f).toInt())
            po.put("vx", (p.vx * 100f).toInt())
            po.put("vy", (p.vy * 100f).toInt())
            po.put("vz", (p.vz * 100f).toInt())
            po.put("it", p.item)
            projArr.put(po)
        }
        o.put("projs", projArr)

        val seqsObj = JSONObject()
        processedSeqs.forEach { (k, v) -> seqsObj.put(k, v) }
        o.put("seqs", seqsObj)

        return o.toString()
    }

    companion object {
        const val TYPE = "snap"

        fun fromJson(json: JSONObject): WorldSnapshotPacket? {
            return try {
                val chefsArr = json.optJSONArray("chefs") ?: JSONArray()
                val chefsList = mutableListOf<ChefSnapshot>()
                for (i in 0 until chefsArr.length()) {
                    val co = chefsArr.getJSONObject(i)
                    chefsList.add(
                        ChefSnapshot(
                            id = co.getString("id"),
                            x = co.getInt("x") / 1000f,
                            z = co.getInt("z") / 1000f,
                            facingYaw = co.getInt("y") / 1000f,
                            dashing = co.optBoolean("d", false),
                            chopping = co.optBoolean("c", false),
                            holdingItem = co.optString("h", ""),
                            name = co.optString("nm", ""),
                            skinId = co.optString("sk", "classic_toque"),
                            outfitId = co.optString("of", "classic_apron"),
                            trailId = co.optString("tr", "trail_flour"),
                            colorIndex = co.optInt("ci", i),
                            vx = co.optInt("vx", 0) / 1000f,
                            vz = co.optInt("vz", 0) / 1000f,
                            respawnTimer = co.optInt("rt", 0) / 100f,
                            knockVx = co.optInt("kx", 0) / 100f,
                            knockVz = co.optInt("kz", 0) / 100f,
                            lastInputSeq = co.optLong("ls", 0L)
                        )
                    )
                }

                val ordersArr = json.optJSONArray("orders") ?: JSONArray()
                val ordersList = mutableListOf<Map<String, Any>>()
                for (i in 0 until ordersArr.length()) {
                    val oo = ordersArr.getJSONObject(i)
                    val map = mutableMapOf<String, Any>()
                    val keys = oo.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = oo.get(k)
                    }
                    ordersList.add(map)
                }

                val stationsArr = json.optJSONArray("stations") ?: JSONArray()
                val stationsList = mutableListOf<Map<String, Any>>()
                for (i in 0 until stationsArr.length()) {
                    val so = stationsArr.getJSONObject(i)
                    val map = mutableMapOf<String, Any>()
                    val keys = so.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = so.get(k)
                    }
                    stationsList.add(map)
                }

                val floorArr = json.optJSONArray("floors") ?: JSONArray()
                val floorList = mutableListOf<FloorItemSnapshot>()
                for (i in 0 until floorArr.length()) {
                    val fo = floorArr.getJSONObject(i)
                    floorList.add(
                        FloorItemSnapshot(
                            id = fo.optInt("id", i + 1),
                            x = fo.optInt("x", 0) / 1000f,
                            z = fo.optInt("z", 0) / 1000f,
                            rotY = fo.optInt("ry", 0) / 10f,
                            item = fo.optString("it", "")
                        )
                    )
                }

                val projArr = json.optJSONArray("projs") ?: JSONArray()
                val projList = mutableListOf<ProjectileSnapshot>()
                for (i in 0 until projArr.length()) {
                    val po = projArr.getJSONObject(i)
                    projList.add(
                        ProjectileSnapshot(
                            x = po.optInt("x", 0) / 1000f,
                            y = po.optInt("y", 0) / 1000f,
                            z = po.optInt("z", 0) / 1000f,
                            vx = po.optInt("vx", 0) / 100f,
                            vy = po.optInt("vy", 0) / 100f,
                            vz = po.optInt("vz", 0) / 100f,
                            item = po.optString("it", "")
                        )
                    )
                }

                val seqsObj = json.optJSONObject("seqs")
                val seqsMap = mutableMapOf<String, Long>()
                if (seqsObj != null) {
                    val keys = seqsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        seqsMap[k] = seqsObj.getLong(k)
                    }
                }

                WorldSnapshotPacket(
                    tick = json.getLong("tk"),
                    remainingSec = json.getInt("sec") / 10f,
                    score = json.getInt("sc"),
                    combo = json.getInt("cb"),
                    ordersServed = json.getInt("os"),
                    ordersFailed = json.getInt("of"),
                    prepTimerPaused = json.optBoolean("pp", false),
                    shiftEnded = json.optBoolean("se", false),
                    chefs = chefsList,
                    orders = ordersList,
                    stations = stationsList,
                    processedSeqs = seqsMap,
                    timestamp = json.optLong("ts", System.currentTimeMillis()),
                    peakCombo = json.optInt("pc", 0),
                    speedTipsEarned = json.optInt("st", 0),
                    dishesBurnt = json.optInt("db", 0),
                    bridgeOpen = json.optBoolean("bo", true),
                    flameJetState = json.optInt("fj", 0),
                    tipFlashText = json.optString("tf", "").ifBlank { null },
                    floorItems = floorList,
                    projectiles = projList
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

@Keep
data class ReliableGameEventPacket(
    val eventSeq: Long,
    val kind: String,
    val payload: String = "",
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("es", eventSeq)
        o.put("k", kind)
        if (payload.isNotEmpty()) o.put("p", payload)
        o.put("ts", timestamp)
        return o.toString()
    }

    companion object {
        const val TYPE = "evt"

        const val KIND_MATCH_START = "match_start"
        const val KIND_RETURN_LOBBY = "return_lobby"
        const val KIND_ORDER_SPAWNED = "order_spawned"
        const val KIND_ORDER_SERVED = "order_served"
        const val KIND_ORDER_EXPIRED = "order_expired"
        const val KIND_SHIFT_ENDED = "shift_ended"
        const val KIND_SFX = "sfx"

        fun fromJson(json: JSONObject): ReliableGameEventPacket? {
            return try {
                val kind = json.getString("k")
                if (kind.isBlank()) return null
                ReliableGameEventPacket(
                    eventSeq = json.getLong("es"),
                    kind = kind,
                    payload = json.optString("p", ""),
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

@Keep
data class VoiceFramePacket(
    val userId: String,
    val displayName: String,
    val sessionId: Long,
    val seq: Long,
    val speaking: Boolean,
    val audioLevel: Float,
    val audioData: String,
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("uid", userId)
        o.put("nm", displayName.take(40))
        o.put("sid", sessionId)
        o.put("seq", seq)
        o.put("sp", speaking)
        o.put("lvl", (audioLevel.coerceIn(0f, 1f) * 1000f).toInt())
        o.put("pcm", audioData.take(12000))
        o.put("ts", timestamp)
        return o.toString()
    }

    companion object {
        const val TYPE = "voice"

        fun fromJson(json: JSONObject): VoiceFramePacket? {
            return try {
                val uid = json.getString("uid")
                if (uid.isBlank()) return null
                VoiceFramePacket(
                    userId = uid,
                    displayName = json.optString("nm", "Chef"),
                    sessionId = json.optLong("sid", 0L),
                    seq = json.getLong("seq"),
                    speaking = json.optBoolean("sp", false),
                    audioLevel = (json.optInt("lvl", 0) / 1000f).coerceIn(0f, 1f),
                    audioData = json.optString("pcm", ""),
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

@Keep
data class PingPongPacket(
    val isPong: Boolean,
    val seq: Long,
    val clientTimestamp: Long,
    val hostTimestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = if (isPong) TYPE_PONG else TYPE_PING

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", type)
        o.put("seq", seq)
        o.put("cts", clientTimestamp)
        o.put("hts", hostTimestamp)
        return o.toString()
    }

    companion object {
        const val TYPE_PING = "ping"
        const val TYPE_PONG = "pong"

        fun fromJson(json: JSONObject): PingPongPacket? {
            return try {
                val t = json.getString("t")
                PingPongPacket(
                    isPong = t == TYPE_PONG,
                    seq = json.getLong("seq"),
                    clientTimestamp = json.getLong("cts"),
                    hostTimestamp = json.optLong("hts", 0L)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

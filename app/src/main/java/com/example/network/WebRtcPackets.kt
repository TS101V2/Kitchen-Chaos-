package com.example.network

import androidx.annotation.Keep
import org.json.JSONArray
import org.json.JSONObject

sealed interface WebRtcPacket {
    val type: String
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
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("uid", userId)
        o.put("seq", seq)
        o.put("jx", (joyX * 1000f).toInt())
        o.put("jy", (joyY * 1000f).toInt())
        o.put("ch", chopping)
        o.put("da", dashing)
        o.put("yaw", (facingYaw * 1000f).toInt())
        o.put("ts", timestamp)
        return o.toString()
    }

    companion object {
        const val TYPE = "input"

        fun fromJson(json: JSONObject): PlayerInputPacket? {
            return try {
                PlayerInputPacket(
                    userId = json.getString("uid"),
                    seq = json.getLong("seq"),
                    joyX = json.getInt("jx") / 1000f,
                    joyY = json.getInt("jy") / 1000f,
                    chopping = json.optBoolean("ch", false),
                    dashing = json.optBoolean("da", false),
                    facingYaw = json.getInt("yaw") / 1000f,
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (e: Exception) {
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
                PlayerActionPacket(
                    userId = json.getString("uid"),
                    seq = json.getLong("seq"),
                    actionType = json.getString("act"),
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (e: Exception) {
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
    val holdingItem: String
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
    val timestamp: Long = System.currentTimeMillis()
) : WebRtcPacket {
    override val type: String = TYPE

    fun toJson(): String {
        val o = JSONObject()
        o.put("t", TYPE)
        o.put("tk", tick)
        o.put("sec", (remainingSec * 10f).toInt())
        o.put("sc", score)
        o.put("cb", combo)
        o.put("os", ordersServed)
        o.put("of", ordersFailed)
        o.put("pp", prepTimerPaused)
        o.put("se", shiftEnded)
        o.put("ts", timestamp)

        val chefsArr = JSONArray()
        for (c in chefs) {
            val co = JSONObject()
            co.put("id", c.id)
            co.put("x", (c.x * 1000f).toInt())
            co.put("z", (c.z * 1000f).toInt())
            co.put("y", (c.facingYaw * 1000f).toInt())
            co.put("d", c.dashing)
            co.put("c", c.chopping)
            co.put("h", c.holdingItem)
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
                            holdingItem = co.optString("h", "")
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
                    timestamp = json.optLong("ts", System.currentTimeMillis())
                )
            } catch (e: Exception) {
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
            } catch (e: Exception) {
                null
            }
        }
    }
}

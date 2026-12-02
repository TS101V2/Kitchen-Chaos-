package com.example.network

import android.util.Log
import com.example.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object RelayConfigParser {
    fun resolveRelayUrl(raw: String = runCatching { BuildConfig.RELAY_SERVER_URL }.getOrDefault("")): String {
        val cleaned = raw.trim()
        if (cleaned.isBlank() ||
            cleaned.contains("your_relay_url", ignoreCase = true) ||
            cleaned.contains("placeholder", ignoreCase = true)
        ) {
            return ""
        }
        if (!cleaned.startsWith("wss://") && !cleaned.startsWith("ws://") &&
            !cleaned.startsWith("https://") && !cleaned.startsWith("http://")
        ) {
            return ""
        }
        return cleaned
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
    }
}

/**
 * Blind WebSocket packet forwarder for cross-ISP / CGNAT fallback when direct LAN or UPnP TCP/UDP
 * cannot reach the host device. The host's Android device remains 100% authoritative for all
 * simulation, orders, cooking, and lobby state — the relay merely forwards framed JSON envelopes.
 */
class RelayTunnelClient(
    private val relayUrl: String,
    private val roomCode: String,
    private val localUid: String,
    private val isHost: Boolean,
    private val helloPacket: JoinHelloPacket? = null,
    private val onConnected: () -> Unit = {},
    private val onPeerConnected: (peerUid: String, hello: JoinHelloPacket?) -> Unit = { _, _ -> },
    private val onPeerDisconnected: (peerUid: String, reason: String) -> Unit = { _, _ -> },
    private val onPacketReceived: (senderUid: String, payloadJson: String, isReliable: Boolean) -> Unit = { _, _, _ -> },
    private val onVoiceReceived: (senderUid: String, payloadJson: String) -> Unit = { _, _ -> },
    private val onFailure: (reason: String) -> Unit = {},
    private val onMetricsUpdated: (rttMs: Long, sentBytes: Long, recvBytes: Long, sentPkts: Long, recvPkts: Long) -> Unit = { _, _, _, _, _ -> }
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4000, TimeUnit.MILLISECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null
    private val openFlag = AtomicBoolean(false)
    private val closedManually = AtomicBoolean(false)
    private val sentBytes = AtomicLong(0L)
    private val recvBytes = AtomicLong(0L)
    private val sentPkts = AtomicLong(0L)
    private val recvPkts = AtomicLong(0L)
    @Volatile
    private var lastPingAtMs = 0L
    @Volatile
    private var lastRttMs = 0L

    fun isOpen(): Boolean = openFlag.get()

    fun connect() {
        val url = RelayConfigParser.resolveRelayUrl(relayUrl)
        if (url.isBlank()) {
            onFailure("No relay server URL configured")
            return
        }
        closedManually.set(false)
        val sep = if (url.contains('?')) '&' else '?'
        val fullUrl = "${url}${sep}room=$roomCode&uid=$localUid&role=${if (isHost) "host" else "guest"}"
        val req = Request.Builder().url(fullUrl).build()
        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                openFlag.set(true)
                val reg = JSONObject().apply {
                    put("op", "register")
                    put("room", roomCode)
                    put("uid", localUid)
                    put("role", if (isHost) "host" else "guest")
                    helloPacket?.let { put("hello", it.toJson()) }
                }
                webSocket.send(reg.toString())
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                recvBytes.addAndGet(text.length.toLong())
                recvPkts.incrementAndGet()
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (obj.optString("op")) {
                    "peer_join" -> {
                        val peerUid = obj.optString("uid", "")
                        val hello = obj.optString("hello", "").takeIf { it.isNotBlank() }?.let { raw ->
                            runCatching { JoinHelloPacket.fromJson(JSONObject(raw)) }.getOrNull()
                        }
                        if (peerUid.isNotBlank() && peerUid != localUid) {
                            onPeerConnected(peerUid, hello)
                        }
                    }
                    "peer_leave" -> {
                        val peerUid = obj.optString("uid", "")
                        val reason = obj.optString("reason", "Peer left relay")
                        if (peerUid.isNotBlank()) {
                            onPeerDisconnected(peerUid, reason)
                        }
                    }
                    "pong" -> {
                        val ts = obj.optLong("ts", 0L)
                        if (ts > 0L) {
                            lastRttMs = (System.currentTimeMillis() - ts).coerceAtLeast(1L)
                            emitMetrics()
                        }
                    }
                    "ping" -> {
                        val pong = JSONObject().apply {
                            put("op", "pong")
                            put("ts", obj.optLong("ts", System.currentTimeMillis()))
                        }
                        webSocket.send(pong.toString())
                    }
                    "fwd" -> {
                        val from = obj.optString("from", "")
                        val ch = obj.optString("ch", "u")
                        val payload = obj.optString("p", "")
                        if (from.isBlank() || payload.isBlank()) return
                        if (ch == "v") {
                            onVoiceReceived(from, payload)
                        } else {
                            onPacketReceived(from, payload, ch == "r")
                        }
                        emitMetrics()
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                openFlag.set(false)
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                openFlag.set(false)
                if (!closedManually.get()) {
                    onFailure(reason.ifBlank { "Relay connection closed ($code)" })
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                openFlag.set(false)
                if (!closedManually.get()) {
                    Log.w(TAG, "Relay socket failure: ${t.message}")
                    onFailure(t.message ?: "Relay unreachable")
                }
            }
        })
    }

    fun sendToPeer(targetUid: String?, channel: String, payloadJson: String) {
        val ws = webSocket ?: return
        if (!openFlag.get() || payloadJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        val env = JSONObject().apply {
            put("op", "fwd")
            put("room", roomCode)
            put("from", localUid)
            if (!targetUid.isNullOrBlank()) put("to", targetUid)
            put("ch", channel) // "r" reliable, "u" unreliable, "v" voice
            put("p", payloadJson)
        }.toString()
        if (ws.send(env)) {
            sentBytes.addAndGet(env.length.toLong())
            sentPkts.incrementAndGet()
            emitMetrics()
        }
        val now = System.currentTimeMillis()
        if (now - lastPingAtMs > 3000L) {
            lastPingAtMs = now
            ws.send(JSONObject().put("op", "ping").put("ts", now).toString())
        }
    }

    private fun emitMetrics() {
        onMetricsUpdated(lastRttMs, sentBytes.get(), recvBytes.get(), sentPkts.get(), recvPkts.get())
    }

    fun close() {
        closedManually.set(true)
        openFlag.set(false)
        runCatching { webSocket?.close(1000, "Client closed") }
        webSocket = null
    }

    companion object {
        private const val TAG = "RelayTunnel"
    }
}

package com.example.network

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Compact binary framing shared by HostSocketServer and GuestSocketClient over TCP and UDP.
 */
object SocketFrameCodec {
    const val CH_RELIABLE: Byte = 1
    const val CH_UNRELIABLE: Byte = 2
    const val CH_VOICE: Byte = 3

    private val MAGIC_0: Byte = 'K'.code.toByte()
    private val MAGIC_1: Byte = 'C'.code.toByte()

    fun writeTcpFrame(out: DataOutputStream, channel: Byte, payloadJson: String) {
        val bytes = payloadJson.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > WebRtcPacket.MAX_PACKET_BYTES) return
        synchronized(out) {
            out.writeByte(channel.toInt())
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    fun readTcpFrame(input: DataInputStream): Pair<Byte, String>? {
        val channel = input.readByte()
        val len = input.readInt()
        if (len <= 0 || len > WebRtcPacket.MAX_PACKET_BYTES) {
            throw IllegalStateException("Invalid frame length: $len")
        }
        val buf = ByteArray(len)
        input.readFully(buf)
        return channel to String(buf, Charsets.UTF_8)
    }

    fun encodeUdpDatagram(channel: Byte, senderUid: String, payloadJson: String): ByteArray? {
        val uidBytes = senderUid.toByteArray(Charsets.UTF_8)
        val payloadBytes = payloadJson.toByteArray(Charsets.UTF_8)
        if (uidBytes.size > 255 || payloadBytes.isEmpty() || payloadBytes.size > WebRtcPacket.MAX_PACKET_BYTES) {
            return null
        }
        val total = 2 + 1 + 2 + uidBytes.size + 4 + payloadBytes.size
        if (total > WebRtcPacket.MAX_PACKET_BYTES + 300) return null
        val buf = ByteArray(total)
        var i = 0
        buf[i++] = MAGIC_0
        buf[i++] = MAGIC_1
        buf[i++] = channel
        buf[i++] = ((uidBytes.size shr 8) and 0xFF).toByte()
        buf[i++] = (uidBytes.size and 0xFF).toByte()
        System.arraycopy(uidBytes, 0, buf, i, uidBytes.size)
        i += uidBytes.size
        val len = payloadBytes.size
        buf[i++] = ((len shr 24) and 0xFF).toByte()
        buf[i++] = ((len shr 16) and 0xFF).toByte()
        buf[i++] = ((len shr 8) and 0xFF).toByte()
        buf[i++] = (len and 0xFF).toByte()
        System.arraycopy(payloadBytes, 0, buf, i, len)
        return buf
    }

    data class UdpFrame(
        val channel: Byte,
        val senderUid: String,
        val payloadJson: String
    )

    fun decodeUdpDatagram(data: ByteArray, length: Int): UdpFrame? {
        if (length < 9) return null
        if (data[0] != MAGIC_0 || data[1] != MAGIC_1) return null
        val channel = data[2]
        val uidLen = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        if (uidLen <= 0 || 5 + uidLen + 4 > length) return null
        val uid = String(data, 5, uidLen, Charsets.UTF_8)
        val pos = 5 + uidLen
        val payloadLen = ((data[pos].toInt() and 0xFF) shl 24) or
            ((data[pos + 1].toInt() and 0xFF) shl 16) or
            ((data[pos + 2].toInt() and 0xFF) shl 8) or
            (data[pos + 3].toInt() and 0xFF)
        if (payloadLen <= 0 || payloadLen > WebRtcPacket.MAX_PACKET_BYTES || pos + 4 + payloadLen > length) {
            return null
        }
        val payload = String(data, pos + 4, payloadLen, Charsets.UTF_8)
        return UdpFrame(channel, uid, payload)
    }
}

/**
 * Player-hosted authoritative TCP + UDP socket server running directly on the host Android device.
 * - TCP (with TCP_NODELAY) carries handshake, lobby state, game events, keyframes, and automatic UDP fallback.
 * - UDP carries low-latency inputs, world snapshots, and voice frames when reachable.
 */
class HostSocketServer(
    private val roomCode: String,
    private val hostUid: String,
    private val maxPlayers: Int = 4,
    private val onHandshakeHello: ((hello: JoinHelloPacket, assignedColorIndex: Int) -> JoinAckPacket)? = null,
    private val onClientConnected: (clientUid: String, hello: JoinHelloPacket) -> Unit,
    private val onClientDisconnected: (clientUid: String) -> Unit,
    private val onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
    private val onVoicePacketReceived: (senderUid: String, packetJson: String) -> Unit,
    private val onMetricsUpdated: (connectedCount: Int, rttMs: Long, sentBytes: Long, recvBytes: Long, sentPkts: Long, recvPkts: Long) -> Unit = { _, _, _, _, _, _ -> }
) {
    private data class ClientSession(
        val uid: String,
        val socket: Socket,
        val out: DataOutputStream,
        val colorIndex: Int,
        @Volatile var udpAddress: InetAddress? = null,
        @Volatile var udpPort: Int = 0,
        @Volatile var udpVerifiedAtMs: Long = 0L,
        @Volatile var lastRttMs: Long = 0L
    )

    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var executor: ExecutorService? = null
    private val running = AtomicBoolean(false)
    private val clients = ConcurrentHashMap<String, ClientSession>()
    private val bytesSent = AtomicLong(0L)
    private val bytesRecv = AtomicLong(0L)
    private val pktsSent = AtomicLong(0L)
    private val pktsRecv = AtomicLong(0L)

    var boundTcpPort: Int = 0
        private set
    var boundUdpPort: Int = 0
        private set

    fun start(preferredTcpPort: Int = 0, preferredUdpPort: Int = 0): Pair<Int, Int> {
        stop()
        running.set(true)
        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "KC-HostSocket").apply { isDaemon = true }
        }
        executor = pool

        val tcp = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(preferredTcpPort))
            }
        } catch (_: Exception) {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }
        serverSocket = tcp
        boundTcpPort = tcp.localPort

        val udp = try {
            DatagramSocket(preferredUdpPort)
        } catch (_: Exception) {
            DatagramSocket(0)
        }
        udpSocket = udp
        boundUdpPort = udp.localPort

        pool.execute { acceptLoop(tcp) }
        pool.execute { udpReadLoop(udp) }
        return boundTcpPort to boundUdpPort
    }

    fun connectedClientCount(): Int = clients.size

    fun connectedClientIds(): List<String> = clients.keys.toList()

    fun averageRttMs(): Long {
        val rtts = clients.values.mapNotNull { it.lastRttMs.takeIf { v -> v > 0L } }
        return if (rtts.isEmpty()) 0L else rtts.average().toLong()
    }

    private fun acceptLoop(tcp: ServerSocket) {
        while (running.get() && !tcp.isClosed) {
            try {
                val clientSock = tcp.accept()
                clientSock.tcpNoDelay = true
                clientSock.soTimeout = 15_000
                executor?.execute { handleClientTcp(clientSock) }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleClientTcp(socket: Socket) {
        var authedUid: String? = null
        try {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

            // Wait for JoinHelloPacket
            val (firstCh, firstJson) = SocketFrameCodec.readTcpFrame(input) ?: return
            if (firstCh != SocketFrameCodec.CH_RELIABLE) {
                socket.close()
                return
            }
            val obj = JSONObject(firstJson)
            if (obj.optString("t") != JoinHelloPacket.TYPE) {
                socket.close()
                return
            }
            val hello = JoinHelloPacket.fromJson(obj) ?: run {
                socket.close()
                return
            }
            if (hello.roomCode.isNotBlank() && !hello.roomCode.equals(roomCode, ignoreCase = true)) {
                SocketFrameCodec.writeTcpFrame(
                    out,
                    SocketFrameCodec.CH_RELIABLE,
                    JoinAckPacket(accepted = false, reason = "Room code mismatch (${hello.roomCode} != $roomCode)").toJson()
                )
                socket.close()
                return
            }
            if (hello.userId == hostUid) {
                SocketFrameCodec.writeTcpFrame(
                    out,
                    SocketFrameCodec.CH_RELIABLE,
                    JoinAckPacket(accepted = false, reason = "Duplicate host ID").toJson()
                )
                socket.close()
                return
            }
            val existingSame = clients[hello.userId]
            if (existingSame == null && clients.size + 1 >= maxPlayers) {
                SocketFrameCodec.writeTcpFrame(
                    out,
                    SocketFrameCodec.CH_RELIABLE,
                    JoinAckPacket(accepted = false, reason = "Kitchen is full ($maxPlayers/$maxPlayers chefs)").toJson()
                )
                socket.close()
                return
            }

            existingSame?.let { old ->
                runCatching { old.socket.close() }
                clients.remove(hello.userId)
            }

            val colorSlot = nextAvailableColorSlot()
            val ack = onHandshakeHello?.invoke(hello, colorSlot) ?: JoinAckPacket(
                accepted = true,
                assignedColorIndex = colorSlot
            )
            SocketFrameCodec.writeTcpFrame(out, SocketFrameCodec.CH_RELIABLE, ack.toJson())
            if (!ack.accepted) {
                socket.close()
                return
            }

            socket.soTimeout = 0 // Connected stream
            val session = ClientSession(
                uid = hello.userId,
                socket = socket,
                out = out,
                colorIndex = ack.assignedColorIndex,
                udpAddress = socket.inetAddress,
                udpPort = hello.udpPort
            )
            authedUid = hello.userId
            clients[hello.userId] = session
            notifyMetrics()
            onClientConnected(hello.userId, hello)

            while (running.get() && !socket.isClosed) {
                val (ch, payload) = SocketFrameCodec.readTcpFrame(input) ?: break
                dispatchInboundFromClient(hello.userId, ch, payload)
            }
        } catch (_: EOFException) {
        } catch (_: Exception) {
        } finally {
            val uid = authedUid
            if (uid != null) {
                val removed = clients.remove(uid)
                if (removed != null) {
                    notifyMetrics()
                    onClientDisconnected(uid)
                }
            }
            runCatching { socket.close() }
        }
    }

    private fun udpReadLoop(udp: DatagramSocket) {
        val buf = ByteArray(WebRtcPacket.MAX_PACKET_BYTES + 512)
        val packet = DatagramPacket(buf, buf.size)
        while (running.get() && !udp.isClosed) {
            try {
                udp.receive(packet)
                val frame = SocketFrameCodec.decodeUdpDatagram(packet.data, packet.length) ?: continue
                val session = clients[frame.senderUid] ?: continue
                session.udpAddress = packet.address
                session.udpPort = packet.port
                session.udpVerifiedAtMs = System.currentTimeMillis()
                dispatchInboundFromClient(frame.senderUid, frame.channel, frame.payloadJson)
            } catch (_: SocketTimeoutException) {
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun dispatchInboundFromClient(senderUid: String, channel: Byte, payloadJson: String) {
        bytesRecv.addAndGet(payloadJson.length.toLong())
        pktsRecv.incrementAndGet()
        if (channel == SocketFrameCodec.CH_VOICE) {
            notifyMetrics()
            onVoicePacketReceived(senderUid, payloadJson)
            return
        }
        val trimmed = payloadJson.trim()
        if (trimmed.contains("\"t\":\"ping\"")) {
            val pingObj = runCatching { JSONObject(trimmed) }.getOrNull()
            val ping = pingObj?.let { PingPongPacket.fromJson(it) }
            if (ping != null && !ping.isPong) {
                val pong = PingPongPacket(
                    isPong = true,
                    seq = ping.seq,
                    clientTimestamp = ping.clientTimestamp,
                    hostTimestamp = System.currentTimeMillis()
                ).toJson()
                sendReliableToClient(senderUid, pong)
                return
            }
        }
        notifyMetrics()
        onPacketReceived(senderUid, payloadJson, channel == SocketFrameCodec.CH_RELIABLE)
    }

    fun sendReliableToClient(clientUid: String, packetJson: String) {
        val session = clients[clientUid] ?: return
        if (packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        executor?.execute {
            runCatching {
                SocketFrameCodec.writeTcpFrame(session.out, SocketFrameCodec.CH_RELIABLE, packetJson)
                bytesSent.addAndGet(packetJson.length.toLong())
                pktsSent.incrementAndGet()
                notifyMetrics()
            }.onFailure {
                runCatching { session.socket.close() }
            }
        }
    }

    fun broadcastReliable(packetJson: String, excludeUid: String? = null) {
        if (packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        val targets = clients.values.filter { excludeUid == null || it.uid != excludeUid }
        if (targets.isEmpty()) return
        executor?.execute {
            for (session in targets) {
                runCatching {
                    SocketFrameCodec.writeTcpFrame(session.out, SocketFrameCodec.CH_RELIABLE, packetJson)
                    bytesSent.addAndGet(packetJson.length.toLong())
                    pktsSent.incrementAndGet()
                }.onFailure {
                    runCatching { session.socket.close() }
                }
            }
            notifyMetrics()
        }
    }

    fun broadcastUnreliable(packetJson: String, excludeUid: String? = null) {
        sendFastChannelToClients(SocketFrameCodec.CH_UNRELIABLE, packetJson, excludeUid)
    }

    fun broadcastVoice(packetJson: String, excludeUid: String? = null) {
        sendFastChannelToClients(SocketFrameCodec.CH_VOICE, packetJson, excludeUid)
    }

    private fun sendFastChannelToClients(channel: Byte, packetJson: String, excludeUid: String?) {
        if (packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        val targets = clients.values.filter { excludeUid == null || it.uid != excludeUid }
        if (targets.isEmpty()) return
        val udp = udpSocket
        val udpBytes = SocketFrameCodec.encodeUdpDatagram(channel, hostUid, packetJson)

        executor?.execute {
            val now = System.currentTimeMillis()
            for (session in targets) {
                val canUseUdp = udp != null &&
                    !udp.isClosed &&
                    udpBytes != null &&
                    session.udpAddress != null &&
                    session.udpPort > 0 &&
                    (session.udpVerifiedAtMs > 0L && now - session.udpVerifiedAtMs < 12_000L)
                if (canUseUdp) {
                    val sentUdp = runCatching {
                        val dp = DatagramPacket(udpBytes, udpBytes.size, session.udpAddress, session.udpPort)
                        udp.send(dp)
                        true
                    }.getOrDefault(false)
                    if (sentUdp) {
                        bytesSent.addAndGet(udpBytes.size.toLong())
                        pktsSent.incrementAndGet()
                        continue
                    }
                }
                // Automatic TCP fallback when UDP path isn't verified/reachable
                runCatching {
                    SocketFrameCodec.writeTcpFrame(session.out, channel, packetJson)
                    bytesSent.addAndGet(packetJson.length.toLong())
                    pktsSent.incrementAndGet()
                }.onFailure {
                    runCatching { session.socket.close() }
                }
            }
            notifyMetrics()
        }
    }

    private fun nextAvailableColorSlot(): Int {
        val used = clients.values.map { it.colorIndex }.toSet()
        for (slot in 1..3) {
            if (slot !in used) return slot
        }
        return (clients.size + 1).coerceIn(1, 3)
    }

    private fun notifyMetrics() {
        onMetricsUpdated(
            clients.size,
            averageRttMs(),
            bytesSent.get(),
            bytesRecv.get(),
            pktsSent.get(),
            pktsRecv.get()
        )
    }

    fun stop() {
        running.set(false)
        val existing = clients.values.toList()
        clients.clear()
        existing.forEach { s -> runCatching { s.socket.close() } }
        runCatching { serverSocket?.close() }
        runCatching { udpSocket?.close() }
        serverSocket = null
        udpSocket = null
        boundTcpPort = 0
        boundUdpPort = 0
        executor?.shutdownNow()
        executor = null
    }
}

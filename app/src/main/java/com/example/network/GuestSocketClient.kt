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
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Direct TCP + UDP guest client connecting directly to a HostSocketServer.
 * Races/tries multiple candidate host IP:Port endpoints (LAN IPs first, then UPnP public IP),
 * handles JoinHello/JoinAck handshake, uses UDP fast-path when reachable with automatic TCP fallback,
 * and measures RTT + packet loss via Ping/Pong.
 */
class GuestSocketClient(
    private val roomCode: String,
    private val helloPacket: JoinHelloPacket,
    private val onConnected: (ack: JoinAckPacket, connectedHost: String, connectedPort: Int, isLan: Boolean) -> Unit,
    private val onDisconnected: (reason: String) -> Unit,
    private val onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
    private val onVoicePacketReceived: (senderUid: String, packetJson: String) -> Unit,
    private val onMetricsUpdated: (rttMs: Long, lossPct: Float, sendKBps: Float, recvKBps: Float, sentBytes: Long, recvBytes: Long, sentPkts: Long, recvPkts: Long, udpVerified: Boolean) -> Unit = { _, _, _, _, _, _, _, _, _ -> }
) {
    private var tcpSocket: Socket? = null
    private var tcpOut: DataOutputStream? = null
    private var udpSocket: DatagramSocket? = null
    private var hostInetAddr: InetAddress? = null
    private var hostUdpPort: Int = 0
    private var executor: ExecutorService? = null
    private val running = AtomicBoolean(false)
    private val udpVerified = AtomicBoolean(false)

    private val bytesSent = AtomicLong(0L)
    private val bytesRecv = AtomicLong(0L)
    private val pktsSent = AtomicLong(0L)
    private val pktsRecv = AtomicLong(0L)
    private val pingSeq = AtomicLong(0L)
    @Volatile private var lastRttMs = 0L
    private val tracker = BandwidthAndLossTracker()

    fun isConnected(): Boolean = running.get() && tcpSocket?.isConnected == true && tcpSocket?.isClosed == false

    fun connect(targets: List<Pair<String, Int>>, connectTimeoutMs: Int = 3500) {
        disconnect(notify = false)
        if (targets.isEmpty()) {
            onDisconnected("No direct host IP:Port targets available")
            return
        }
        running.set(true)
        tracker.reset()
        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "KC-GuestSocket").apply { isDaemon = true }
        }
        executor = pool

        pool.execute {
            var connectedSock: Socket? = null
            var connectedAck: JoinAckPacket? = null
            var chosenHost = ""
            var chosenPort = 0
            var lastErr = "Host unreachable"

            for ((host, port) in targets) {
                if (!running.get()) break
                if (host.isBlank() || port <= 0) continue
                try {
                    val sock = Socket()
                    sock.tcpNoDelay = true
                    sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
                    sock.soTimeout = 6000

                    val udp = DatagramSocket(0)
                    val out = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))
                    val input = DataInputStream(BufferedInputStream(sock.getInputStream()))

                    val helloWithUdp = helloPacket.copy(roomCode = roomCode, udpPort = udp.localPort)
                    SocketFrameCodec.writeTcpFrame(out, SocketFrameCodec.CH_RELIABLE, helloWithUdp.toJson())

                    val (ch, ackJson) = SocketFrameCodec.readTcpFrame(input)
                        ?: throw EOFException("Host closed during handshake")
                    if (ch != SocketFrameCodec.CH_RELIABLE) {
                        sock.close()
                        udp.close()
                        continue
                    }
                    val ack = JoinAckPacket.fromJson(JSONObject(ackJson))
                        ?: throw IllegalStateException("Malformed JoinAck from host")
                    if (!ack.accepted) {
                        lastErr = ack.reason.ifBlank { "Host rejected connection" }
                        sock.close()
                        udp.close()
                        running.set(false)
                        onDisconnected(lastErr)
                        return@execute
                    }

                    sock.soTimeout = 0
                    connectedSock = sock
                    tcpOut = out
                    udpSocket = udp
                    hostInetAddr = sock.inetAddress
                    hostUdpPort = ack.endpoint?.udpPort ?: 0
                    connectedAck = ack
                    chosenHost = host
                    chosenPort = port
                    break
                } catch (e: Exception) {
                    lastErr = e.message ?: "Connect timeout ($host:$port)"
                }
            }

            val sock = connectedSock
            val ack = connectedAck
            if (sock == null || ack == null) {
                running.set(false)
                onDisconnected(lastErr)
                return@execute
            }

            tcpSocket = sock
            val isLan = isPrivateOrLoopbackIp(chosenHost)
            pool.execute { udpSocket?.let { udpReadLoop(it) } }
            pool.execute { pingLoop() }

            // Fire an immediate UDP probe if host advertised UDP port
            sendUdpProbe()

            onConnected(ack, chosenHost, chosenPort, isLan)
            tcpReadLoop(sock)
        }
    }

    private fun tcpReadLoop(sock: Socket) {
        var disconnectReason = "Connection closed by host"
        try {
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            while (running.get() && !sock.isClosed) {
                val (ch, payload) = SocketFrameCodec.readTcpFrame(input) ?: break
                handleInbound(ch, payload, fromUdp = false)
            }
        } catch (e: Exception) {
            disconnectReason = e.message ?: "Lost connection to host"
        } finally {
            val wasRunning = running.getAndSet(false)
            cleanupSocketsOnly()
            if (wasRunning) {
                onDisconnected(disconnectReason)
            }
        }
    }

    private fun udpReadLoop(udp: DatagramSocket) {
        val buf = ByteArray(WebRtcPacket.MAX_PACKET_BYTES + 512)
        val packet = DatagramPacket(buf, buf.size)
        while (running.get() && !udp.isClosed) {
            try {
                udp.receive(packet)
                val frame = SocketFrameCodec.decodeUdpDatagram(packet.data, packet.length) ?: continue
                udpVerified.set(true)
                handleInbound(frame.channel, frame.payloadJson, fromUdp = true)
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun handleInbound(channel: Byte, payloadJson: String, fromUdp: Boolean) {
        bytesRecv.addAndGet(payloadJson.length.toLong())
        pktsRecv.incrementAndGet()
        if (fromUdp) udpVerified.set(true)

        if (channel == SocketFrameCodec.CH_VOICE) {
            val sender = extractSenderUid(payloadJson) ?: "peer"
            notifyMetrics()
            onVoicePacketReceived(sender, payloadJson)
            return
        }

        val trimmed = payloadJson.trim()
        if (trimmed.contains("\"t\":\"pong\"")) {
            val pong = runCatching { PingPongPacket.fromJson(JSONObject(trimmed)) }.getOrNull()
            if (pong != null && pong.isPong) {
                lastRttMs = tracker.recordPongReceived(pong.seq, pong.clientTimestamp)
                notifyMetrics()
                return
            }
        }
        notifyMetrics()
        onPacketReceived("host", payloadJson, channel == SocketFrameCodec.CH_RELIABLE)
    }

    private fun pingLoop() {
        while (running.get()) {
            try {
                val seq = pingSeq.incrementAndGet()
                val now = System.currentTimeMillis()
                tracker.recordPingSent(seq, now)
                val pingJson = PingPongPacket(isPong = false, seq = seq, clientTimestamp = now).toJson()
                sendReliable(pingJson)
                sendUdpProbe()
                notifyMetrics()
                Thread.sleep(2000L)
            } catch (_: InterruptedException) {
                break
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun sendUdpProbe() {
        val udp = udpSocket ?: return
        val addr = hostInetAddr ?: return
        val port = hostUdpPort
        if (port <= 0 || udp.isClosed) return
        val ping = PingPongPacket(isPong = false, seq = 0L, clientTimestamp = System.currentTimeMillis()).toJson()
        val encoded = SocketFrameCodec.encodeUdpDatagram(SocketFrameCodec.CH_UNRELIABLE, helloPacket.userId, ping) ?: return
        runCatching {
            udp.send(DatagramPacket(encoded, encoded.size, addr, port))
        }
    }

    fun sendReliable(packetJson: String) {
        val out = tcpOut ?: return
        if (!running.get() || packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        executor?.execute {
            runCatching {
                SocketFrameCodec.writeTcpFrame(out, SocketFrameCodec.CH_RELIABLE, packetJson)
                bytesSent.addAndGet(packetJson.length.toLong())
                pktsSent.incrementAndGet()
                notifyMetrics()
            }
        }
    }

    fun sendUnreliable(packetJson: String) {
        sendFast(SocketFrameCodec.CH_UNRELIABLE, packetJson)
    }

    fun sendVoice(packetJson: String) {
        sendFast(SocketFrameCodec.CH_VOICE, packetJson)
    }

    private fun sendFast(channel: Byte, packetJson: String) {
        if (!running.get() || packetJson.length > WebRtcPacket.MAX_PACKET_BYTES) return
        val udp = udpSocket
        val addr = hostInetAddr
        val uPort = hostUdpPort
        val encoded = if (udpVerified.get() && udp != null && addr != null && uPort > 0 && !udp.isClosed) {
            SocketFrameCodec.encodeUdpDatagram(channel, helloPacket.userId, packetJson)
        } else null

        executor?.execute {
            if (encoded != null && udp != null && addr != null && uPort > 0 && !udp.isClosed) {
                val ok = runCatching {
                    udp.send(DatagramPacket(encoded, encoded.size, addr, uPort))
                    true
                }.getOrDefault(false)
                if (ok) {
                    bytesSent.addAndGet(encoded.size.toLong())
                    pktsSent.incrementAndGet()
                    notifyMetrics()
                    return@execute
                }
            }
            val out = tcpOut ?: return@execute
            runCatching {
                SocketFrameCodec.writeTcpFrame(out, channel, packetJson)
                bytesSent.addAndGet(packetJson.length.toLong())
                pktsSent.incrementAndGet()
                notifyMetrics()
            }
        }
    }

    private fun notifyMetrics() {
        val snap = tracker.updateSample(bytesSent.get(), bytesRecv.get())
        onMetricsUpdated(
            lastRttMs,
            snap.packetLossPct,
            snap.sendRateKBps,
            snap.recvRateKBps,
            bytesSent.get(),
            bytesRecv.get(),
            pktsSent.get(),
            pktsRecv.get(),
            udpVerified.get()
        )
    }

    private fun extractSenderUid(packetJson: String): String? {
        return runCatching {
            JSONObject(packetJson).optString("uid", "").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun cleanupSocketsOnly() {
        runCatching { tcpSocket?.close() }
        runCatching { udpSocket?.close() }
        tcpSocket = null
        tcpOut = null
        udpSocket = null
    }

    fun disconnect(notify: Boolean = false) {
        val wasRunning = running.getAndSet(false)
        cleanupSocketsOnly()
        executor?.shutdownNow()
        executor = null
        if (notify && wasRunning) {
            onDisconnected("Disconnected")
        }
    }

    companion object {
        fun isPrivateOrLoopbackIp(host: String): Boolean {
            if (host == "127.0.0.1" || host == "localhost" || host == "::1") return true
            if (host.startsWith("192.168.") || host.startsWith("10.")) return true
            if (host.startsWith("172.")) {
                val second = host.removePrefix("172.").substringBefore('.').toIntOrNull() ?: return false
                return second in 16..31
            }
            return false
        }
    }
}

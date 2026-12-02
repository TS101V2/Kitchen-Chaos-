package com.example.network

import java.util.concurrent.ConcurrentHashMap

/**
 * High-performance in-memory loopback transport for automated JVM tests.
 * Accurately simulates star topology, unreliable/reliable/isolated voice channels,
 * packet byte metrics, rate telemetry, and peer disconnect/reconnect lifecycles.
 */
class LoopbackTestNetworkAdapter(
    val instanceId: String = "test_node"
) : KitchenNetworkAdapter {

    private var isHost = false
    private var myUid: String = ""
    private var currentRoomCode: String = ""
    private val rateTracker = BandwidthAndLossTracker()
    private var diagnostics = ConnectionDiagnostics(
        mode = "Loopback",
        role = "Offline",
        isConnected = true,
        isDirectConnected = true,
        isRelayed = false,
        connectionPathType = "Loopback",
        relayStatus = "Loopback Test Mode",
        selectedCandidateType = "Loopback"
    )

    private var onClientConnectedCb: ((String) -> Unit)? = null
    private var onClientDisconnectedCb: ((String) -> Unit)? = null
    private var onHostConnectedCb: (() -> Unit)? = null
    private var onHostDisconnectedCb: ((String) -> Unit)? = null
    private var onPacketReceivedCb: ((String, String, Boolean) -> Unit)? = null
    private var onVoicePacketReceivedCb: ((String, String) -> Unit)? = null
    private var onDiagnosticsUpdatedCb: ((ConnectionDiagnostics) -> Unit)? = null

    override fun startHost(
        roomCode: String,
        hostUid: String,
        onClientConnected: (clientUid: String) -> Unit,
        onClientDisconnected: (clientUid: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit,
        onVoicePacketReceived: ((senderUid: String, packetJson: String) -> Unit)?
    ) {
        isHost = true
        myUid = hostUid
        currentRoomCode = roomCode
        rateTracker.reset()
        onClientConnectedCb = onClientConnected
        onClientDisconnectedCb = onClientDisconnected
        onPacketReceivedCb = onPacketReceived
        onVoicePacketReceivedCb = onVoicePacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        sharedHubs.computeIfAbsent(roomCode) { RoomHub() }.registerHost(this)
        diagnostics = diagnostics.copy(
            mode = "Host (Player-Hosted Server)",
            role = "Host",
            roomCode = roomCode,
            localUid = hostUid,
            iceState = "Connected",
            iceGatheringState = "Complete",
            dataChannelStates = "mov:OPEN evt:OPEN voc:OPEN",
            selectedCandidateType = "Loopback",
            connectionPathType = "Loopback",
            relayStatus = "Loopback Test Mode",
            isConnected = true,
            isDirectConnected = true,
            isRelayed = false,
            voiceReady = true
        )
        onDiagnosticsUpdated(diagnostics)
    }

    override fun connectClient(
        roomCode: String,
        clientUid: String,
        hostUid: String,
        onConnected: () -> Unit,
        onDisconnected: (reason: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit,
        onVoicePacketReceived: ((senderUid: String, packetJson: String) -> Unit)?
    ) {
        isHost = false
        myUid = clientUid
        currentRoomCode = roomCode
        rateTracker.reset()
        onHostConnectedCb = onConnected
        onHostDisconnectedCb = onDisconnected
        onPacketReceivedCb = onPacketReceived
        onVoicePacketReceivedCb = onVoicePacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        val hub = sharedHubs.computeIfAbsent(roomCode) { RoomHub() }
        hub.registerClient(clientUid, this)
        diagnostics = diagnostics.copy(
            mode = "Guest (Connected to Host)",
            role = "Guest",
            roomCode = roomCode,
            localUid = clientUid,
            iceState = "Connected",
            iceGatheringState = "Complete",
            dataChannelStates = "mov:OPEN evt:OPEN voc:OPEN",
            selectedCandidateType = "Loopback",
            connectionPathType = "Loopback",
            relayStatus = "Loopback Test Mode",
            isConnected = true,
            isDirectConnected = true,
            isRelayed = false,
            voiceReady = true
        )
        onDiagnosticsUpdated(diagnostics)
        onConnected()
    }

    override fun sendUnreliableToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = false, isVoice = false)
    }

    override fun sendReliableToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = true, isVoice = false)
    }

    override fun sendVoiceToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = false, isVoice = true)
    }

    override fun broadcastUnreliableToClients(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = false, excludeUid = null, isVoice = false)
    }

    override fun broadcastReliableToClients(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = true, excludeUid = null, isVoice = false)
    }

    override fun broadcastVoiceToClients(packetJson: String, excludeUid: String?) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = false, excludeUid = excludeUid, isVoice = true)
    }

    override fun sendReliableToClient(clientUid: String, packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToClient(clientUid, myUid, packetJson, isReliable = true)
    }

    private fun recordSent(bytes: Int) {
        val nextSent = diagnostics.bytesSent + bytes
        val rates = rateTracker.updateSample(nextSent, diagnostics.bytesReceived)
        diagnostics = diagnostics.copy(
            packetsSent = diagnostics.packetsSent + 1,
            bytesSent = nextSent,
            sendRateKBps = rates.sendRateKBps,
            recvRateKBps = rates.recvRateKBps,
            lastPacketSentAtMs = System.currentTimeMillis()
        )
    }

    override fun getDiagnostics(): ConnectionDiagnostics = diagnostics

    override fun disconnect() {
        val hub = sharedHubs[currentRoomCode]
        if (isHost) {
            hub?.unregisterHost(this)
        } else {
            hub?.unregisterClient(myUid)
        }
        diagnostics = diagnostics.copy(
            iceState = "Closed",
            dataChannelStates = "mov:CLOSED evt:CLOSED voc:CLOSED",
            isConnected = false,
            isDirectConnected = false,
            isRelayed = false,
            voiceReady = false,
            connectedClients = 0
        )
        onDiagnosticsUpdatedCb?.invoke(diagnostics)
    }

    fun dispatchPacket(senderUid: String, packetJson: String, isReliable: Boolean, isVoice: Boolean = false) {
        val nextRecv = diagnostics.bytesReceived + packetJson.length
        val rates = rateTracker.updateSample(diagnostics.bytesSent, nextRecv)
        diagnostics = diagnostics.copy(
            packetsReceived = diagnostics.packetsReceived + 1,
            bytesReceived = nextRecv,
            sendRateKBps = rates.sendRateKBps,
            recvRateKBps = rates.recvRateKBps,
            lastPacketRecvAtMs = System.currentTimeMillis()
        )
        if (isVoice && onVoicePacketReceivedCb != null) {
            onVoicePacketReceivedCb?.invoke(senderUid, packetJson)
        } else {
            onPacketReceivedCb?.invoke(senderUid, packetJson, isReliable)
        }
    }

    fun notifyClientJoined(clientUid: String) {
        diagnostics = diagnostics.copy(connectedClients = sharedHubs[currentRoomCode]?.clients?.size ?: 0)
        onDiagnosticsUpdatedCb?.invoke(diagnostics)
        onClientConnectedCb?.invoke(clientUid)
    }

    fun notifyClientLeft(clientUid: String) {
        diagnostics = diagnostics.copy(connectedClients = sharedHubs[currentRoomCode]?.clients?.size ?: 0)
        onDiagnosticsUpdatedCb?.invoke(diagnostics)
        onClientDisconnectedCb?.invoke(clientUid)
    }

    fun notifyHostDisconnected(reason: String) {
        diagnostics = diagnostics.copy(
            isConnected = false,
            isDirectConnected = false,
            isRelayed = false,
            iceState = "Closed",
            lastError = reason
        )
        onDiagnosticsUpdatedCb?.invoke(diagnostics)
        onHostDisconnectedCb?.invoke(reason)
    }

    companion object {
        private val sharedHubs = ConcurrentHashMap<String, RoomHub>()

        fun clearHubs() {
            sharedHubs.clear()
        }
    }

    private class RoomHub {
        var host: LoopbackTestNetworkAdapter? = null
        val clients = ConcurrentHashMap<String, LoopbackTestNetworkAdapter>()

        fun registerHost(adapter: LoopbackTestNetworkAdapter) {
            host = adapter
            for ((cid, _) in clients) {
                adapter.notifyClientJoined(cid)
            }
        }

        fun unregisterHost(adapter: LoopbackTestNetworkAdapter) {
            if (host == adapter) {
                host = null
                for ((_, client) in clients) {
                    client.notifyHostDisconnected("Host closed the room")
                }
            }
        }

        fun registerClient(uid: String, adapter: LoopbackTestNetworkAdapter) {
            clients[uid] = adapter
            host?.notifyClientJoined(uid)
        }

        fun unregisterClient(uid: String) {
            clients.remove(uid)
            host?.notifyClientLeft(uid)
        }

        fun sendToHost(fromUid: String, packet: String, isReliable: Boolean, isVoice: Boolean) {
            host?.dispatchPacket(fromUid, packet, isReliable, isVoice)
        }

        fun broadcastFromHost(packet: String, isReliable: Boolean, excludeUid: String?, isVoice: Boolean) {
            for ((uid, client) in clients) {
                if (excludeUid != null && uid == excludeUid) continue
                client.dispatchPacket(host?.myUid ?: "host", packet, isReliable, isVoice)
            }
        }

        fun sendToClient(targetUid: String, fromUid: String, packet: String, isReliable: Boolean) {
            clients[targetUid]?.dispatchPacket(fromUid, packet, isReliable, isVoice = false)
        }
    }
}

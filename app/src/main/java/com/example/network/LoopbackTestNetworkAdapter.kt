package com.example.network

import java.util.concurrent.ConcurrentHashMap

/**
 * High-performance in-memory loopback transport for automated JVM tests.
 * Accurately simulates star topology, unreliable/reliable/voice channels,
 * packet byte metrics, and peer disconnect/reconnect lifecycles.
 */
class LoopbackTestNetworkAdapter(
    val instanceId: String = "test_node"
) : KitchenNetworkAdapter {

    private var isHost = false
    private var myUid: String = ""
    private var currentRoomCode: String = ""
    private var diagnostics = ConnectionDiagnostics(
        mode = "Loopback",
        role = "Offline",
        isDirectConnected = true,
        selectedCandidateType = "Loopback"
    )

    private var onClientConnectedCb: ((String) -> Unit)? = null
    private var onClientDisconnectedCb: ((String) -> Unit)? = null
    private var onHostConnectedCb: (() -> Unit)? = null
    private var onHostDisconnectedCb: ((String) -> Unit)? = null
    private var onPacketReceivedCb: ((String, String, Boolean) -> Unit)? = null
    private var onDiagnosticsUpdatedCb: ((ConnectionDiagnostics) -> Unit)? = null

    override fun startHost(
        roomCode: String,
        hostUid: String,
        onClientConnected: (clientUid: String) -> Unit,
        onClientDisconnected: (clientUid: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit
    ) {
        isHost = true
        myUid = hostUid
        currentRoomCode = roomCode
        onClientConnectedCb = onClientConnected
        onClientDisconnectedCb = onClientDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        sharedHubs.computeIfAbsent(roomCode) { RoomHub() }.registerHost(this)
        diagnostics = diagnostics.copy(
            mode = "Host (P2P Server)",
            role = "Host",
            roomCode = roomCode,
            localUid = hostUid,
            iceState = "Connected",
            iceGatheringState = "Complete",
            dataChannelStates = "mov:OPEN evt:OPEN voc:OPEN",
            selectedCandidateType = "Loopback",
            isDirectConnected = true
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
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit
    ) {
        isHost = false
        myUid = clientUid
        currentRoomCode = roomCode
        onHostConnectedCb = onConnected
        onHostDisconnectedCb = onDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        val hub = sharedHubs.computeIfAbsent(roomCode) { RoomHub() }
        hub.registerClient(clientUid, this)
        diagnostics = diagnostics.copy(
            mode = "Client (P2P Connected)",
            role = "Guest",
            roomCode = roomCode,
            localUid = clientUid,
            iceState = "Connected",
            iceGatheringState = "Complete",
            dataChannelStates = "mov:OPEN evt:OPEN voc:OPEN",
            selectedCandidateType = "Loopback",
            isDirectConnected = true
        )
        onDiagnosticsUpdated(diagnostics)
        onConnected()
    }

    override fun sendUnreliableToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = false)
    }

    override fun sendReliableToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = true)
    }

    override fun sendVoiceToHost(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToHost(myUid, packetJson, isReliable = false)
    }

    override fun broadcastUnreliableToClients(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = false, excludeUid = null)
    }

    override fun broadcastReliableToClients(packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = true, excludeUid = null)
    }

    override fun broadcastVoiceToClients(packetJson: String, excludeUid: String?) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.broadcastFromHost(packetJson, isReliable = false, excludeUid = excludeUid)
    }

    override fun sendReliableToClient(clientUid: String, packetJson: String) {
        if (packetJson.toByteArray(Charsets.UTF_8).size > WebRtcPacket.MAX_PACKET_BYTES) return
        recordSent(packetJson.length)
        sharedHubs[currentRoomCode]?.sendToClient(clientUid, myUid, packetJson, isReliable = true)
    }

    private fun recordSent(bytes: Int) {
        diagnostics = diagnostics.copy(
            packetsSent = diagnostics.packetsSent + 1,
            bytesSent = diagnostics.bytesSent + bytes,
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
            isDirectConnected = false,
            connectedClients = 0
        )
        onDiagnosticsUpdatedCb?.invoke(diagnostics)
    }

    fun dispatchPacket(senderUid: String, packetJson: String, isReliable: Boolean) {
        diagnostics = diagnostics.copy(
            packetsReceived = diagnostics.packetsReceived + 1,
            bytesReceived = diagnostics.bytesReceived + packetJson.length,
            lastPacketRecvAtMs = System.currentTimeMillis()
        )
        onPacketReceivedCb?.invoke(senderUid, packetJson, isReliable)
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
        diagnostics = diagnostics.copy(isDirectConnected = false, iceState = "Closed", lastError = reason)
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

        fun sendToHost(fromUid: String, packet: String, isReliable: Boolean) {
            host?.dispatchPacket(fromUid, packet, isReliable)
        }

        fun broadcastFromHost(packet: String, isReliable: Boolean, excludeUid: String?) {
            for ((uid, client) in clients) {
                if (excludeUid != null && uid == excludeUid) continue
                client.dispatchPacket(host?.myUid ?: "host", packet, isReliable)
            }
        }

        fun sendToClient(targetUid: String, fromUid: String, packet: String, isReliable: Boolean) {
            clients[targetUid]?.dispatchPacket(fromUid, packet, isReliable)
        }
    }
}

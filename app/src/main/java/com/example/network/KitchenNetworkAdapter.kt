package com.example.network

interface KitchenNetworkAdapter {
    fun startHost(
        roomCode: String,
        hostUid: String,
        onClientConnected: (clientUid: String) -> Unit,
        onClientDisconnected: (clientUid: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit,
        onVoicePacketReceived: ((senderUid: String, packetJson: String) -> Unit)? = null
    )

    fun connectClient(
        roomCode: String,
        clientUid: String,
        hostUid: String,
        onConnected: () -> Unit,
        onDisconnected: (reason: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit,
        onVoicePacketReceived: ((senderUid: String, packetJson: String) -> Unit)? = null
    )

    fun sendUnreliableToHost(packetJson: String)
    fun sendReliableToHost(packetJson: String)
    fun sendVoiceToHost(packetJson: String)

    fun broadcastUnreliableToClients(packetJson: String)
    fun broadcastReliableToClients(packetJson: String)
    fun broadcastVoiceToClients(packetJson: String, excludeUid: String? = null)
    fun sendReliableToClient(clientUid: String, packetJson: String)

    fun getDiagnostics(): ConnectionDiagnostics
    fun disconnect()
}

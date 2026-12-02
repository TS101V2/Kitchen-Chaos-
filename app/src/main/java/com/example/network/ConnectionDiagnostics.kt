package com.example.network

import androidx.annotation.Keep

@Keep
data class ConnectionDiagnostics(
    val mode: String = "Offline",
    val role: String = "Offline",
    val roomCode: String = "",
    val localUid: String = "",
    val iceState: String = "Idle",
    val iceGatheringState: String = "New",
    val isConnected: Boolean = false,
    val isDirectConnected: Boolean = false,
    val isRelayed: Boolean = false,
    val connectionPathType: String = "None",
    val relayStatus: String = "Not Configured",
    val selectedCandidateType: String = "None",
    val localCandidateType: String = "None",
    val remoteCandidateType: String = "None",
    val dataChannelStates: String = "mov:IDLE evt:IDLE voc:IDLE",
    val rttMs: Long = 0L,
    val packetLossPct: Float = 0f,
    val sendRateKBps: Float = 0f,
    val recvRateKBps: Float = 0f,
    val connectedClients: Int = 0,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L,
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val lastPacketSentAtMs: Long = 0L,
    val lastPacketRecvAtMs: Long = 0L,
    val lastSnapshotTick: Long = 0L,
    val rejectedPacketsCount: Long = 0L,
    val voiceState: String = "Idle",
    val voiceReady: Boolean = false,
    val hostDirectAddress: String = "",
    val upnpStatus: String = "Not Checked",
    val lanBroadcastActive: Boolean = false,
    val hostPeerSummary: String = "",
    val connectionDurationSec: Long = 0L,
    val lastError: String? = null
) {
    val isActiveLink: Boolean
        get() = isConnected || isDirectConnected || isRelayed

    val isRelayDetected: Boolean
        get() = isRelayed ||
            selectedCandidateType.contains("relay", ignoreCase = true) ||
            selectedCandidateType.contains("TURN", ignoreCase = true) ||
            localCandidateType.equals("relay", ignoreCase = true) ||
            remoteCandidateType.equals("relay", ignoreCase = true)

    fun summaryLabel(): String = when {
        !isActiveLink && lastError != null -> "Connection Failed: $lastError"
        !isActiveLink && (iceState == "Checking" || iceState == "Connecting" || iceState == "Reconnecting") ->
            "Connecting (${connectionPathType.ifBlank { iceState }})..."
        isRelayed -> "${connectionPathType.ifBlank { "Relay" }} (${rttMs}ms • ${"%.1f".format(packetLossPct)}% loss)"
        isActiveLink -> "${connectionPathType.ifBlank { "Direct Host" }} (${rttMs}ms • ${"%.1f".format(packetLossPct)}% loss)"
        else -> "${connectionPathType.ifBlank { "Host" }}: $iceState"
    }
}

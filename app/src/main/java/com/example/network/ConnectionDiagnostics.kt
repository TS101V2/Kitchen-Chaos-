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
    val isDirectConnected: Boolean = false,
    val selectedCandidateType: String = "None",
    val localCandidateType: String = "None",
    val remoteCandidateType: String = "None",
    val dataChannelStates: String = "mov:IDLE evt:IDLE voc:IDLE",
    val rttMs: Long = 0L,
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
    val hostPeerSummary: String = "",
    val connectionDurationSec: Long = 0L,
    val lastError: String? = null
) {
    val isRelayDetected: Boolean
        get() = selectedCandidateType.contains("relay", ignoreCase = true) ||
            localCandidateType.equals("relay", ignoreCase = true) ||
            remoteCandidateType.equals("relay", ignoreCase = true)

    fun summaryLabel(): String = when {
        !isDirectConnected && lastError != null -> "Direct P2P Failed: $lastError"
        !isDirectConnected && (iceState == "Checking" || iceState == "Connecting") -> "Establishing Direct P2P..."
        isDirectConnected -> "Direct P2P ($selectedCandidateType) • ${rttMs}ms"
        else -> "P2P $iceState"
    }
}

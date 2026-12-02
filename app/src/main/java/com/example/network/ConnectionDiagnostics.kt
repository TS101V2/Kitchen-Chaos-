package com.example.network

import androidx.annotation.Keep

@Keep
data class ConnectionDiagnostics(
    val mode: String = "Offline",
    val iceState: String = "Idle",
    val isDirectConnected: Boolean = false,
    val selectedCandidateType: String = "None",
    val rttMs: Long = 0L,
    val connectedClients: Int = 0,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L,
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val connectionDurationSec: Long = 0L,
    val lastError: String? = null
) {
    fun summaryLabel(): String = when {
        !isDirectConnected && lastError != null -> "Direct P2P Failed: $lastError"
        !isDirectConnected && iceState == "Checking" -> "Establishing Direct P2P..."
        isDirectConnected -> "Direct P2P ($selectedCandidateType) • ${rttMs}ms"
        else -> "P2P $iceState"
    }
}

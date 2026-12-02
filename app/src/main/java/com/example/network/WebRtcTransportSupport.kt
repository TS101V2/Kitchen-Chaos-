package com.example.network

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin support utilities used by AndroidWebRtcAdapter and verified directly in JVM unit tests:
 * 1. Remote ICE candidate deduplication and pre-SDP buffering per peer.
 * 2. Automatic Direct (host/srflx/prflx) + TURN Relay (relay) candidate pair evaluation.
 * 3. TX/RX bandwidth rate and packet-loss tracking.
 * 4. Actionable ICE/TURN failure diagnostics.
 */
class RemoteIceCandidateQueue<T> {
    private val seenStrings = ConcurrentHashMap<String, MutableSet<String>>()
    private val pending = ConcurrentHashMap<String, MutableList<T>>()

    fun enqueueOrApply(
        peerId: String,
        rawKey: String,
        hasRemoteDescription: Boolean,
        parse: (String) -> T?,
        apply: (T) -> Unit
    ): Boolean {
        val seen = seenStrings.computeIfAbsent(peerId) { mutableSetOf() }
        synchronized(seen) {
            if (!seen.add(rawKey)) return false
        }
        val candidate = parse(rawKey) ?: return false
        if (hasRemoteDescription) {
            apply(candidate)
        } else {
            val list = pending.computeIfAbsent(peerId) { mutableListOf() }
            synchronized(list) {
                if (list.size < MAX_BUFFERED_CANDIDATES) {
                    list.add(candidate)
                }
            }
        }
        return true
    }

    fun flushPending(peerId: String, apply: (T) -> Unit): Int {
        val list = pending[peerId] ?: return 0
        val toApply: List<T>
        synchronized(list) {
            if (list.isEmpty()) return 0
            toApply = ArrayList(list)
            list.clear()
        }
        for (cand in toApply) {
            apply(cand)
        }
        return toApply.size
    }

    fun pendingCount(peerId: String): Int {
        val list = pending[peerId] ?: return 0
        synchronized(list) { return list.size }
    }

    fun clearPeer(peerId: String) {
        seenStrings.remove(peerId)
        pending.remove(peerId)
    }

    fun clearAll() {
        seenStrings.clear()
        pending.clear()
    }

    companion object {
        const val MAX_BUFFERED_CANDIDATES = 64
    }
}

enum class NetworkPathKind {
    NONE,
    DIRECT_LAN,
    DIRECT_STUN,
    RELAYED_TURN
}

data class CandidatePairAssessment(
    val isConnected: Boolean,
    val isDirect: Boolean,
    val isRelayed: Boolean,
    val pathKind: NetworkPathKind,
    val label: String,
    val errorReason: String? = null
)

object CandidatePairEvaluator {
    fun evaluate(localType: String, remoteType: String): CandidatePairAssessment {
        val normLocal = localType.lowercase().ifBlank { "unknown" }
        val normRemote = remoteType.lowercase().ifBlank { "unknown" }
        val isRelayed = normLocal == "relay" || normRemote == "relay"
        return when {
            isRelayed -> CandidatePairAssessment(
                isConnected = true,
                isDirect = false,
                isRelayed = true,
                pathKind = NetworkPathKind.RELAYED_TURN,
                label = "Relayed via TURN ($normLocal -> $normRemote)",
                errorReason = null
            )
            normLocal == "host" && normRemote == "host" -> CandidatePairAssessment(
                isConnected = true,
                isDirect = true,
                isRelayed = false,
                pathKind = NetworkPathKind.DIRECT_LAN,
                label = "Direct LAN (host -> host)",
                errorReason = null
            )
            normLocal == "srflx" || normRemote == "srflx" || normLocal == "prflx" || normRemote == "prflx" -> CandidatePairAssessment(
                isConnected = true,
                isDirect = true,
                isRelayed = false,
                pathKind = NetworkPathKind.DIRECT_STUN,
                label = "Direct NAT ($normLocal -> $normRemote)",
                errorReason = null
            )
            else -> CandidatePairAssessment(
                isConnected = true,
                isDirect = true,
                isRelayed = false,
                pathKind = NetworkPathKind.DIRECT_STUN,
                label = "Direct ($normLocal -> $normRemote)",
                errorReason = null
            )
        }
    }
}

data class TelemetryRatesSnapshot(
    val sendRateKBps: Float,
    val recvRateKBps: Float,
    val packetLossPct: Float
)

/**
 * Computes smoothed TX/RX transfer rates (KB/s) and packet-loss percentage
 * from Ping/Pong sequence acknowledgements and WebRTC transport/RTP counters.
 */
class BandwidthAndLossTracker {
    private val lock = Any()
    private var prevSampleMs = 0L
    private var prevBytesSent = 0L
    private var prevBytesRecv = 0L
    private var sendRateKBps = 0f
    private var recvRateKBps = 0f

    private val outstandingPings = linkedMapOf<Long, Long>() // seq -> sentAtMs
    private var totalPingsEvaluated = 0L
    private var lostPings = 0L
    private var lastRtpLossPct = 0f

    fun recordPingSent(seq: Long, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            outstandingPings[seq] = nowMs
            if (outstandingPings.size > 64) {
                val oldest = outstandingPings.keys.firstOrNull()
                if (oldest != null) outstandingPings.remove(oldest)
            }
        }
    }

    fun recordPongReceived(seq: Long, clientTs: Long, nowMs: Long = System.currentTimeMillis()): Long {
        synchronized(lock) {
            outstandingPings.remove(seq)
            totalPingsEvaluated++
            return (nowMs - clientTs).coerceAtLeast(1L)
        }
    }

    fun updateSample(
        bytesSent: Long,
        bytesRecv: Long,
        rtpPacketsTotal: Long = 0L,
        rtpPacketsLost: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): TelemetryRatesSnapshot {
        synchronized(lock) {
            // Expire unanswered pings older than 3000ms as lost probes
            val it = outstandingPings.entries.iterator()
            while (it.hasNext()) {
                val (_, sentAt) = it.next()
                if (nowMs - sentAt > 3000L) {
                    it.remove()
                    totalPingsEvaluated++
                    lostPings++
                }
            }

            if (prevSampleMs > 0L && nowMs > prevSampleMs) {
                val dtSec = ((nowMs - prevSampleMs) / 1000.0).coerceAtLeast(0.1)
                val txDelta = (bytesSent - prevBytesSent).coerceAtLeast(0L)
                val rxDelta = (bytesRecv - prevBytesRecv).coerceAtLeast(0L)
                sendRateKBps = (txDelta / 1024.0 / dtSec).toFloat()
                recvRateKBps = (rxDelta / 1024.0 / dtSec).toFloat()
            }
            prevSampleMs = nowMs
            prevBytesSent = bytesSent
            prevBytesRecv = bytesRecv

            if (rtpPacketsTotal > 0L && rtpPacketsLost >= 0L) {
                lastRtpLossPct = ((rtpPacketsLost.toDouble() / rtpPacketsTotal.toDouble()) * 100.0)
                    .toFloat().coerceIn(0f, 100f)
            }

            val pingLossPct = if (totalPingsEvaluated > 0L) {
                ((lostPings.toDouble() / totalPingsEvaluated.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
            } else {
                0f
            }

            val effectiveLoss = if (rtpPacketsTotal > 0L) {
                maxOf(lastRtpLossPct, pingLossPct)
            } else {
                pingLossPct
            }

            return TelemetryRatesSnapshot(
                sendRateKBps = sendRateKBps,
                recvRateKBps = recvRateKBps,
                packetLossPct = effectiveLoss
            )
        }
    }

    fun reset() {
        synchronized(lock) {
            prevSampleMs = 0L
            prevBytesSent = 0L
            prevBytesRecv = 0L
            sendRateKBps = 0f
            recvRateKBps = 0f
            outstandingPings.clear()
            totalPingsEvaluated = 0L
            lostPings = 0L
            lastRtpLossPct = 0f
        }
    }
}

object IceFailureDiagnostics {
    fun formatSignalingTimeout(turnConfigured: Boolean): String {
        return if (turnConfigured) {
            "Host did not respond to signaling offer within 15s. The host may have closed the room or lost internet."
        } else {
            "Host did not respond to signaling offer within 15s, and no TURN relay is configured."
        }
    }

    fun formatIceFailed(peerLabel: String, turnConfigured: Boolean, turnSummary: String): String {
        return if (!turnConfigured) {
            "P2P connection failed with $peerLabel: direct NAT traversal blocked (symmetric NAT/CGNAT) and no TURN relay is configured. Set TURN_SERVER_URLS in Secrets."
        } else {
            "Connection failed with $peerLabel across both direct STUN and TURN relay ($turnSummary). Check internet connection or TURN credentials."
        }
    }
}

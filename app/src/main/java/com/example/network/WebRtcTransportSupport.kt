package com.example.network

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-Kotlin support utilities used by AndroidWebRtcAdapter and verified directly in JVM unit tests:
 * 1. Remote ICE candidate deduplication and pre-SDP buffering per peer.
 * 2. Direct-only candidate pair verification (host/srflx/prflx vs relay).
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

data class CandidatePairAssessment(
    val isDirect: Boolean,
    val label: String,
    val errorReason: String? = null
)

object DirectCandidateEvaluator {
    fun evaluate(localType: String, remoteType: String): CandidatePairAssessment {
        val normLocal = localType.lowercase()
        val normRemote = remoteType.lowercase()
        val isDirect = normLocal != "relay" && normRemote != "relay"
        if (!isDirect) {
            return CandidatePairAssessment(
                isDirect = false,
                label = "RELAY VIOLATION ($normLocal/$normRemote)",
                errorReason = "Direct-only policy rejected relayed candidate pair"
            )
        }
        val label = when {
            normLocal == "host" && normRemote == "host" -> "Direct LAN (host)"
            normLocal == "srflx" || normRemote == "srflx" -> "Direct STUN (srflx)"
            normLocal == "prflx" || normRemote == "prflx" -> "Direct Hole-Punch (prflx)"
            else -> "Direct ($normLocal/$normRemote)"
        }
        return CandidatePairAssessment(isDirect = true, label = label)
    }
}

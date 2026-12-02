package com.example.network

import com.example.BuildConfig

data class IceServerEntry(
    val urls: List<String>,
    val username: String = "",
    val password: String = ""
)

data class ResolvedIceConfiguration(
    val stunServers: List<IceServerEntry>,
    val turnServers: List<IceServerEntry>,
    val relayConfigured: Boolean,
    val relayStatus: String,
    val turnSummary: String
) {
    val allServers: List<IceServerEntry>
        get() = stunServers + turnServers
}

/**
 * Pure-Kotlin STUN + TURN ICE configuration parser.
 * Reads optional TURN endpoints & credentials injected safely via Secrets (.env / BuildConfig)
 * while guaranteeing multi-region public STUN servers for direct P2P hole punching.
 */
object IceServerConfigParser {

    val DEFAULT_STUN_URLS = listOf(
        "stun:stun.l.google.com:19302",
        "stun:stun1.l.google.com:19302",
        "stun:stun2.l.google.com:19302",
        "stun:stun3.l.google.com:19302",
        "stun:stun4.l.google.com:19302"
    )

    fun fromBuildConfig(): ResolvedIceConfiguration {
        val urls = runCatching { BuildConfig.TURN_SERVER_URLS }.getOrDefault("")
        val user = runCatching { BuildConfig.TURN_USERNAME }.getOrDefault("")
        val pass = runCatching { BuildConfig.TURN_CREDENTIAL }.getOrDefault("")
        return parse(urls, user, pass)
    }

    fun parse(
        turnUrlsRaw: String,
        turnUsername: String,
        turnPassword: String
    ): ResolvedIceConfiguration {
        val extraStun = mutableListOf<String>()
        val turnUrls = mutableListOf<String>()
        val tokens = turnUrlsRaw.split(',', ';', '\n', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        for (uri in tokens) {
            val lower = uri.lowercase()
            when {
                lower.startsWith("turn:") || lower.startsWith("turns:") -> turnUrls.add(uri)
                lower.startsWith("stun:") || lower.startsWith("stuns:") -> extraStun.add(uri)
            }
        }

        val allStunUrls = (DEFAULT_STUN_URLS + extraStun).distinct()
        val stunEntries = allStunUrls.map { IceServerEntry(urls = listOf(it)) }

        val cleanUser = turnUsername.trim().takeUnless { it.startsWith("your_turn_", ignoreCase = true) }.orEmpty()
        val cleanPass = turnPassword.trim().takeUnless { it.startsWith("your_turn_", ignoreCase = true) }.orEmpty()

        val turnEntries: List<IceServerEntry>
        val relayConfigured: Boolean
        val relayStatus: String
        val turnSummary: String

        when {
            turnUrls.isEmpty() -> {
                turnEntries = emptyList()
                relayConfigured = false
                relayStatus = "Not Configured (Direct STUN only — set TURN_SERVER_URLS in Secrets)"
                turnSummary = "None"
            }
            cleanUser.isEmpty() || cleanPass.isEmpty() -> {
                turnEntries = emptyList()
                relayConfigured = false
                relayStatus = "Misconfigured (TURN_USERNAME / TURN_CREDENTIAL missing)"
                turnSummary = summarizeTurnHosts(turnUrls)
            }
            else -> {
                turnEntries = listOf(
                    IceServerEntry(
                        urls = turnUrls,
                        username = cleanUser,
                        password = cleanPass
                    )
                )
                relayConfigured = true
                turnSummary = summarizeTurnHosts(turnUrls)
                relayStatus = "Configured & Ready ($turnSummary)"
            }
        }

        return ResolvedIceConfiguration(
            stunServers = stunEntries,
            turnServers = turnEntries,
            relayConfigured = relayConfigured,
            relayStatus = relayStatus,
            turnSummary = turnSummary
        )
    }

    private fun summarizeTurnHosts(urls: List<String>): String {
        val hosts = urls.mapNotNull { uri ->
            uri.substringAfter(':', "")
                .substringBefore('?')
                .substringBefore(':')
                .takeIf { it.isNotBlank() }
        }.distinct()
        val transports = urls.map { uri ->
            val scheme = uri.substringBefore(':').lowercase()
            val queryTransport = uri.substringAfter("transport=", "").substringBefore('&').lowercase()
            if (scheme == "turns") "TLS" else queryTransport.uppercase().ifBlank { "UDP" }
        }.distinct().joinToString("/")
        val hostStr = hosts.joinToString(", ").ifBlank { "${urls.size} endpoint(s)" }
        return "$hostStr ($transports)"
    }
}

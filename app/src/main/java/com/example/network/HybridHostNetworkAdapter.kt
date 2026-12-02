package com.example.network

import android.content.Context
import android.util.Log
import com.example.data.KitchenRepository
import com.example.data.isFirebaseConfigured
import com.example.data.safeCurrentFirebaseUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hybrid Player-Hosted Networking Adapter combining:
 * 1. Authoritative local HostSocketServer (TCP framing + UDP fast-path with TCP fallback)
 * 2. Automatic LAN / Hotspot discovery via NsdManager (mDNS) + UDP broadcast beacons
 * 3. Automatic UPnP IGD router port forwarding + STUN public IP lookup
 * 4. Optional WebSocket packet relay (when RELAY_SERVER_URL is configured)
 * 5. Optional Firebase WebRTC P2P (when Firebase is configured and user is signed in)
 *
 * The Host player's Android phone ALWAYS remains the authoritative game & lobby server.
 */
class HybridHostNetworkAdapter(
    private val context: Context,
    private val repository: KitchenRepository,
    private val scope: CoroutineScope
) : KitchenNetworkAdapter {

    private val lanDiscovery = LanDiscoveryManager(context, scope)
    val discoveredKitchens: StateFlow<List<DiscoveredKitchen>> = lanDiscovery.discoveredKitchens

    private val _hostedEndpoint = MutableStateFlow<HostEndpoint?>(null)
    val hostedEndpoint: StateFlow<HostEndpoint?> = _hostedEndpoint.asStateFlow()

    private val _latestLobbyAck = MutableStateFlow<JoinAckPacket?>(null)
    val latestLobbyAck: StateFlow<JoinAckPacket?> = _latestLobbyAck.asStateFlow()

    private var hostServer: HostSocketServer? = null
    private var guestClient: GuestSocketClient? = null
    private var relayClient: RelayTunnelClient? = null
    private var webRtcAdapter: AndroidWebRtcAdapter? = null

    private val relayPeerIds = ConcurrentHashMap.newKeySet<String>()
    private val webrtcPeerIds = ConcurrentHashMap.newKeySet<String>()
    private val directPeerIds = ConcurrentHashMap.newKeySet<String>()

    private var upnpJob: Job? = null
    private val closed = AtomicBoolean(false)

    @Volatile private var isHostRole = false
    @Volatile private var activeRoomCode = ""
    @Volatile private var activeLocalUid = ""
    @Volatile private var activeHostUid = ""
    @Volatile private var activePathLabel = "Idle"
    @Volatile private var activeUpnpStatus = "Not Checked"
    @Volatile private var activeDirectAddress = ""
    @Volatile private var guestConnectedViaSocket = false
    @Volatile private var guestConnectedViaRelay = false
    @Volatile private var guestConnectedViaWebRtc = false
    @Volatile private var guestIsLan = false
    @Volatile private var startedAtMs = 0L
    @Volatile private var lastErrorMsg: String? = null

    // Configurable pending metadata before startHost / connectClient
    private var pendingHostRoomName: String = "Chef's Kitchen"
    private var pendingHostDisplayName: String = "Host"
    private var pendingWorldIndex: Int = 0
    private var pendingLevelIndex: Int = 0
    private var pendingMaxPlayers: Int = 4
    private var pendingHandshakeHandler: ((JoinHelloPacket, Int) -> JoinAckPacket)? = null
    private var pendingOnPeerHello: ((JoinHelloPacket, Int) -> Unit)? = null

    private var pendingGuestHello: JoinHelloPacket? = null
    private var pendingDirectTargets: List<Pair<String, Int>> = emptyList()
    private var pendingRelayUrl: String = ""
    private var pendingUseWebRtcFallback: Boolean = false

    private var onClientConnectedCb: ((String) -> Unit)? = null
    private var onClientDisconnectedCb: ((String) -> Unit)? = null
    private var onHostConnectedCb: (() -> Unit)? = null
    private var onHostDisconnectedCb: ((String) -> Unit)? = null
    private var onPacketReceivedCb: ((String, String, Boolean) -> Unit)? = null
    private var onVoicePacketReceivedCb: ((String, String) -> Unit)? = null
    private var onDiagnosticsUpdatedCb: ((ConnectionDiagnostics) -> Unit)? = null

    @Volatile
    private var diagnosticsSnapshot = ConnectionDiagnostics()

    fun startLanDiscovery() {
        lanDiscovery.startDiscovery()
    }

    fun stopLanDiscovery() {
        lanDiscovery.stopDiscovery()
    }

    fun configureHostRoom(
        roomName: String,
        hostDisplayName: String,
        worldIndex: Int,
        levelIndex: Int,
        maxPlayers: Int,
        onHandshakeHello: (JoinHelloPacket, Int) -> JoinAckPacket,
        onPeerHello: (JoinHelloPacket, Int) -> Unit = { _, _ -> }
    ) {
        pendingHostRoomName = roomName
        pendingHostDisplayName = hostDisplayName
        pendingWorldIndex = worldIndex
        pendingLevelIndex = levelIndex
        pendingMaxPlayers = maxPlayers
        pendingHandshakeHandler = onHandshakeHello
        pendingOnPeerHello = onPeerHello
    }

    fun updateHostedLobbyMetadata(
        roomName: String,
        worldIndex: Int,
        levelIndex: Int,
        playerCount: Int,
        status: String
    ) {
        val current = _hostedEndpoint.value ?: return
        val updated = current.copy(
            roomName = roomName,
            worldIndex = worldIndex,
            levelIndex = levelIndex,
            playerCount = playerCount.coerceIn(1, current.maxPlayers),
            status = status
        )
        _hostedEndpoint.value = updated
        lanDiscovery.updateAdvertisingEndpoint(updated)
    }

    fun configureGuestJoin(
        hello: JoinHelloPacket,
        directTargets: List<Pair<String, Int>>,
        relayUrl: String = RelayConfigParser.resolveRelayUrl(),
        useWebRtcFallback: Boolean = false
    ) {
        pendingGuestHello = hello
        pendingDirectTargets = directTargets
        pendingRelayUrl = RelayConfigParser.resolveRelayUrl(relayUrl)
        pendingUseWebRtcFallback = useWebRtcFallback
    }

    override fun startHost(
        roomCode: String,
        hostUid: String,
        onClientConnected: (clientUid: String) -> Unit,
        onClientDisconnected: (clientUid: String) -> Unit,
        onPacketReceived: (senderUid: String, packetJson: String, isReliable: Boolean) -> Unit,
        onDiagnosticsUpdated: (diagnostics: ConnectionDiagnostics) -> Unit,
        onVoicePacketReceived: ((senderUid: String, packetJson: String) -> Unit)?
    ) {
        disconnectInternal(notifyGuest = false)
        closed.set(false)
        isHostRole = true
        activeRoomCode = roomCode
        activeLocalUid = hostUid
        activeHostUid = hostUid
        startedAtMs = System.currentTimeMillis()
        lastErrorMsg = null
        activeUpnpStatus = "Checking Router UPnP..."

        onClientConnectedCb = onClientConnected
        onClientDisconnectedCb = onClientDisconnected
        onPacketReceivedCb = onPacketReceived
        onVoicePacketReceivedCb = onVoicePacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        val server = HostSocketServer(
            roomCode = roomCode,
            hostUid = hostUid,
            maxPlayers = pendingMaxPlayers,
            onHandshakeHello = { hello, colorSlot ->
                val baseAck = pendingHandshakeHandler?.invoke(hello, colorSlot)
                    ?: JoinAckPacket(accepted = true, assignedColorIndex = colorSlot)
                baseAck.copy(endpoint = _hostedEndpoint.value)
            },
            onClientConnected = { clientUid, hello ->
                directPeerIds.add(clientUid)
                pendingOnPeerHello?.invoke(hello, _hostedEndpoint.value?.playerCount ?: 1)
                onClientConnectedCb?.invoke(clientUid)
                emitDiagnostics()
            },
            onClientDisconnected = { clientUid ->
                directPeerIds.remove(clientUid)
                onClientDisconnectedCb?.invoke(clientUid)
                emitDiagnostics()
            },
            onPacketReceived = { senderUid, packetJson, isReliable ->
                onPacketReceivedCb?.invoke(senderUid, packetJson, isReliable)
            },
            onVoicePacketReceived = { senderUid, packetJson ->
                val cb = onVoicePacketReceivedCb
                if (cb != null) cb.invoke(senderUid, packetJson)
                else onPacketReceivedCb?.invoke(senderUid, packetJson, false)
            },
            onMetricsUpdated = { _, rttMs, sentB, recvB, sentP, recvP ->
                updateHostSocketMetrics(rttMs, sentB, recvB, sentP, recvP)
            }
        )
        hostServer = server

        val (tcpPort, udpPort) = server.start(preferredTcpPort = 0, preferredUdpPort = 0)
        val localIps = LanDiscoveryManager.enumerateLocalIpv4Addresses()
        val configuredRelay = RelayConfigParser.resolveRelayUrl()
        val initialEp = HostEndpoint(
            roomCode = roomCode,
            roomName = pendingHostRoomName,
            hostUid = hostUid,
            hostName = pendingHostDisplayName,
            worldIndex = pendingWorldIndex,
            levelIndex = pendingLevelIndex,
            maxPlayers = pendingMaxPlayers,
            playerCount = 1,
            status = "waiting",
            localIps = localIps,
            tcpPort = tcpPort,
            udpPort = udpPort,
            relayUrl = configuredRelay,
            relayConfigured = configuredRelay.isNotBlank()
        )
        _hostedEndpoint.value = initialEp
        activeDirectAddress = initialEp.shareAddress()
        activePathLabel = if (localIps.isNotEmpty()) {
            "Host Socket (${localIps.first()}:$tcpPort)"
        } else {
            "Host Socket (:$tcpPort)"
        }
        lanDiscovery.startAdvertising(initialEp)

        // Optional Relay tunnel if configured
        if (configuredRelay.isNotBlank()) {
            val relay = RelayTunnelClient(
                relayUrl = configuredRelay,
                roomCode = roomCode,
                localUid = hostUid,
                isHost = true,
                onConnected = {
                    Log.i(TAG, "Host registered on relay tunnel for $roomCode")
                    emitDiagnostics()
                },
                onPeerConnected = { peerUid, hello ->
                    relayPeerIds.add(peerUid)
                    if (hello != null) {
                        pendingOnPeerHello?.invoke(hello, (totalConnectedPeers() + 1).coerceAtMost(4))
                    }
                    onClientConnectedCb?.invoke(peerUid)
                    emitDiagnostics()
                },
                onPeerDisconnected = { peerUid, _ ->
                    if (relayPeerIds.remove(peerUid)) {
                        onClientDisconnectedCb?.invoke(peerUid)
                        emitDiagnostics()
                    }
                },
                onPacketReceived = { senderUid, payloadJson, isReliable ->
                    onPacketReceivedCb?.invoke(senderUid, payloadJson, isReliable)
                },
                onVoiceReceived = { senderUid, payloadJson ->
                    val cb = onVoicePacketReceivedCb
                    if (cb != null) cb.invoke(senderUid, payloadJson)
                    else onPacketReceivedCb?.invoke(senderUid, payloadJson, false)
                }
            )
            relayClient = relay
            relay.connect()
        }

        // Optional WebRTC signaling for signed-in Firebase rooms
        val canUseFirebase = isFirebaseConfigured(context) && safeCurrentFirebaseUser(context) != null
        if (canUseFirebase) {
            val rtc = AndroidWebRtcAdapter(context, repository, scope)
            webRtcAdapter = rtc
            rtc.startHost(
                roomCode = roomCode,
                hostUid = hostUid,
                onClientConnected = { clientUid ->
                    webrtcPeerIds.add(clientUid)
                    onClientConnectedCb?.invoke(clientUid)
                    emitDiagnostics()
                },
                onClientDisconnected = { clientUid ->
                    if (webrtcPeerIds.remove(clientUid)) {
                        onClientDisconnectedCb?.invoke(clientUid)
                        emitDiagnostics()
                    }
                },
                onPacketReceived = { senderUid, json, isReliable ->
                    onPacketReceivedCb?.invoke(senderUid, json, isReliable)
                },
                onDiagnosticsUpdated = { _ -> emitDiagnostics() },
                onVoicePacketReceived = { senderUid, json ->
                    onVoicePacketReceivedCb?.invoke(senderUid, json)
                }
            )
        }

        // Background UPnP IGD port forward + public IP check (non-blocking)
        upnpJob?.cancel()
        upnpJob = scope.launch(Dispatchers.IO) {
            val primaryLan = localIps.firstOrNull().orEmpty()
            val upnpRes = UpnpPortMapper.tryOpenPortMapping(primaryLan, tcpPort, udpPort)
            if (closed.get()) return@launch
            activeUpnpStatus = upnpRes.statusMessage
            val currentEp = _hostedEndpoint.value
            if (currentEp != null && currentEp.roomCode == roomCode) {
                val updatedEp = currentEp.copy(
                    publicIp = upnpRes.externalIp,
                    upnpMapped = upnpRes.success
                )
                _hostedEndpoint.value = updatedEp
                activeDirectAddress = updatedEp.shareAddress()
                lanDiscovery.updateAdvertisingEndpoint(updatedEp)
            }
            emitDiagnostics()
        }

        emitDiagnostics()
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
        disconnectInternal(notifyGuest = false)
        closed.set(false)
        isHostRole = false
        activeRoomCode = roomCode
        activeLocalUid = clientUid
        activeHostUid = hostUid
        startedAtMs = System.currentTimeMillis()
        lastErrorMsg = null
        guestConnectedViaSocket = false
        guestConnectedViaRelay = false
        guestConnectedViaWebRtc = false

        onHostConnectedCb = onConnected
        onHostDisconnectedCb = onDisconnected
        onPacketReceivedCb = onPacketReceived
        onVoicePacketReceivedCb = onVoicePacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        val targets = pendingDirectTargets
        val hello = (pendingGuestHello ?: JoinHelloPacket(userId = clientUid, displayName = "Chef", roomCode = roomCode))
            .copy(userId = clientUid, roomCode = roomCode)
        val relayUrl = pendingRelayUrl.ifBlank { RelayConfigParser.resolveRelayUrl() }

        if (targets.isNotEmpty()) {
            activePathLabel = "Connecting Direct (${targets.first().first}:${targets.first().second})"
            emitDiagnostics()
            val gClient = GuestSocketClient(
                roomCode = roomCode,
                helloPacket = hello,
                onConnected = { ack, hostIp, hostPort, isLan ->
                    guestConnectedViaSocket = true
                    guestIsLan = isLan
                    activeDirectAddress = "$hostIp:$hostPort"
                    activePathLabel = if (isLan) "LAN Direct ($hostIp:$hostPort)" else "UPnP Direct ($hostIp:$hostPort)"
                    _latestLobbyAck.value = ack
                    emitDiagnostics()
                    onHostConnectedCb?.invoke()
                },
                onDisconnected = { reason ->
                    val hadSocket = guestConnectedViaSocket
                    guestConnectedViaSocket = false
                    if (!hadSocket && relayUrl.isNotBlank()) {
                        Log.i(TAG, "Direct socket failed ($reason); attempting Relay fallback")
                        startGuestRelay(roomCode, clientUid, hello, relayUrl)
                    } else if (!hadSocket && canAttemptWebRtc(hostUid)) {
                        Log.i(TAG, "Direct socket failed ($reason); attempting WebRTC fallback")
                        startGuestWebRtc(roomCode, clientUid, hostUid)
                    } else {
                        lastErrorMsg = reason
                        emitDiagnostics()
                        onHostDisconnectedCb?.invoke(reason)
                    }
                },
                onPacketReceived = { senderUid, json, reliable ->
                    onPacketReceivedCb?.invoke(senderUid, json, reliable)
                },
                onVoicePacketReceived = { senderUid, json ->
                    val cb = onVoicePacketReceivedCb
                    if (cb != null) cb.invoke(senderUid, json)
                    else onPacketReceivedCb?.invoke(senderUid, json, false)
                },
                onMetricsUpdated = { rttMs, lossPct, txKBps, rxKBps, sentB, recvB, sentP, recvP, udpOk ->
                    updateGuestMetrics(rttMs, lossPct, txKBps, rxKBps, sentB, recvB, sentP, recvP, udpOk)
                }
            )
            guestClient = gClient
            gClient.connect(targets)
            return
        }

        if (relayUrl.isNotBlank()) {
            startGuestRelay(roomCode, clientUid, hello, relayUrl)
            return
        }

        if (canAttemptWebRtc(hostUid)) {
            startGuestWebRtc(roomCode, clientUid, hostUid)
            return
        }

        lastErrorMsg = "Host is on another network without direct IP/UPnP, Relay, or Firebase sign-in."
        emitDiagnostics()
        onHostDisconnectedCb?.invoke(lastErrorMsg!!)
    }

    private fun canAttemptWebRtc(hostUid: String): Boolean {
        return pendingUseWebRtcFallback &&
            hostUid.isNotBlank() &&
            !hostUid.startsWith("local_") &&
            isFirebaseConfigured(context) &&
            safeCurrentFirebaseUser(context) != null
    }

    private fun startGuestRelay(
        roomCode: String,
        clientUid: String,
        hello: JoinHelloPacket,
        relayUrl: String
    ) {
        activePathLabel = "Connecting Relay..."
        emitDiagnostics()
        val relay = RelayTunnelClient(
            relayUrl = relayUrl,
            roomCode = roomCode,
            localUid = clientUid,
            isHost = false,
            helloPacket = hello,
            onConnected = {
                guestConnectedViaRelay = true
                activePathLabel = "Relay Tunnel"
                emitDiagnostics()
                onHostConnectedCb?.invoke()
            },
            onPacketReceived = { senderUid, json, isReliable ->
                onPacketReceivedCb?.invoke(senderUid, json, isReliable)
            },
            onVoiceReceived = { senderUid, json ->
                val cb = onVoicePacketReceivedCb
                if (cb != null) cb.invoke(senderUid, json)
                else onPacketReceivedCb?.invoke(senderUid, json, false)
            },
            onFailure = { reason ->
                val hadRelay = guestConnectedViaRelay
                guestConnectedViaRelay = false
                if (!hadRelay && canAttemptWebRtc(activeHostUid)) {
                    startGuestWebRtc(roomCode, clientUid, activeHostUid)
                } else {
                    lastErrorMsg = reason
                    emitDiagnostics()
                    onHostDisconnectedCb?.invoke(reason)
                }
            }
        )
        relayClient = relay
        relay.connect()
    }

    private fun startGuestWebRtc(roomCode: String, clientUid: String, hostUid: String) {
        activePathLabel = "WebRTC ICE..."
        emitDiagnostics()
        val rtc = AndroidWebRtcAdapter(context, repository, scope)
        webRtcAdapter = rtc
        rtc.connectClient(
            roomCode = roomCode,
            clientUid = clientUid,
            hostUid = hostUid,
            onConnected = {
                guestConnectedViaWebRtc = true
                activePathLabel = "WebRTC P2P"
                emitDiagnostics()
                onHostConnectedCb?.invoke()
            },
            onDisconnected = { reason ->
                guestConnectedViaWebRtc = false
                lastErrorMsg = reason
                emitDiagnostics()
                onHostDisconnectedCb?.invoke(reason)
            },
            onPacketReceived = { senderUid, json, isReliable ->
                onPacketReceivedCb?.invoke(senderUid, json, isReliable)
            },
            onDiagnosticsUpdated = { d ->
                diagnosticsSnapshot = d.copy(
                    hostDirectAddress = activeDirectAddress,
                    upnpStatus = activeUpnpStatus
                )
                onDiagnosticsUpdatedCb?.invoke(diagnosticsSnapshot)
            },
            onVoicePacketReceived = { senderUid, json ->
                onVoicePacketReceivedCb?.invoke(senderUid, json)
            }
        )
    }

    override fun sendUnreliableToHost(packetJson: String) {
        when {
            guestConnectedViaSocket -> guestClient?.sendUnreliable(packetJson)
            guestConnectedViaRelay -> relayClient?.sendToPeer(activeHostUid, "u", packetJson)
            guestConnectedViaWebRtc -> webRtcAdapter?.sendUnreliableToHost(packetJson)
        }
    }

    override fun sendReliableToHost(packetJson: String) {
        when {
            guestConnectedViaSocket -> guestClient?.sendReliable(packetJson)
            guestConnectedViaRelay -> relayClient?.sendToPeer(activeHostUid, "r", packetJson)
            guestConnectedViaWebRtc -> webRtcAdapter?.sendReliableToHost(packetJson)
        }
    }

    override fun sendVoiceToHost(packetJson: String) {
        when {
            guestConnectedViaSocket -> guestClient?.sendVoice(packetJson)
            guestConnectedViaRelay -> relayClient?.sendToPeer(activeHostUid, "v", packetJson)
            guestConnectedViaWebRtc -> webRtcAdapter?.sendVoiceToHost(packetJson)
        }
    }

    override fun broadcastUnreliableToClients(packetJson: String) {
        hostServer?.broadcastUnreliable(packetJson)
        if (relayPeerIds.isNotEmpty()) relayClient?.sendToPeer(null, "u", packetJson)
        if (webrtcPeerIds.isNotEmpty()) webRtcAdapter?.broadcastUnreliableToClients(packetJson)
    }

    override fun broadcastReliableToClients(packetJson: String) {
        hostServer?.broadcastReliable(packetJson)
        if (relayPeerIds.isNotEmpty()) relayClient?.sendToPeer(null, "r", packetJson)
        if (webrtcPeerIds.isNotEmpty()) webRtcAdapter?.broadcastReliableToClients(packetJson)
    }

    override fun broadcastVoiceToClients(packetJson: String, excludeUid: String?) {
        hostServer?.broadcastVoice(packetJson, excludeUid)
        if (relayPeerIds.isNotEmpty()) {
            for (peer in relayPeerIds) {
                if (excludeUid != null && peer == excludeUid) continue
                relayClient?.sendToPeer(peer, "v", packetJson)
            }
        }
        if (webrtcPeerIds.isNotEmpty()) webRtcAdapter?.broadcastVoiceToClients(packetJson, excludeUid)
    }

    override fun sendReliableToClient(clientUid: String, packetJson: String) {
        when {
            directPeerIds.contains(clientUid) -> hostServer?.sendReliableToClient(clientUid, packetJson)
            relayPeerIds.contains(clientUid) -> relayClient?.sendToPeer(clientUid, "r", packetJson)
            webrtcPeerIds.contains(clientUid) -> webRtcAdapter?.sendReliableToClient(clientUid, packetJson)
            else -> {
                hostServer?.sendReliableToClient(clientUid, packetJson)
                relayClient?.sendToPeer(clientUid, "r", packetJson)
            }
        }
    }

    private fun totalConnectedPeers(): Int =
        (directPeerIds + relayPeerIds + webrtcPeerIds).size

    private fun updateHostSocketMetrics(
        rttMs: Long,
        sentB: Long,
        recvB: Long,
        sentP: Long,
        recvP: Long
    ) {
        val dur = if (startedAtMs > 0L) (System.currentTimeMillis() - startedAtMs) / 1000L else 0L
        diagnosticsSnapshot = diagnosticsSnapshot.copy(
            mode = "Host (Phone Server)",
            role = "Host",
            roomCode = activeRoomCode,
            localUid = activeLocalUid,
            iceState = "Hosting",
            iceGatheringState = if (lanDiscovery.lanAdvertisingActive.value) "LAN + Sockets" else "Sockets",
            isConnected = true,
            isDirectConnected = directPeerIds.isNotEmpty() || webrtcPeerIds.isNotEmpty(),
            isRelayed = relayPeerIds.isNotEmpty() && directPeerIds.isEmpty(),
            connectionPathType = activePathLabel,
            relayStatus = if (RelayConfigParser.resolveRelayUrl().isNotBlank()) "Relay Ready" else "Direct Socket + LAN",
            dataChannelStates = "tcp:OPEN udp:READY voc:OPEN",
            voiceReady = true,
            rttMs = rttMs,
            connectedClients = totalConnectedPeers(),
            packetsSent = sentP,
            packetsReceived = recvP,
            bytesSent = sentB,
            bytesReceived = recvB,
            hostDirectAddress = activeDirectAddress,
            upnpStatus = activeUpnpStatus,
            lanBroadcastActive = lanDiscovery.lanAdvertisingActive.value,
            connectionDurationSec = dur,
            lastError = lastErrorMsg
        )
        onDiagnosticsUpdatedCb?.invoke(diagnosticsSnapshot)
    }

    private fun updateGuestMetrics(
        rttMs: Long,
        lossPct: Float,
        txKBps: Float,
        rxKBps: Float,
        sentB: Long,
        recvB: Long,
        sentP: Long,
        recvP: Long,
        udpOk: Boolean
    ) {
        val dur = if (startedAtMs > 0L) (System.currentTimeMillis() - startedAtMs) / 1000L else 0L
        diagnosticsSnapshot = diagnosticsSnapshot.copy(
            mode = "Guest (Direct Client)",
            role = "Guest",
            roomCode = activeRoomCode,
            localUid = activeLocalUid,
            iceState = if (guestConnectedViaSocket) "Connected" else "Disconnected",
            iceGatheringState = if (udpOk) "TCP+UDP" else "TCP",
            isConnected = guestConnectedViaSocket || guestConnectedViaRelay || guestConnectedViaWebRtc,
            isDirectConnected = guestConnectedViaSocket || guestConnectedViaWebRtc,
            isRelayed = guestConnectedViaRelay,
            connectionPathType = activePathLabel,
            relayStatus = if (guestConnectedViaRelay) "Active Relay" else "Direct Socket",
            selectedCandidateType = if (guestIsLan) "lan" else "wan",
            dataChannelStates = "tcp:OPEN ${if (udpOk) "udp:OPEN" else "udp:FALLBACK"} voc:OPEN",
            voiceReady = guestConnectedViaSocket || guestConnectedViaRelay || guestConnectedViaWebRtc,
            rttMs = rttMs,
            packetLossPct = lossPct,
            sendRateKBps = txKBps,
            recvRateKBps = rxKBps,
            connectedClients = if (guestConnectedViaSocket || guestConnectedViaRelay || guestConnectedViaWebRtc) 1 else 0,
            packetsSent = sentP,
            packetsReceived = recvP,
            bytesSent = sentB,
            bytesReceived = recvB,
            hostDirectAddress = activeDirectAddress,
            upnpStatus = activeUpnpStatus,
            connectionDurationSec = dur,
            lastError = lastErrorMsg
        )
        onDiagnosticsUpdatedCb?.invoke(diagnosticsSnapshot)
    }

    private fun emitDiagnostics() {
        val dur = if (startedAtMs > 0L) (System.currentTimeMillis() - startedAtMs) / 1000L else 0L
        val active = if (isHostRole) hostServer != null else (guestConnectedViaSocket || guestConnectedViaRelay || guestConnectedViaWebRtc)
        diagnosticsSnapshot = diagnosticsSnapshot.copy(
            mode = if (closed.get()) "Offline" else if (isHostRole) "Host (Phone Server)" else "Guest (Direct Client)",
            role = if (closed.get()) "Offline" else if (isHostRole) "Host" else "Guest",
            roomCode = activeRoomCode,
            localUid = activeLocalUid,
            iceState = when {
                closed.get() -> "Closed"
                isHostRole -> "Hosting"
                active -> "Connected"
                else -> "Connecting"
            },
            isConnected = active,
            isDirectConnected = if (isHostRole) (hostServer != null) else (guestConnectedViaSocket || guestConnectedViaWebRtc),
            isRelayed = if (isHostRole) (relayPeerIds.isNotEmpty() && directPeerIds.isEmpty()) else guestConnectedViaRelay,
            connectionPathType = activePathLabel,
            voiceReady = active,
            connectedClients = if (isHostRole) totalConnectedPeers() else if (active) 1 else 0,
            hostDirectAddress = activeDirectAddress,
            upnpStatus = activeUpnpStatus,
            lanBroadcastActive = lanDiscovery.lanAdvertisingActive.value,
            connectionDurationSec = dur,
            lastError = lastErrorMsg
        )
        onDiagnosticsUpdatedCb?.invoke(diagnosticsSnapshot)
    }

    override fun getDiagnostics(): ConnectionDiagnostics = diagnosticsSnapshot

    override fun disconnect() {
        disconnectInternal(notifyGuest = false)
    }

    private fun disconnectInternal(notifyGuest: Boolean) {
        closed.set(true)
        upnpJob?.cancel()
        upnpJob = null
        val prevEp = _hostedEndpoint.value
        if (isHostRole && prevEp != null && prevEp.upnpMapped) {
            scope.launch(Dispatchers.IO) {
                UpnpPortMapper.removePortMapping(prevEp.tcpPort, prevEp.udpPort)
            }
        }
        lanDiscovery.stopAdvertising()
        _hostedEndpoint.value = null
        _latestLobbyAck.value = null
        hostServer?.stop()
        hostServer = null
        guestClient?.disconnect(notify = notifyGuest)
        guestClient = null
        relayClient?.close()
        relayClient = null
        webRtcAdapter?.disconnect()
        webRtcAdapter = null

        directPeerIds.clear()
        relayPeerIds.clear()
        webrtcPeerIds.clear()
        guestConnectedViaSocket = false
        guestConnectedViaRelay = false
        guestConnectedViaWebRtc = false
        activePathLabel = "Idle"
        emitDiagnostics()
    }

    companion object {
        private const val TAG = "HybridNetAdapter"

        /**
         * Parses direct address formats:
         * - "192.168.1.42:41234"
         * - "192.168.1.42 41234"
         * - "kitchenchaos://join?ip=192.168.1.42&port=41234&code=CHEF42"
         */
        fun parseDirectAddress(raw: String): Pair<String, Int>? {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return null

            if (trimmed.startsWith("kitchenchaos://", ignoreCase = true)) {
                val query = trimmed.substringAfter('?', "")
                val params = query.split('&').mapNotNull { part ->
                    val kv = part.split('=', limit = 2)
                    if (kv.size == 2) kv[0].lowercase() to kv[1] else null
                }.toMap()
                val ip = params["ip"]?.trim().orEmpty()
                val port = params["port"]?.trim()?.toIntOrNull() ?: 0
                if (ip.isNotBlank() && port in 1..65535) return ip to port
                return null
            }

            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx > 0 && colonIdx < trimmed.length - 1) {
                val hostPart = trimmed.substring(0, colonIdx).trim().removePrefix("[").removeSuffix("]")
                val portPart = trimmed.substring(colonIdx + 1).trim().toIntOrNull()
                if (hostPart.isNotBlank() && portPart != null && portPart in 1..65535) {
                    return hostPart to portPart
                }
            }
            val spaceParts = trimmed.split(Regex("\\s+"))
            if (spaceParts.size == 2) {
                val portPart = spaceParts[1].toIntOrNull()
                if (spaceParts[0].isNotBlank() && portPart != null && portPart in 1..65535) {
                    return spaceParts[0] to portPart
                }
            }
            return null
        }

        fun buildShareUri(endpoint: HostEndpoint): String {
            val ip = endpoint.publicIp.takeIf { endpoint.upnpMapped && it.isNotBlank() }
                ?: endpoint.primaryLanIp()
            return if (ip.isNotBlank() && endpoint.tcpPort > 0) {
                "kitchenchaos://join?ip=$ip&port=${endpoint.tcpPort}&code=${endpoint.roomCode}"
            } else {
                endpoint.roomCode
            }
        }
    }
}

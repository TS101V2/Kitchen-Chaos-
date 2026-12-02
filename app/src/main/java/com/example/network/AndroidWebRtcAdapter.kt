package com.example.network

import android.content.Context
import android.util.Log
import com.example.data.KitchenRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class AndroidWebRtcAdapter(
    private val context: Context,
    private val repository: KitchenRepository,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) : KitchenNetworkAdapter {

    private var factory: PeerConnectionFactory? = null
    private var isHost = false
    private var myUid = ""
    private var currentRoomCode = ""
    private var signalingJob: Job? = null
    private var heartbeatPingJob: Job? = null

    private var onClientConnectedCb: ((String) -> Unit)? = null
    private var onClientDisconnectedCb: ((String) -> Unit)? = null
    private var onHostConnectedCb: (() -> Unit)? = null
    private var onHostDisconnectedCb: ((String) -> Unit)? = null
    private var onPacketReceivedCb: ((String, String, Boolean) -> Unit)? = null
    private var onDiagnosticsUpdatedCb: ((ConnectionDiagnostics) -> Unit)? = null

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val movementChannels = ConcurrentHashMap<String, DataChannel>()
    private val eventChannels = ConcurrentHashMap<String, DataChannel>()
    private val seenRemoteCandidates = ConcurrentHashMap<String, MutableSet<String>>()
    private val pendingLocalCandidates = ConcurrentHashMap<String, MutableList<String>>()

    private var hostCandidateType = "Direct STUN"
    private var isDirectEstablished = false
    private var pingSeq = 0L
    private var lastRttMs = 0L
    private var packetsSentCount = 0L
    private var packetsRecvCount = 0L
    private var bytesSentCount = 0L
    private var bytesRecvCount = 0L
    private var connectionStartTime = 0L
    private val closed = AtomicBoolean(false)

    init {
        ensureFactoryInitialized(context)
    }

    private fun ensureFactoryInitialized(ctx: Context) {
        if (factory == null) {
            try {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(ctx.applicationContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                val options = PeerConnectionFactory.Options()
                factory = PeerConnectionFactory.builder()
                    .setOptions(options)
                    .createPeerConnectionFactory()
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize WebRTC factory", e)
            }
        }
    }

    private fun buildRtcConfig(): PeerConnection.RTCConfiguration {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        return PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }
    }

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
        closed.set(false)
        connectionStartTime = System.currentTimeMillis()

        onClientConnectedCb = onClientConnected
        onClientDisconnectedCb = onClientDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        emitDiagnostics("Host (P2P Server)", "Listening", isDirect = false)

        signalingJob?.cancel()
        signalingJob = scope.launch {
            repository.observeAllSignalingForRoom(roomCode).collect { list ->
                if (closed.get()) return@collect
                for (sig in list) {
                    val peerId = sig.peerId
                    if (peerId.isBlank() || peerId == myUid) continue

                    // New offer from client
                    if (sig.status == "offering" && sig.offer.isNotBlank()) {
                        val existingPc = peerConnections[peerId]
                        if (existingPc == null) {
                            handleIncomingClientOffer(roomCode, sig.peerId, sig.offer)
                        }
                    }

                    // Handle incoming client candidates
                    val seenSet = seenRemoteCandidates.computeIfAbsent(peerId) { mutableSetOf() }
                    val pc = peerConnections[peerId]
                    if (pc != null) {
                        for (candStr in sig.clientCandidates) {
                            if (seenSet.add(candStr)) {
                                parseAndApplyCandidate(pc, candStr)
                            }
                        }
                    }
                }
            }
        }

        startPingLoop()
    }

    private fun handleIncomingClientOffer(roomCode: String, clientUid: String, offerSdp: String) {
        val f = factory ?: return
        val rtcConfig = buildRtcConfig()

        val pcObserver = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val serialized = serializeCandidate(candidate)
                queueOrSendCandidate(roomCode, clientUid, serialized, isHostCandidate = true)
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "Host PC IceState with $clientUid: $state")
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        isDirectEstablished = true
                        emitDiagnostics("Host (P2P Server)", "Connected", isDirect = true)
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        emitDiagnostics("Host (P2P Server)", "Client Disconnected", isDirect = false)
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        emitDiagnostics("Host (P2P Server)", "ICE Failed", isDirect = false, err = "Direct P2P NAT connection failed with $clientUid")
                        onClientDisconnectedCb?.invoke(clientUid)
                    }
                    else -> Unit
                }
            }

            override fun onDataChannel(dc: DataChannel) {
                Log.d(TAG, "Host received DataChannel '${dc.label()}' from $clientUid")
                val isReliable = dc.label() == "events"
                if (isReliable) {
                    eventChannels[clientUid] = dc
                } else {
                    movementChannels[clientUid] = dc
                }

                dc.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {}
                    override fun onStateChange() {
                        if (dc.state() == DataChannel.State.OPEN) {
                            emitDiagnostics("Host (P2P Server)", "Connected", isDirect = true)
                            onClientConnectedCb?.invoke(clientUid)
                        }
                    }

                    override fun onMessage(buffer: DataChannel.Buffer) {
                        val bytes = ByteArray(buffer.data.remaining())
                        buffer.data.get(bytes)
                        packetsRecvCount++
                        bytesRecvCount += bytes.size
                        val text = String(bytes, Charsets.UTF_8)
                        handlePacketInternal(clientUid, text, isReliable)
                    }
                })
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {}
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out org.webrtc.MediaStream>) {}
        }

        val pc = f.createPeerConnection(rtcConfig, pcObserver) ?: return
        peerConnections[clientUid] = pc

        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                scope.launch {
                                    repository.publishSignalingAnswer(roomCode, clientUid, desc.description)
                                    flushPendingCandidates(roomCode, clientUid, isHostCandidate = true)
                                }
                            }
                        }, desc)
                    }
                }, MediaConstraints())
            }
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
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
        closed.set(false)
        connectionStartTime = System.currentTimeMillis()

        onHostConnectedCb = onConnected
        onHostDisconnectedCb = onDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        emitDiagnostics("Client (P2P)", "Connecting", isDirect = false)

        val f = factory
        if (f == null) {
            onDisconnected("WebRTC factory could not be initialized")
            return
        }

        val rtcConfig = buildRtcConfig()
        val pcObserver = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val serialized = serializeCandidate(candidate)
                queueOrSendCandidate(roomCode, clientUid, serialized, isHostCandidate = false)
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "Client PC IceState: $state")
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        isDirectEstablished = true
                        emitDiagnostics("Client (P2P Connected)", "Connected", isDirect = true)
                        onHostConnectedCb?.invoke()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        emitDiagnostics("Client (P2P)", "Disconnected", isDirect = false)
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        val err = "Direct P2P NAT connection failed. Networks cannot route directly via STUN."
                        emitDiagnostics("Client (P2P)", "Failed", isDirect = false, err = err)
                        onHostDisconnectedCb?.invoke(err)
                    }
                    else -> Unit
                }
            }

            override fun onDataChannel(dc: DataChannel) {}
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {}
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out org.webrtc.MediaStream>) {}
        }

        val pc = f.createPeerConnection(rtcConfig, pcObserver)
        if (pc == null) {
            onDisconnected("Unable to create PeerConnection")
            return
        }
        peerConnections[hostUid] = pc

        // 1. Unreliable, unordered channel for rapid movement inputs
        val unregInit = DataChannel.Init().apply {
            ordered = false
            maxRetransmits = 0
        }
        val movDc = pc.createDataChannel("movement", unregInit)
        movementChannels[hostUid] = movDc
        setupDataChannelObserver(movDc, hostUid, isReliable = false)

        // 2. Reliable, ordered channel for actions & phase transitions
        val relInit = DataChannel.Init().apply {
            ordered = true
        }
        val evtDc = pc.createDataChannel("events", relInit)
        eventChannels[hostUid] = evtDc
        setupDataChannelObserver(evtDc, hostUid, isReliable = true)

        // Create SDP Offer
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        scope.launch {
                            repository.publishSignalingOffer(
                                roomCode = roomCode,
                                peerId = clientUid,
                                hostId = hostUid,
                                offerSdp = desc.description,
                                memberUids = listOf(hostUid, clientUid)
                            )
                            flushPendingCandidates(roomCode, clientUid, isHostCandidate = false)
                        }
                    }
                }, desc)
            }
        }, MediaConstraints())

        // Observe signaling document for host answer and host candidates
        signalingJob?.cancel()
        signalingJob = scope.launch {
            repository.observeSignalingForPeer(roomCode, clientUid).collect { sig ->
                if (closed.get() || sig == null) return@collect

                if (sig.answer.isNotBlank() && pc.remoteDescription == null) {
                    pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            Log.d(TAG, "Client applied Host Answer successfully")
                        }
                    }, SessionDescription(SessionDescription.Type.ANSWER, sig.answer))
                }

                val seenSet = seenRemoteCandidates.computeIfAbsent(hostUid) { mutableSetOf() }
                for (candStr in sig.hostCandidates) {
                    if (seenSet.add(candStr)) {
                        parseAndApplyCandidate(pc, candStr)
                    }
                }
            }
        }

        startPingLoop()
    }

    private fun setupDataChannelObserver(dc: DataChannel, peerId: String, isReliable: Boolean) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}

            override fun onStateChange() {
                Log.d(TAG, "DataChannel '${dc.label()}' state: ${dc.state()}")
                if (dc.state() == DataChannel.State.OPEN) {
                    isDirectEstablished = true
                    emitDiagnostics(if (isHost) "Host (P2P Server)" else "Client (P2P Connected)", "Connected", isDirect = true)
                    if (!isHost) onHostConnectedCb?.invoke()
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                packetsRecvCount++
                bytesRecvCount += bytes.size
                val text = String(bytes, Charsets.UTF_8)
                handlePacketInternal(peerId, text, isReliable)
            }
        })
    }

    private fun handlePacketInternal(senderUid: String, packetJson: String, isReliable: Boolean) {
        try {
            val json = JSONObject(packetJson)
            val type = json.optString("t")
            if (type == PingPongPacket.TYPE_PING) {
                // Return pong with host timestamp
                val ping = PingPongPacket.fromJson(json)
                if (ping != null && isHost) {
                    val pong = PingPongPacket(isPong = true, seq = ping.seq, clientTimestamp = ping.clientTimestamp)
                    sendReliableToClient(senderUid, pong.toJson())
                }
                return
            } else if (type == PingPongPacket.TYPE_PONG) {
                val pong = PingPongPacket.fromJson(json)
                if (pong != null && !isHost) {
                    lastRttMs = (System.currentTimeMillis() - pong.clientTimestamp).coerceAtLeast(1L)
                    emitDiagnostics("Client (P2P Connected)", "Connected", isDirect = true)
                }
                return
            }
        } catch (e: Exception) {
            // Not a ping/pong packet, forward to game
        }
        onPacketReceivedCb?.invoke(senderUid, packetJson, isReliable)
    }

    private fun startPingLoop() {
        heartbeatPingJob?.cancel()
        heartbeatPingJob = scope.launch {
            while (isActive && !closed.get()) {
                delay(2500L)
                if (!isHost && isDirectEstablished) {
                    pingSeq++
                    val ping = PingPongPacket(isPong = false, seq = pingSeq, clientTimestamp = System.currentTimeMillis())
                    sendReliableToHost(ping.toJson())
                }
            }
        }
    }

    override fun sendUnreliableToHost(packetJson: String) {
        val hostUid = peerConnections.keys.firstOrNull() ?: return
        val dc = movementChannels[hostUid]
        sendDataChannelPacket(dc, packetJson)
    }

    override fun sendReliableToHost(packetJson: String) {
        val hostUid = peerConnections.keys.firstOrNull() ?: return
        val dc = eventChannels[hostUid]
        sendDataChannelPacket(dc, packetJson)
    }

    override fun broadcastUnreliableToClients(packetJson: String) {
        for ((_, dc) in movementChannels) {
            sendDataChannelPacket(dc, packetJson)
        }
    }

    override fun broadcastReliableToClients(packetJson: String) {
        for ((_, dc) in eventChannels) {
            sendDataChannelPacket(dc, packetJson)
        }
    }

    override fun sendReliableToClient(clientUid: String, packetJson: String) {
        val dc = eventChannels[clientUid]
        sendDataChannelPacket(dc, packetJson)
    }

    private fun sendDataChannelPacket(dc: DataChannel?, packetJson: String) {
        if (dc == null || dc.state() != DataChannel.State.OPEN) return
        val bytes = packetJson.toByteArray(Charsets.UTF_8)
        val buffer = DataChannel.Buffer(ByteBuffer.wrap(bytes), false)
        dc.send(buffer)
        packetsSentCount++
        bytesSentCount += bytes.size
    }

    private fun queueOrSendCandidate(roomCode: String, peerId: String, candStr: String, isHostCandidate: Boolean) {
        val list = pendingLocalCandidates.computeIfAbsent(peerId) { mutableListOf() }
        synchronized(list) { list.add(candStr) }
        scope.launch {
            flushPendingCandidates(roomCode, peerId, isHostCandidate)
        }
    }

    private suspend fun flushPendingCandidates(roomCode: String, peerId: String, isHostCandidate: Boolean) {
        val list = pendingLocalCandidates[peerId] ?: return
        val toSend: List<String>
        synchronized(list) {
            if (list.isEmpty()) return
            toSend = ArrayList(list)
            list.clear()
        }
        if (isHostCandidate) {
            repository.addHostCandidates(roomCode, peerId, toSend)
        } else {
            repository.addClientCandidates(roomCode, peerId, toSend)
        }
    }

    private fun serializeCandidate(cand: IceCandidate): String {
        val o = JSONObject()
        o.put("sdpMid", cand.sdpMid)
        o.put("sdpMLineIndex", cand.sdpMLineIndex)
        o.put("sdp", cand.sdp)
        return o.toString()
    }

    private fun parseAndApplyCandidate(pc: PeerConnection, candStr: String) {
        try {
            val o = JSONObject(candStr)
            val cand = IceCandidate(
                o.optString("sdpMid", ""),
                o.optInt("sdpMLineIndex", 0),
                o.optString("sdp", "")
            )
            pc.addIceCandidate(cand)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse ICE candidate", e)
        }
    }

    private fun emitDiagnostics(mode: String, iceState: String, isDirect: Boolean, err: String? = null) {
        val count = if (isHost) peerConnections.size else (if (isDirect) 1 else 0)
        val dur = if (connectionStartTime > 0L) (System.currentTimeMillis() - connectionStartTime) / 1000L else 0L
        val d = ConnectionDiagnostics(
            mode = mode,
            iceState = iceState,
            isDirectConnected = isDirect,
            selectedCandidateType = hostCandidateType,
            rttMs = lastRttMs,
            connectedClients = count,
            packetsSent = packetsSentCount,
            packetsReceived = packetsRecvCount,
            bytesSent = bytesSentCount,
            bytesReceived = bytesRecvCount,
            connectionDurationSec = dur,
            lastError = err
        )
        onDiagnosticsUpdatedCb?.invoke(d)
    }

    override fun getDiagnostics(): ConnectionDiagnostics {
        val count = if (isHost) peerConnections.size else (if (isDirectEstablished) 1 else 0)
        val dur = if (connectionStartTime > 0L) (System.currentTimeMillis() - connectionStartTime) / 1000L else 0L
        return ConnectionDiagnostics(
            mode = if (isHost) "Host (P2P Server)" else "Client (P2P Connected)",
            iceState = if (isDirectEstablished) "Connected" else "Idle",
            isDirectConnected = isDirectEstablished,
            selectedCandidateType = hostCandidateType,
            rttMs = lastRttMs,
            connectedClients = count,
            packetsSent = packetsSentCount,
            packetsReceived = packetsRecvCount,
            bytesSent = bytesSentCount,
            bytesReceived = bytesRecvCount,
            connectionDurationSec = dur,
            lastError = null
        )
    }

    override fun disconnect() {
        closed.set(true)
        signalingJob?.cancel()
        signalingJob = null
        heartbeatPingJob?.cancel()
        heartbeatPingJob = null

        for ((_, dc) in movementChannels) {
            try { dc.close() } catch (e: Exception) {}
        }
        movementChannels.clear()

        for ((_, dc) in eventChannels) {
            try { dc.close() } catch (e: Exception) {}
        }
        eventChannels.clear()

        for ((_, pc) in peerConnections) {
            try { pc.close() } catch (e: Exception) {}
        }
        peerConnections.clear()
        seenRemoteCandidates.clear()
        pendingLocalCandidates.clear()
        isDirectEstablished = false

        if (currentRoomCode.isNotBlank()) {
            val code = currentRoomCode
            scope.launch {
                repository.cleanupSignaling(code)
            }
        }
        emitDiagnostics("Offline", "Closed", isDirect = false)
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String) { Log.w(TAG, "SDP Create Fail: $err") }
        override fun onSetFailure(err: String) { Log.w(TAG, "SDP Set Fail: $err") }
    }

    private companion object {
        const val TAG = "WebRtcAdapter"
    }
}

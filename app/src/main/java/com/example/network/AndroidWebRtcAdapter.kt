package com.example.network

import android.content.Context
import android.util.Log
import com.example.data.KitchenRepository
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
import java.util.concurrent.atomic.AtomicLong

class AndroidWebRtcAdapter(
    private val context: Context,
    private val repository: KitchenRepository,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) : KitchenNetworkAdapter {

    private var factory: PeerConnectionFactory? = null
    private var isHost = false
    private var myUid = ""
    private var hostUidRef = ""
    private var currentRoomCode = ""
    private var signalingJob: Job? = null
    private var statsAndPingJob: Job? = null

    private var onClientConnectedCb: ((String) -> Unit)? = null
    private var onClientDisconnectedCb: ((String) -> Unit)? = null
    private var onHostConnectedCb: (() -> Unit)? = null
    private var onHostDisconnectedCb: ((String) -> Unit)? = null
    private var onPacketReceivedCb: ((String, String, Boolean) -> Unit)? = null
    private var onDiagnosticsUpdatedCb: ((ConnectionDiagnostics) -> Unit)? = null

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val movementChannels = ConcurrentHashMap<String, DataChannel>()
    private val eventChannels = ConcurrentHashMap<String, DataChannel>()
    private val voiceChannels = ConcurrentHashMap<String, DataChannel>()
    private val peerIceStates = ConcurrentHashMap<String, PeerConnection.IceConnectionState>()
    private val peerGatheringStates = ConcurrentHashMap<String, PeerConnection.IceGatheringState>()
    private val connectedNotifiedPeers = ConcurrentHashMap<String, Boolean>()
    private val disconnectGraceJobs = ConcurrentHashMap<String, Job>()
    private val lastOfferByPeer = ConcurrentHashMap<String, String>()
    private val remoteCandidateQueue = RemoteIceCandidateQueue<IceCandidate>()
    private val pendingLocalCandidates = ConcurrentHashMap<String, MutableList<String>>()
    private val peerCandidateSummary = ConcurrentHashMap<String, String>()

    @Volatile private var selectedCandidateType = "None"
    @Volatile private var localCandidateType = "None"
    @Volatile private var remoteCandidateType = "None"
    @Volatile private var isDirectEstablished = false
    @Volatile private var lastErrorMsg: String? = null
    @Volatile private var lastIceStateLabel = "Idle"
    @Volatile private var lastGatheringLabel = "New"

    private var pingSeq = 0L
    @Volatile private var lastRttMs = 0L
    private val packetsSentCount = AtomicLong(0L)
    private val packetsRecvCount = AtomicLong(0L)
    private val bytesSentCount = AtomicLong(0L)
    private val bytesRecvCount = AtomicLong(0L)
    private val rejectedPackets = AtomicLong(0L)
    @Volatile private var lastPacketSentAt = 0L
    @Volatile private var lastPacketRecvAt = 0L
    @Volatile private var connectionStartTime = 0L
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
        teardownConnectionsOnly()
        isHost = true
        myUid = hostUid
        hostUidRef = hostUid
        currentRoomCode = roomCode
        closed.set(false)
        connectionStartTime = System.currentTimeMillis()
        lastErrorMsg = null
        selectedCandidateType = "Pending"
        localCandidateType = "Pending"
        remoteCandidateType = "Pending"
        lastIceStateLabel = "Listening"
        lastGatheringLabel = "New"

        onClientConnectedCb = onClientConnected
        onClientDisconnectedCb = onClientDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        emitDiagnostics()

        signalingJob?.cancel()
        signalingJob = scope.launch {
            repository.observeAllSignalingForRoom(roomCode).collect { list ->
                if (closed.get()) return@collect
                for (sig in list) {
                    val peerId = sig.peerId
                    if (peerId.isBlank() || peerId == myUid) continue

                    // Handle initial offer OR client reconnect offer
                    if (sig.status == "offering" && sig.offer.isNotBlank()) {
                        val existingPc = peerConnections[peerId]
                        val prevOffer = lastOfferByPeer[peerId]
                        if (existingPc == null || sig.offer != prevOffer) {
                            if (existingPc != null) {
                                Log.d(TAG, "Client $peerId re-offering; replacing stale PeerConnection")
                                disposePeer(peerId, notifyDisconnected = true)
                            }
                            lastOfferByPeer[peerId] = sig.offer
                            handleIncomingClientOffer(roomCode, peerId, sig.offer)
                        }
                    }

                    // Buffer or apply incoming client ICE candidates
                    val pc = peerConnections[peerId]
                    if (pc != null) {
                        for (candStr in sig.clientCandidates) {
                            remoteCandidateQueue.enqueueOrApply(
                                peerId = peerId,
                                rawKey = candStr,
                                hasRemoteDescription = pc.remoteDescription != null,
                                parse = ::parseCandidate,
                                apply = { cand -> pc.addIceCandidate(cand) }
                            )
                        }
                    }
                }
            }
        }

        startStatsAndPingLoop()
    }

    private fun handleIncomingClientOffer(roomCode: String, clientUid: String, offerSdp: String) {
        val f = factory ?: return
        val rtcConfig = buildRtcConfig()

        val pcObserver = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val serialized = serializeCandidate(candidate)
                queueOrSendCandidate(roomCode, clientUid, serialized, isHostCandidate = true)
            }

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                peerGatheringStates[clientUid] = state
                lastGatheringLabel = state.name
                emitDiagnostics()
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "Host PC IceState with $clientUid: $state")
                peerIceStates[clientUid] = state
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        disconnectGraceJobs.remove(clientUid)?.cancel()
                        lastIceStateLabel = "Connected"
                        lastErrorMsg = null
                        refreshIsDirectFlag()
                        evaluatePeerReady(clientUid)
                        emitDiagnostics()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        lastIceStateLabel = "Reconnecting"
                        emitDiagnostics()
                        scheduleDisconnectGrace(clientUid) {
                            Log.w(TAG, "Host grace window elapsed for $clientUid")
                            disposePeer(clientUid, notifyDisconnected = true)
                            refreshIsDirectFlag()
                            emitDiagnostics()
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED -> {
                        disconnectGraceJobs.remove(clientUid)?.cancel()
                        val err = "Direct P2P connection ${state.name.lowercase()} with $clientUid"
                        lastErrorMsg = err
                        lastIceStateLabel = if (state == PeerConnection.IceConnectionState.FAILED) "ICE Failed" else "Closed"
                        disposePeer(clientUid, notifyDisconnected = true)
                        refreshIsDirectFlag()
                        emitDiagnostics()
                    }
                    else -> {
                        lastIceStateLabel = state.name
                        emitDiagnostics()
                    }
                }
            }

            override fun onDataChannel(dc: DataChannel) {
                val label = dc.label()
                Log.d(TAG, "Host received DataChannel '$label' from $clientUid")
                val isReliable = label == CHANNEL_EVENTS
                when (label) {
                    CHANNEL_EVENTS -> eventChannels[clientUid] = dc
                    CHANNEL_VOICE -> voiceChannels[clientUid] = dc
                    else -> movementChannels[clientUid] = dc
                }

                dc.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {}
                    override fun onStateChange() {
                        val st = dc.state()
                        if (st == DataChannel.State.OPEN) {
                            evaluatePeerReady(clientUid)
                            emitDiagnostics()
                        } else if (st == DataChannel.State.CLOSED) {
                            when (label) {
                                CHANNEL_EVENTS -> eventChannels.remove(clientUid, dc)
                                CHANNEL_VOICE -> voiceChannels.remove(clientUid, dc)
                                else -> movementChannels.remove(clientUid, dc)
                            }
                            if (movementChannels[clientUid] == null && eventChannels[clientUid] == null) {
                                disposePeer(clientUid, notifyDisconnected = true)
                            }
                            emitDiagnostics()
                        }
                    }

                    override fun onMessage(buffer: DataChannel.Buffer) {
                        handleRawDataChannelBuffer(clientUid, buffer, isReliable)
                    }
                })
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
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
                remoteCandidateQueue.flushPending(clientUid) { cand -> pc.addIceCandidate(cand) }
                pc.createAnswer(object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        pc.setLocalDescription(object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                scope.launch {
                                    repository.publishSignalingAnswer(roomCode, clientUid, desc.description)
                                    flushPendingLocalCandidates(roomCode, clientUid, isHostCandidate = true)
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
        teardownConnectionsOnly()
        isHost = false
        myUid = clientUid
        hostUidRef = hostUid
        currentRoomCode = roomCode
        closed.set(false)
        connectionStartTime = System.currentTimeMillis()
        lastErrorMsg = null
        selectedCandidateType = "Pending"
        localCandidateType = "Pending"
        remoteCandidateType = "Pending"
        lastIceStateLabel = "Connecting"
        lastGatheringLabel = "New"

        onHostConnectedCb = onConnected
        onHostDisconnectedCb = onDisconnected
        onPacketReceivedCb = onPacketReceived
        onDiagnosticsUpdatedCb = onDiagnosticsUpdated

        emitDiagnostics()

        val f = factory
        if (f == null) {
            lastErrorMsg = "WebRTC factory could not be initialized"
            emitDiagnostics()
            onDisconnected(lastErrorMsg!!)
            return
        }

        val rtcConfig = buildRtcConfig()
        val pcObserver = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                val serialized = serializeCandidate(candidate)
                queueOrSendCandidate(roomCode, clientUid, serialized, isHostCandidate = false)
            }

            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                peerGatheringStates[hostUid] = state
                lastGatheringLabel = state.name
                emitDiagnostics()
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                Log.d(TAG, "Client PC IceState: $state")
                peerIceStates[hostUid] = state
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        disconnectGraceJobs.remove(hostUid)?.cancel()
                        isDirectEstablished = true
                        lastIceStateLabel = "Connected"
                        lastErrorMsg = null
                        evaluatePeerReady(hostUid)
                        emitDiagnostics()
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        lastIceStateLabel = "Reconnecting"
                        emitDiagnostics()
                        scheduleDisconnectGrace(hostUid) {
                            val err = "Direct P2P connection timed out."
                            lastErrorMsg = err
                            isDirectEstablished = false
                            lastIceStateLabel = "Disconnected"
                            emitDiagnostics()
                            onHostDisconnectedCb?.invoke(err)
                        }
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        disconnectGraceJobs.remove(hostUid)?.cancel()
                        val err = "Direct P2P NAT connection failed. Networks cannot route directly via STUN."
                        lastErrorMsg = err
                        isDirectEstablished = false
                        lastIceStateLabel = "ICE Failed"
                        emitDiagnostics()
                        onHostDisconnectedCb?.invoke(err)
                    }
                    PeerConnection.IceConnectionState.CLOSED -> {
                        disconnectGraceJobs.remove(hostUid)?.cancel()
                        isDirectEstablished = false
                        lastIceStateLabel = "Closed"
                        emitDiagnostics()
                    }
                    else -> {
                        lastIceStateLabel = state.name
                        emitDiagnostics()
                    }
                }
            }

            override fun onDataChannel(dc: DataChannel) {}
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) {}
            override fun onAddStream(stream: org.webrtc.MediaStream) {}
            override fun onRemoveStream(stream: org.webrtc.MediaStream) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<out org.webrtc.MediaStream>) {}
        }

        val pc = f.createPeerConnection(rtcConfig, pcObserver)
        if (pc == null) {
            val err = "Unable to create PeerConnection"
            lastErrorMsg = err
            emitDiagnostics()
            onDisconnected(err)
            return
        }
        peerConnections[hostUid] = pc

        val unreliableInit = DataChannel.Init().apply {
            ordered = false
            maxRetransmits = 0
        }
        val movDc = pc.createDataChannel(CHANNEL_MOVEMENT, unreliableInit)
        movementChannels[hostUid] = movDc
        setupClientDataChannelObserver(movDc, hostUid, isReliable = false)

        val reliableInit = DataChannel.Init().apply {
            ordered = true
        }
        val evtDc = pc.createDataChannel(CHANNEL_EVENTS, reliableInit)
        eventChannels[hostUid] = evtDc
        setupClientDataChannelObserver(evtDc, hostUid, isReliable = true)

        val voiceInit = DataChannel.Init().apply {
            ordered = false
            maxRetransmits = 0
        }
        val vocDc = pc.createDataChannel(CHANNEL_VOICE, voiceInit)
        voiceChannels[hostUid] = vocDc
        setupClientDataChannelObserver(vocDc, hostUid, isReliable = false)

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
                            flushPendingLocalCandidates(roomCode, clientUid, isHostCandidate = false)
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

                if (sig.status == "answering" && sig.answer.isNotBlank() && pc.remoteDescription == null) {
                    pc.setRemoteDescription(object : SimpleSdpObserver() {
                        override fun onSetSuccess() {
                            Log.d(TAG, "Client applied Host Answer successfully")
                            remoteCandidateQueue.flushPending(hostUid) { cand -> pc.addIceCandidate(cand) }
                        }
                    }, SessionDescription(SessionDescription.Type.ANSWER, sig.answer))
                }

                for (candStr in sig.hostCandidates) {
                    remoteCandidateQueue.enqueueOrApply(
                        peerId = hostUid,
                        rawKey = candStr,
                        hasRemoteDescription = pc.remoteDescription != null,
                        parse = ::parseCandidate,
                        apply = { cand -> pc.addIceCandidate(cand) }
                    )
                }
            }
        }

        startStatsAndPingLoop()
    }

    private fun setupClientDataChannelObserver(dc: DataChannel, hostUid: String, isReliable: Boolean) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}

            override fun onStateChange() {
                val st = dc.state()
                Log.d(TAG, "Client DataChannel '${dc.label()}' state: $st")
                if (st == DataChannel.State.OPEN) {
                    evaluatePeerReady(hostUid)
                    emitDiagnostics()
                } else if (st == DataChannel.State.CLOSED) {
                    if (dc.label() == CHANNEL_EVENTS && isDirectEstablished) {
                        isDirectEstablished = false
                        lastErrorMsg = "Reliable DataChannel closed"
                        emitDiagnostics()
                        onHostDisconnectedCb?.invoke("Direct P2P DataChannel closed")
                    } else {
                        emitDiagnostics()
                    }
                }
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                handleRawDataChannelBuffer(hostUid, buffer, isReliable)
            }
        })
    }

    private fun handleRawDataChannelBuffer(senderUid: String, buffer: DataChannel.Buffer, isReliable: Boolean) {
        val remaining = buffer.data.remaining()
        if (remaining <= 0 || remaining > WebRtcPacket.MAX_PACKET_BYTES) {
            rejectedPackets.incrementAndGet()
            return
        }
        val bytes = ByteArray(remaining)
        buffer.data.get(bytes)
        packetsRecvCount.incrementAndGet()
        bytesRecvCount.addAndGet(bytes.size.toLong())
        lastPacketRecvAt = System.currentTimeMillis()
        val text = String(bytes, Charsets.UTF_8)
        handlePacketInternal(senderUid, text, isReliable)
    }

    private fun handlePacketInternal(senderUid: String, packetJson: String, isReliable: Boolean) {
        try {
            val json = JSONObject(packetJson)
            val type = json.optString("t")
            if (type == PingPongPacket.TYPE_PING) {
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
                    emitDiagnostics()
                }
                return
            }
        } catch (_: Exception) {
            rejectedPackets.incrementAndGet()
            return
        }
        onPacketReceivedCb?.invoke(senderUid, packetJson, isReliable)
    }

    private fun evaluatePeerReady(peerId: String) {
        val movOpen = movementChannels[peerId]?.state() == DataChannel.State.OPEN
        val evtOpen = eventChannels[peerId]?.state() == DataChannel.State.OPEN
        val iceState = peerIceStates[peerId]
        val iceReady = iceState == PeerConnection.IceConnectionState.CONNECTED ||
            iceState == PeerConnection.IceConnectionState.COMPLETED ||
            (movOpen && evtOpen)

        if (movOpen && evtOpen && iceReady) {
            if (connectedNotifiedPeers.putIfAbsent(peerId, true) == null) {
                refreshIsDirectFlag()
                if (isHost) {
                    onClientConnectedCb?.invoke(peerId)
                } else {
                    onHostConnectedCb?.invoke()
                }
            }
        }
    }

    private fun refreshIsDirectFlag() {
        isDirectEstablished = if (isHost) {
            connectedNotifiedPeers.isNotEmpty() || peerConnections.values.any {
                it.iceConnectionState() == PeerConnection.IceConnectionState.CONNECTED ||
                    it.iceConnectionState() == PeerConnection.IceConnectionState.COMPLETED
            }
        } else {
            val hostPc = peerConnections[hostUidRef]
            val ice = hostPc?.iceConnectionState()
            (ice == PeerConnection.IceConnectionState.CONNECTED ||
                ice == PeerConnection.IceConnectionState.COMPLETED) &&
                eventChannels[hostUidRef]?.state() == DataChannel.State.OPEN
        }
    }

    private fun scheduleDisconnectGrace(peerId: String, onTimeout: () -> Unit) {
        disconnectGraceJobs[peerId]?.cancel()
        disconnectGraceJobs[peerId] = scope.launch {
            delay(5000L)
            if (closed.get()) return@launch
            val state = peerConnections[peerId]?.iceConnectionState()
            if (state != PeerConnection.IceConnectionState.CONNECTED &&
                state != PeerConnection.IceConnectionState.COMPLETED
            ) {
                onTimeout()
            }
        }
    }

    private fun startStatsAndPingLoop() {
        statsAndPingJob?.cancel()
        statsAndPingJob = scope.launch {
            while (isActive && !closed.get()) {
                delay(2000L)
                if (!isHost && isDirectEstablished) {
                    pingSeq++
                    val ping = PingPongPacket(isPong = false, seq = pingSeq, clientTimestamp = System.currentTimeMillis())
                    sendReliableToHost(ping.toJson())
                }
                pollPeerConnectionStats()
            }
        }
    }

    private fun pollPeerConnectionStats() {
        for ((peerId, pc) in peerConnections) {
            try {
                pc.getStats { report ->
                    var nominatedPair: org.webrtc.RTCStats? = null
                    val statsMap = report.statsMap
                    for ((_, stats) in statsMap) {
                        if (stats.type == "candidate-pair") {
                            val state = stats.members["state"] as? String
                            val nominated = stats.members["nominated"] as? Boolean ?: false
                            if (state == "succeeded" && (nominated || nominatedPair == null)) {
                                nominatedPair = stats
                            }
                        }
                    }
                    val pair = nominatedPair ?: return@getStats
                    val localId = pair.members["localCandidateId"] as? String
                    val remoteId = pair.members["remoteCandidateId"] as? String
                    val localType = (localId?.let { statsMap[it]?.members?.get("candidateType") } as? String) ?: "unknown"
                    val remoteType = (remoteId?.let { statsMap[it]?.members?.get("candidateType") } as? String) ?: "unknown"
                    val rttSec = (pair.members["currentRoundTripTime"] as? Number)?.toDouble()

                    localCandidateType = localType
                    remoteCandidateType = remoteType
                    val assessment = DirectCandidateEvaluator.evaluate(localType, remoteType)
                    selectedCandidateType = assessment.label
                    if (!assessment.isDirect) {
                        lastErrorMsg = assessment.errorReason
                    }
                    if (rttSec != null && rttSec > 0.0) {
                        lastRttMs = (rttSec * 1000.0).toLong().coerceAtLeast(1L)
                    }
                    peerCandidateSummary[peerId] = "${peerId.take(6)}:$localType/$remoteType"
                    emitDiagnostics()
                }
            } catch (e: Throwable) {
                Log.w(TAG, "getStats failed for $peerId: ${e.message}")
            }
        }
    }

    override fun sendUnreliableToHost(packetJson: String) {
        val hostUid = peerConnections.keys.firstOrNull() ?: return
        sendDataChannelPacket(movementChannels[hostUid], packetJson)
    }

    override fun sendReliableToHost(packetJson: String) {
        val hostUid = peerConnections.keys.firstOrNull() ?: return
        sendDataChannelPacket(eventChannels[hostUid], packetJson)
    }

    override fun sendVoiceToHost(packetJson: String) {
        val hostUid = peerConnections.keys.firstOrNull() ?: return
        val dc = voiceChannels[hostUid] ?: movementChannels[hostUid]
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

    override fun broadcastVoiceToClients(packetJson: String, excludeUid: String?) {
        for (peerId in peerConnections.keys) {
            if (excludeUid != null && peerId == excludeUid) continue
            val dc = voiceChannels[peerId] ?: movementChannels[peerId]
            sendDataChannelPacket(dc, packetJson)
        }
    }

    override fun sendReliableToClient(clientUid: String, packetJson: String) {
        sendDataChannelPacket(eventChannels[clientUid], packetJson)
    }

    private fun sendDataChannelPacket(dc: DataChannel?, packetJson: String) {
        if (dc == null || dc.state() != DataChannel.State.OPEN) return
        val bytes = packetJson.toByteArray(Charsets.UTF_8)
        if (bytes.size > WebRtcPacket.MAX_PACKET_BYTES) {
            rejectedPackets.incrementAndGet()
            return
        }
        val buffer = DataChannel.Buffer(ByteBuffer.wrap(bytes), false)
        if (dc.send(buffer)) {
            packetsSentCount.incrementAndGet()
            bytesSentCount.addAndGet(bytes.size.toLong())
            lastPacketSentAt = System.currentTimeMillis()
        }
    }

    private fun queueOrSendCandidate(roomCode: String, peerId: String, candStr: String, isHostCandidate: Boolean) {
        val list = pendingLocalCandidates.computeIfAbsent(peerId) { mutableListOf() }
        synchronized(list) { list.add(candStr) }
        scope.launch {
            flushPendingLocalCandidates(roomCode, peerId, isHostCandidate)
        }
    }

    private suspend fun flushPendingLocalCandidates(roomCode: String, peerId: String, isHostCandidate: Boolean) {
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

    private fun parseCandidate(candStr: String): IceCandidate? {
        return try {
            val o = JSONObject(candStr)
            IceCandidate(
                o.optString("sdpMid", ""),
                o.optInt("sdpMLineIndex", 0),
                o.optString("sdp", "")
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse ICE candidate", e)
            null
        }
    }

    private fun disposePeer(peerId: String, notifyDisconnected: Boolean) {
        disconnectGraceJobs.remove(peerId)?.cancel()
        val wasConnected = connectedNotifiedPeers.remove(peerId) == true
        movementChannels.remove(peerId)?.let { dc ->
            runCatching { dc.close(); dc.dispose() }
        }
        eventChannels.remove(peerId)?.let { dc ->
            runCatching { dc.close(); dc.dispose() }
        }
        voiceChannels.remove(peerId)?.let { dc ->
            runCatching { dc.close(); dc.dispose() }
        }
        peerConnections.remove(peerId)?.let { pc ->
            runCatching { pc.close(); pc.dispose() }
        }
        peerIceStates.remove(peerId)
        peerGatheringStates.remove(peerId)
        remoteCandidateQueue.clearPeer(peerId)
        pendingLocalCandidates.remove(peerId)
        peerCandidateSummary.remove(peerId)

        if (notifyDisconnected && wasConnected && isHost) {
            onClientDisconnectedCb?.invoke(peerId)
        }
    }

    private fun buildChannelStatesLabel(): String {
        val targetPeer = if (isHost) peerConnections.keys.firstOrNull() else hostUidRef
        if (targetPeer.isNullOrBlank()) return "mov:IDLE evt:IDLE voc:IDLE"
        val mov = movementChannels[targetPeer]?.state()?.name ?: "NONE"
        val evt = eventChannels[targetPeer]?.state()?.name ?: "NONE"
        val voc = voiceChannels[targetPeer]?.state()?.name ?: "NONE"
        return "mov:$mov evt:$evt voc:$voc"
    }

    private fun emitDiagnostics() {
        onDiagnosticsUpdatedCb?.invoke(getDiagnostics())
    }

    override fun getDiagnostics(): ConnectionDiagnostics {
        val count = if (isHost) {
            connectedNotifiedPeers.size.coerceAtLeast(
                peerConnections.values.count {
                    it.iceConnectionState() == PeerConnection.IceConnectionState.CONNECTED ||
                        it.iceConnectionState() == PeerConnection.IceConnectionState.COMPLETED
                }
            )
        } else {
            if (isDirectEstablished) 1 else 0
        }
        val dur = if (connectionStartTime > 0L) (System.currentTimeMillis() - connectionStartTime) / 1000L else 0L
        return ConnectionDiagnostics(
            mode = if (closed.get()) "Offline" else if (isHost) "Host (P2P Server)" else "Client (P2P Connected)",
            role = if (closed.get()) "Offline" else if (isHost) "Host" else "Guest",
            roomCode = currentRoomCode,
            localUid = myUid,
            iceState = lastIceStateLabel,
            iceGatheringState = lastGatheringLabel,
            isDirectConnected = isDirectEstablished,
            selectedCandidateType = selectedCandidateType,
            localCandidateType = localCandidateType,
            remoteCandidateType = remoteCandidateType,
            dataChannelStates = buildChannelStatesLabel(),
            rttMs = lastRttMs,
            connectedClients = count,
            packetsSent = packetsSentCount.get(),
            packetsReceived = packetsRecvCount.get(),
            bytesSent = bytesSentCount.get(),
            bytesReceived = bytesRecvCount.get(),
            lastPacketSentAtMs = lastPacketSentAt,
            lastPacketRecvAtMs = lastPacketRecvAt,
            rejectedPacketsCount = rejectedPackets.get(),
            hostPeerSummary = peerCandidateSummary.values.joinToString(" | "),
            connectionDurationSec = dur,
            lastError = lastErrorMsg
        )
    }

    private fun teardownConnectionsOnly() {
        signalingJob?.cancel()
        signalingJob = null
        statsAndPingJob?.cancel()
        statsAndPingJob = null

        val peerIds = peerConnections.keys.toList()
        for (pid in peerIds) {
            disposePeer(pid, notifyDisconnected = false)
        }
        lastOfferByPeer.clear()
        connectedNotifiedPeers.clear()
        isDirectEstablished = false
    }

    override fun disconnect() {
        closed.set(true)
        teardownConnectionsOnly()
        lastIceStateLabel = "Closed"

        val code = currentRoomCode
        val uid = myUid
        val wasHost = isHost
        currentRoomCode = ""

        if (code.isNotBlank()) {
            scope.launch {
                if (wasHost) {
                    repository.cleanupSignaling(code)
                } else if (uid.isNotBlank()) {
                    repository.updateSignalingStatus(code, uid, "closed")
                }
            }
        }
        emitDiagnostics()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(err: String) { Log.w(TAG, "SDP Create Fail: $err") }
        override fun onSetFailure(err: String) { Log.w(TAG, "SDP Set Fail: $err") }
    }

    private companion object {
        const val TAG = "WebRtcAdapter"
        const val CHANNEL_MOVEMENT = "movement"
        const val CHANNEL_EVENTS = "events"
        const val CHANNEL_VOICE = "voice"
    }
}

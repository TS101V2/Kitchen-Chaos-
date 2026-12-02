package com.example

import com.example.audio.SoundEffectsEngine
import com.example.audio.VoiceFrameTracker
import com.example.data.isFirebaseValuesValid
import com.example.engine.KitchenSimulation
import com.example.model.ChefTrail
import com.example.model.FloorItem
import com.example.model.HeldItem
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemKind
import com.example.model.ItemPrepState
import com.example.model.LevelCatalog
import com.example.model.RoomPlayer
import com.example.model.StationType
import com.example.network.BandwidthAndLossTracker
import com.example.network.CandidatePairEvaluator
import com.example.network.GuestSocketClient
import com.example.network.HostEndpoint
import com.example.network.HostSocketServer
import com.example.network.HybridHostNetworkAdapter
import com.example.network.IceFailureDiagnostics
import com.example.network.IceServerConfigParser
import com.example.network.JoinAckPacket
import com.example.network.JoinHelloPacket
import com.example.network.KeyframeRequestPacket
import com.example.network.LobbyChatPacket
import com.example.network.LobbyStatePacket
import com.example.network.LoopbackTestNetworkAdapter
import com.example.network.NetworkPathKind
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
import com.example.network.RelayConfigParser
import com.example.network.ReliableGameEventPacket
import com.example.network.RemoteIceCandidateQueue
import com.example.network.RoomPlayerSnapshot
import com.example.network.SocketFrameCodec
import com.example.network.UpnpPortMapper
import com.example.network.VoiceFramePacket
import com.example.network.WebRtcPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MultiplayerSyncTest {

    private fun testRoster(): List<RoomPlayer> = listOf(
        RoomPlayer(
            userId = "host_1",
            displayName = "HostChef",
            chefSkinId = "classic_toque",
            equippedOutfitId = "classic_apron",
            colorIndex = 0L
        ),
        RoomPlayer(
            userId = "guest_2",
            displayName = "GuestChef",
            chefSkinId = "onion_cap",
            equippedOutfitId = "royal_navy",
            colorIndex = 1L
        )
    )

    @Test
    fun `loopback transport routes isolated voice callback separately from gameplay and enforces max packet size`() {
        LoopbackTestNetworkAdapter.clearHubs()
        val host = LoopbackTestNetworkAdapter("host_1")
        val guestA = LoopbackTestNetworkAdapter("guest_a")
        val guestB = LoopbackTestNetworkAdapter("guest_b")

        val hostGameRecv = mutableListOf<Triple<String, String, Boolean>>()
        val guestAGameRecv = mutableListOf<Pair<String, Boolean>>()
        val guestBGameRecv = mutableListOf<Pair<String, Boolean>>()
        val guestBVoiceRecv = mutableListOf<String>()
        val disconnectedOnHost = mutableListOf<String>()

        host.startHost(
            roomCode = "ROOM42",
            hostUid = "host_1",
            onClientConnected = {},
            onClientDisconnected = { disconnectedOnHost.add(it) },
            onPacketReceived = { sender, json, reliable -> hostGameRecv.add(Triple(sender, json, reliable)) },
            onDiagnosticsUpdated = {},
            onVoicePacketReceived = { _, _ -> }
        )
        guestA.connectClient(
            roomCode = "ROOM42",
            clientUid = "guest_a",
            hostUid = "host_1",
            onConnected = {},
            onDisconnected = {},
            onPacketReceived = { _, json, reliable -> guestAGameRecv.add(json to reliable) },
            onDiagnosticsUpdated = {},
            onVoicePacketReceived = { _, _ -> }
        )
        guestB.connectClient(
            roomCode = "ROOM42",
            clientUid = "guest_b",
            hostUid = "host_1",
            onConnected = {},
            onDisconnected = {},
            onPacketReceived = { _, json, reliable -> guestBGameRecv.add(json to reliable) },
            onDiagnosticsUpdated = {},
            onVoicePacketReceived = { _, json -> guestBVoiceRecv.add(json) }
        )

        guestA.sendUnreliableToHost("{\"t\":\"in\"}")
        guestA.sendReliableToHost("{\"t\":\"act\"}")
        assertEquals(2, hostGameRecv.size)
        assertFalse(hostGameRecv[0].third)
        assertTrue(hostGameRecv[1].third)

        // Voice broadcast goes strictly to isolated onVoicePacketReceived, NOT gameplay callback, and excludes sender
        host.broadcastVoiceToClients("{\"t\":\"voice\"}", excludeUid = "guest_a")
        assertEquals(0, guestAGameRecv.size)
        assertEquals(0, guestBGameRecv.size)
        assertEquals(1, guestBVoiceRecv.size)

        // Oversized packets > MAX_PACKET_BYTES must be dropped cleanly
        val hugePayload = "x".repeat(WebRtcPacket.MAX_PACKET_BYTES + 128)
        guestA.sendUnreliableToHost(hugePayload)
        assertEquals(2, hostGameRecv.size)

        guestA.disconnect()
        assertEquals(listOf("guest_a"), disconnectedOnHost)
        LoopbackTestNetworkAdapter.clearHubs()
    }

    @Test
    fun `remote ice candidate queue buffers pre-sdp candidates deduplicates and flushes in order`() {
        val queue = RemoteIceCandidateQueue<String>()
        val applied = mutableListOf<String>()

        assertTrue(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertFalse(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertTrue(queue.enqueueOrApply("peerA", "cand_2", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertEquals(2, queue.pendingCount("peerA"))
        assertTrue(applied.isEmpty())

        val flushedCount = queue.flushPending("peerA") { applied.add(it) }
        assertEquals(2, flushedCount)
        assertEquals(listOf("cand_1", "cand_2"), applied)
        assertEquals(0, queue.pendingCount("peerA"))

        assertFalse(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = true, parse = { it }, apply = { applied.add(it) }))
        assertTrue(queue.enqueueOrApply("peerA", "cand_3", hasRemoteDescription = true, parse = { it }, apply = { applied.add(it) }))
        assertEquals(listOf("cand_1", "cand_2", "cand_3"), applied)

        queue.clearPeer("peerA")
        assertTrue(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
    }

    @Test
    fun `candidate pair evaluator classifies LAN, STUN direct, and TURN relay fallback cleanly`() {
        val lan = CandidatePairEvaluator.evaluate("host", "host")
        assertTrue(lan.isConnected)
        assertTrue(lan.isDirect)
        assertFalse(lan.isRelayed)
        assertEquals(NetworkPathKind.DIRECT_LAN, lan.pathKind)
        assertNull(lan.errorReason)

        val stun = CandidatePairEvaluator.evaluate("srflx", "host")
        assertTrue(stun.isConnected)
        assertTrue(stun.isDirect)
        assertFalse(stun.isRelayed)
        assertEquals(NetworkPathKind.DIRECT_STUN, stun.pathKind)
        assertNull(stun.errorReason)

        val relay = CandidatePairEvaluator.evaluate("relay", "srflx")
        assertTrue(relay.isConnected)
        assertFalse(relay.isDirect)
        assertTrue(relay.isRelayed)
        assertEquals(NetworkPathKind.RELAYED_TURN, relay.pathKind)
        assertNull(relay.errorReason)
    }

    @Test
    fun `ice server config parser handles empty fallback, missing credentials, and multi-transport turn urls`() {
        val noTurn = IceServerConfigParser.parse("", "", "")
        assertFalse(noTurn.relayConfigured)
        assertTrue(noTurn.stunServers.size >= 5)
        assertTrue(noTurn.turnServers.isEmpty())
        assertTrue(noTurn.relayStatus.contains("Not Configured", ignoreCase = true))

        val missingCreds = IceServerConfigParser.parse("turn:turn.example.com:3478?transport=udp", "", "")
        assertFalse(missingCreds.relayConfigured)
        assertTrue(missingCreds.relayStatus.contains("Misconfigured", ignoreCase = true))

        val validTurn = IceServerConfigParser.parse(
            "turn:turn.example.com:3478?transport=udp,turns:turn.example.com:5349?transport=tcp,stun:extra.stun.example.com:3478",
            "kitchen_user",
            "secret_pass"
        )
        assertTrue(validTurn.relayConfigured)
        assertEquals(1, validTurn.turnServers.size)
        assertEquals(2, validTurn.turnServers.first().urls.size)
        assertEquals("kitchen_user", validTurn.turnServers.first().username)
        assertTrue(validTurn.stunServers.any { it.urls.first().contains("extra.stun.example.com") })

        val noTurnFailMsg = IceFailureDiagnostics.formatIceFailed("host", turnConfigured = false, turnSummary = "None")
        assertTrue(noTurnFailMsg.contains("TURN_SERVER_URLS"))
        val withTurnFailMsg = IceFailureDiagnostics.formatIceFailed("host", turnConfigured = true, turnSummary = "turn.example.com")
        assertTrue(withTurnFailMsg.contains("TURN relay"))
    }

    @Test
    fun `bandwidth and loss tracker computes tx rx rates and packet loss from probe timeouts and rtp counters`() {
        val tracker = BandwidthAndLossTracker()
        tracker.recordPingSent(1L, nowMs = 1000L)
        tracker.recordPingSent(2L, nowMs = 1000L)
        val rtt = tracker.recordPongReceived(1L, clientTs = 940L, nowMs = 1000L)
        assertEquals(60L, rtt)

        val snap1 = tracker.updateSample(bytesSent = 1024L, bytesRecv = 2048L, nowMs = 1000L)
        assertEquals(0f, snap1.packetLossPct, 0.01f)

        // At 5000ms (>3000ms after ping 2 sent), ping 2 expires -> 1 of 2 evaluated pings lost = 50%
        val snap2 = tracker.updateSample(
            bytesSent = 1024L + 10240L, // +10 KB over 4s = 2.5 KB/s
            bytesRecv = 2048L + 20480L, // +20 KB over 4s = 5.0 KB/s
            nowMs = 5000L
        )
        assertEquals(2.5f, snap2.sendRateKBps, 0.1f)
        assertEquals(5.0f, snap2.recvRateKBps, 0.1f)
        assertEquals(50.0f, snap2.packetLossPct, 0.1f)
    }

    @Test
    fun `voice frame tracker deduplicates seq and recovers cleanly on session restart`() {
        val tracker = VoiceFrameTracker()

        assertTrue(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 100L, seq = 1L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1000L
            )
        )
        assertFalse(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 100L, seq = 1L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1050L
            )
        )
        assertFalse(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 100L, seq = 0L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1060L
            )
        )
        assertFalse(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("host_1", "HostChef", sessionId = 100L, seq = 1L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1070L
            )
        )

        // When guest restarts mic, seq resets to 1L with a new sessionId — MUST be accepted!
        assertTrue(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 200L, seq = 1L, speaking = true, audioLevel = 0.7f, audioData = "BB=="),
                nowMs = 2000L
            )
        )

        val pruned = tracker.pruneStaleSpeaking(nowMs = 3000L, staleMs = 700L)
        assertFalse(pruned["guest_2"]!!.speaking)
    }

    @Test
    fun `host authoritative session synchronizes movement orders interactions and disconnect cleanup to guest`() {
        val level = LevelCatalog.levels.first()
        val sfxMuted = SoundEffectsEngine().apply { muted = true }
        val roster = testRoster()

        val hostSim = KitchenSimulation(
            level = level,
            isSoloMode = false,
            isHostAuthoritative = true,
            localChefId = "host_1",
            sfx = sfxMuted
        ).apply {
            syncRosterFromRoomPlayers(roster, ChefTrail.FLOUR_DUST)
        }

        val guestSim = KitchenSimulation(
            level = level,
            isSoloMode = false,
            isHostAuthoritative = false,
            localChefId = "guest_2",
            sfx = sfxMuted
        ).apply {
            syncRosterFromRoomPlayers(roster, ChefTrail.FLOUR_DUST)
        }

        // 1. Movement sync in both directions: host walks right, guest walks left
        val initialHostX = hostSim.chefs.first { it.id == "host_1" }.x
        val initialGuestX = guestSim.chefs.first { it.id == "guest_2" }.x
        repeat(15) {
            guestSim.update(0.033f, joyX = -1f, joyY = 0f, choppingHeld = false)
            guestSim.consumeLatestOutboundInput()?.let { hostSim.enqueueClientInput("guest_2", it) }

            hostSim.update(0.033f, joyX = 1f, joyY = 0f, choppingHeld = false)
            hostSim.pollLatestHostSnapshot()?.let { guestSim.enqueueWorldSnapshot(it) }
        }
        repeat(6) {
            guestSim.update(0.033f, joyX = 0f, joyY = 0f, choppingHeld = false)
            guestSim.consumeLatestOutboundInput()?.let { hostSim.enqueueClientInput("guest_2", it) }

            hostSim.update(0.033f, joyX = 0f, joyY = 0f, choppingHeld = false)
            hostSim.pollLatestHostSnapshot()?.let { guestSim.enqueueWorldSnapshot(it) }
        }
        guestSim.update(0.033f, joyX = 0f, joyY = 0f, choppingHeld = false)
        val movedHostOnHost = hostSim.chefs.first { it.id == "host_1" }.x
        val movedHostOnGuest = guestSim.chefs.first { it.id == "host_1" }.x
        val movedGuestOnHost = hostSim.chefs.first { it.id == "guest_2" }.x
        val movedGuestOnGuest = guestSim.chefs.first { it.id == "guest_2" }.x
        assertTrue("Host moved right on host", movedHostOnHost > initialHostX + 0.3f)
        assertTrue("Guest sees host move right", movedHostOnGuest > initialHostX + 0.1f)
        assertTrue("Host received guest leftward movement", movedGuestOnHost < initialGuestX - 0.3f)
        assertEquals(movedGuestOnHost, movedGuestOnGuest, 0.35f)

        // 2. Spoofed input from wrong senderUid & stale snapshots are rejected
        val currentGuestHostX = hostSim.chefs.first { it.id == "guest_2" }.x
        hostSim.enqueueClientInput(
            senderUid = "attacker_99",
            input = PlayerInputPacket(userId = "guest_2", seq = 9999L, joyX = 1f, joyY = 0f, chopping = false, dashing = false, facingYaw = 0f)
        )
        hostSim.update(0.033f, 0f, 0f, false)
        assertEquals(currentGuestHostX, hostSim.chefs.first { it.id == "guest_2" }.x, 0.05f)

        val validTick = guestSim.lastAppliedSnapshotTick
        guestSim.applyWorldSnapshot(
            hostSim.exportWorldSnapshot(tick = (validTick - 5).coerceAtLeast(1L)).copy(score = 99999)
        )
        assertEquals(0, guestSim.score)

        // 3. Shared gameplay interaction: guest picks ingredient from crate and chops on board via host authority
        val crateCell = (0 until level.height).flatMap { z -> (0 until level.width).map { x -> hostSim.grid[z][x] } }
            .first { it.type == StationType.CRATE }
        val hostGuestChef = hostSim.chefs.first { it.id == "guest_2" }
        hostSim.enqueuePeerDisconnected("guest_2")
        hostSim.update(0.016f, 0f, 0f, false)
        hostGuestChef.x = crateCell.x + 0.5f
        hostGuestChef.z = crateCell.z + 1.0f
        hostGuestChef.facingYaw = kotlin.math.PI.toFloat()

        val pickAct = PlayerActionPacket(userId = "guest_2", seq = 1L, actionType = "interact")
        hostSim.enqueueClientAction("guest_2", pickAct)
        hostSim.enqueueClientAction("guest_2", pickAct)
        hostSim.update(0.05f, 0f, 0f, false)
        guestSim.enqueueWorldSnapshot(hostSim.exportWorldSnapshot(hostSim.tickCount + 1))
        guestSim.update(0.033f, 0f, 0f, false)

        assertNotNull("Host gave guest ingredient from crate", hostGuestChef.holdingItem)
        assertEquals(
            hostGuestChef.holdingItem?.ingredient?.type,
            guestSim.chefs.first { it.id == "guest_2" }.holdingItem?.ingredient?.type
        )

        val boardCell = (0 until level.height).flatMap { z -> (0 until level.width).map { x -> hostSim.grid[z][x] } }
            .first { it.type == StationType.CHOPPING_BOARD }
        hostGuestChef.x = boardCell.x + 0.5f
        hostGuestChef.z = boardCell.z + 1.0f
        hostGuestChef.facingYaw = kotlin.math.PI.toFloat()
        hostSim.enqueueClientAction("guest_2", PlayerActionPacket("guest_2", seq = 2L, actionType = "interact"))
        hostSim.update(0.05f, 0f, 0f, false)
        repeat(25) {
            hostSim.enqueueClientInput(
                "guest_2",
                PlayerInputPacket("guest_2", seq = 200L + it, joyX = 0f, joyY = 0f, chopping = true, dashing = false, facingYaw = kotlin.math.PI.toFloat())
            )
            hostSim.update(0.05f, 0f, 0f, false)
        }
        guestSim.enqueueWorldSnapshot(hostSim.exportWorldSnapshot(hostSim.tickCount + 1))
        guestSim.update(0.033f, 0f, 0f, false)
        assertEquals(ItemPrepState.CHOPPED, boardCell.item?.ingredient?.state)
        assertEquals(ItemPrepState.CHOPPED, guestSim.grid[boardCell.z][boardCell.x].item?.ingredient?.state)

        boardCell.onFire = true
        hostSim.floorItems.add(
            FloorItem(
                id = 1,
                item = HeldItem(ItemKind.INGREDIENT, ingredient = IngredientSpec(IngredientType.TOMATO, ItemPrepState.RAW)),
                x = 3.5f,
                z = 3.5f
            )
        )
        guestSim.applyWorldSnapshot(hostSim.exportWorldSnapshot(hostSim.tickCount + 2))
        assertTrue(guestSim.grid[boardCell.z][boardCell.x].onFire)
        assertEquals(1, guestSim.floorItems.size)

        boardCell.onFire = false
        hostSim.floorItems.clear()
        guestSim.applyWorldSnapshot(hostSim.exportWorldSnapshot(hostSim.tickCount + 3))
        assertFalse("Station fire cleared on guest too", guestSim.grid[boardCell.z][boardCell.x].onFire)
        assertEquals(0, guestSim.floorItems.size)

        // 4. Shared Orders: host serves order & updates combo/score -> guest matches order queue & score
        val hostOrder = hostSim.orders.first()
        val servingCell = (0 until level.height).flatMap { z -> (0 until level.width).map { x -> hostSim.grid[z][x] } }
            .first { it.type == StationType.SERVING_WINDOW }
        hostGuestChef.x = servingCell.x + 0.5f
        hostGuestChef.z = servingCell.z - 0.8f
        hostGuestChef.facingYaw = 0f
        hostGuestChef.holdingItem = HeldItem(
            kind = ItemKind.PLATE,
            contents = hostOrder.recipe.requiredIngredients,
            matchedRecipeId = hostOrder.recipe.id
        )
        hostSim.enqueueClientAction("guest_2", PlayerActionPacket("guest_2", seq = 3L, actionType = "interact"))
        hostSim.update(0.05f, 0f, 0f, false)
        guestSim.enqueueWorldSnapshot(hostSim.exportWorldSnapshot(hostSim.tickCount + 4))
        guestSim.update(0.033f, 0f, 0f, false)

        assertEquals(1, hostSim.ordersServed)
        assertEquals(hostSim.ordersServed, guestSim.ordersServed)
        assertEquals(hostSim.score, guestSim.score)
        assertEquals(hostSim.orders.map { it.id }, guestSim.orders.map { it.id })
        assertFalse(guestSim.prepTimerPaused)

        val dupEvent = ReliableGameEventPacket(eventSeq = 10L, kind = ReliableGameEventPacket.KIND_SFX, payload = "serve")
        guestSim.enqueueReliableGameEvent(dupEvent)
        guestSim.enqueueReliableGameEvent(dupEvent)
        guestSim.update(0.016f, 0f, 0f, false)

        // 5. Disconnection stops phantom client input on host
        hostSim.enqueueClientInput("guest_2", PlayerInputPacket("guest_2", seq = 999L, joyX = 1f, joyY = 0f, chopping = false, dashing = false, facingYaw = 0f))
        hostSim.update(0.033f, 0f, 0f, false)
        hostSim.enqueuePeerDisconnected("guest_2")
        hostSim.update(0.033f, 0f, 0f, false)
        val afterDisconnectX = hostGuestChef.x
        repeat(10) { hostSim.update(0.033f, 0f, 0f, false) }
        assertEquals("Disconnected guest stops moving on host", afterDisconnectX, hostGuestChef.x, 0.001f)
    }

    @Test
    fun `host socket server and guest socket client handshake relay lobby gameplay voice and disconnect over loopback`() {
        val connectedLatch = CountDownLatch(1)
        val lobbyRecvLatch = CountDownLatch(1)
        val voiceRecvLatch = CountDownLatch(1)
        val keyframeReqLatch = CountDownLatch(1)
        val disconnectedLatch = CountDownLatch(1)

        val hostReceivedPackets = CopyOnWriteArrayList<Triple<String, String, Boolean>>()
        val guestReceivedPackets = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val guestReceivedVoice = CopyOnWriteArrayList<String>()

        val server = HostSocketServer(
            roomCode = "HYBR99",
            hostUid = "host_1",
            maxPlayers = 2,
            onHandshakeHello = { hello, colorSlot ->
                JoinAckPacket(accepted = true, assignedColorIndex = colorSlot)
            },
            onClientConnected = { _, _ -> },
            onClientDisconnected = { disconnectedLatch.countDown() },
            onPacketReceived = { senderUid, json, reliable ->
                hostReceivedPackets.add(Triple(senderUid, json, reliable))
                if (json.contains(KeyframeRequestPacket.TYPE)) {
                    keyframeReqLatch.countDown()
                }
            },
            onVoicePacketReceived = { _, _ -> }
        )

        val (tcpPort, udpPort) = server.start(0, 0)
        assertTrue(tcpPort > 0)
        assertTrue(udpPort > 0)

        var connectedAck: JoinAckPacket? = null
        val guestHello = JoinHelloPacket(
            userId = "guest_2",
            displayName = "GuestChef",
            chefSkinId = "onion_cap",
            equippedOutfitId = "royal_navy",
            roomCode = "HYBR99"
        )
        val client = GuestSocketClient(
            roomCode = "HYBR99",
            helloPacket = guestHello,
            onConnected = { ack, _, _, _ ->
                connectedAck = ack
                if (!ack.accepted) {
                    org.junit.Assert.fail("Handshake rejected by host with reason: '${ack.reason}'")
                }
                connectedLatch.countDown()
            },
            onDisconnected = { reason ->
                org.junit.Assert.fail("Guest failed to connect: $reason")
            },
            onPacketReceived = { _, json, reliable ->
                guestReceivedPackets.add(json to reliable)
                if (json.contains(LobbyStatePacket.TYPE)) {
                    lobbyRecvLatch.countDown()
                }
            },
            onVoicePacketReceived = { _, json ->
                guestReceivedVoice.add(json)
                voiceRecvLatch.countDown()
            }
        )

        client.connect(listOf("127.0.0.1" to tcpPort))
        assertTrue("Guest must complete JoinHello/JoinAck", connectedLatch.await(4, TimeUnit.SECONDS))
        assertTrue(connectedAck?.accepted == true)
        assertEquals(1, server.connectedClientCount())

        // Wrong room code must be rejected cleanly
        val wrongCodeDisconnected = CountDownLatch(1)
        var wrongCodeReason = ""
        val wrongGuest = GuestSocketClient(
            roomCode = "WRONG1",
            helloPacket = guestHello.copy(userId = "guest_wrong", roomCode = "WRONG1"),
            onConnected = { _, _, _, _ -> },
            onDisconnected = { reason ->
                wrongCodeReason = reason
                wrongCodeDisconnected.countDown()
            },
            onPacketReceived = { _, _, _ -> },
            onVoicePacketReceived = { _, _ -> }
        )
        wrongGuest.connect(listOf("127.0.0.1" to tcpPort))
        assertTrue(wrongCodeDisconnected.await(3, TimeUnit.SECONDS))
        assertTrue(wrongCodeReason.contains("Room code", ignoreCase = true) || wrongCodeReason.contains("rejected", ignoreCase = true))

        // Full room (maxPlayers = 2 -> host + 1 guest) must reject third player
        val fullRoomDisconnected = CountDownLatch(1)
        var fullRoomReason = ""
        val extraGuest = GuestSocketClient(
            roomCode = "HYBR99",
            helloPacket = guestHello.copy(userId = "guest_3", roomCode = "HYBR99"),
            onConnected = { _, _, _, _ -> },
            onDisconnected = { reason ->
                fullRoomReason = reason
                fullRoomDisconnected.countDown()
            },
            onPacketReceived = { _, _, _ -> },
            onVoicePacketReceived = { _, _ -> }
        )
        extraGuest.connect(listOf("127.0.0.1" to tcpPort))
        assertTrue(fullRoomDisconnected.await(3, TimeUnit.SECONDS))
        assertTrue(fullRoomReason.contains("full", ignoreCase = true))

        // Host broadcasts reliable LobbyStatePacket + isolated voice packet
        val lobbyPkt = LobbyStatePacket(
            roomCode = "HYBR99",
            roomName = "Host Phone Kitchen",
            hostId = "host_1",
            hostName = "HostChef",
            worldIndex = 0,
            levelIndex = 0,
            status = "waiting",
            maxPlayers = 2,
            players = listOf(
                RoomPlayerSnapshot("host_1", "HostChef", "classic_toque", "classic_apron", 0, true),
                RoomPlayerSnapshot("guest_2", "GuestChef", "onion_cap", "royal_navy", 1, false)
            )
        ).toJson()
        server.broadcastReliable(lobbyPkt)
        assertTrue(lobbyRecvLatch.await(3, TimeUnit.SECONDS))
        assertTrue(guestReceivedPackets.any { it.first.contains("Host Phone Kitchen") && it.second })

        val voiceJson = VoiceFramePacket("host_1", "HostChef", 1L, 1L, true, 0.5f, "AA==").toJson()
        server.broadcastVoice(voiceJson)
        assertTrue(voiceRecvLatch.await(3, TimeUnit.SECONDS))
        assertEquals(1, guestReceivedVoice.size)
        assertFalse("Voice packet must not pollute gameplay callback", guestReceivedPackets.any { it.first.contains("\"t\":\"${VoiceFramePacket.TYPE}\"") })

        // Guest sends KeyframeRequestPacket reliably to host
        client.sendReliable(KeyframeRequestPacket(userId = "guest_2", lastTick = 0L).toJson())
        assertTrue(keyframeReqLatch.await(3, TimeUnit.SECONDS))
        assertTrue(hostReceivedPackets.any { it.first == "guest_2" && it.third })

        // UDP encode/decode round-trip sanity
        val encodedUdp = SocketFrameCodec.encodeUdpDatagram(SocketFrameCodec.CH_UNRELIABLE, "guest_2", "{\"t\":\"in\"}")!!
        val decodedUdp = SocketFrameCodec.decodeUdpDatagram(encodedUdp, encodedUdp.size)!!
        assertEquals(SocketFrameCodec.CH_UNRELIABLE, decodedUdp.channel)
        assertEquals("guest_2", decodedUdp.senderUid)
        assertEquals("{\"t\":\"in\"}", decodedUdp.payloadJson)

        client.disconnect(notify = false)
        assertTrue(disconnectedLatch.await(3, TimeUnit.SECONDS))
        server.stop()
    }

    @Test
    fun `upnp and stun xml binary parsers parse router descriptors and mapped ipv4 accurately`() {
        val ssdp = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            LOCATION: http://192.168.1.1:5000/rootDesc.xml
            ST: urn:schemas-upnp-org:service:WANIPConnection:1
        """.trimIndent()
        assertEquals("http://192.168.1.1:5000/rootDesc.xml", UpnpPortMapper.parseSsdpLocation(ssdp))

        val igdXml = """
            <root><device><serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:WANIPConnection:1</serviceType>
                <controlURL>/ctl/IPConn</controlURL>
              </service>
            </serviceList></device></root>
        """.trimIndent()
        val ctl = UpnpPortMapper.parseUpnpControlService("http://192.168.1.1:5000/rootDesc.xml", igdXml)
        assertNotNull(ctl)
        assertEquals("urn:schemas-upnp-org:service:WANIPConnection:1", ctl!!.serviceType)
        assertEquals("http://192.168.1.1:5000/ctl/IPConn", ctl.controlUrl)

        val extIpXml = "<u:GetExternalIPAddressResponse><NewExternalIPAddress>203.0.113.45</NewExternalIPAddress></u:GetExternalIPAddressResponse>"
        assertEquals("203.0.113.45", UpnpPortMapper.parseExternalIpXml(extIpXml))

        // Build valid STUN Binding Success Response with XOR-MAPPED-ADDRESS for 203.0.113.45
        val txId = ByteArray(12) { (it + 1).toByte() }
        val cookie = byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42)
        val rawIp = intArrayOf(203, 0, 113, 45)
        val resp = ByteBuffer.allocate(32).apply {
            putShort(0x0101)       // Binding Success
            putShort(12)           // Attrs len
            putInt(0x2112A442)     // Magic cookie
            put(txId)
            putShort(0x0020)       // XOR-MAPPED-ADDRESS
            putShort(8)            // Attr len
            put(0)                 // Reserved
            put(0x01)              // IPv4
            putShort(0x1234)       // XOR port
            for (i in 0 until 4) {
                put((rawIp[i] xor (cookie[i].toInt() and 0xFF)).toByte())
            }
        }.array()
        assertEquals("203.0.113.45", UpnpPortMapper.parseStunMappedAddress(resp, resp.size, txId))

        val wrongTx = ByteArray(12) { 99.toByte() }
        assertNull(UpnpPortMapper.parseStunMappedAddress(resp, resp.size, wrongTx))
    }

    @Test
    fun `direct address uri relay config and firebase credential guards parse cleanly`() {
        assertEquals("192.168.1.42" to 41234, HybridHostNetworkAdapter.parseDirectAddress("192.168.1.42:41234"))
        assertEquals("192.168.1.42" to 41234, HybridHostNetworkAdapter.parseDirectAddress("192.168.1.42 41234"))
        assertEquals(
            "203.0.113.9" to 55000,
            HybridHostNetworkAdapter.parseDirectAddress("kitchenchaos://join?ip=203.0.113.9&port=55000&code=CHEF42")
        )
        assertNull(HybridHostNetworkAdapter.parseDirectAddress("CHEF42"))
        assertNull(HybridHostNetworkAdapter.parseDirectAddress("192.168.1.42:99999"))

        val ep = HostEndpoint(
            roomCode = "CHEF42",
            roomName = "Chef's Kitchen",
            hostUid = "host_1",
            hostName = "HostChef",
            localIps = listOf("192.168.1.42"),
            publicIp = "203.0.113.9",
            tcpPort = 41234,
            upnpMapped = true
        )
        assertEquals(
            "kitchenchaos://join?ip=203.0.113.9&port=41234&code=CHEF42",
            HybridHostNetworkAdapter.buildShareUri(ep)
        )

        assertEquals("", RelayConfigParser.resolveRelayUrl("your_relay_url_here"))
        assertEquals("wss://relay.example.com", RelayConfigParser.resolveRelayUrl("https://relay.example.com"))
        assertEquals("ws://10.0.2.2:8080", RelayConfigParser.resolveRelayUrl("ws://10.0.2.2:8080"))

        assertFalse(isFirebaseValuesValid("placeholder-web-client-id", "1:123456789012:android:0000000000000000000000", "AIzaSyDummyKey123"))
        assertTrue(isFirebaseValuesValid("9988776655-realclient.apps.googleusercontent.com", "1:9988776655:android:abcdef1234567890", "AIzaSyRealFirebaseKeyValue"))
    }

    @Test
    fun `guest simulation preserves networked chefs on repeated roster sync after snapshots arrive`() {
        val level = LevelCatalog.levels.first()
        val sfxMuted = SoundEffectsEngine().apply { muted = true }
        val roster = testRoster()
        val hostSim = KitchenSimulation(level, isSoloMode = false, isHostAuthoritative = true, localChefId = "host_1", sfx = sfxMuted).apply {
            syncRosterFromRoomPlayers(roster, ChefTrail.FLOUR_DUST)
        }
        val guestSim = KitchenSimulation(level, isSoloMode = false, isHostAuthoritative = false, localChefId = "guest_2", sfx = sfxMuted).apply {
            syncRosterFromRoomPlayers(roster, ChefTrail.FLOUR_DUST)
        }

        val hostChef = hostSim.chefs.first { it.id == "host_1" }
        hostChef.x += 1.5f
        guestSim.applyWorldSnapshot(hostSim.exportWorldSnapshot(tick = 10L))
        val syncedX = guestSim.chefs.first { it.id == "host_1" }.x

        // Re-syncing roster from lobby metadata after snapshots have started must NOT reset host chef position
        guestSim.syncRosterFromRoomPlayers(roster, ChefTrail.FLOUR_DUST)
        assertEquals(syncedX, guestSim.chefs.first { it.id == "host_1" }.x, 0.001f)
    }
}

package com.example

import com.example.audio.SoundEffectsEngine
import com.example.audio.VoiceFrameTracker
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
import com.example.network.DirectCandidateEvaluator
import com.example.network.LoopbackTestNetworkAdapter
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
import com.example.network.ReliableGameEventPacket
import com.example.network.RemoteIceCandidateQueue
import com.example.network.VoiceFramePacket
import com.example.network.WebRtcPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `loopback transport routes host-client channels enforces max packet size and excludes voice sender`() {
        LoopbackTestNetworkAdapter.clearHubs()
        val host = LoopbackTestNetworkAdapter("host_1")
        val guestA = LoopbackTestNetworkAdapter("guest_a")
        val guestB = LoopbackTestNetworkAdapter("guest_b")

        val hostRecv = mutableListOf<Triple<String, String, Boolean>>()
        val guestARecv = mutableListOf<Pair<String, Boolean>>()
        val guestBRecv = mutableListOf<Pair<String, Boolean>>()
        val disconnectedOnHost = mutableListOf<String>()

        host.startHost(
            roomCode = "ROOM42",
            hostUid = "host_1",
            onClientConnected = {},
            onClientDisconnected = { disconnectedOnHost.add(it) },
            onPacketReceived = { sender, json, reliable -> hostRecv.add(Triple(sender, json, reliable)) },
            onDiagnosticsUpdated = {}
        )
        guestA.connectClient(
            roomCode = "ROOM42",
            clientUid = "guest_a",
            hostUid = "host_1",
            onConnected = {},
            onDisconnected = {},
            onPacketReceived = { _, json, reliable -> guestARecv.add(json to reliable) },
            onDiagnosticsUpdated = {}
        )
        guestB.connectClient(
            roomCode = "ROOM42",
            clientUid = "guest_b",
            hostUid = "host_1",
            onConnected = {},
            onDisconnected = {},
            onPacketReceived = { _, json, reliable -> guestBRecv.add(json to reliable) },
            onDiagnosticsUpdated = {}
        )

        guestA.sendUnreliableToHost("{\"t\":\"in\"}")
        guestA.sendReliableToHost("{\"t\":\"act\"}")
        assertEquals(2, hostRecv.size)
        assertFalse(hostRecv[0].third)
        assertTrue(hostRecv[1].third)

        // Relay voice excluding sender guest_a -> only guest_b receives it
        host.broadcastVoiceToClients("{\"t\":\"voice\"}", excludeUid = "guest_a")
        assertEquals(0, guestARecv.size)
        assertEquals(1, guestBRecv.size)

        // Oversized packets > MAX_PACKET_BYTES must be dropped cleanly
        val hugePayload = "x".repeat(WebRtcPacket.MAX_PACKET_BYTES + 128)
        guestA.sendUnreliableToHost(hugePayload)
        assertEquals(2, hostRecv.size)

        guestA.disconnect()
        assertEquals(listOf("guest_a"), disconnectedOnHost)
        LoopbackTestNetworkAdapter.clearHubs()
    }

    @Test
    fun `remote ice candidate queue buffers pre-sdp candidates deduplicates and flushes in order`() {
        val queue = RemoteIceCandidateQueue<String>()
        val applied = mutableListOf<String>()

        // Enqueue before remote SDP is set
        assertTrue(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertFalse(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertTrue(queue.enqueueOrApply("peerA", "cand_2", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
        assertEquals(2, queue.pendingCount("peerA"))
        assertTrue(applied.isEmpty())

        // Flushing when remote description is set drains queued items in order
        val flushedCount = queue.flushPending("peerA") { applied.add(it) }
        assertEquals(2, flushedCount)
        assertEquals(listOf("cand_1", "cand_2"), applied)
        assertEquals(0, queue.pendingCount("peerA"))

        // Post-SDP deduplication still catches previously queued candidates
        assertFalse(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = true, parse = { it }, apply = { applied.add(it) }))
        assertTrue(queue.enqueueOrApply("peerA", "cand_3", hasRemoteDescription = true, parse = { it }, apply = { applied.add(it) }))
        assertEquals(listOf("cand_1", "cand_2", "cand_3"), applied)

        queue.clearPeer("peerA")
        assertTrue(queue.enqueueOrApply("peerA", "cand_1", hasRemoteDescription = false, parse = { it }, apply = { applied.add(it) }))
    }

    @Test
    fun `direct candidate evaluator accepts host and srflx paths and rejects relay`() {
        val directResult = DirectCandidateEvaluator.evaluate("srflx", "host")
        assertTrue(directResult.isDirect)
        assertNull(directResult.errorReason)

        val relayResult = DirectCandidateEvaluator.evaluate("relay", "srflx")
        assertFalse(relayResult.isDirect)
        assertNotNull(relayResult.errorReason)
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
        // Duplicate seq within same session is rejected
        assertFalse(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 100L, seq = 1L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1050L
            )
        )
        // Out-of-order older seq is rejected
        assertFalse(
            tracker.acceptFrame(
                localUid = "host_1",
                frame = VoiceFramePacket("guest_2", "GuestChef", sessionId = 100L, seq = 0L, speaking = true, audioLevel = 0.5f, audioData = "AA=="),
                nowMs = 1060L
            )
        )
        // Local own packets are never played back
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

        // Stale speaking indicator clears after timeout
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
        // Settle both simulations cleanly with final snapshot so reconciliation & interpolation converge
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
        hostSim.enqueuePeerDisconnected("guest_2") // clears held joystick input first
        hostSim.update(0.016f, 0f, 0f, false)
        hostGuestChef.x = crateCell.x + 0.5f
        hostGuestChef.z = crateCell.z + 1.0f
        hostGuestChef.facingYaw = kotlin.math.PI.toFloat()

        // Guest sends interact action twice with duplicate seq -> only processed once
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

        // Place item on chopping board, ignite + extinguish fire, place floor item & confirm guest syncs everything
        val boardCell = (0 until level.height).flatMap { z -> (0 until level.width).map { x -> hostSim.grid[z][x] } }
            .first { it.type == StationType.CHOPPING_BOARD }
        hostGuestChef.x = boardCell.x + 0.5f
        hostGuestChef.z = boardCell.z + 1.0f
        hostGuestChef.facingYaw = kotlin.math.PI.toFloat()
        hostSim.enqueueClientAction("guest_2", PlayerActionPacket("guest_2", seq = 2L, actionType = "interact"))
        hostSim.update(0.05f, 0f, 0f, false)
        // Guest holds chop button via input packets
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

        // Fire ignition -> clear fire sync (verifies `onFire = false` resets on guest)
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

        // Reliable event deduplication check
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
}

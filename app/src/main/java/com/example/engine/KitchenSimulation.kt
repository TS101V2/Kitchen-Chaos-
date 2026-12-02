package com.example.engine

import com.example.audio.SoundEffectsEngine
import com.example.model.ChefEntity
import com.example.model.ChefOutfit
import com.example.model.ChefSkin
import com.example.model.ChefTrail
import com.example.model.CookMethod
import com.example.model.EconomyCatalog
import com.example.model.FloorItem
import com.example.model.GameHudState
import com.example.model.HeldItem
import com.example.model.IngredientSpec
import com.example.model.IngredientType
import com.example.model.ItemKind
import com.example.model.ItemPrepState
import com.example.model.LevelConfig
import com.example.model.LevelGuideCatalog
import com.example.model.OrderTicket
import com.example.model.Particle3D
import com.example.model.ParticleShape
import com.example.model.RecipeCatalog
import com.example.model.RoomGameState
import com.example.model.RoomPlayer
import com.example.model.StationCell
import com.example.model.StationType
import com.example.network.ChefSnapshot
import com.example.network.FloorItemSnapshot
import com.example.network.PlayerActionPacket
import com.example.network.PlayerInputPacket
import com.example.network.ProjectileSnapshot
import com.example.network.ReliableGameEventPacket
import com.example.network.WorldSnapshotPacket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class ThrownProjectile(
    val item: HeldItem,
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var age: Float = 0f
)

class KitchenSimulation(
    val level: LevelConfig,
    val isSoloMode: Boolean,
    val isHostAuthoritative: Boolean,
    val localChefId: String,
    private val sfx: SoundEffectsEngine
) {
    val grid: Array<Array<StationCell>> = Array(level.height) { z ->
        Array(level.width) { x ->
            buildStationCell(x, z)
        }
    }

    // Precomputed spatial/station caches to avoid full-grid scans every frame
    private val activeStations: Array<StationCell>
    private val conveyorCells: Array<StationCell>
    private val flameJetCells: Array<StationCell>
    private val extinguisherPads: Array<StationCell>
    private val cachedSink: StationCell?
    private val cachedPlateStack: StationCell?
    private val cachedPortalA: StationCell?
    private val cachedPortalB: StationCell?

    init {
        val active = mutableListOf<StationCell>()
        val conv = mutableListOf<StationCell>()
        val jets = mutableListOf<StationCell>()
        val ext = mutableListOf<StationCell>()
        var sink: StationCell? = null
        var plates: StationCell? = null
        var pA: StationCell? = null
        var pB: StationCell? = null

        for (z in 0 until level.height) {
            for (x in 0 until level.width) {
                val cell = grid[z][x]
                when (cell.type) {
                    StationType.COUNTER,
                    StationType.CHOPPING_BOARD,
                    StationType.STOVE_POT,
                    StationType.GRILL_PAN,
                    StationType.OVEN,
                    StationType.RICE_STEAMER,
                    StationType.PLATE_STACK,
                    StationType.SERVING_WINDOW,
                    StationType.SINK,
                    StationType.CRATE,
                    StationType.TRASH,
                    StationType.EXTINGUISHER -> active.add(cell)
                    StationType.CONVEYOR_RIGHT, StationType.CONVEYOR_LEFT -> {
                        active.add(cell)
                        conv.add(cell)
                    }
                    StationType.FLAME_JET -> jets.add(cell)
                    StationType.TELEPORTER_A -> if (pA == null) pA = cell
                    StationType.TELEPORTER_B -> if (pB == null) pB = cell
                    else -> Unit
                }
                if (cell.type == StationType.SINK && sink == null) sink = cell
                if (cell.type == StationType.PLATE_STACK && plates == null) plates = cell
                if (cell.type == StationType.EXTINGUISHER) ext.add(cell)
            }
        }
        activeStations = active.toTypedArray()
        conveyorCells = conv.toTypedArray()
        flameJetCells = jets.toTypedArray()
        extinguisherPads = ext.toTypedArray()
        cachedSink = sink
        cachedPlateStack = plates
        cachedPortalA = pA
        cachedPortalB = pB
    }

    val chefs: MutableList<ChefEntity> = mutableListOf()
    var activeSoloChefIndex: Int = 0
        private set

    val orders: MutableList<OrderTicket> = mutableListOf()
    val particles: MutableList<Particle3D> = mutableListOf()
    val projectiles: MutableList<ThrownProjectile> = mutableListOf()
    val floorItems: MutableList<FloorItem> = mutableListOf()

    var tickCount: Long = 0L
    var remainingSec: Float = level.shiftSeconds.toFloat()
    var prepTimerPaused: Boolean = LevelGuideCatalog.guideFor(level).newRecipes.isNotEmpty()
    var score: Int = 0
    var combo: Int = 0
    var peakCombo: Int = 0
    var speedTipsEarned: Int = 0
    var dishesBurnt: Int = 0
    var ordersServed: Int = 0
    var ordersFailed: Int = 0
    var shiftEnded: Boolean = false

    @Volatile var cameraShakeEnabled: Boolean = true
    @Volatile var autoAssistEnabled: Boolean = false
    @Volatile var particleQuality: Int = 2

    var bridgeOpen: Boolean = true
    var bridgeCycleTimer: Float = 0f
    var flameJetTimer: Float = 0f
    var flameJetState: Int = 0 // 0 = idle, 1 = warning, 2 = erupting
    var screenShake: Float = 0f
    var highlightedX: Int = -1
        private set
    var highlightedZ: Int = -1
        private set

    private val simLock = Any()
    private data class PendingClientInput(val senderUid: String, val packet: PlayerInputPacket)
    private data class PendingClientAction(val senderUid: String, val packet: PlayerActionPacket)
    private data class PredictedInput(val seq: Long, val joyX: Float, val joyY: Float, val dashing: Boolean, val dt: Float)

    private var nextFloorItemId: Int = 1
    private var orderSpawnTimer: Float = 1.0f
    private var orderIdCounter: Int = 0
    private var tipFlashText: String? = null
    private var tipFlashTimer: Float = 0f
    private val pendingDirtyPlateTimers = mutableListOf<Float>()
    private val processedClientSeqs = mutableMapOf<String, Long>()
    private val remoteClientInputs = ConcurrentHashMap<String, PlayerInputPacket>()
    private val lastClientInputSeqs = ConcurrentHashMap<String, Long>()
    private val pendingClientInputs = ConcurrentLinkedQueue<PendingClientInput>()
    private val pendingClientActions = ConcurrentLinkedQueue<PendingClientAction>()
    private val pendingSnapshots = ConcurrentLinkedQueue<WorldSnapshotPacket>()
    private val pendingGameEvents = ConcurrentLinkedQueue<ReliableGameEventPacket>()
    private val pendingDisconnectedPeers = ConcurrentLinkedQueue<String>()
    private val pendingRosterSync = AtomicReference<Pair<List<RoomPlayer>, ChefTrail>?>(null)
    private val outgoingReliableEvents = ConcurrentLinkedQueue<ReliableGameEventPacket>()
    @Volatile private var latestHostSnapshot: WorldSnapshotPacket? = null
    @Volatile private var latestOutboundInput: PlayerInputPacket? = null
    @Volatile var lastAppliedSnapshotTick: Long = -1L
        private set
    private var lastAppliedEventSeq: Long = -1L
    private var nextOutgoingEventSeq: Long = 0L
    private var snapshotAccum: Float = 0f
    private var localInputSeqCounter: Long = 0L
    private val localInputBuffer = ArrayDeque<PredictedInput>(64)

    private val particlePool = ArrayDeque<Particle3D>(MAX_PARTICLES)
    private val movedConveyorKeys = mutableSetOf<Int>()
    private var chopPulseAccum = 0f
    private var particleSpawnAccum = 0f
    private var trailSpawnAccum = 0f
    private val fireDirs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

    private fun effectiveMaxParticles(): Int = when (particleQuality) {
        0 -> 24
        1 -> 54
        else -> MAX_PARTICLES
    }

    private fun addPooledParticle(
        x: Float, y: Float, z: Float,
        vx: Float, vy: Float, vz: Float,
        r: Float, g: Float, b: Float,
        size: Float, life: Float, maxLife: Float,
        shape: ParticleShape = ParticleShape.SPHERE,
        spin: Float = 0f
    ) {
        if (particles.size >= effectiveMaxParticles()) return
        val p = particlePool.removeLastOrNull()
        if (p != null) {
            p.x = x; p.y = y; p.z = z
            p.vx = vx; p.vy = vy; p.vz = vz
            p.r = r; p.g = g; p.b = b
            p.size = size; p.life = life; p.maxLife = maxLife
            p.shape = shape; p.spin = spin
            particles.add(p)
        } else {
            particles.add(
                Particle3D(
                    x = x, y = y, z = z,
                    vx = vx, vy = vy, vz = vz,
                    r = r, g = g, b = b,
                    size = size, life = life, maxLife = maxLife,
                    shape = shape, spin = spin
                )
            )
        }
    }

    private fun buildStationCell(x: Int, z: Int): StationCell {
        val ch = level.gridRows.getOrNull(z)?.getOrNull(x) ?: '#'
        val overrideIng = level.crateOverrides[x to z]
        val type = when (ch) {
            '#' -> StationType.WALL
            '.' -> StationType.FLOOR
            'I' -> StationType.ICE_FLOOR
            'A' -> StationType.TELEPORTER_A
            'B' -> StationType.TELEPORTER_B
            'V' -> StationType.FLAME_JET
            'X' -> StationType.PILLAR_OBSTACLE
            '_' -> StationType.HAZARD_GAP
            '=' -> StationType.MOVING_BRIDGE
            '>' -> StationType.CONVEYOR_RIGHT
            '<' -> StationType.CONVEYOR_LEFT
            'C' -> StationType.COUNTER
            'K' -> StationType.CHOPPING_BOARD
            'P' -> StationType.STOVE_POT
            'G' -> StationType.GRILL_PAN
            'O' -> StationType.OVEN
            'R' -> StationType.RICE_STEAMER
            'D' -> StationType.PLATE_STACK
            'S' -> StationType.SERVING_WINDOW
            'W' -> StationType.SINK
            'T' -> StationType.TRASH
            'F' -> StationType.EXTINGUISHER
            in '0'..'9' -> StationType.CRATE
            else -> StationType.FLOOR
        }

        val initialItem: HeldItem? = when (type) {
            StationType.STOVE_POT -> HeldItem(ItemKind.POT)
            StationType.GRILL_PAN -> HeldItem(ItemKind.PAN)
            StationType.EXTINGUISHER -> HeldItem(ItemKind.EXTINGUISHER)
            else -> null
        }

        return StationCell(
            x = x,
            z = z,
            type = type,
            crateIngredient = if (type == StationType.CRATE) (overrideIng ?: IngredientType.TOMATO) else null,
            item = initialItem,
            cleanPlatesAvailable = if (type == StationType.PLATE_STACK) 4 else 0
        )
    }

    fun initSoloChefs(
        playerName: String,
        skin: ChefSkin,
        outfit: ChefOutfit = ChefOutfit.CLASSIC_APRON,
        trail: ChefTrail = ChefTrail.FLOUR_DUST
    ) {
        chefs.clear()
        val spawnA = findWalkableSpawn(3.5f, 3.0f)
        val spawnB = findWalkableSpawn(10.5f, 5.0f)
        chefs.add(
            ChefEntity(
                id = localChefId,
                name = playerName.ifBlank { "Chef 1" },
                skin = skin,
                outfit = outfit,
                trail = trail,
                colorIndex = 0,
                x = spawnA.first,
                z = spawnA.second
            )
        )
        chefs.add(
            ChefEntity(
                id = "${localChefId}_buddy",
                name = "Sous-Chef",
                skin = ChefSkin.ONION_CAP,
                outfit = ChefOutfit.OCEAN_SOUS,
                trail = trail,
                colorIndex = 1,
                x = spawnB.first,
                z = spawnB.second
            )
        )
        activeSoloChefIndex = 0
        spawnInitialOrders()
    }

    fun enqueueRosterSync(roomPlayers: List<RoomPlayer>, localTrail: ChefTrail = ChefTrail.FLOUR_DUST) {
        pendingRosterSync.set(roomPlayers to localTrail)
    }

    fun syncRosterFromRoomPlayers(roomPlayers: List<RoomPlayer>, localTrail: ChefTrail = ChefTrail.FLOUR_DUST) {
        synchronized(simLock) {
            syncRosterInternal(roomPlayers, localTrail)
        }
    }

    private fun syncRosterInternal(roomPlayers: List<RoomPlayer>, localTrail: ChefTrail) {
        if (roomPlayers.isEmpty()) return
        val snapshotActiveOnGuest = !isHostAuthoritative && lastAppliedSnapshotTick >= 0L && chefs.isNotEmpty()
        val existingMap = chefs.associateBy { it.id }
        if (snapshotActiveOnGuest) {
            for (rp in roomPlayers) {
                val idx = chefs.indexOfFirst { it.id == rp.userId }
                if (idx >= 0) {
                    val prev = chefs[idx]
                    chefs[idx] = prev.copy(
                        name = rp.displayName.ifBlank { prev.name },
                        skin = ChefSkin.fromId(rp.chefSkinId),
                        outfit = ChefOutfit.fromId(rp.equippedOutfitId),
                        trail = if (rp.userId == localChefId) localTrail else prev.trail,
                        colorIndex = rp.colorIndex.toInt().coerceIn(0, 3)
                    )
                }
            }
            return
        }
        val updated = mutableListOf<ChefEntity>()
        for ((idx, rp) in roomPlayers.withIndex()) {
            val prev = existingMap[rp.userId]
            if (prev != null) {
                val updatedChef = prev.copy(
                    name = rp.displayName.ifBlank { prev.name },
                    skin = ChefSkin.fromId(rp.chefSkinId),
                    outfit = ChefOutfit.fromId(rp.equippedOutfitId),
                    trail = if (rp.userId == localChefId) localTrail else prev.trail,
                    colorIndex = rp.colorIndex.toInt().coerceIn(0, 3)
                )
                updated.add(updatedChef)
            } else {
                val spawn = findWalkableSpawn(3.5f + idx * 2.1f, 3.5f + (idx % 2) * 1.5f)
                updated.add(
                    ChefEntity(
                        id = rp.userId,
                        name = rp.displayName.ifBlank { "Chef" },
                        skin = ChefSkin.fromId(rp.chefSkinId),
                        outfit = ChefOutfit.fromId(rp.equippedOutfitId),
                        trail = if (rp.userId == localChefId) localTrail else ChefTrail.FLOUR_DUST,
                        colorIndex = rp.colorIndex.toInt().coerceIn(0, 3),
                        x = spawn.first,
                        z = spawn.second,
                        holdingItem = HeldItem.decode(rp.holdingItem)
                    )
                )
            }
        }
        chefs.clear()
        chefs.addAll(updated)
        if (isHostAuthoritative && orders.isEmpty()) {
            spawnInitialOrders()
        }
    }

    private fun spawnInitialOrders() {
        orders.clear()
        repeat(2) { addRandomOrder() }
        orderSpawnTimer = 11f
    }

    private fun findWalkableSpawn(prefX: Float, prefZ: Float): Pair<Float, Float> {
        val px = prefX.toInt().coerceIn(1, level.width - 2)
        val pz = prefZ.toInt().coerceIn(1, level.height - 2)
        if (!isSolidForChef(px, pz) && !isHazardAt(px, pz)) {
            return px + 0.5f to pz + 0.5f
        }
        for (z in 1 until level.height - 1) {
            for (x in 1 until level.width - 1) {
                if (!isSolidForChef(x, z) && !isHazardAt(x, z)) {
                    return x + 0.5f to z + 0.5f
                }
            }
        }
        return 2.5f to 2.5f
    }

    fun getLocalChef(): ChefEntity? {
        return if (isSoloMode) {
            chefs.getOrNull(activeSoloChefIndex)
        } else {
            chefs.firstOrNull { it.id == localChefId }
        }
    }

    fun switchSoloChef() {
        if (!isSoloMode || chefs.size < 2) return
        activeSoloChefIndex = (activeSoloChefIndex + 1) % chefs.size
        sfx.playPickDrop()
    }

    fun triggerLocalDash() {
        synchronized(simLock) {
            val chef = getLocalChef() ?: return
            if (chef.dashCooldown <= 0f && chef.respawnTimer <= 0f) {
                chef.dashing = true
                chef.dashTimer = 0.16f
                chef.dashCooldown = 0.65f
                sfx.playDash()
                spawnBurst(chef.x, 0.2f, chef.z, 0.95f, 0.92f, 0.85f, 6)
            }
        }
    }

    fun update(
        dt: Float,
        joyX: Float,
        joyY: Float,
        choppingHeld: Boolean,
        remotePlayers: List<RoomPlayer> = emptyList()
    ) = synchronized(simLock) {
        val clampedDt = dt.coerceIn(0.001f, 0.05f)
        tickCount++
        if (screenShake > 0f) screenShake = (screenShake - clampedDt * 2.5f).coerceAtLeast(0f)
        if (tipFlashTimer > 0f) {
            tipFlashTimer -= clampedDt
            if (tipFlashTimer <= 0f) tipFlashText = null
        }

        // Drain thread-safe inbound queues on the simulation/GL thread
        pendingRosterSync.getAndSet(null)?.let { (players, trail) ->
            syncRosterInternal(players, trail)
        }
        drainInboundNetworkQueues()

        // Update local chef movement & target tile highlight
        val local = getLocalChef()
        if (local != null) {
            if (!isSoloMode && !isHostAuthoritative) {
                localInputSeqCounter++
                if (localInputBuffer.size >= 64) localInputBuffer.removeFirst()
                localInputBuffer.addLast(
                    PredictedInput(
                        seq = localInputSeqCounter,
                        joyX = joyX,
                        joyY = joyY,
                        dashing = local.dashing,
                        dt = clampedDt
                    )
                )
            }
            moveChef(local, joyX, joyY, clampedDt)
            local.chopping = choppingHeld && !shiftEnded
            if (choppingHeld && isHostAuthoritative && !shiftEnded) {
                processChopForChef(local, clampedDt)
            }
            if (!isSoloMode && !isHostAuthoritative) {
                latestOutboundInput = PlayerInputPacket(
                    userId = localChefId,
                    seq = localInputSeqCounter,
                    joyX = joyX,
                    joyY = joyY,
                    chopping = choppingHeld && !shiftEnded,
                    dashing = local.dashing,
                    facingYaw = local.facingYaw,
                    dt = clampedDt
                )
            }
        }

        // Update walk animation, timers, optional Sous-Chef assist, remote host-sim or guest interpolation
        for (i in chefs.indices) {
            val chef = chefs[i]
            if (chef != local) {
                if (chef.bumpCooldown > 0f) chef.bumpCooldown = (chef.bumpCooldown - clampedDt).coerceAtLeast(0f)
                if (abs(chef.knockVx) > 0.05f || abs(chef.knockVz) > 0.05f) {
                    if (isHostAuthoritative) {
                        trySlideStep(chef, chef.knockVx * clampedDt, chef.knockVz * clampedDt, CHEF_RADIUS)
                    }
                    val decay = exp(-clampedDt * 8.5f)
                    chef.knockVx *= decay
                    chef.knockVz *= decay
                }
                if (isSoloMode && autoAssistEnabled && !shiftEnded && chef.respawnTimer <= 0f) {
                    chef.walkCycle += clampedDt * 4f
                    runSousChefAutoAssist(chef, clampedDt)
                } else if (isSoloMode) {
                    chef.walkCycle += clampedDt * 4f
                    chef.chopping = false
                } else if (isHostAuthoritative) {
                    val input = remoteClientInputs[chef.id]
                    if (input != null && chef.respawnTimer <= 0f && !shiftEnded) {
                        moveChef(chef, input.joyX, input.joyY, clampedDt)
                        chef.chopping = input.chopping
                        chef.lastAckedInputSeq = input.seq
                        if (input.chopping) {
                            processChopForChef(chef, clampedDt)
                        }
                    } else {
                        chef.walkCycle += clampedDt * 2f
                        chef.chopping = false
                    }
                } else if (chef.hasRemoteTarget) {
                    // Guest: smoothly interpolate remote chefs (including Host!) at 60fps toward latest authoritative target
                    val dx = chef.remoteTargetX - chef.x
                    val dz = chef.remoteTargetZ - chef.z
                    val dist = hypot(dx, dz)
                    if (dist > 2.5f) {
                        chef.x = chef.remoteTargetX
                        chef.z = chef.remoteTargetZ
                    } else {
                        val alpha = (1f - exp(-clampedDt * 18f)).coerceIn(0f, 1f)
                        chef.x += dx * alpha
                        chef.z += dz * alpha
                    }
                    val yawAlpha = (1f - exp(-clampedDt * 20f)).coerceIn(0f, 1f)
                    chef.facingYaw += shortestAngleDiff(chef.facingYaw, chef.remoteTargetYaw) * yawAlpha
                    val speed = dist / clampedDt.coerceAtLeast(0.01f)
                    chef.walkCycle += clampedDt * (if (chef.dashing) 22f else if (speed > 0.35f) 12.5f else 2.5f)
                }
            }
            if (isHostAuthoritative && chef.respawnTimer > 0f) {
                chef.respawnTimer -= clampedDt
                if (chef.respawnTimer <= 0f) {
                    val safe = findWalkableSpawn(chef.x, chef.z)
                    chef.x = safe.first
                    chef.z = safe.second
                    chef.knockVx = 0f
                    chef.knockVz = 0f
                    spawnBurst(chef.x, 0.4f, chef.z, 1f, 0.9f, 0.4f, 8)
                }
            }
        }

        // Resolve player-to-player solid body collisions & Overcooked dash bumping
        resolveChefCollisions(local)

        if (local != null) {
            val tgt = targetStationForChef(local)
            highlightedX = tgt?.x ?: -1
            highlightedZ = tgt?.z ?: -1
        } else {
            highlightedX = -1
            highlightedZ = -1
        }

        if (isHostAuthoritative && !shiftEnded) {
            updateAuthoritativeWorld(clampedDt)
        }

        updateProjectiles(clampedDt)
        if (isHostAuthoritative && !shiftEnded) {
            updateFloorItems(clampedDt)
        }
        updateParticles(clampedDt)

        if (!isSoloMode && isHostAuthoritative) {
            snapshotAccum += clampedDt
            if (snapshotAccum >= 0.048f) {
                snapshotAccum = 0f
                latestHostSnapshot = exportWorldSnapshotLocked(tickCount)
            }
        }
    }

    private fun shortestAngleDiff(from: Float, to: Float): Float {
        var diff = (to - from) % (2f * Math.PI.toFloat())
        if (diff > Math.PI) diff -= (2f * Math.PI).toFloat()
        if (diff < -Math.PI) diff += (2f * Math.PI).toFloat()
        return diff
    }

    private fun moveChef(chef: ChefEntity, joyX: Float, joyY: Float, dt: Float) {
        if (chef.respawnTimer > 0f || shiftEnded) return
        if (chef.dashCooldown > 0f) chef.dashCooldown = (chef.dashCooldown - dt).coerceAtLeast(0f)
        if (chef.teleportCooldown > 0f) chef.teleportCooldown = (chef.teleportCooldown - dt).coerceAtLeast(0f)
        if (chef.bumpCooldown > 0f) chef.bumpCooldown = (chef.bumpCooldown - dt).coerceAtLeast(0f)
        if (chef.dashTimer > 0f) {
            chef.dashTimer -= dt
            if (chef.dashTimer <= 0f) chef.dashing = false
        }

        val mag = hypot(joyX, joyY)
        val speed = if (chef.dashing) 10.6f else 5.1f

        var desiredX = 0f
        var desiredZ = 0f
        if (mag > 0.08f) {
            val nx = joyX / mag
            val nz = joyY / mag
            val scale = if (chef.dashing) 1f else mag.coerceIn(0f, 1f)
            desiredX = nx * speed * scale
            desiredZ = nz * speed * scale
            val targetYaw = atan2(nx, nz)
            chef.facingYaw += shortestAngleDiff(chef.facingYaw, targetYaw) * (dt * 18f).coerceAtMost(1f)
            chef.walkCycle += dt * (if (chef.dashing) 22f else 12.5f)
        } else if (chef.dashing) {
            desiredX = sin(chef.facingYaw) * speed
            desiredZ = cos(chef.facingYaw) * speed
            chef.walkCycle += dt * 22f
        }

        // Conveyor drift & Ice Floor low-traction inertia
        val curCell = cellAt(chef.x.toInt(), chef.z.toInt())
        if (curCell?.type == StationType.CONVEYOR_RIGHT) desiredX += 1.75f
        if (curCell?.type == StationType.CONVEYOR_LEFT) desiredX -= 1.75f

        val onIce = curCell?.type == StationType.ICE_FLOOR
        var moveX: Float
        var moveZ: Float
        if (onIce) {
            val blend = (dt * 3.8f).coerceAtMost(1f)
            moveX = chef.vx + (desiredX - chef.vx) * blend
            moveZ = chef.vz + (desiredZ - chef.vz) * blend
        } else {
            moveX = desiredX
            moveZ = desiredZ
        }

        chef.vx = moveX
        chef.vz = moveZ

        // Blend & decay dash bump knockback
        if (abs(chef.knockVx) > 0.05f || abs(chef.knockVz) > 0.05f) {
            moveX += chef.knockVx
            moveZ += chef.knockVz
            val decay = exp(-dt * 8.5f)
            chef.knockVx *= decay
            chef.knockVz *= decay
        } else {
            chef.knockVx = 0f
            chef.knockVz = 0f
        }

        // Equipped cosmetic particle trail when dashing or running fast
        val curSpeed = hypot(moveX, moveZ)
        if ((curSpeed > 3.6f && particleQuality > 0) || chef.dashing) {
            trailSpawnAccum += dt
            val interval = if (chef.dashing) (if (particleQuality == 0) 0.08f else 0.035f) else 0.12f
            if (trailSpawnAccum >= interval) {
                trailSpawnAccum = 0f
                val shape = when {
                    onIce -> ParticleShape.SPARK
                    chef.trail == ChefTrail.STARLIGHT || chef.trail == ChefTrail.EMBERS || chef.trail == ChefTrail.GOLDEN_CONFETTI -> ParticleShape.SPARK
                    else -> ParticleShape.SPHERE
                }
                addPooledParticle(
                    x = chef.x + (Random.nextFloat() - 0.5f) * 0.25f,
                    y = 0.14f,
                    z = chef.z + (Random.nextFloat() - 0.5f) * 0.25f,
                    vx = -moveX * 0.12f + (Random.nextFloat() - 0.5f) * 0.4f,
                    vy = 0.45f + Random.nextFloat() * 0.4f,
                    vz = -moveZ * 0.12f + (Random.nextFloat() - 0.5f) * 0.4f,
                    r = if (onIce) 0.72f else chef.trail.r,
                    g = if (onIce) 0.94f else chef.trail.g,
                    b = if (onIce) 1.0f else chef.trail.b,
                    size = if (chef.dashing) 0.15f else 0.11f,
                    life = 0.42f,
                    maxLife = 0.42f,
                    shape = shape,
                    spin = Random.nextFloat() * 180f
                )
            }
        }

        val radius = CHEF_RADIUS
        val nextX = chef.x + moveX * dt
        if (!collidesWithWorld(nextX, chef.z, radius)) {
            chef.x = nextX
        } else if (abs(moveX) > 0.1f) {
            val slideStep = dt * 2.2f
            if (!collidesWithWorld(nextX, chef.z + slideStep, radius)) chef.z += slideStep * 0.5f
            else if (!collidesWithWorld(nextX, chef.z - slideStep, radius)) chef.z -= slideStep * 0.5f
        }

        val nextZ = chef.z + moveZ * dt
        if (!collidesWithWorld(chef.x, nextZ, radius)) {
            chef.z = nextZ
        } else if (abs(moveZ) > 0.1f) {
            val slideStep = dt * 2.2f
            if (!collidesWithWorld(chef.x + slideStep, nextZ, radius)) chef.x += slideStep * 0.5f
            else if (!collidesWithWorld(chef.x - slideStep, nextZ, radius)) chef.x -= slideStep * 0.5f
        }

        val gx = chef.x.toInt()
        val gz = chef.z.toInt()
        val standing = cellAt(gx, gz)

        // Paired Teleporter Portals (A <-> B) and Hazard Falls — authoritative on Host / Solo only
        if (isHostAuthoritative) {
            if (chef.teleportCooldown <= 0f &&
                (standing?.type == StationType.TELEPORTER_A || standing?.type == StationType.TELEPORTER_B)
            ) {
                val dest = if (standing.type == StationType.TELEPORTER_A) cachedPortalB else cachedPortalA
                if (dest != null) {
                    spawnBurst(chef.x, 0.5f, chef.z, 0.2f, 0.9f, 1.0f, 10, ParticleShape.SPARK)
                    chef.x = dest.x + 0.5f
                    chef.z = dest.z + 0.5f
                    chef.teleportCooldown = 1.4f
                    sfx.playTeleport()
                    spawnBurst(chef.x, 0.5f, chef.z, 1.0f, 0.35f, 0.85f, 12, ParticleShape.SPARK)
                    return
                }
            }

            // Check hazard fall or erupting flame jet
            if (isHazardAt(gx, gz)) {
                val lostItem = chef.holdingItem
                if (lostItem != null) {
                    recoverLostUtensilIfNeeded(lostItem)
                    chef.holdingItem = null
                }
                chef.respawnTimer = if (standing?.type == StationType.FLAME_JET) 0.95f else 1.3f
                chef.vx = 0f
                chef.vz = 0f
                chef.knockVx = 0f
                chef.knockVz = 0f
                if (cameraShakeEnabled) screenShake = 0.45f
                sfx.playBurnAlarm()
                tipFlashText = if (standing?.type == StationType.FLAME_JET) "Scorched by Vent!" else "Whoops! Watch your step!"
                tipFlashTimer = 1.4f
                spawnBurst(chef.x, 0.4f, chef.z, 1.0f, 0.45f, 0.15f, 12, ParticleShape.SPARK)
            }
        }
    }

    private fun resolveChefCollisions(localChef: ChefEntity?) {
        val minDistSq = MIN_CHEF_DIST * MIN_CHEF_DIST
        for (i in 0 until chefs.size) {
            val a = chefs[i]
            if (a.respawnTimer > 0f) continue
            for (j in i + 1 until chefs.size) {
                val b = chefs[j]
                if (b.respawnTimer > 0f) continue
                val dx = b.x - a.x
                val dz = b.z - a.z
                val d2 = dx * dx + dz * dz
                if (d2 >= minDistSq) continue

                val dist = sqrt(d2)
                val nx: Float
                val nz: Float
                if (dist > 0.001f) {
                    nx = dx / dist
                    nz = dz / dist
                } else {
                    nx = 1f
                    nz = 0f
                }
                val overlap = MIN_CHEF_DIST - dist

                val wa: Float
                val wb: Float
                when {
                    a.dashing && !b.dashing -> {
                        wa = 0.15f
                        wb = 0.85f
                        if (b.bumpCooldown <= 0f) {
                            b.knockVx += nx * 4.5f
                            b.knockVz += nz * 4.5f
                            b.bumpCooldown = 0.25f
                            sfx.playDash()
                            spawnBurst((a.x + b.x) * 0.5f, 0.65f, (a.z + b.z) * 0.5f, 1f, 0.9f, 0.45f, 5, ParticleShape.SPARK)
                        }
                    }
                    b.dashing && !a.dashing -> {
                        wa = 0.85f
                        wb = 0.15f
                        if (a.bumpCooldown <= 0f) {
                            a.knockVx -= nx * 4.5f
                            a.knockVz -= nz * 4.5f
                            a.bumpCooldown = 0.25f
                            sfx.playDash()
                            spawnBurst((a.x + b.x) * 0.5f, 0.65f, (a.z + b.z) * 0.5f, 1f, 0.9f, 0.45f, 5, ParticleShape.SPARK)
                        }
                    }
                    isSoloMode && a == localChef -> {
                        wa = 0.22f
                        wb = 0.78f
                    }
                    isSoloMode && b == localChef -> {
                        wa = 0.78f
                        wb = 0.22f
                    }
                    else -> {
                        wa = 0.5f
                        wb = 0.5f
                    }
                }

                val movedA = trySlideStep(a, -nx * overlap * wa, -nz * overlap * wa, CHEF_RADIUS)
                val movedB = trySlideStep(b, nx * overlap * wb, nz * overlap * wb, CHEF_RADIUS)
                // If one chef is pinned against a counter/wall, push the free chef out
                if (!movedA && movedB) {
                    trySlideStep(b, nx * overlap * wa, nz * overlap * wa, CHEF_RADIUS)
                } else if (!movedB && movedA) {
                    trySlideStep(a, -nx * overlap * wb, -nz * overlap * wb, CHEF_RADIUS)
                }
            }
        }
    }

    private fun trySlideStep(chef: ChefEntity, dx: Float, dz: Float, radius: Float): Boolean {
        var moved = false
        if (abs(dx) > 0.0001f && !collidesWithWorld(chef.x + dx, chef.z, radius)) {
            chef.x += dx
            moved = true
        }
        if (abs(dz) > 0.0001f && !collidesWithWorld(chef.x, chef.z + dz, radius)) {
            chef.z += dz
            moved = true
        }
        return moved
    }

    private fun collidesWithWorld(cx: Float, cz: Float, radius: Float): Boolean {
        val minX = (cx - radius).toInt()
        val maxX = (cx + radius).toInt()
        val minZ = (cz - radius).toInt()
        val maxZ = (cz + radius).toInt()
        for (gz in minZ..maxZ) {
            for (gx in minX..maxX) {
                if (isSolidForChef(gx, gz)) return true
            }
        }
        return false
    }

    private fun isSolidForChef(gx: Int, gz: Int): Boolean {
        if (gx < 0 || gz < 0 || gx >= level.width || gz >= level.height) return true
        return grid[gz][gx].isSolid()
    }

    private fun isHazardAt(gx: Int, gz: Int): Boolean {
        val cell = cellAt(gx, gz) ?: return false
        return cell.type == StationType.HAZARD_GAP ||
            (cell.type == StationType.MOVING_BRIDGE && !bridgeOpen) ||
            (cell.type == StationType.FLAME_JET && flameJetState == 2)
    }

    fun cellAt(gx: Int, gz: Int): StationCell? {
        if (gx < 0 || gz < 0 || gx >= level.width || gz >= level.height) return null
        return grid[gz][gx]
    }

    private fun updateAuthoritativeWorld(dt: Float) {
        // Overcooked Wiki Prep Pause: Intro recipe maps pause shift/order timers until 1st dish is served!
        if (!prepTimerPaused) {
            remainingSec = (remainingSec - dt).coerceAtLeast(0f)
            if (remainingSec <= 0f) {
                shiftEnded = true
                sfx.playOrderBell()
                emitHostEvent(ReliableGameEventPacket.KIND_SHIFT_ENDED, score.toString())
                latestHostSnapshot = exportWorldSnapshotLocked(tickCount)
                return
            }
        }

        if (level.hasMovingBridges) {
            bridgeCycleTimer += dt
            if (bridgeCycleTimer >= 8.0f) {
                bridgeCycleTimer = 0f
                bridgeOpen = !bridgeOpen
            }
        }

        if (level.hasFlameJets) {
            val prevState = flameJetState
            flameJetTimer = (flameJetTimer + dt) % 6.2f
            flameJetState = when {
                flameJetTimer < 3.6f -> 0
                flameJetTimer < 5.0f -> 1
                else -> 2
            }
            if (prevState != 2 && flameJetState == 2) {
                sfx.playFlame()
                for (cell in flameJetCells) {
                    spawnBurst(cell.x + 0.5f, 0.7f, cell.z + 0.5f, 1.0f, 0.52f, 0.12f, 6, ParticleShape.SPARK)
                }
            }
        }

        // Dirty plate return timers
        val plateIt = pendingDirtyPlateTimers.listIterator()
        while (plateIt.hasNext()) {
            val t = plateIt.next() - dt
            if (t <= 0f) {
                plateIt.remove()
                if (cachedSink != null) {
                    cachedSink.dirtyPlatesWaiting++
                } else {
                    cachedPlateStack?.let { it.cleanPlatesAvailable++ }
                }
            } else {
                plateIt.set(t)
            }
        }

        // Orders countdown & spawn (paused during Prep Pause)
        if (!prepTimerPaused) {
            val orderIt = orders.listIterator()
            while (orderIt.hasNext()) {
                val o = orderIt.next()
                o.remainingSec -= dt
                if (o.remainingSec <= 0f) {
                    orderIt.remove()
                    ordersFailed++
                    combo = 0
                    score = (score - 15).coerceAtLeast(0)
                    sfx.playBurnAlarm()
                    tipFlashText = "Order Missed! -15"
                    tipFlashTimer = 1.6f
                    emitHostEvent(ReliableGameEventPacket.KIND_ORDER_EXPIRED, o.id)
                }
            }

            orderSpawnTimer -= dt
            if (orders.size < 4 && (orderSpawnTimer <= 0f || orders.isEmpty())) {
                addRandomOrder()
                orderSpawnTimer = (14f - level.worldIndex * 1.3f).coerceAtLeast(8f)
            }
        }

        // 6. Active Stations: Cooking, Burning, Fires, Conveyor Belts (cached list, no full grid scan!)
        particleSpawnAccum += dt
        val ambientInterval = when (particleQuality) {
            0 -> 0.36f
            1 -> 0.24f
            else -> 0.16f
        }
        val shouldSpawnAmbient = particleSpawnAccum >= ambientInterval
        if (shouldSpawnAmbient) particleSpawnAccum = 0f

        for (cell in activeStations) {
            updateStationTick(cell, dt, shouldSpawnAmbient)
        }

        // Conveyor transport step (every ~1.2s push items along belt)
        if (tickCount % 72L == 0L && conveyorCells.isNotEmpty()) {
            shiftConveyorItems()
        }
    }

    private fun updateStationTick(cell: StationCell, dt: Float, spawnParticles: Boolean) {
        if (cell.onFire) {
            cell.fireTimer += dt
            if (cell.fireTimer >= 10.5f) {
                cell.fireTimer = 0f
                val startIdx = (tickCount.toInt() + cell.x + cell.z) and 3
                for (offset in 0 until 4) {
                    val d = fireDirs[(startIdx + offset) and 3]
                    val adj = cellAt(cell.x + d[0], cell.z + d[1]) ?: continue
                    if (!adj.onFire && adj.type.canCatchFire()) {
                        adj.onFire = true
                        adj.fireTimer = 0f
                        sfx.playBurnAlarm()
                        break
                    }
                }
            }
            if (spawnParticles) {
                addPooledParticle(
                    x = cell.x + 0.5f + (Random.nextFloat() - 0.5f) * 0.3f,
                    y = 0.85f,
                    z = cell.z + 0.5f + (Random.nextFloat() - 0.5f) * 0.3f,
                    vx = (Random.nextFloat() - 0.5f) * 0.3f,
                    vy = 1.3f + Random.nextFloat() * 0.7f,
                    vz = (Random.nextFloat() - 0.5f) * 0.3f,
                    r = 1.0f,
                    g = 0.35f + Random.nextFloat() * 0.35f,
                    b = 0.08f,
                    size = 0.22f,
                    life = 0.7f,
                    maxLife = 0.7f
                )
            }
            return
        }

        val item = cell.item ?: return
        val isCooker = cell.type == StationType.STOVE_POT ||
            cell.type == StationType.GRILL_PAN ||
            cell.type == StationType.OVEN ||
            cell.type == StationType.RICE_STEAMER

        if (!isCooker) return

        val hasContents = when (item.kind) {
            ItemKind.POT, ItemKind.PAN -> item.contents.isNotEmpty()
            ItemKind.INGREDIENT -> item.ingredient != null
            else -> false
        }
        if (!hasContents) {
            cell.cookProgress = 0f
            cell.burnProgress = 0f
            cell.burnWarned = false
            return
        }

        val alreadyCooked = when (item.kind) {
            ItemKind.POT, ItemKind.PAN -> item.contents.all { it.state == ItemPrepState.COOKED }
            ItemKind.INGREDIENT -> item.ingredient?.state == ItemPrepState.COOKED
            else -> false
        }
        val alreadyBurnt = when (item.kind) {
            ItemKind.POT, ItemKind.PAN -> item.contents.any { it.state == ItemPrepState.BURNT }
            ItemKind.INGREDIENT -> item.ingredient?.state == ItemPrepState.BURNT
            else -> false
        }

        if (alreadyBurnt) return

        if (!alreadyCooked) {
            val cookSpeed = when (cell.type) {
                StationType.GRILL_PAN -> 0.19f
                StationType.OVEN -> 0.17f
                StationType.RICE_STEAMER -> 0.22f
                else -> 0.16f
            }
            cell.cookProgress = (cell.cookProgress + dt * cookSpeed).coerceAtMost(1f)
            if (spawnParticles) {
                addPooledParticle(
                    x = cell.x + 0.5f + (Random.nextFloat() - 0.5f) * 0.2f,
                    y = 0.92f,
                    z = cell.z + 0.5f + (Random.nextFloat() - 0.5f) * 0.2f,
                    vx = 0f,
                    vy = 0.85f,
                    vz = 0f,
                    r = 0.95f,
                    g = 0.95f,
                    b = 0.98f,
                    size = 0.15f,
                    life = 0.8f,
                    maxLife = 0.8f
                )
            }
            if (cell.cookProgress >= 1f) {
                cell.item = markItemCooked(item)
                sfx.playCookReady()
                spawnBurst(cell.x + 0.5f, 1.0f, cell.z + 0.5f, 0.35f, 0.95f, 0.45f, 6)
            }
        } else {
            // Simmering past done -> warning chirp -> burn -> fire!
            cell.burnProgress += dt * 0.065f
            if (cell.burnProgress >= 0.60f && !cell.burnWarned) {
                cell.burnWarned = true
                sfx.playBurnAlarm()
            }
            if (cell.burnProgress > 0.65f && spawnParticles) {
                addPooledParticle(
                    x = cell.x + 0.5f,
                    y = 0.95f,
                    z = cell.z + 0.5f,
                    vx = (Random.nextFloat() - 0.5f) * 0.2f,
                    vy = 1.0f,
                    vz = (Random.nextFloat() - 0.5f) * 0.2f,
                    r = 0.25f,
                    g = 0.22f,
                    b = 0.22f,
                    size = 0.18f,
                    life = 0.7f,
                    maxLife = 0.7f
                )
            }
            if (cell.burnProgress >= 1.0f) {
                cell.item = markItemBurnt(item)
                cell.onFire = true
                dishesBurnt++
                if (cameraShakeEnabled) screenShake = 0.5f
                sfx.playBurnAlarm()
                tipFlashText = "FIRE! Grab the Extinguisher!"
                tipFlashTimer = 2.5f
            }
        }
    }

    private fun markItemCooked(item: HeldItem): HeldItem = when (item.kind) {
        ItemKind.POT, ItemKind.PAN -> item.copy(
            contents = item.contents.map { it.copy(state = ItemPrepState.COOKED) },
            cookProgress = 1f
        )
        ItemKind.INGREDIENT -> item.copy(
            ingredient = item.ingredient?.copy(state = ItemPrepState.COOKED),
            cookProgress = 1f
        )
        else -> item
    }

    private fun markItemBurnt(item: HeldItem): HeldItem = when (item.kind) {
        ItemKind.POT, ItemKind.PAN -> item.copy(
            contents = item.contents.map { it.copy(state = ItemPrepState.BURNT) },
            burnProgress = 1f
        )
        ItemKind.INGREDIENT -> item.copy(
            ingredient = item.ingredient?.copy(state = ItemPrepState.BURNT),
            burnProgress = 1f
        )
        else -> item
    }

    private fun shiftConveyorItems() {
        movedConveyorKeys.clear()
        for (cell in conveyorCells) {
            val key = (cell.z shl 6) or cell.x
            if (key in movedConveyorKeys || cell.item == null) continue
            val dir = if (cell.type == StationType.CONVEYOR_RIGHT) 1 else -1
            val next = cellAt(cell.x + dir, cell.z)
            if (next != null && next.item == null &&
                (next.type == StationType.CONVEYOR_RIGHT ||
                    next.type == StationType.CONVEYOR_LEFT ||
                    next.type == StationType.COUNTER)
            ) {
                next.item = cell.item
                cell.item = null
                movedConveyorKeys.add((next.z shl 6) or next.x)
            }
        }
    }

    private fun addRandomOrder() {
        val recipe = level.recipes[Random.nextInt(level.recipes.size)]
        orderIdCounter++
        val ticket = OrderTicket(
            id = "ord_$orderIdCounter",
            recipe = recipe,
            remainingSec = recipe.timeLimitSec.toFloat(),
            maxSec = recipe.timeLimitSec.toFloat()
        )
        orders.add(ticket)
        if (!isSoloMode && isHostAuthoritative) {
            emitHostEvent(ReliableGameEventPacket.KIND_ORDER_SPAWNED, "${ticket.id}|${recipe.id}")
        }
    }

    private fun StationType.canCatchFire(): Boolean = when (this) {
        StationType.COUNTER,
        StationType.CHOPPING_BOARD,
        StationType.STOVE_POT,
        StationType.GRILL_PAN,
        StationType.OVEN,
        StationType.RICE_STEAMER -> true
        else -> false
    }

    private fun recoverLostUtensilIfNeeded(item: HeldItem) {
        when (item.kind) {
            ItemKind.PLATE -> {
                if (item.dirty) cachedSink?.let { it.dirtyPlatesWaiting++ }
                else cachedPlateStack?.let { it.cleanPlatesAvailable++ }
            }
            ItemKind.EXTINGUISHER -> {
                extinguisherPads.firstOrNull { it.item == null }?.item = HeldItem(ItemKind.EXTINGUISHER)
            }
            ItemKind.POT -> {
                activeStations.firstOrNull { it.type == StationType.STOVE_POT && it.item == null }
                    ?.item = HeldItem(ItemKind.POT)
            }
            ItemKind.PAN -> {
                activeStations.firstOrNull { it.type == StationType.GRILL_PAN && it.item == null }
                    ?.item = HeldItem(ItemKind.PAN)
            }
            ItemKind.INGREDIENT -> Unit
        }
    }

    private fun targetStationForChef(chef: ChefEntity): StationCell? {
        val fx = chef.x + sin(chef.facingYaw) * 0.78f
        val fz = chef.z + cos(chef.facingYaw) * 0.78f
        val direct = cellAt(fx.toInt(), fz.toInt())
        if (direct != null && direct.type != StationType.FLOOR && direct.type != StationType.WALL) {
            return direct
        }
        // Fallback: closest interactive station within 1.15 tiles in front hemisphere
        var best: StationCell? = null
        var bestDist = 1.25f
        val cx = chef.x.toInt()
        val cz = chef.z.toInt()
        for (dz in -1..1) {
            for (dx in -1..1) {
                val c = cellAt(cx + dx, cz + dz) ?: continue
                if (c.type == StationType.FLOOR || c.type == StationType.WALL || c.type == StationType.HAZARD_GAP) continue
                val d = hypot((c.x + 0.5f) - fx, (c.z + 0.5f) - fz)
                if (d < bestDist) {
                    bestDist = d
                    best = c
                }
            }
        }
        return best ?: direct
    }

    fun triggerLocalInteract() {
        synchronized(simLock) {
            val chef = getLocalChef() ?: return
            if (isHostAuthoritative) {
                performInteractForChef(chef)
            }
        }
    }

    fun triggerLocalThrow() {
        synchronized(simLock) {
            val chef = getLocalChef() ?: return
            if (isHostAuthoritative) {
                performThrowForChef(chef)
            }
        }
    }

    /**
     * Predicts the landing tile/floor coordinates of a throw so the 3D renderer
     * can draw a crisp Overcooked-style targeting reticle ahead of the chef.
     */
    fun predictThrowLanding(chef: ChefEntity): Pair<Float, Float>? {
        val held = chef.holdingItem ?: return null
        if (held.kind != ItemKind.INGREDIENT || chef.respawnTimer > 0f) return null
        var px = chef.x + sin(chef.facingYaw) * 0.42f
        var py = 0.85f
        var pz = chef.z + cos(chef.facingYaw) * 0.42f
        var vx = sin(chef.facingYaw) * 3.8f
        var vy = 3.35f
        var vz = cos(chef.facingYaw) * 3.8f
        val step = 0.04f
        repeat(35) {
            val nextX = px + vx * step
            val nextZ = pz + vz * step
            vy -= 7.6f * step
            py += vy * step

            val hitXCell = cellAt(nextX.toInt(), pz.toInt())
            val blockX = hitXCell == null ||
                hitXCell.type == StationType.WALL ||
                hitXCell.type == StationType.PILLAR_OBSTACLE ||
                (hitXCell.isSolid() && py < 0.72f)
            if (blockX) vx = -vx * 0.46f else px = nextX

            val hitZCell = cellAt(px.toInt(), nextZ.toInt())
            val blockZ = hitZCell == null ||
                hitZCell.type == StationType.WALL ||
                hitZCell.type == StationType.PILLAR_OBSTACLE ||
                (hitZCell.isSolid() && py < 0.72f)
            if (blockZ) vz = -vz * 0.46f else pz = nextZ

            val c = cellAt(px.toInt(), pz.toInt())
            if (c != null && c.isSolid() &&
                c.type != StationType.WALL && c.type != StationType.PILLAR_OBSTACLE &&
                py <= 0.80f && vy <= 0f
            ) {
                return (c.x + 0.5f) to (c.z + 0.5f)
            }
            if (py <= 0.24f) {
                return px to pz
            }
        }
        return px to pz
    }

    private fun runSousChefAutoAssist(buddy: ChefEntity, dt: Float) {
        if (buddy.holdingItem != null) {
            buddy.chopping = false
            return
        }
        var workStation: StationCell? = null
        var bestDist = 1.45f
        for (station in activeStations) {
            val validChop = station.type == StationType.CHOPPING_BOARD &&
                station.item?.kind == ItemKind.INGREDIENT &&
                station.item?.ingredient?.let { it.type.needsChop && it.state == ItemPrepState.RAW } == true
            val validWash = station.type == StationType.SINK && station.dirtyPlatesWaiting > 0
            if (!validChop && !validWash) continue
            val d = hypot((station.x + 0.5f) - buddy.x, (station.z + 0.5f) - buddy.z)
            if (d < bestDist) {
                bestDist = d
                workStation = station
            }
        }
        if (workStation == null) {
            buddy.chopping = false
            return
        }
        val dx = (workStation.x + 0.5f) - buddy.x
        val dz = (workStation.z + 0.5f) - buddy.z
        buddy.facingYaw = atan2(dx, dz)
        buddy.chopping = true
        processChopForChef(buddy, dt)
    }

    private fun performThrowForChef(chef: ChefEntity) {
        val held = chef.holdingItem ?: return
        if (held.kind != ItemKind.INGREDIENT) return
        chef.holdingItem = null
        // Controlled ~3.5-tile Overcooked pass arc (instead of rocket launch!)
        val vx = sin(chef.facingYaw) * 3.8f
        val vz = cos(chef.facingYaw) * 3.8f
        projectiles.add(
            ThrownProjectile(
                item = held,
                x = chef.x + sin(chef.facingYaw) * 0.42f,
                y = 0.85f,
                z = chef.z + cos(chef.facingYaw) * 0.42f,
                vx = vx,
                vy = 3.35f,
                vz = vz
            )
        )
        sfx.playDash()
    }

    private fun updateProjectiles(dt: Float) {
        var idx = projectiles.size - 1
        while (idx >= 0) {
            val p = projectiles[idx]
            p.age += dt
            val nextX = p.x + p.vx * dt
            val nextZ = p.z + p.vz * dt
            p.vy -= 7.6f * dt
            p.y += p.vy * dt

            if (!isHostAuthoritative) {
                p.x = nextX
                p.z = nextZ
                if (p.y <= 0.2f || p.age > 2.2f) {
                    projectiles.removeAt(idx)
                }
                idx--
                continue
            }

            // Teammate mid-air catch OR deflection off busy chef
            if (p.age > 0.14f) {
                var handledChef = false
                for (c in chefs) {
                    if (c.respawnTimer > 0f) continue
                    val dx = nextX - c.x
                    val dz = nextZ - c.z
                    val distSq = dx * dx + dz * dz
                    if (c.holdingItem == null && distSq < 0.62f * 0.62f) {
                        c.holdingItem = p.item
                        sfx.playPickDrop()
                        spawnBurst(nextX, 0.9f, nextZ, 0.4f, 1.0f, 0.6f, 6, ParticleShape.SPARK)
                        projectiles.removeAt(idx)
                        handledChef = true
                        break
                    } else if (c.holdingItem != null && distSq < 0.48f * 0.48f) {
                        val d = sqrt(distSq).coerceAtLeast(0.01f)
                        p.vx = (dx / d) * 2.4f
                        p.vz = (dz / d) * 2.4f
                        if (p.vy < 1.0f) p.vy = 1.4f
                        sfx.playPickDrop()
                        spawnBurst(nextX, p.y, nextZ, 1f, 0.9f, 0.5f, 4, ParticleShape.SPARK)
                        break
                    }
                }
                if (handledChef) {
                    idx--
                    continue
                }
            }

            // Wall, pillar & low-counter side deflection
            val hitXCell = cellAt(nextX.toInt(), p.z.toInt())
            val blockX = hitXCell == null ||
                hitXCell.type == StationType.WALL ||
                hitXCell.type == StationType.PILLAR_OBSTACLE ||
                (hitXCell.isSolid() && p.y < 0.72f)
            if (blockX) {
                p.vx = -p.vx * 0.46f
                spawnBurst(p.x, p.y, p.z, 0.95f, 0.9f, 0.75f, 3)
            } else {
                p.x = nextX
            }

            val hitZCell = cellAt(p.x.toInt(), nextZ.toInt())
            val blockZ = hitZCell == null ||
                hitZCell.type == StationType.WALL ||
                hitZCell.type == StationType.PILLAR_OBSTACLE ||
                (hitZCell.isSolid() && p.y < 0.72f)
            if (blockZ) {
                p.vz = -p.vz * 0.46f
                spawnBurst(p.x, p.y, p.z, 0.95f, 0.9f, 0.75f, 3)
            } else {
                p.z = nextZ
            }

            val gx = p.x.toInt()
            val gz = p.z.toInt()
            val cell = cellAt(gx, gz)
            val landedCounter = cell != null && cell.isSolid() &&
                cell.type != StationType.WALL && cell.type != StationType.PILLAR_OBSTACLE &&
                p.y <= 0.80f && p.vy <= 0f
            val landedFloor = p.y <= 0.24f

            if (landedCounter || landedFloor) {
                if (cell != null && landedCounter && !cell.onFire) {
                    val ing = p.item.ingredient
                    val onCell = cell.item
                    if (onCell == null &&
                        (cell.type == StationType.COUNTER || cell.type == StationType.CHOPPING_BOARD ||
                            cell.type == StationType.CONVEYOR_RIGHT || cell.type == StationType.CONVEYOR_LEFT)
                    ) {
                        cell.item = p.item
                        sfx.playPickDrop()
                        spawnBurst(p.x, 0.8f, p.z, 1f, 0.9f, 0.5f, 5)
                        projectiles.removeAt(idx)
                        idx--
                        continue
                    } else if (ing != null && onCell != null &&
                        onCell.kind == ItemKind.PLATE && !onCell.dirty &&
                        canAddSpecToPlate(onCell, ing)
                    ) {
                        val newContents = onCell.contents + ing
                        val match = RecipeCatalog.findExactMatch(newContents)
                        cell.item = onCell.copy(contents = newContents, matchedRecipeId = match?.id)
                        sfx.playPickDrop()
                        spawnBurst(p.x, 0.85f, p.z, 0.4f, 1f, 0.5f, 6, ParticleShape.SPARK)
                        projectiles.removeAt(idx)
                        idx--
                        continue
                    } else if (ing != null && onCell != null &&
                        (onCell.kind == ItemKind.POT || onCell.kind == ItemKind.PAN) &&
                        isValidForCooker(cell.type, ing)
                    ) {
                        val cap = if (onCell.kind == ItemKind.POT) 3 else 1
                        if (onCell.contents.size < cap) {
                            cell.item = onCell.copy(contents = onCell.contents + ing, cookProgress = 0f, burnProgress = 0f)
                            cell.cookProgress = 0f
                            cell.burnProgress = 0f
                            sfx.playPickDrop()
                            spawnBurst(p.x, 0.9f, p.z, 1f, 0.8f, 0.3f, 7, ParticleShape.SPARK)
                            projectiles.removeAt(idx)
                            idx--
                            continue
                        }
                    } else if (ing != null && onCell == null &&
                        (cell.type == StationType.OVEN || cell.type == StationType.RICE_STEAMER) &&
                        isValidForCooker(cell.type, ing)
                    ) {
                        cell.item = p.item
                        cell.cookProgress = 0f
                        cell.burnProgress = 0f
                        sfx.playPickDrop()
                        spawnBurst(p.x, 0.9f, p.z, 1f, 0.8f, 0.3f, 7, ParticleShape.SPARK)
                        projectiles.removeAt(idx)
                        idx--
                        continue
                    }
                }

                // Landed on floor or spilled off full counter -> spawn physical FloorItem!
                if (cell == null || isHazardAt(gx, gz)) {
                    spawnBurst(p.x, 0.35f, p.z, 0.95f, 0.65f, 0.35f, 6)
                } else {
                    addFloorItem(
                        item = p.item,
                        x = p.x,
                        z = p.z,
                        vx = p.vx * 0.45f,
                        vz = p.vz * 0.45f
                    )
                    sfx.playPickDrop()
                    spawnBurst(p.x, 0.25f, p.z, 0.95f, 0.88f, 0.72f, 4)
                }
                projectiles.removeAt(idx)
            } else if (p.age > 2.2f) {
                projectiles.removeAt(idx)
            }
            idx--
        }
    }

    fun addFloorItem(
        item: HeldItem,
        x: Float,
        z: Float,
        vx: Float = 0f,
        vz: Float = 0f
    ) {
        // Keep floor clutter bounded for optimal FPS & Firestore snapshot cap
        if (floorItems.size >= MAX_FLOOR_ITEMS) {
            val dropIdx = floorItems.indexOfFirst { it.item.kind == ItemKind.INGREDIENT }
                .let { if (it >= 0) it else 0 }
            val removed = floorItems.removeAt(dropIdx)
            recoverLostUtensilIfNeeded(removed.item)
        }
        val fi = FloorItem(
            id = nextFloorItemId++,
            item = item,
            x = x.coerceIn(0.6f, level.width - 0.6f),
            z = z.coerceIn(0.6f, level.height - 0.6f),
            vx = vx,
            vz = vz,
            rotY = Random.nextFloat() * 360f
        )
        resolveFloorItemWorld(fi)
        floorItems.add(fi)
    }

    private fun updateFloorItems(dt: Float) {
        if (floorItems.isEmpty()) return

        // 1. Integrate floor items, conveyors, ice traction, portals & wall bounces
        var idx = floorItems.size - 1
        while (idx >= 0) {
            val fi = floorItems[idx]
            fi.age += dt
            if (fi.teleportCooldown > 0f) fi.teleportCooldown = (fi.teleportCooldown - dt).coerceAtLeast(0f)

            val cell = cellAt(fi.x.toInt(), fi.z.toInt())
            when (cell?.type) {
                StationType.CONVEYOR_RIGHT -> fi.vx += (2.1f - fi.vx) * (dt * 6f).coerceAtMost(1f)
                StationType.CONVEYOR_LEFT -> fi.vx += (-2.1f - fi.vx) * (dt * 6f).coerceAtMost(1f)
                StationType.ICE_FLOOR -> {
                    val iceDamp = (1f - dt * 1.4f).coerceAtLeast(0.84f)
                    fi.vx *= iceDamp
                    fi.vz *= iceDamp
                }
                else -> {
                    val damp = exp(-dt * 7.5f)
                    fi.vx *= damp
                    fi.vz *= damp
                }
            }

            if (abs(fi.vx) > 0.01f) {
                val nx = fi.x + fi.vx * dt
                if (collidesWithWorld(nx, fi.z, FLOOR_ITEM_RADIUS)) {
                    fi.vx = -fi.vx * 0.45f
                } else {
                    fi.x = nx
                }
            } else {
                fi.vx = 0f
            }

            if (abs(fi.vz) > 0.01f) {
                val nz = fi.z + fi.vz * dt
                if (collidesWithWorld(fi.x, nz, FLOOR_ITEM_RADIUS)) {
                    fi.vz = -fi.vz * 0.45f
                } else {
                    fi.z = nz
                }
            } else {
                fi.vz = 0f
            }

            val speed = hypot(fi.vx, fi.vz)
            if (speed > 0.05f) {
                fi.rotY = (fi.rotY + speed * dt * 65f) % 360f
            }

            val gx = fi.x.toInt()
            val gz = fi.z.toInt()
            val standing = cellAt(gx, gz)

            // Portals A <-> B warp floor items too!
            if (fi.teleportCooldown <= 0f &&
                (standing?.type == StationType.TELEPORTER_A || standing?.type == StationType.TELEPORTER_B)
            ) {
                val dest = if (standing.type == StationType.TELEPORTER_A) cachedPortalB else cachedPortalA
                if (dest != null) {
                    spawnBurst(fi.x, 0.35f, fi.z, 0.2f, 0.9f, 1.0f, 5, ParticleShape.SPARK)
                    fi.x = dest.x + 0.5f
                    fi.z = dest.z + 0.5f
                    fi.teleportCooldown = 1.3f
                    spawnBurst(fi.x, 0.35f, fi.z, 1.0f, 0.35f, 0.85f, 5, ParticleShape.SPARK)
                }
            }

            if (standing == null || isHazardAt(gx, gz)) {
                recoverLostUtensilIfNeeded(fi.item)
                spawnBurst(fi.x, 0.25f, fi.z, 0.95f, 0.55f, 0.20f, 5)
                floorItems.removeAt(idx)
            }
            idx--
        }

        // 2. Object-to-object collisions & floor plate combining
        val minObjDistSq = MIN_OBJ_DIST * MIN_OBJ_DIST
        var i = 0
        while (i < floorItems.size) {
            val a = floorItems[i]
            var j = i + 1
            while (j < floorItems.size) {
                val b = floorItems[j]
                val dx = b.x - a.x
                val dz = b.z - a.z
                val d2 = dx * dx + dz * dz
                if (d2 < minObjDistSq) {
                    // Check if a clean Plate and a valid Ingredient collided on the floor
                    val combined = tryCombineFloorItems(a, b)
                    if (combined == 1) {
                        // b merged into a
                        floorItems.removeAt(j)
                        continue
                    } else if (combined == 2) {
                        // a merged into b
                        floorItems.removeAt(i)
                        i--
                        break
                    }

                    val dist = sqrt(d2)
                    val nx = if (dist > 0.001f) dx / dist else 1f
                    val nz = if (dist > 0.001f) dz / dist else 0f
                    val overlap = (MIN_OBJ_DIST - dist) * 0.5f

                    tryMoveFloorItem(a, -nx * overlap, -nz * overlap)
                    tryMoveFloorItem(b, nx * overlap, nz * overlap)

                    // Elastic impulse exchange
                    val relVx = a.vx - b.vx
                    val relVz = a.vz - b.vz
                    val sepVel = relVx * nx + relVz * nz
                    if (sepVel > 0f) {
                        val impulse = sepVel * 0.72f
                        a.vx -= nx * impulse
                        a.vz -= nz * impulse
                        b.vx += nx * impulse
                        b.vz += nz * impulse
                    }
                }
                j++
            }
            i++
        }

        // 3. Chef-to-floor-item collisions (chefs nudge/kick objects out of their path)
        val chefObjDistSq = CHEF_OBJ_DIST * CHEF_OBJ_DIST
        for (chef in chefs) {
            if (chef.respawnTimer > 0f) continue
            for (fi in floorItems) {
                if (fi.age < 0.14f) continue
                val dx = fi.x - chef.x
                val dz = fi.z - chef.z
                val d2 = dx * dx + dz * dz
                if (d2 < chefObjDistSq) {
                    val dist = sqrt(d2)
                    val nx = if (dist > 0.001f) dx / dist else sin(chef.facingYaw)
                    val nz = if (dist > 0.001f) dz / dist else cos(chef.facingYaw)
                    val push = CHEF_OBJ_DIST - dist
                    tryMoveFloorItem(fi, nx * push, nz * push)
                    val kick = if (chef.dashing) 4.4f else 1.5f
                    fi.vx += nx * kick + chef.vx * 0.32f
                    fi.vz += nz * kick + chef.vz * 0.32f
                }
            }
        }
    }

    private fun tryCombineFloorItems(a: FloorItem, b: FloorItem): Int {
        if (a.item.kind == ItemKind.PLATE && !a.item.dirty && b.item.kind == ItemKind.INGREDIENT) {
            val ing = b.item.ingredient ?: return 0
            if (canAddSpecToPlate(a.item, ing)) {
                val newContents = a.item.contents + ing
                val match = RecipeCatalog.findExactMatch(newContents)
                val updated = a.item.copy(contents = newContents, matchedRecipeId = match?.id)
                floorItems[floorItems.indexOf(a)] = a.copy(item = updated)
                sfx.playPickDrop()
                spawnBurst(a.x, 0.35f, a.z, 0.4f, 1f, 0.5f, 5, ParticleShape.SPARK)
                return 1
            }
        } else if (b.item.kind == ItemKind.PLATE && !b.item.dirty && a.item.kind == ItemKind.INGREDIENT) {
            val ing = a.item.ingredient ?: return 0
            if (canAddSpecToPlate(b.item, ing)) {
                val newContents = b.item.contents + ing
                val match = RecipeCatalog.findExactMatch(newContents)
                val updated = b.item.copy(contents = newContents, matchedRecipeId = match?.id)
                floorItems[floorItems.indexOf(b)] = b.copy(item = updated)
                sfx.playPickDrop()
                spawnBurst(b.x, 0.35f, b.z, 0.4f, 1f, 0.5f, 5, ParticleShape.SPARK)
                return 2
            }
        }
        return 0
    }

    private fun tryMoveFloorItem(fi: FloorItem, dx: Float, dz: Float) {
        if (abs(dx) > 0.0001f && !collidesWithWorld(fi.x + dx, fi.z, FLOOR_ITEM_RADIUS)) {
            fi.x += dx
        }
        if (abs(dz) > 0.0001f && !collidesWithWorld(fi.x, fi.z + dz, FLOOR_ITEM_RADIUS)) {
            fi.z += dz
        }
    }

    private fun resolveFloorItemWorld(fi: FloorItem) {
        if (!collidesWithWorld(fi.x, fi.z, FLOOR_ITEM_RADIUS)) return
        // Nudge toward center of current walkable tile if spawned slightly overlapping an edge
        val cx = fi.x.toInt() + 0.5f
        val cz = fi.z.toInt() + 0.5f
        val cell = cellAt(fi.x.toInt(), fi.z.toInt())
        if (cell != null && !cell.isSolid()) {
            fi.x = cx
            fi.z = cz
        }
    }

    private fun processChopForChef(chef: ChefEntity, dt: Float) {
        val cell = targetStationForChef(chef) ?: return
        if (cell.onFire) {
            if (chef.holdingItem?.kind == ItemKind.EXTINGUISHER) {
                extinguishNearbyFires(chef)
            }
            return
        }
        when (cell.type) {
            StationType.CHOPPING_BOARD -> {
                val item = cell.item ?: return
                val ing = item.ingredient ?: return
                if (item.kind == ItemKind.INGREDIENT && ing.type.needsChop && ing.state == ItemPrepState.RAW) {
                    cell.chopProgress = (cell.chopProgress + dt * 0.92f).coerceAtMost(1f)
                    chopPulseAccum += dt
                    if (chopPulseAccum >= 0.20f) {
                        chopPulseAccum = 0f
                        sfx.playChop()
                        spawnBurst(cell.x + 0.5f, 0.95f, cell.z + 0.5f, ing.type.r, ing.type.g, ing.type.b, 5, ParticleShape.SPARK)
                    }
                    if (cell.chopProgress >= 1f) {
                        cell.chopProgress = 0f
                        cell.item = item.copy(ingredient = ing.copy(state = ItemPrepState.CHOPPED))
                        sfx.playCookReady()
                        spawnBurst(cell.x + 0.5f, 1.0f, cell.z + 0.5f, 0.4f, 1.0f, 0.5f, 6, ParticleShape.SPARK)
                    }
                }
            }
            StationType.SINK -> {
                if (cell.dirtyPlatesWaiting > 0) {
                    cell.washProgress = (cell.washProgress + dt * 0.80f).coerceAtMost(1f)
                    chopPulseAccum += dt
                    if (chopPulseAccum >= 0.24f) {
                        chopPulseAccum = 0f
                        sfx.playWash()
                        spawnBurst(cell.x + 0.5f, 0.9f, cell.z + 0.5f, 0.6f, 0.88f, 1.0f, 4)
                    }
                    if (cell.washProgress >= 1f) {
                        cell.washProgress = 0f
                        cell.dirtyPlatesWaiting = (cell.dirtyPlatesWaiting - 1).coerceAtLeast(0)
                        cachedPlateStack?.let { it.cleanPlatesAvailable++ }
                        sfx.playPickDrop()
                    }
                }
            }
            else -> {
                // Fire extinguisher active spray!
                if (chef.holdingItem?.kind == ItemKind.EXTINGUISHER) {
                    extinguishNearbyFires(chef)
                }
            }
        }
    }

    private fun extinguishNearbyFires(chef: ChefEntity) {
        val fx = chef.x + sin(chef.facingYaw) * 1.1f
        val fz = chef.z + cos(chef.facingYaw) * 1.1f
        var putOutAny = false
        for (dz in -1..1) {
            for (dx in -1..1) {
                val c = cellAt(fx.toInt() + dx, fz.toInt() + dz) ?: continue
                if (c.onFire) {
                    c.onFire = false
                    c.burnProgress = 0f
                    c.burnWarned = false
                    putOutAny = true
                    spawnBurst(c.x + 0.5f, 0.9f, c.z + 0.5f, 0.85f, 0.92f, 1.0f, 10)
                }
            }
        }
        if (putOutAny) {
            sfx.playWash()
            tipFlashText = "Fire Extinguished!"
            tipFlashTimer = 1.5f
        }
    }

    private fun findClosestFloorItem(chef: ChefEntity, maxRadius: Float): Int {
        val fx = chef.x + sin(chef.facingYaw) * 0.45f
        val fz = chef.z + cos(chef.facingYaw) * 0.45f
        var bestIdx = -1
        var bestScore = maxRadius * maxRadius
        for (i in floorItems.indices) {
            val fi = floorItems[i]
            val dChefSq = (fi.x - chef.x) * (fi.x - chef.x) + (fi.z - chef.z) * (fi.z - chef.z)
            if (dChefSq > maxRadius * maxRadius) continue
            val dFrontSq = (fi.x - fx) * (fi.x - fx) + (fi.z - fz) * (fi.z - fz)
            if (dFrontSq < bestScore) {
                bestScore = dFrontSq
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun performInteractForChef(chef: ChefEntity) {
        if (shiftEnded) return
        val cell = targetStationForChef(chef)
        val held = chef.holdingItem

        // If holding fire extinguisher, spray fire on interact too!
        if (held?.kind == ItemKind.EXTINGUISHER && cell?.onFire == true) {
            extinguishNearbyFires(chef)
            return
        }

        // Fire halts burning stations until extinguished (Overcooked Wiki rule)
        if (cell?.onFire == true) {
            tipFlashText = "On Fire! Grab Extinguisher!"
            tipFlashTimer = 1.4f
            sfx.playBurnAlarm()
            return
        }

        // Floor Pickup / Drop when facing non-solid floor or empty station
        if (cell == null || !cell.isSolid()) {
            if (held == null) {
                val fIdx = findClosestFloorItem(chef, 1.1f)
                if (fIdx >= 0) {
                    chef.holdingItem = floorItems.removeAt(fIdx).item
                    sfx.playPickDrop()
                }
            } else {
                val dropX = chef.x + sin(chef.facingYaw) * 0.56f
                val dropZ = chef.z + cos(chef.facingYaw) * 0.56f
                val dropCell = cellAt(dropX.toInt(), dropZ.toInt())
                if (dropCell != null && !isHazardAt(dropCell.x, dropCell.z) && !dropCell.isSolid()) {
                    addFloorItem(held, dropX, dropZ, sin(chef.facingYaw) * 0.35f, cos(chef.facingYaw) * 0.35f)
                } else {
                    addFloorItem(held, chef.x, chef.z)
                }
                chef.holdingItem = null
                sfx.playPickDrop()
            }
            return
        }

        // Also allow picking up a nearby floor item if empty-handed and facing an empty counter
        if (held == null && cell.item == null &&
            (cell.type == StationType.COUNTER || cell.type == StationType.CHOPPING_BOARD)
        ) {
            val fIdx = findClosestFloorItem(chef, 0.85f)
            if (fIdx >= 0) {
                chef.holdingItem = floorItems.removeAt(fIdx).item
                sfx.playPickDrop()
                return
            }
        }

        when (cell.type) {
            StationType.CRATE -> {
                if (held == null && cell.crateIngredient != null) {
                    chef.holdingItem = HeldItem(
                        kind = ItemKind.INGREDIENT,
                        ingredient = IngredientSpec(cell.crateIngredient, ItemPrepState.RAW)
                    )
                    sfx.playPickDrop()
                } else if (held != null && cell.item == null) {
                    cell.item = held
                    chef.holdingItem = null
                    sfx.playPickDrop()
                } else if (held == null && cell.item != null) {
                    chef.holdingItem = cell.item
                    cell.item = null
                    sfx.playPickDrop()
                }
            }

            StationType.PLATE_STACK -> {
                if (held == null && cell.cleanPlatesAvailable > 0) {
                    cell.cleanPlatesAvailable--
                    chef.holdingItem = HeldItem(kind = ItemKind.PLATE)
                    sfx.playPickDrop()
                } else if (held?.kind == ItemKind.PLATE && !held.dirty && held.contents.isEmpty()) {
                    cell.cleanPlatesAvailable++
                    chef.holdingItem = null
                    sfx.playPickDrop()
                }
            }

            StationType.TRASH -> {
                if (held != null) {
                    when (held.kind) {
                        ItemKind.POT, ItemKind.PAN -> {
                            chef.holdingItem = held.copy(contents = emptyList(), cookProgress = 0f, burnProgress = 0f)
                        }
                        ItemKind.PLATE -> {
                            chef.holdingItem = held.copy(contents = emptyList(), matchedRecipeId = null)
                        }
                        ItemKind.INGREDIENT -> {
                            chef.holdingItem = null
                        }
                        ItemKind.EXTINGUISHER -> Unit
                    }
                    sfx.playDash()
                }
            }

            StationType.SERVING_WINDOW -> {
                if (held?.kind == ItemKind.PLATE && !held.dirty && held.contents.isNotEmpty()) {
                    servePlate(chef, held)
                }
            }

            StationType.EXTINGUISHER -> {
                if (held == null && cell.item?.kind == ItemKind.EXTINGUISHER) {
                    chef.holdingItem = cell.item
                    cell.item = null
                    sfx.playPickDrop()
                } else if (held?.kind == ItemKind.EXTINGUISHER && cell.item == null) {
                    cell.item = held
                    chef.holdingItem = null
                    sfx.playPickDrop()
                }
            }

            StationType.STOVE_POT, StationType.GRILL_PAN, StationType.OVEN, StationType.RICE_STEAMER -> {
                interactWithCooker(chef, cell)
            }

            StationType.COUNTER, StationType.CHOPPING_BOARD, StationType.CONVEYOR_RIGHT, StationType.CONVEYOR_LEFT -> {
                interactWithCounter(chef, cell)
            }

            StationType.SINK -> {
                if (held?.kind == ItemKind.PLATE && held.dirty) {
                    cell.dirtyPlatesWaiting++
                    chef.holdingItem = null
                    sfx.playWash()
                }
            }

            else -> Unit
        }
    }

    private fun interactWithCounter(chef: ChefEntity, cell: StationCell) {
        val held = chef.holdingItem
        val onBench = cell.item

        if (held == null && onBench != null) {
            chef.holdingItem = onBench
            cell.item = null
            cell.chopProgress = 0f
            sfx.playPickDrop()
            return
        }

        if (held != null && onBench == null) {
            cell.item = held
            chef.holdingItem = null
            sfx.playPickDrop()
            return
        }

        if (held != null && onBench != null) {
            // Combining ingredient onto a Plate on the bench
            if (onBench.kind == ItemKind.PLATE && !onBench.dirty && held.kind == ItemKind.INGREDIENT) {
                val spec = held.ingredient ?: return
                if (canAddSpecToPlate(onBench, spec)) {
                    val newContents = onBench.contents + spec
                    val match = RecipeCatalog.findExactMatch(newContents)
                    cell.item = onBench.copy(contents = newContents, matchedRecipeId = match?.id)
                    chef.holdingItem = null
                    sfx.playPickDrop()
                }
                return
            }
            // Chef holding Plate, bench has ready ingredient -> scoop onto plate
            if (held.kind == ItemKind.PLATE && !held.dirty && onBench.kind == ItemKind.INGREDIENT) {
                val spec = onBench.ingredient ?: return
                if (canAddSpecToPlate(held, spec)) {
                    val newContents = held.contents + spec
                    val match = RecipeCatalog.findExactMatch(newContents)
                    chef.holdingItem = held.copy(contents = newContents, matchedRecipeId = match?.id)
                    cell.item = null
                    sfx.playPickDrop()
                }
                return
            }
            // Chef holding Pot/Pan with cooked food, bench has Clean Plate -> pour onto plate!
            if ((held.kind == ItemKind.POT || held.kind == ItemKind.PAN) &&
                onBench.kind == ItemKind.PLATE && !onBench.dirty &&
                held.contents.isNotEmpty() && held.contents.all { it.state == ItemPrepState.COOKED }
            ) {
                val newContents = onBench.contents + held.contents
                val match = RecipeCatalog.findExactMatch(newContents)
                cell.item = onBench.copy(contents = newContents, matchedRecipeId = match?.id)
                chef.holdingItem = held.copy(contents = emptyList(), cookProgress = 0f, burnProgress = 0f)
                sfx.playPickDrop()
                return
            }
            // Chef holding Plate, bench has Pot/Pan with cooked food
            if (held.kind == ItemKind.PLATE && !held.dirty &&
                (onBench.kind == ItemKind.POT || onBench.kind == ItemKind.PAN) &&
                onBench.contents.isNotEmpty() && onBench.contents.all { it.state == ItemPrepState.COOKED }
            ) {
                val newContents = held.contents + onBench.contents
                val match = RecipeCatalog.findExactMatch(newContents)
                chef.holdingItem = held.copy(contents = newContents, matchedRecipeId = match?.id)
                cell.item = onBench.copy(contents = emptyList(), cookProgress = 0f, burnProgress = 0f)
                sfx.playPickDrop()
            }
        }
    }

    private fun interactWithCooker(chef: ChefEntity, cell: StationCell) {
        val held = chef.holdingItem
        val onCooker = cell.item

        // Case 1: Stove Pot or Grill Pan container sitting on burner
        if (onCooker != null && (onCooker.kind == ItemKind.POT || onCooker.kind == ItemKind.PAN)) {
            if (held == null) {
                chef.holdingItem = onCooker
                cell.item = null
                cell.cookProgress = 0f
                cell.burnProgress = 0f
                sfx.playPickDrop()
                return
            }
            if (held.kind == ItemKind.INGREDIENT) {
                val spec = held.ingredient ?: return
                val maxCap = if (onCooker.kind == ItemKind.POT) 3 else 1
                if (onCooker.contents.size < maxCap) {
                    if (isValidForCooker(cell.type, spec)) {
                        val updated = onCooker.contents + spec
                        cell.item = onCooker.copy(contents = updated, cookProgress = 0f, burnProgress = 0f)
                        cell.cookProgress = 0f
                        cell.burnProgress = 0f
                        chef.holdingItem = null
                        sfx.playPickDrop()
                    } else if (spec.type.needsChop && spec.state == ItemPrepState.RAW) {
                        tipFlashText = "Chop ${spec.type.displayName} first!"
                        tipFlashTimer = 1.3f
                    }
                }
                return
            }
            if (held.kind == ItemKind.PLATE && !held.dirty &&
                onCooker.contents.isNotEmpty() && onCooker.contents.all { it.state == ItemPrepState.COOKED }
            ) {
                val newContents = held.contents + onCooker.contents
                val match = RecipeCatalog.findExactMatch(newContents)
                chef.holdingItem = held.copy(contents = newContents, matchedRecipeId = match?.id)
                cell.item = onCooker.copy(contents = emptyList(), cookProgress = 0f, burnProgress = 0f)
                cell.cookProgress = 0f
                cell.burnProgress = 0f
                sfx.playPickDrop()
                return
            }
        }

        // Case 2: Oven or Rice Steamer (direct ingredient cooking)
        if (onCooker == null && held != null) {
            if (held.kind == ItemKind.POT || held.kind == ItemKind.PAN) {
                cell.item = held
                chef.holdingItem = null
                sfx.playPickDrop()
                return
            }
            if (held.kind == ItemKind.INGREDIENT) {
                val spec = held.ingredient ?: return
                if (isValidForCooker(cell.type, spec)) {
                    cell.item = held
                    cell.cookProgress = 0f
                    cell.burnProgress = 0f
                    chef.holdingItem = null
                    sfx.playPickDrop()
                } else if (cell.type == StationType.OVEN && spec.type != IngredientType.DOUGH) {
                    tipFlashText = "Bake Dough in Oven, plate toppings!"
                    tipFlashTimer = 1.5f
                }
                return
            }
        }

        if (onCooker != null && held == null) {
            chef.holdingItem = onCooker
            cell.item = null
            cell.cookProgress = 0f
            cell.burnProgress = 0f
            sfx.playPickDrop()
            return
        }

        if (onCooker != null && held?.kind == ItemKind.PLATE && !held.dirty && onCooker.kind == ItemKind.INGREDIENT) {
            val spec = onCooker.ingredient ?: return
            if (spec.state == ItemPrepState.COOKED && canAddSpecToPlate(held, spec)) {
                val newContents = held.contents + spec
                val match = RecipeCatalog.findExactMatch(newContents)
                chef.holdingItem = held.copy(contents = newContents, matchedRecipeId = match?.id)
                cell.item = null
                cell.cookProgress = 0f
                cell.burnProgress = 0f
                sfx.playPickDrop()
            }
        }
    }

    private fun isValidForCooker(stationType: StationType, spec: IngredientSpec): Boolean {
        if (spec.state == ItemPrepState.BURNT || spec.state == ItemPrepState.COOKED) return false
        if (spec.type.needsChop && spec.state == ItemPrepState.RAW) return false
        return when (stationType) {
            StationType.STOVE_POT -> when (spec.type) {
                IngredientType.TOMATO, IngredientType.ONION, IngredientType.PASTA, IngredientType.MUSHROOM -> true
                else -> false
            }
            StationType.GRILL_PAN -> when (spec.type) {
                IngredientType.PATTY, IngredientType.SHRIMP, IngredientType.FISH, IngredientType.ONION -> true
                else -> false
            }
            StationType.OVEN -> spec.type == IngredientType.DOUGH
            StationType.RICE_STEAMER -> spec.type == IngredientType.RICE
            else -> false
        }
    }

    private fun canAddSpecToPlate(plate: HeldItem, spec: IngredientSpec): Boolean {
        if (plate.contents.size >= 5 || spec.state == ItemPrepState.BURNT) return false
        if (spec.type.needsChop && spec.state == ItemPrepState.RAW) return false
        return RecipeCatalog.isPartialMatch(plate.contents + spec, level.recipes)
    }

    private fun servePlate(chef: ChefEntity, plate: HeldItem) {
        val matched = RecipeCatalog.findExactMatch(plate.contents)
        val orderIdx = if (matched != null) orders.indexOfFirst { it.recipe.id == matched.id } else -1

        chef.holdingItem = null
        pendingDirtyPlateTimers.add(3.5f)

        if (orderIdx >= 0 && matched != null) {
            prepTimerPaused = false
            val servedOrder = orders.removeAt(orderIdx)
            val isFifoBonus = orderIdx == 0
            combo = if (isFifoBonus) (combo + 1).coerceAtMost(4) else 1
            peakCombo = maxOf(peakCombo, combo)
            val tipBonus = combo * 15
            val speedBonus = if (servedOrder.remainingSec > servedOrder.maxSec * 0.55f) 10 else 0
            speedTipsEarned += speedBonus
            val totalEarned = servedOrder.recipe.points + tipBonus + speedBonus
            score += totalEarned
            ordersServed++
            sfx.playOrderBell()
            tipFlashText = if (speedBonus > 0) {
                "${matched.name}! +$totalEarned (x$combo + Fast!)"
            } else {
                "${matched.name}! +$totalEarned (x$combo Tip)"
            }
            tipFlashTimer = 2.0f
            spawnBurst(chef.x, 1.2f, chef.z, 1.0f, 0.85f, 0.2f, 10, ParticleShape.CONFETTI)
            spawnBurst(chef.x, 1.3f, chef.z, 0.3f, 0.95f, 0.55f, 8, ParticleShape.CONFETTI)
            emitHostEvent(ReliableGameEventPacket.KIND_ORDER_SERVED, "$totalEarned")
        } else {
            combo = 1
            score = (score - 10).coerceAtLeast(0)
            sfx.playBurnAlarm()
            tipFlashText = "Wrong Dish! -10"
            tipFlashTimer = 1.6f
        }
    }

    private fun spawnBurst(
        x: Float,
        y: Float,
        z: Float,
        r: Float,
        g: Float,
        b: Float,
        count: Int,
        shape: ParticleShape = ParticleShape.SPHERE
    ) {
        val scaledCount = when (particleQuality) {
            0 -> (count / 2).coerceAtLeast(1)
            1 -> ((count * 3) / 4).coerceAtLeast(1)
            else -> count
        }
        val room = (effectiveMaxParticles() - particles.size).coerceAtLeast(0)
        val actual = scaledCount.coerceAtMost(room)
        repeat(actual) {
            addPooledParticle(
                x = x,
                y = y,
                z = z,
                vx = (Random.nextFloat() - 0.5f) * 2.5f,
                vy = 1.2f + Random.nextFloat() * 1.8f,
                vz = (Random.nextFloat() - 0.5f) * 2.5f,
                r = r,
                g = g,
                b = b,
                size = if (shape == ParticleShape.CONFETTI) 0.14f else 0.16f,
                life = if (shape == ParticleShape.CONFETTI) 0.85f else 0.55f,
                maxLife = if (shape == ParticleShape.CONFETTI) 0.85f else 0.55f,
                shape = shape,
                spin = Random.nextFloat() * 360f
            )
        }
    }

    private fun updateParticles(dt: Float) {
        var idx = particles.size - 1
        while (idx >= 0) {
            val p = particles[idx]
            p.life -= dt
            if (p.life <= 0f) {
                val lastIdx = particles.size - 1
                if (idx != lastIdx) {
                    particles[idx] = particles[lastIdx]
                }
                particles.removeAt(lastIdx)
                if (particlePool.size < MAX_PARTICLES) {
                    particlePool.addLast(p)
                }
            } else {
                p.x += p.vx * dt
                p.y += p.vy * dt
                p.z += p.vz * dt
                p.vy -= 1.2f * dt
                p.spin += dt * 180f
            }
            idx--
        }
    }

    fun calculateStars(): Int {
        val (s1, s2, s3) = level.starThresholds
        return when {
            score >= s3 -> 3
            score >= s2 -> 2
            score >= s1 -> 1
            else -> 0
        }
    }

    private fun computeTargetHint(chef: ChefEntity?): String {
        if (chef == null) return ""
        val cell = cellAt(highlightedX, highlightedZ) ?: return ""
        if (cell.onFire) return "Extinguish!"
        return when (cell.type) {
            StationType.CRATE -> if (chef.holdingItem == null) "Grab ${cell.crateIngredient?.displayName ?: "Item"}" else "Place on Crate"
            StationType.CHOPPING_BOARD -> {
                val ing = cell.item?.ingredient
                if (ing != null && ing.type.needsChop && ing.state == ItemPrepState.RAW) "Hold CHOP!" else "Chopping Board"
            }
            StationType.STOVE_POT -> "Soup Pot"
            StationType.GRILL_PAN -> "Fry Pan"
            StationType.OVEN -> "Brick Oven"
            StationType.RICE_STEAMER -> "Steamer"
            StationType.PLATE_STACK -> "Clean Plates (${cell.cleanPlatesAvailable})"
            StationType.SERVING_WINDOW -> if (chef.holdingItem?.kind == ItemKind.PLATE && chef.holdingItem?.contents?.isNotEmpty() == true) "SERVE DISH!" else "Serving Hatch"
            StationType.SINK -> if (cell.dirtyPlatesWaiting > 0) "Hold USE to Wash (${cell.dirtyPlatesWaiting})" else "Wash Sink"
            StationType.TRASH -> "Trash Bin"
            StationType.EXTINGUISHER -> "Extinguisher"
            StationType.TELEPORTER_A, StationType.TELEPORTER_B -> "Step onto Portal!"
            StationType.FLAME_JET -> "Flame Vent!"
            else -> ""
        }
    }

    fun buildHudState(): GameHudState = synchronized(simLock) {
        var fires = 0
        for (cell in activeStations) {
            if (cell.onFire) fires++
        }
        val local = getLocalChef()
        val stars = calculateStars()
        val coinsPreview = EconomyCatalog.calculateShiftRewards(
            score = score,
            ordersServed = ordersServed,
            stars = stars,
            previousBestStars = 0,
            isOnlineCoop = !isSoloMode
        ).coinsEarned
        val hintText = computeTargetHint(local).ifBlank {
            if (local?.holdingItem == null && findClosestFloorItem(local ?: return@ifBlank "", 1.1f) >= 0) {
                "Pick Up Floor Item"
            } else if (prepTimerPaused) {
                "PREP — Serve 1st dish to start clock!"
            } else ""
        }
        GameHudState(
            levelTitle = level.title,
            worldTheme = level.worldTheme,
            remainingSec = remainingSec.toInt().coerceAtLeast(0),
            prepTimerPaused = prepTimerPaused,
            score = score,
            combo = combo,
            ordersServed = ordersServed,
            ordersFailed = ordersFailed,
            starThresholds = level.starThresholds,
            orders = orders.toList(),
            activeChefHolding = local?.holdingItem?.label() ?: "",
            activeChefItem = local?.holdingItem,
            targetHint = hintText,
            activeChefIndex = activeSoloChefIndex,
            isSoloMode = isSoloMode,
            shiftEnded = shiftEnded,
            earnedStars = stars,
            tipFlashText = tipFlashText,
            fireCount = fires,
            coinsPreview = coinsPreview,
            peakCombo = peakCombo,
            speedTipsEarned = speedTipsEarned,
            dishesBurnt = dishesBurnt
        )
    }

    // ------------------------------------------------------------------------
    // ONLINE MULTIPLAYER THREAD-SAFE QUEUES & SNAPSHOT SERIALIZATION
    // ------------------------------------------------------------------------

    fun enqueueClientInput(senderUid: String, input: PlayerInputPacket) {
        if (!isHostAuthoritative) return
        if (senderUid.isBlank() || input.userId != senderUid || senderUid == localChefId) return
        if (pendingClientInputs.size < 256) {
            pendingClientInputs.add(PendingClientInput(senderUid, input))
        }
    }

    fun enqueueClientAction(senderUid: String, action: PlayerActionPacket) {
        if (!isHostAuthoritative) return
        if (senderUid.isBlank() || action.userId != senderUid || senderUid == localChefId) return
        if (pendingClientActions.size < 128) {
            pendingClientActions.add(PendingClientAction(senderUid, action))
        }
    }

    fun enqueueWorldSnapshot(snap: WorldSnapshotPacket) {
        if (isHostAuthoritative) return
        if (pendingSnapshots.size >= 32) {
            pendingSnapshots.poll()
        }
        pendingSnapshots.add(snap)
    }

    fun enqueueReliableGameEvent(event: ReliableGameEventPacket) {
        if (isHostAuthoritative) return
        if (pendingGameEvents.size < 128) {
            pendingGameEvents.add(event)
        }
    }

    fun enqueuePeerDisconnected(peerUid: String) {
        if (!isHostAuthoritative || peerUid.isBlank()) return
        pendingDisconnectedPeers.add(peerUid)
    }

    fun pollLatestHostSnapshot(): WorldSnapshotPacket? {
        val snap = latestHostSnapshot
        latestHostSnapshot = null
        return snap
    }

    fun exportWorldSnapshotSafe(): WorldSnapshotPacket = synchronized(simLock) {
        exportWorldSnapshot(maxOf(1L, tickCount))
    }

    fun consumeLatestOutboundInput(): PlayerInputPacket? {
        val pkt = latestOutboundInput
        latestOutboundInput = null
        return pkt
    }

    fun drainOutgoingEvents(): List<ReliableGameEventPacket> {
        val list = mutableListOf<ReliableGameEventPacket>()
        while (true) {
            val evt = outgoingReliableEvents.poll() ?: break
            list.add(evt)
        }
        return list
    }

    private fun emitHostEvent(kind: String, payload: String = "") {
        if (!isHostAuthoritative || isSoloMode) return
        nextOutgoingEventSeq++
        outgoingReliableEvents.add(
            ReliableGameEventPacket(
                eventSeq = nextOutgoingEventSeq,
                kind = kind,
                payload = payload
            )
        )
    }

    private fun drainInboundNetworkQueues() {
        if (isHostAuthoritative) {
            while (true) {
                val peerUid = pendingDisconnectedPeers.poll() ?: break
                remoteClientInputs.remove(peerUid)
            }
            while (true) {
                val item = pendingClientInputs.poll() ?: break
                applyClientInputLocked(item.packet)
            }
            while (true) {
                val item = pendingClientActions.poll() ?: break
                applyClientActionLocked(item.packet)
            }
        } else {
            var newestSnap: WorldSnapshotPacket? = null
            while (true) {
                val snap = pendingSnapshots.poll() ?: break
                if (newestSnap == null || snap.tick > newestSnap.tick) {
                    newestSnap = snap
                }
            }
            if (newestSnap != null) {
                applyWorldSnapshotLocked(newestSnap)
            }
            while (true) {
                val evt = pendingGameEvents.poll() ?: break
                applyReliableGameEventLocked(evt)
            }
        }
    }

    private fun applyReliableGameEventLocked(evt: ReliableGameEventPacket) {
        if (evt.eventSeq <= lastAppliedEventSeq) return
        lastAppliedEventSeq = evt.eventSeq
        when (evt.kind) {
            ReliableGameEventPacket.KIND_ORDER_SERVED -> sfx.playOrderBell()
            ReliableGameEventPacket.KIND_ORDER_EXPIRED -> sfx.playBurnAlarm()
            ReliableGameEventPacket.KIND_SHIFT_ENDED -> {
                shiftEnded = true
                sfx.playOrderBell()
            }
            ReliableGameEventPacket.KIND_ORDER_SPAWNED -> Unit
        }
    }

    fun exportOrdersPayload(): List<Map<String, Any>> {
        return orders.take(6).map { ord ->
            mapOf(
                "id" to ord.id,
                "recipeId" to ord.recipe.id,
                "remainingSec" to ord.remainingSec.toInt().coerceAtLeast(0).toLong(),
                "rem10" to (ord.remainingSec * 10f).toInt().coerceAtLeast(0).toLong(),
                "maxSec" to ord.maxSec.toInt().coerceAtLeast(1).toLong(),
                "max10" to (ord.maxSec * 10f).toInt().coerceAtLeast(10).toLong()
            )
        }
    }

    fun exportStationsPayload(): List<Map<String, Any>> {
        val list = mutableListOf<Map<String, Any>>()
        for (cell in activeStations) {
            if (cell.item != null || cell.onFire || cell.cleanPlatesAvailable > 0 ||
                cell.dirtyPlatesWaiting > 0 || cell.chopProgress > 0f || cell.cookProgress > 0f ||
                cell.burnProgress > 0f || cell.washProgress > 0f
            ) {
                list.add(
                    mapOf(
                        "x" to cell.x.toLong(),
                        "z" to cell.z.toLong(),
                        "item" to (cell.item?.encode() ?: ""),
                        "chop" to (cell.chopProgress * 100f).toInt().toLong(),
                        "cook" to (cell.cookProgress * 100f).toInt().toLong(),
                        "burn" to (cell.burnProgress * 100f).toInt().toLong(),
                        "wash" to (cell.washProgress * 100f).toInt().toLong(),
                        "fire" to cell.onFire,
                        "clean" to cell.cleanPlatesAvailable.toLong(),
                        "dirty" to cell.dirtyPlatesWaiting.toLong()
                    )
                )
            }
        }
        return list.take(40)
    }

    fun exportProcessedSeqs(): Map<String, Long> = processedClientSeqs.toMap()

    fun exportChefItems(): Map<String, String> {
        return chefs.associate { it.id to (it.holdingItem?.encode() ?: "") }
    }

    fun applyRemoteGameState(state: RoomGameState) {
        synchronized(simLock) {
            if (isHostAuthoritative) return
            if (state.matchPhase == "lobby") return
            if (state.tick <= lastAppliedSnapshotTick) return
            lastAppliedSnapshotTick = state.tick
            tickCount = state.tick
            remainingSec = state.remainingSec.toFloat()
            score = state.score.toInt()
            combo = state.combo.toInt()
            ordersServed = state.ordersServed.toInt()
            ordersFailed = state.ordersFailed.toInt()
            if (ordersServed > 0) prepTimerPaused = false
            shiftEnded = state.matchPhase == "results" || remainingSec <= 0f

            orders.clear()
            for (map in state.orders) {
                val rid = map["recipeId"] as? String ?: continue
                val recipe = RecipeCatalog.byId(rid) ?: continue
                val rem = ((map["remainingSec"] as? Number)?.toFloat() ?: recipe.timeLimitSec.toFloat())
                val max = ((map["maxSec"] as? Number)?.toFloat() ?: recipe.timeLimitSec.toFloat())
                val id = map["id"] as? String ?: rid
                orders.add(OrderTicket(id, recipe, rem, max))
            }

            resetAllStationsForSnapshot()
            for (map in state.stations) {
                val sx = (map["x"] as? Number)?.toInt() ?: continue
                val sz = (map["z"] as? Number)?.toInt() ?: continue
                val cell = cellAt(sx, sz) ?: continue
                val itemStr = map["item"] as? String ?: ""
                cell.item = HeldItem.decode(itemStr)
                cell.chopProgress = ((map["chop"] as? Number)?.toFloat() ?: 0f) / 100f
                cell.cookProgress = ((map["cook"] as? Number)?.toFloat() ?: 0f) / 100f
                cell.burnProgress = ((map["burn"] as? Number)?.toFloat() ?: 0f) / 100f
                cell.washProgress = ((map["wash"] as? Number)?.toFloat() ?: 0f) / 100f
                cell.onFire = map["fire"] as? Boolean ?: false
                cell.cleanPlatesAvailable = (map["clean"] as? Number)?.toInt() ?: 0
                cell.dirtyPlatesWaiting = (map["dirty"] as? Number)?.toInt() ?: 0
            }

            for (chef in chefs) {
                val encoded = state.chefItems[chef.id] ?: continue
                chef.holdingItem = HeldItem.decode(encoded)
            }
        }
    }

    fun receiveClientInput(input: PlayerInputPacket) {
        synchronized(simLock) {
            applyClientInputLocked(input)
        }
    }

    private fun applyClientInputLocked(input: PlayerInputPacket) {
        if (!isHostAuthoritative) return
        val lastSeq = lastClientInputSeqs[input.userId] ?: -1L
        if (input.seq > lastSeq) {
            lastClientInputSeqs[input.userId] = input.seq
            remoteClientInputs[input.userId] = input
            if (input.dashing) {
                val chef = chefs.firstOrNull { it.id == input.userId }
                if (chef != null && chef.dashCooldown <= 0f && chef.respawnTimer <= 0f) {
                    chef.dashing = true
                    chef.dashTimer = 0.16f
                    chef.dashCooldown = 0.65f
                }
            }
        }
    }

    fun receiveClientAction(action: PlayerActionPacket) {
        synchronized(simLock) {
            applyClientActionLocked(action)
        }
    }

    private fun applyClientActionLocked(action: PlayerActionPacket) {
        if (!isHostAuthoritative) return
        val lastSeq = processedClientSeqs[action.userId] ?: 0L
        if (action.seq > lastSeq) {
            processedClientSeqs[action.userId] = action.seq
            val chef = chefs.firstOrNull { it.id == action.userId } ?: return
            when (action.actionType) {
                "interact" -> performInteractForChef(chef)
                "throw" -> performThrowForChef(chef)
                "dash" -> {
                    if (chef.dashCooldown <= 0f && chef.respawnTimer <= 0f) {
                        chef.dashing = true
                        chef.dashTimer = 0.16f
                        chef.dashCooldown = 0.65f
                        sfx.playDash()
                        spawnBurst(chef.x, 0.2f, chef.z, 0.95f, 0.92f, 0.85f, 6)
                    }
                }
            }
        }
    }

    fun exportWorldSnapshot(tick: Long): WorldSnapshotPacket = synchronized(simLock) {
        exportWorldSnapshotLocked(tick)
    }

    private fun exportWorldSnapshotLocked(tick: Long): WorldSnapshotPacket {
        val chefSnaps = chefs.map { c ->
            ChefSnapshot(
                id = c.id,
                x = c.x,
                z = c.z,
                facingYaw = c.facingYaw,
                dashing = c.dashing,
                chopping = c.chopping,
                holdingItem = c.holdingItem?.encode() ?: "",
                name = c.name,
                skinId = c.skin.id,
                outfitId = c.outfit.id,
                trailId = c.trail.id,
                colorIndex = c.colorIndex,
                vx = c.vx,
                vz = c.vz,
                respawnTimer = c.respawnTimer,
                knockVx = c.knockVx,
                knockVz = c.knockVz,
                lastInputSeq = c.lastAckedInputSeq
            )
        }
        val floorSnaps = floorItems.map { fi ->
            FloorItemSnapshot(
                id = fi.id,
                x = fi.x,
                z = fi.z,
                rotY = fi.rotY,
                item = fi.item.encode()
            )
        }
        val projSnaps = projectiles.map { p ->
            ProjectileSnapshot(
                x = p.x,
                y = p.y,
                z = p.z,
                vx = p.vx,
                vy = p.vy,
                vz = p.vz,
                item = p.item.encode()
            )
        }
        return WorldSnapshotPacket(
            tick = tick,
            remainingSec = remainingSec,
            score = score,
            combo = combo,
            ordersServed = ordersServed,
            ordersFailed = ordersFailed,
            prepTimerPaused = prepTimerPaused,
            shiftEnded = shiftEnded,
            chefs = chefSnaps,
            orders = exportOrdersPayload(),
            stations = exportStationsPayload(),
            processedSeqs = exportProcessedSeqs(),
            timestamp = System.currentTimeMillis(),
            peakCombo = peakCombo,
            speedTipsEarned = speedTipsEarned,
            dishesBurnt = dishesBurnt,
            bridgeOpen = bridgeOpen,
            flameJetState = flameJetState,
            tipFlashText = if (tipFlashTimer > 0f) tipFlashText else null,
            floorItems = floorSnaps,
            projectiles = projSnaps
        )
    }

    fun applyWorldSnapshot(snap: WorldSnapshotPacket) {
        synchronized(simLock) {
            applyWorldSnapshotLocked(snap)
        }
    }

    private fun resetAllStationsForSnapshot() {
        for (cell in activeStations) {
            cell.item = null
            cell.chopProgress = 0f
            cell.cookProgress = 0f
            cell.burnProgress = 0f
            cell.washProgress = 0f
            cell.onFire = false
            cell.burnWarned = false
            cell.cleanPlatesAvailable = 0
            cell.dirtyPlatesWaiting = 0
        }
    }

    private fun applyWorldSnapshotLocked(snap: WorldSnapshotPacket) {
        if (isHostAuthoritative) return
        if (snap.tick <= lastAppliedSnapshotTick) return
        lastAppliedSnapshotTick = snap.tick

        val prevServed = ordersServed
        val prevFailed = ordersFailed
        val prevShiftEnded = shiftEnded

        tickCount = snap.tick
        remainingSec = snap.remainingSec
        score = snap.score
        combo = snap.combo
        peakCombo = snap.peakCombo
        speedTipsEarned = snap.speedTipsEarned
        dishesBurnt = snap.dishesBurnt
        ordersServed = snap.ordersServed
        ordersFailed = snap.ordersFailed
        prepTimerPaused = snap.prepTimerPaused
        shiftEnded = snap.shiftEnded || remainingSec <= 0f
        bridgeOpen = snap.bridgeOpen
        flameJetState = snap.flameJetState
        if (snap.tipFlashText != null && snap.tipFlashText != tipFlashText) {
            tipFlashText = snap.tipFlashText
            tipFlashTimer = 1.6f
        }

        if (ordersServed > prevServed) sfx.playOrderBell()
        if (ordersFailed > prevFailed) sfx.playBurnAlarm()
        if (shiftEnded && !prevShiftEnded) sfx.playOrderBell()

        // Reapply orders cleanly with sub-second accuracy
        orders.clear()
        for (map in snap.orders) {
            val rid = map["recipeId"] as? String ?: continue
            val recipe = RecipeCatalog.byId(rid) ?: continue
            val rem10 = (map["rem10"] as? Number)?.toFloat()?.div(10f)
            val max10 = (map["max10"] as? Number)?.toFloat()?.div(10f)
            val rem = rem10 ?: ((map["remainingSec"] as? Number)?.toFloat() ?: recipe.timeLimitSec.toFloat())
            val max = max10 ?: ((map["maxSec"] as? Number)?.toFloat() ?: recipe.timeLimitSec.toFloat())
            val id = map["id"] as? String ?: rid
            orders.add(OrderTicket(id, recipe, rem, max))
        }

        // Reset & reapply all stations cleanly
        resetAllStationsForSnapshot()
        for (map in snap.stations) {
            val sx = (map["x"] as? Number)?.toInt() ?: continue
            val sz = (map["z"] as? Number)?.toInt() ?: continue
            val cell = cellAt(sx, sz) ?: continue
            val itemStr = map["item"] as? String ?: ""
            cell.item = HeldItem.decode(itemStr)
            cell.chopProgress = ((map["chop"] as? Number)?.toFloat() ?: 0f) / 100f
            cell.cookProgress = ((map["cook"] as? Number)?.toFloat() ?: 0f) / 100f
            cell.burnProgress = ((map["burn"] as? Number)?.toFloat() ?: 0f) / 100f
            cell.washProgress = ((map["wash"] as? Number)?.toFloat() ?: 0f) / 100f
            cell.onFire = map["fire"] as? Boolean ?: false
            cell.cleanPlatesAvailable = (map["clean"] as? Number)?.toInt() ?: 0
            cell.dirtyPlatesWaiting = (map["dirty"] as? Number)?.toInt() ?: 0
        }

        // Reapply floor items & thrown projectiles
        floorItems.clear()
        for (fi in snap.floorItems) {
            val decoded = HeldItem.decode(fi.item) ?: continue
            floorItems.add(
                FloorItem(
                    id = fi.id,
                    item = decoded,
                    x = fi.x,
                    z = fi.z,
                    rotY = fi.rotY
                )
            )
        }

        projectiles.clear()
        for (p in snap.projectiles) {
            val decoded = HeldItem.decode(p.item) ?: continue
            projectiles.add(
                ThrownProjectile(
                    item = decoded,
                    x = p.x,
                    y = p.y,
                    z = p.z,
                    vx = p.vx,
                    vy = p.vy,
                    vz = p.vz
                )
            )
        }

        // Sync chefs (spawn missing chefs, remove departed chefs, reconcile local, interpolate remotes)
        val snapIds = snap.chefs.map { it.id }.toSet()
        if (!isSoloMode && snapIds.isNotEmpty()) {
            chefs.removeAll { it.id !in snapIds }
        }
        val chefMap = chefs.associateBy { it.id }
        for (cs in snap.chefs) {
            val existing = chefMap[cs.id]
            if (existing == null) {
                chefs.add(
                    ChefEntity(
                        id = cs.id,
                        name = cs.name.ifBlank { "Chef" },
                        skin = ChefSkin.fromId(cs.skinId),
                        outfit = ChefOutfit.fromId(cs.outfitId),
                        trail = ChefTrail.fromId(cs.trailId),
                        colorIndex = cs.colorIndex.coerceIn(0, 3),
                        x = cs.x,
                        z = cs.z,
                        vx = cs.vx,
                        vz = cs.vz,
                        facingYaw = cs.facingYaw,
                        holdingItem = HeldItem.decode(cs.holdingItem),
                        dashing = cs.dashing,
                        chopping = cs.chopping,
                        respawnTimer = cs.respawnTimer,
                        knockVx = cs.knockVx,
                        knockVz = cs.knockVz,
                        remoteTargetX = cs.x,
                        remoteTargetZ = cs.z,
                        remoteTargetYaw = cs.facingYaw,
                        hasRemoteTarget = cs.id != localChefId,
                        lastAckedInputSeq = cs.lastInputSeq
                    )
                )
                continue
            }

            existing.holdingItem = HeldItem.decode(cs.holdingItem)
            existing.respawnTimer = cs.respawnTimer
            existing.knockVx = cs.knockVx
            existing.knockVz = cs.knockVz
            existing.lastAckedInputSeq = cs.lastInputSeq

            if (cs.id == localChefId) {
                // Local client prediction reconciliation against acknowledged server position
                while (localInputBuffer.isNotEmpty() && localInputBuffer.first().seq <= cs.lastInputSeq) {
                    localInputBuffer.removeFirst()
                }
                var reconX = cs.x
                var reconZ = cs.z
                if (cs.respawnTimer <= 0f) {
                    for (pending in localInputBuffer) {
                        val mag = hypot(pending.joyX, pending.joyY)
                        if (mag > 0.08f) {
                            val speed = if (pending.dashing) 10.6f else 5.1f
                            val scale = if (pending.dashing) 1f else mag.coerceIn(0f, 1f)
                            val nx = (pending.joyX / mag) * speed * scale * pending.dt
                            val nz = (pending.joyY / mag) * speed * scale * pending.dt
                            if (!collidesWithWorld(reconX + nx, reconZ, CHEF_RADIUS)) reconX += nx
                            if (!collidesWithWorld(reconX, reconZ + nz, CHEF_RADIUS)) reconZ += nz
                        }
                    }
                }
                val err = hypot(reconX - existing.x, reconZ - existing.z)
                if (cs.respawnTimer > 0f || err > 1.5f) {
                    existing.x = reconX
                    existing.z = reconZ
                } else if (err > 0.12f) {
                    existing.x += (reconX - existing.x) * 0.35f
                    existing.z += (reconZ - existing.z) * 0.35f
                }
            } else {
                existing.remoteTargetX = cs.x
                existing.remoteTargetZ = cs.z
                existing.remoteTargetYaw = cs.facingYaw
                existing.hasRemoteTarget = true
                existing.dashing = cs.dashing
                existing.chopping = cs.chopping
                existing.vx = cs.vx
                existing.vz = cs.vz

                val dist = hypot(cs.x - existing.x, cs.z - existing.z)
                if (dist > 2.5f) {
                    existing.x = cs.x
                    existing.z = cs.z
                    existing.facingYaw = cs.facingYaw
                } else {
                    existing.x += (cs.x - existing.x) * 0.4f
                    existing.z += (cs.z - existing.z) * 0.4f
                    existing.facingYaw += shortestAngleDiff(existing.facingYaw, cs.facingYaw) * 0.5f
                }
            }
        }
    }


    private companion object {
        const val CHEF_RADIUS = 0.30f
        const val MIN_CHEF_DIST = 0.60f
        const val FLOOR_ITEM_RADIUS = 0.22f
        const val MIN_OBJ_DIST = 0.44f
        const val CHEF_OBJ_DIST = 0.50f
        const val MAX_FLOOR_ITEMS = 24
        const val MAX_PARTICLES = 90
    }
}

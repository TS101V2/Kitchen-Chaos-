package com.example.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredKitchen(
    val endpoint: HostEndpoint,
    val discoveredVia: String,
    val lastSeenAtMs: Long = System.currentTimeMillis()
)

/**
 * Dual-mechanism LAN + Hotspot discovery:
 * 1. Android NsdManager (_kitchenchaos._tcp.) for standard mDNS service advertisement & resolution.
 * 2. Lightweight UDP broadcast beacon (port 47777) for instant hotspot/Wi-Fi room discovery
 *    including full HostEndpoint metadata (room code, room name, host name, level, players, ports).
 */
class LanDiscoveryManager(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? by lazy {
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    }
    private val wifiManager: WifiManager? by lazy {
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    private val _discoveredKitchens = MutableStateFlow<List<DiscoveredKitchen>>(emptyList())
    val discoveredKitchens = _discoveredKitchens.asStateFlow()

    private val _lanAdvertisingActive = MutableStateFlow(false)
    val lanAdvertisingActive = _lanAdvertisingActive.asStateFlow()

    private val seenMap = ConcurrentHashMap<String, DiscoveredKitchen>()

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private var beaconBroadcastJob: Job? = null
    private var beaconListenJob: Job? = null
    private var pruneJob: Job? = null

    @Volatile
    private var hostedEndpoint: HostEndpoint? = null

    fun startAdvertising(endpoint: HostEndpoint) {
        hostedEndpoint = endpoint
        registerNsd(endpoint)
        startUdpBeaconBroadcast()
        _lanAdvertisingActive.value = true
    }

    fun updateAdvertisingEndpoint(endpoint: HostEndpoint) {
        hostedEndpoint = endpoint
    }

    fun stopAdvertising() {
        _lanAdvertisingActive.value = false
        hostedEndpoint = null
        beaconBroadcastJob?.cancel()
        beaconBroadcastJob = null
        registrationListener?.let { listener ->
            runCatching { nsdManager?.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startDiscovery() {
        acquireMulticastLock()
        startNsdDiscovery()
        startUdpBeaconListener()
        if (pruneJob?.isActive != true) {
            pruneJob = scope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(2000L)
                    val now = System.currentTimeMillis()
                    val iterator = seenMap.entries.iterator()
                    var changed = false
                    while (iterator.hasNext()) {
                        val entry = iterator.next()
                        if (now - entry.value.lastSeenAtMs > STALE_TIMEOUT_MS) {
                            iterator.remove()
                            changed = true
                        }
                    }
                    if (changed) {
                        publishDiscoveredList()
                    }
                }
            }
        }
    }

    fun stopDiscovery() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        discoveryListener = null
        beaconListenJob?.cancel()
        beaconListenJob = null
        pruneJob?.cancel()
        pruneJob = null
        seenMap.clear()
        _discoveredKitchens.value = emptyList()
        releaseMulticastLock()
    }

    private fun registerNsd(endpoint: HostEndpoint) {
        registrationListener?.let { old ->
            runCatching { nsdManager?.unregisterService(old) }
        }
        registrationListener = null
        if (endpoint.tcpPort <= 0) return

        val info = NsdServiceInfo().apply {
            serviceName = "Kitchen_${endpoint.roomCode}"
            serviceType = SERVICE_TYPE
            port = endpoint.tcpPort
            setAttribute("rc", endpoint.roomCode)
            setAttribute("rn", endpoint.roomName.take(28))
            setAttribute("hn", endpoint.hostName.take(20))
            setAttribute("wi", endpoint.worldIndex.toString())
            setAttribute("li", endpoint.levelIndex.toString())
            setAttribute("pc", endpoint.playerCount.toString())
            setAttribute("mp", endpoint.maxPlayers.toString())
            setAttribute("up", endpoint.udpPort.toString())
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "NSD registered: ${serviceInfo.serviceName}")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed ($errorCode); UDP LAN beacon still active")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            nsdManager?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            Log.w(TAG, "NSD registerService threw: ${it.message}")
        }
    }

    private fun startNsdDiscovery() {
        if (discoveryListener != null) return
        val mgr = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                Log.w(TAG, "NSD startDiscovery failed ($errorCode); relying on UDP beacon")
            }

            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_kitchenchaos")) return
                if (serviceInfo.serviceName == "Kitchen_${hostedEndpoint?.roomCode}") return
                @Suppress("DEPRECATION")
                runCatching {
                    mgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) {}
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            val hostIp = resolved.host?.hostAddress ?: return
                            if (hostIp.contains(':')) return // Prefer IPv4 for direct socket connect
                            val attrs = resolved.attributes
                            val rc = attrs["rc"]?.toString(Charsets.UTF_8)
                                ?: resolved.serviceName.removePrefix("Kitchen_").take(8)
                            if (rc.isBlank() || rc == hostedEndpoint?.roomCode) return
                            val ep = HostEndpoint(
                                roomCode = rc,
                                roomName = attrs["rn"]?.toString(Charsets.UTF_8) ?: "LAN Kitchen",
                                hostUid = "host_$rc",
                                hostName = attrs["hn"]?.toString(Charsets.UTF_8) ?: "Host",
                                worldIndex = attrs["wi"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0,
                                levelIndex = attrs["li"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0,
                                playerCount = attrs["pc"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 1,
                                maxPlayers = attrs["mp"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 4,
                                localIps = listOf(hostIp),
                                tcpPort = resolved.port,
                                udpPort = attrs["up"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0
                            )
                            recordDiscovered(ep, "mDNS")
                        }
                    })
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val rc = serviceInfo.serviceName.removePrefix("Kitchen_")
                if (seenMap.remove(rc) != null) {
                    publishDiscoveredList()
                }
            }
        }
        discoveryListener = listener
        runCatching {
            mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            Log.w(TAG, "NSD discoverServices threw: ${it.message}")
        }
    }

    private fun startUdpBeaconBroadcast() {
        beaconBroadcastJob?.cancel()
        beaconBroadcastJob = scope.launch(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                while (isActive) {
                    val ep = hostedEndpoint ?: break
                    val json = ep.toJson()
                    val bytes = json.toByteArray(Charsets.UTF_8)
                    val bcastAddrs = enumerateBroadcastAddresses()
                    for (addr in bcastAddrs) {
                        runCatching {
                            socket.send(DatagramPacket(bytes, bytes.size, addr, LAN_BEACON_PORT))
                        }
                    }
                    delay(1200L)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "UDP LAN beacon broadcast stopped: ${e.message}")
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    private fun startUdpBeaconListener() {
        if (beaconListenJob?.isActive == true) return
        beaconListenJob = scope.launch(Dispatchers.IO) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(LAN_BEACON_PORT))
                    soTimeout = 1500
                }
                val buf = ByteArray(4096)
                val packet = DatagramPacket(buf, buf.size)
                while (isActive) {
                    try {
                        socket.receive(packet)
                        val senderIp = packet.address?.hostAddress?.takeIf { !it.contains(':') }
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val ep = HostEndpoint.fromJson(JSONObject(text)) ?: continue
                        if (ep.roomCode == hostedEndpoint?.roomCode) continue
                        val mergedIps = if (!senderIp.isNullOrBlank()) {
                            (listOf(senderIp) + ep.localIps).distinct()
                        } else ep.localIps
                        recordDiscovered(ep.copy(localIps = mergedIps), "Wi-Fi / Hotspot")
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "UDP LAN beacon listener unavailable: ${e.message}")
            } finally {
                runCatching { socket?.close() }
            }
        }
    }

    private fun recordDiscovered(endpoint: HostEndpoint, via: String) {
        seenMap[endpoint.roomCode] = DiscoveredKitchen(
            endpoint = endpoint,
            discoveredVia = via,
            lastSeenAtMs = System.currentTimeMillis()
        )
        publishDiscoveredList()
    }

    private fun publishDiscoveredList() {
        _discoveredKitchens.value = seenMap.values
            .sortedByDescending { it.lastSeenAtMs }
            .toList()
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        runCatching {
            val lock = wifiManager?.createMulticastLock("KitchenChaosLanDiscovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    companion object {
        private const val TAG = "LanDiscovery"
        const val SERVICE_TYPE = "_kitchenchaos._tcp."
        const val LAN_BEACON_PORT = 47777
        private const val STALE_TIMEOUT_MS = 6500L

        fun enumerateLocalIpv4Addresses(): List<String> {
            val prioritized = mutableListOf<Pair<Int, String>>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val name = iface.name.lowercase()
                    val priority = when {
                        name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") -> 0
                        name.startsWith("eth") || name.startsWith("rndis") -> 1
                        else -> 2
                    }
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            prioritized.add(priority to ip)
                        }
                    }
                }
            }
            return prioritized.sortedBy { it.first }.map { it.second }.distinct()
        }

        private fun enumerateBroadcastAddresses(): List<InetAddress> {
            val list = linkedSetOf<InetAddress>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces != null && ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    for (ia: InterfaceAddress in iface.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast is Inet4Address) {
                            list.add(bcast)
                        }
                    }
                }
            }
            runCatching { list.add(InetAddress.getByName("255.255.255.255")) }
            return list.toList()
        }
    }
}

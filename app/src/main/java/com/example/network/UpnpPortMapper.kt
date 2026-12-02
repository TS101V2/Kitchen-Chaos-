package com.example.network

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class UpnpPortMapResult(
    val success: Boolean,
    val externalIp: String = "",
    val mappedTcpPort: Int = 0,
    val mappedUdpPort: Int = 0,
    val statusMessage: String = ""
)

data class UpnpControlService(
    val serviceType: String,
    val controlUrl: String
)

/**
 * Automatic UPnP IGD (Internet Gateway Device) port mapper + public IPv4 STUN probe.
 * Enables hosts on standard home Wi-Fi routers to expose their TCP + UDP game ports
 * directly over the internet without manual router port forwarding, while gracefully
 * falling back to Relay when behind CGNAT / symmetric mobile carrier NAT.
 */
object UpnpPortMapper {
    private const val TAG = "UpnpPortMapper"
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2500, TimeUnit.MILLISECONDS)
            .readTimeout(3000, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }

    @Volatile
    private var lastMappedService: UpnpControlService? = null

    fun discoverPublicIp(localTcpPort: Int = 0): String {
        discoverPublicIpViaStun()?.let { return it }
        return runCatching {
            val req = Request.Builder().url("https://api.ipify.org").get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val ip = resp.body?.string()?.trim().orEmpty()
                    if (ip.count { it == '.' } == 3 && ip.length <= 16) ip else ""
                } else ""
            }
        }.getOrDefault("")
    }

    fun tryOpenPortMapping(
        localIp: String,
        internalTcpPort: Int,
        internalUdpPort: Int
    ): UpnpPortMapResult {
        if (localIp.isBlank() || internalTcpPort <= 0) {
            return UpnpPortMapResult(false, statusMessage = "No LAN IP available for UPnP")
        }
        val locations = discoverIgdLocations()
        if (locations.isEmpty()) {
            val stunIp = discoverPublicIp()
            return UpnpPortMapResult(
                success = false,
                externalIp = stunIp,
                statusMessage = if (stunIp.isNotBlank()) "No UPnP router response (Public IP $stunIp)" else "No UPnP router detected"
            )
        }

        for (locationUrl in locations) {
            val service = fetchControlService(locationUrl) ?: continue
            val tcpOk = sendAddPortMapping(service, localIp, internalTcpPort, internalTcpPort, "TCP", "KitchenChaosTCP")
            val udpOk = if (internalUdpPort > 0) {
                sendAddPortMapping(service, localIp, internalUdpPort, internalUdpPort, "UDP", "KitchenChaosUDP")
            } else false
            if (tcpOk) {
                lastMappedService = service
                val extIp = queryExternalIp(service).ifBlank { discoverPublicIp() }
                return UpnpPortMapResult(
                    success = true,
                    externalIp = extIp,
                    mappedTcpPort = internalTcpPort,
                    mappedUdpPort = if (udpOk) internalUdpPort else 0,
                    statusMessage = "UPnP Port Open (${extIp.ifBlank { "Router" }}:$internalTcpPort)"
                )
            }
        }
        val stunIp = discoverPublicIp()
        return UpnpPortMapResult(
            success = false,
            externalIp = stunIp,
            statusMessage = "Router declined UPnP mapping (Relay / LAN available)"
        )
    }

    fun removePortMapping(externalTcpPort: Int, externalUdpPort: Int) {
        val service = lastMappedService ?: return
        lastMappedService = null
        if (externalTcpPort > 0) {
            runCatching { sendDeletePortMapping(service, externalTcpPort, "TCP") }
        }
        if (externalUdpPort > 0) {
            runCatching { sendDeletePortMapping(service, externalUdpPort, "UDP") }
        }
    }

    private fun discoverIgdLocations(): List<String> {
        val searchTargets = listOf(
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1",
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1"
        )
        val found = linkedSetOf<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply { soTimeout = 900 }
            val dest = InetAddress.getByName(SSDP_ADDR)
            for (st in searchTargets) {
                val msg = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: 239.255.255.250:1900\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 2\r\n")
                    append("ST: $st\r\n\r\n")
                }.toByteArray(Charsets.UTF_8)
                runCatching {
                    socket.send(DatagramPacket(msg, msg.size, dest, SSDP_PORT))
                }
            }

            val deadline = System.currentTimeMillis() + 1800L
            val buf = ByteArray(2048)
            val pkt = DatagramPacket(buf, buf.size)
            while (System.currentTimeMillis() < deadline) {
                try {
                    socket.receive(pkt)
                    val response = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    parseSsdpLocation(response)?.let { found.add(it) }
                } catch (_: Exception) {
                    break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "SSDP discovery failed: ${e.message}")
        } finally {
            runCatching { socket?.close() }
        }
        return found.toList()
    }

    private fun fetchControlService(locationUrl: String): UpnpControlService? {
        return runCatching {
            val req = Request.Builder().url(locationUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val xml = resp.body?.string().orEmpty()
                parseUpnpControlService(locationUrl, xml)
            }
        }.getOrNull()
    }

    private fun sendAddPortMapping(
        service: UpnpControlService,
        internalClient: String,
        externalPort: Int,
        internalPort: Int,
        protocol: String,
        description: String
    ): Boolean {
        val bodyXml = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:AddPortMapping xmlns:u="${service.serviceType}">
                  <NewRemoteHost></NewRemoteHost>
                  <NewExternalPort>$externalPort</NewExternalPort>
                  <NewProtocol>$protocol</NewProtocol>
                  <NewInternalPort>$internalPort</NewInternalPort>
                  <NewInternalClient>$internalClient</NewInternalClient>
                  <NewEnabled>1</NewEnabled>
                  <NewPortMappingDescription>$description</NewPortMappingDescription>
                  <NewLeaseDuration>3600</NewLeaseDuration>
                </u:AddPortMapping>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        return executeSoap(service, "AddPortMapping", bodyXml) != null
    }

    private fun sendDeletePortMapping(
        service: UpnpControlService,
        externalPort: Int,
        protocol: String
    ) {
        val bodyXml = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:DeletePortMapping xmlns:u="${service.serviceType}">
                  <NewRemoteHost></NewRemoteHost>
                  <NewExternalPort>$externalPort</NewExternalPort>
                  <NewProtocol>$protocol</NewProtocol>
                </u:DeletePortMapping>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        executeSoap(service, "DeletePortMapping", bodyXml)
    }

    private fun queryExternalIp(service: UpnpControlService): String {
        val bodyXml = """
            <?xml version="1.0"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:GetExternalIPAddress xmlns:u="${service.serviceType}"></u:GetExternalIPAddress>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val resp = executeSoap(service, "GetExternalIPAddress", bodyXml) ?: return ""
        return parseExternalIpXml(resp)
    }

    private fun executeSoap(service: UpnpControlService, action: String, xmlBody: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(service.controlUrl)
                .header("SOAPAction", "\"${service.serviceType}#$action\"")
                .post(xmlBody.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else null
            }
        }.getOrNull()
    }

    fun discoverPublicIpViaStun(): String? {
        val stunHosts = listOf("stun.l.google.com" to 19302, "stun1.l.google.com" to 19302)
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply { soTimeout = 1400 }
            val txId = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val req = ByteBuffer.allocate(20).apply {
                putShort(0x0001) // Binding Request
                putShort(0)      // Length 0
                putInt(0x2112A442) // STUN magic cookie
                put(txId)
            }.array()
            val buf = ByteArray(512)
            for ((host, port) in stunHosts) {
                val okIp = runCatching {
                    val addr = InetAddress.getByName(host)
                    sock.send(DatagramPacket(req, req.size, addr, port))
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    parseStunMappedAddress(pkt.data, pkt.length, txId)
                }.getOrNull()
                if (!okIp.isNullOrBlank()) return okIp
            }
        } catch (_: Exception) {
        } finally {
            runCatching { sock?.close() }
        }
        return null
    }

    // ------------------------------------------------------------------------
    // Pure-JVM Parsing Utilities (Covered in Unit Tests)
    // ------------------------------------------------------------------------

    fun parseSsdpLocation(ssdpResponse: String): String? {
        val regex = Regex("(?im)^LOCATION:\\s*(https?://\\S+)\\s*$")
        return regex.find(ssdpResponse)?.groupValues?.getOrNull(1)?.trim()
    }

    fun parseUpnpControlService(locationUrl: String, xml: String): UpnpControlService? {
        val serviceRegex = Regex(
            "<service>.*?<serviceType>([^<]*(?:WANIPConnection|WANPPPConnection)[^<]*)</serviceType>.*?<controlURL>([^<]+)</controlURL>.*?</service>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        val match = serviceRegex.find(xml) ?: return null
        val serviceType = match.groupValues[1].trim()
        val rawControlUrl = match.groupValues[2].trim()
        if (serviceType.isBlank() || rawControlUrl.isBlank()) return null

        val resolvedUrl = runCatching {
            URI(locationUrl).resolve(rawControlUrl).toString()
        }.getOrElse {
            if (rawControlUrl.startsWith("http")) rawControlUrl else locationUrl.substringBeforeLast('/') + "/" + rawControlUrl.trimStart('/')
        }
        return UpnpControlService(serviceType = serviceType, controlUrl = resolvedUrl)
    }

    fun parseExternalIpXml(soapXml: String): String {
        val match = Regex("<NewExternalIPAddress>\\s*([^<\\s]+)\\s*</NewExternalIPAddress>", RegexOption.IGNORE_CASE)
            .find(soapXml)
        return match?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    fun parseStunMappedAddress(data: ByteArray, length: Int, expectedTxId: ByteArray): String? {
        if (length < 20) return null
        val msgType = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
        if (msgType != 0x0101) return null // Binding Success Response
        val cookie = ((data[4].toInt() and 0xFF) shl 24) or
            ((data[5].toInt() and 0xFF) shl 16) or
            ((data[6].toInt() and 0xFF) shl 8) or
            (data[7].toInt() and 0xFF)
        if (cookie != 0x2112A442) return null
        for (i in 0 until 12) {
            if (data[8 + i] != expectedTxId[i]) return null
        }

        var pos = 20
        while (pos + 4 <= length) {
            val attrType = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
            val attrLen = ((data[pos + 2].toInt() and 0xFF) shl 8) or (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + attrLen > length) break

            if ((attrType == 0x0020 || attrType == 0x0001) && attrLen >= 8) {
                val family = data[pos + 1].toInt() and 0xFF
                if (family == 0x01) { // IPv4
                    val cookieBytes = byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42)
                    val ipParts = IntArray(4) { idx ->
                        val raw = data[pos + 4 + idx].toInt() and 0xFF
                        if (attrType == 0x0020) raw xor (cookieBytes[idx].toInt() and 0xFF) else raw
                    }
                    return "${ipParts[0]}.${ipParts[1]}.${ipParts[2]}.${ipParts[3]}"
                }
            }
            val paddedLen = (attrLen + 3) and 0xFFFC
            pos += paddedLen
        }
        return null
    }
}

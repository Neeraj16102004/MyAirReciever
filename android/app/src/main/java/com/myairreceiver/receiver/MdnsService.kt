package com.myairreceiver.receiver

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clean-room, Android 4.4+ (API 19) compatible mDNS / DNS-SD responder.
 *
 * Android's NsdManager did not support TXT record attributes until API 21, and
 * stock Android 4.4 mdnsd is unreliable for AirPlay TXT advertisement. This
 * responder binds directly to 224.0.0.251:5353 with a WifiManager.MulticastLock
 * and advertises both _airplay._tcp.local. and _raop._tcp.local. records.
 */
class MdnsService(private val context: Context) {

    private val running = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var socket: MulticastSocket? = null
    private var workerThread: Thread? = null

    private var config: ServiceConfig? = null

    private data class ServiceConfig(
        val deviceName: String,
        val deviceId: String,
        val hostLabel: String,
        val ipv4Bytes: ByteArray,
        val airPlayPort: Int,
        val raopPort: Int,
        val airPlayTxtWire: ByteArray?,
        val raopTxtWire: ByteArray?
    )

    fun startAdvertising(
        deviceName: String,
        deviceId: String,
        airPlayPort: Int,
        raopPort: Int,
        airPlayTxtWire: ByteArray? = null,
        raopTxtWire: ByteArray? = null,
        onStarted: (String) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        stopAdvertising()

        val ipv4 = resolveLocalIpv4()
        if (ipv4 == null) {
            onError("No active IPv4 network interface found")
            return
        }

        val sanitizedHost = sanitizeHostLabel(deviceName)
        val serviceConfig = ServiceConfig(
            deviceName = deviceName,
            deviceId = deviceId,
            hostLabel = sanitizedHost,
            ipv4Bytes = ipv4.address,
            airPlayPort = airPlayPort,
            raopPort = raopPort,
            airPlayTxtWire = airPlayTxtWire,
            raopTxtWire = raopTxtWire
        )
        config = serviceConfig

        try {
            val wifiManager = context.applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifiManager.createMulticastLock("MyAirReceiverMdnsLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock

            val group = InetAddress.getByName(MDNS_GROUP)
            val mSocket = MulticastSocket(MDNS_PORT).apply {
                reuseAddress = true
                timeToLive = 255
                networkInterface = findMulticastInterface(ipv4)
                joinGroup(group)
            }
            socket = mSocket
            running.set(true)

            workerThread = Thread({
                runResponderLoop(mSocket, group, serviceConfig)
            }, "MyAirReceiver-mDNS").apply {
                isDaemon = true
                start()
            }

            Log.i(
                TAG,
                "Advertising AirPlay/RAOP as '$deviceName' ($deviceId) at ${ipv4.hostAddress}:$airPlayPort/$raopPort"
            )
            onStarted(ipv4.hostAddress ?: "unknown")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start mDNS responder", e)
            stopAdvertising()
            onError(e.message ?: "Failed to start mDNS responder")
        }
    }

    fun stopAdvertising() {
        val wasRunning = running.getAndSet(false)
        val currentConfig = config
        val currentSocket = socket

        if (wasRunning && currentConfig != null && currentSocket != null) {
            Thread({
                try {
                    val group = InetAddress.getByName(MDNS_GROUP)
                    sendAnnouncement(currentSocket, group, currentConfig, ttl = 0)
                } catch (_: Exception) {
                    // Best-effort goodbye packet on shutdown.
                }
            }, "MyAirReceiver-mDNS-Bye").apply {
                isDaemon = true
                start()
                join(500)
            }
        }

        try {
            currentSocket?.leaveGroup(InetAddress.getByName(MDNS_GROUP))
        } catch (_: Exception) {
        }
        try {
            currentSocket?.close()
        } catch (_: Exception) {
        }
        socket = null

        try {
            workerThread?.interrupt()
        } catch (_: Exception) {
        }
        workerThread = null

        try {
            multicastLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        } catch (_: Exception) {
        }
        multicastLock = null
        config = null
    }

    private fun runResponderLoop(
        mSocket: MulticastSocket,
        group: InetAddress,
        cfg: ServiceConfig
    ) {
        try {
            // Initial unsolicited announcements per RFC 6762.
            sendAnnouncement(mSocket, group, cfg, ttl = DEFAULT_TTL)
            Thread.sleep(1000L)
            if (running.get()) {
                sendAnnouncement(mSocket, group, cfg, ttl = DEFAULT_TTL)
            }
        } catch (_: Exception) {
        }

        val buffer = ByteArray(1500)
        while (running.get()) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                mSocket.receive(packet)
                if (packet.length < 12) continue

                val flags = ((buffer[2].toInt() and 0xFF) shl 8) or (buffer[3].toInt() and 0xFF)
                val isResponse = (flags and 0x8000) != 0
                if (isResponse) continue

                val qdCount = ((buffer[4].toInt() and 0xFF) shl 8) or (buffer[5].toInt() and 0xFF)
                if (qdCount <= 0) continue

                if (matchesOurServices(buffer, packet.length, qdCount, cfg)) {
                    sendAnnouncement(mSocket, group, cfg, ttl = DEFAULT_TTL)
                }
            } catch (_: Exception) {
                if (!running.get()) break
            }
        }
    }

    private fun matchesOurServices(
        packet: ByteArray,
        length: Int,
        qdCount: Int,
        cfg: ServiceConfig
    ): Boolean {
        val airPlayService = "$AIRPLAY_SERVICE.$LOCAL_DOMAIN"
        val raopService = "$RAOP_SERVICE.$LOCAL_DOMAIN"
        val airPlayInstance = "${cfg.deviceName}.$airPlayService"
        val raopInstance = "${cfg.deviceId.replace(":", "")}@${cfg.deviceName}.$raopService"
        val hostFqdn = "${cfg.hostLabel}.$LOCAL_DOMAIN"

        val targets = setOf(
            SERVICE_ENUM_DOMAIN.lowercase(Locale.US),
            airPlayService.lowercase(Locale.US),
            raopService.lowercase(Locale.US),
            airPlayInstance.lowercase(Locale.US),
            raopInstance.lowercase(Locale.US),
            hostFqdn.lowercase(Locale.US)
        )

        var offset = 12
        for (i in 0 until qdCount) {
            val parsed = readDnsName(packet, length, offset) ?: return false
            val qName = parsed.first.lowercase(Locale.US)
            offset = parsed.second + 4 // Skip QTYPE (2) + QCLASS (2)
            if (qName in targets) return true
        }
        return false
    }

    private fun sendAnnouncement(
        mSocket: MulticastSocket,
        group: InetAddress,
        cfg: ServiceConfig,
        ttl: Int
    ) {
        val response = buildDnsResponse(cfg, ttl)
        val packet = DatagramPacket(response, response.size, group, MDNS_PORT)
        mSocket.send(packet)
    }

    private fun buildDnsResponse(cfg: ServiceConfig, ttl: Int): ByteArray {
        val airPlayService = "$AIRPLAY_SERVICE.$LOCAL_DOMAIN"
        val raopService = "$RAOP_SERVICE.$LOCAL_DOMAIN"
        val airPlayInstance = "${cfg.deviceName}.$airPlayService"
        val raopInstance = "${cfg.deviceId.replace(":", "")}@${cfg.deviceName}.$raopService"
        val hostFqdn = "${cfg.hostLabel}.$LOCAL_DOMAIN"

        val airPlayTxt = listOf(
            "deviceid=${cfg.deviceId}",
            "features=0x5A7FFFF7,0x1E",
            "flags=0x4",
            "model=AppleTV3,2",
            "pi=b08f5a79-db29-4384-b456-a4784d9e6055",
            "pw=0",
            "srcvers=220.68",
            "vv=2"
        )

        val raopTxt = listOf(
            "ch=2",
            "cn=0,1,2,3",
            "da=true",
            "et=0,3,5",
            "ft=0x5A7FFFF7,0x1E",
            "md=0,1,2",
            "pw=false",
            "sf=0x4",
            "sr=44100",
            "ss=16",
            "tp=UDP",
            "vn=65537",
            "vs=220.68",
            "am=AppleTV3,2"
        )

        val baos = ByteArrayOutputStream(768)
        val dos = DataOutputStream(baos)

        // DNS Header: ID=0, Flags=0x8400 (QR=1, AA=1), QD=0, AN=9, NS=0, AR=0
        dos.writeShort(0x0000)
        dos.writeShort(0x8400)
        dos.writeShort(0x0000)
        dos.writeShort(9)
        dos.writeShort(0x0000)
        dos.writeShort(0x0000)

        // Service enumeration PTRs
        writePtrRecord(dos, "$SERVICE_ENUM_DOMAIN", airPlayService, ttl)
        writePtrRecord(dos, "$SERVICE_ENUM_DOMAIN", raopService, ttl)

        // AirPlay PTR, SRV, TXT
        writePtrRecord(dos, airPlayService, airPlayInstance, ttl)
        writeSrvRecord(dos, airPlayInstance, cfg.airPlayPort, hostFqdn, ttl)
        if (cfg.airPlayTxtWire != null && cfg.airPlayTxtWire.isNotEmpty()) {
            writeRawTxtRecord(dos, airPlayInstance, cfg.airPlayTxtWire, ttl)
        } else {
            writeTxtRecord(dos, airPlayInstance, airPlayTxt, ttl)
        }

        // RAOP PTR, SRV, TXT
        writePtrRecord(dos, raopService, raopInstance, ttl)
        writeSrvRecord(dos, raopInstance, cfg.raopPort, hostFqdn, ttl)
        if (cfg.raopTxtWire != null && cfg.raopTxtWire.isNotEmpty()) {
            writeRawTxtRecord(dos, raopInstance, cfg.raopTxtWire, ttl)
        } else {
            writeTxtRecord(dos, raopInstance, raopTxt, ttl)
        }

        // Host A record
        writeARecord(dos, hostFqdn, cfg.ipv4Bytes, ttl)

        dos.flush()
        return baos.toByteArray()
    }

    private fun writePtrRecord(dos: DataOutputStream, owner: String, target: String, ttl: Int) {
        val targetBytes = encodeDnsName(target)
        writeDnsName(dos, owner)
        dos.writeShort(TYPE_PTR)
        dos.writeShort(CLASS_IN)
        dos.writeInt(ttl)
        dos.writeShort(targetBytes.size)
        dos.write(targetBytes)
    }

    private fun writeSrvRecord(
        dos: DataOutputStream,
        owner: String,
        port: Int,
        targetHost: String,
        ttl: Int
    ) {
        val hostBytes = encodeDnsName(targetHost)
        writeDnsName(dos, owner)
        dos.writeShort(TYPE_SRV)
        dos.writeShort(CLASS_IN or CACHE_FLUSH_FLAG)
        dos.writeInt(ttl)
        dos.writeShort(6 + hostBytes.size)
        dos.writeShort(0) // priority
        dos.writeShort(0) // weight
        dos.writeShort(port)
        dos.write(hostBytes)
    }

    private fun writeTxtRecord(
        dos: DataOutputStream,
        owner: String,
        entries: List<String>,
        ttl: Int
    ) {
        val rdata = ByteArrayOutputStream()
        for (entry in entries) {
            val bytes = entry.toByteArray(Charsets.UTF_8)
            val len = bytes.size.coerceAtMost(255)
            rdata.write(len)
            rdata.write(bytes, 0, len)
        }
        val payload = rdata.toByteArray()

        writeDnsName(dos, owner)
        dos.writeShort(TYPE_TXT)
        dos.writeShort(CLASS_IN or CACHE_FLUSH_FLAG)
        dos.writeInt(ttl)
        dos.writeShort(payload.size)
        dos.write(payload)
    }

    private fun writeRawTxtRecord(
        dos: DataOutputStream,
        owner: String,
        rawPayload: ByteArray,
        ttl: Int
    ) {
        writeDnsName(dos, owner)
        dos.writeShort(TYPE_TXT)
        dos.writeShort(CLASS_IN or CACHE_FLUSH_FLAG)
        dos.writeInt(ttl)
        dos.writeShort(rawPayload.size)
        dos.write(rawPayload)
    }

    private fun writeARecord(dos: DataOutputStream, owner: String, ipv4: ByteArray, ttl: Int) {
        writeDnsName(dos, owner)
        dos.writeShort(TYPE_A)
        dos.writeShort(CLASS_IN or CACHE_FLUSH_FLAG)
        dos.writeInt(ttl)
        dos.writeShort(4)
        dos.write(ipv4, 0, 4)
    }

    private fun encodeDnsName(name: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        writeDnsName(dos, name)
        dos.flush()
        return baos.toByteArray()
    }

    private fun writeDnsName(dos: DataOutputStream, name: String) {
        val trimmed = name.trimEnd('.')
        if (trimmed.isNotEmpty()) {
            for (label in trimmed.split('.')) {
                val bytes = label.toByteArray(Charsets.UTF_8)
                val len = bytes.size.coerceAtMost(63)
                dos.writeByte(len)
                dos.write(bytes, 0, len)
            }
        }
        dos.writeByte(0)
    }

    private fun readDnsName(packet: ByteArray, length: Int, startOffset: Int): Pair<String, Int>? {
        val labels = mutableListOf<String>()
        var offset = startOffset
        var endOffset = -1
        var jumps = 0

        while (offset < length && jumps < 10) {
            val len = packet[offset].toInt() and 0xFF
            if (len == 0) {
                if (endOffset == -1) endOffset = offset + 1
                return Pair(labels.joinToString("."), endOffset)
            }
            if ((len and 0xC0) == 0xC0) {
                if (offset + 1 >= length) return null
                if (endOffset == -1) endOffset = offset + 2
                val pointer = ((len and 0x3F) shl 8) or (packet[offset + 1].toInt() and 0xFF)
                offset = pointer
                jumps++
            } else {
                offset++
                if (offset + len > length) return null
                labels.add(String(packet, offset, len, Charsets.UTF_8))
                offset += len
            }
        }
        return null
    }

    private fun resolveLocalIpv4(): Inet4Address? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            var fallback: Inet4Address? = null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || !iface.supportsMulticast()) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val name = iface.name.lowercase(Locale.US)
                        if (name.startsWith("wlan") || name.startsWith("eth")) {
                            return addr
                        }
                        if (fallback == null) fallback = addr
                    }
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    private fun findMulticastInterface(localAddr: Inet4Address): NetworkInterface? {
        return try {
            NetworkInterface.getByInetAddress(localAddr)
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeHostLabel(name: String): String {
        val cleaned = name.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9-]+"), "-")
            .trim('-')
            .take(32)
        return cleaned.ifEmpty { "myairreceiver-tv" }
    }

    companion object {
        private const val TAG = "MdnsService"
        private const val MDNS_GROUP = "224.0.0.251"
        private const val MDNS_PORT = 5353
        private const val DEFAULT_TTL = 120

        private const val LOCAL_DOMAIN = "local"
        private const val SERVICE_ENUM_DOMAIN = "_services._dns-sd._udp.local"
        private const val AIRPLAY_SERVICE = "_airplay._tcp"
        private const val RAOP_SERVICE = "_raop._tcp"

        private const val TYPE_A = 1
        private const val TYPE_PTR = 12
        private const val TYPE_TXT = 16
        private const val TYPE_SRV = 33
        private const val CLASS_IN = 1
        private const val CACHE_FLUSH_FLAG = 0x8000
    }
}

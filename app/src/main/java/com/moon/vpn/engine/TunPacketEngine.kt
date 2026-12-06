package com.moon.vpn.engine

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import com.moon.vpn.InjectMode
import com.moon.vpn.TunnelProfile
import com.moon.vpn.TunnelProtocol
import com.moon.vpn.VpnLogManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class TrojanEndpoint(
    val resolvedAddress: InetAddress,
    val sni: String,
    val wsHost: String,
    val resolvedProxyAddress: InetAddress? = null
)

object TrojanEndpointResolver {
    fun buildCandidates(profile: TunnelProfile): List<Triple<String, String, String>> {
        val v2ray = profile.v2rayConfig
        val host = v2ray.host.trim()
        val sni = profile.effectiveSni()
        val wsHost = v2ray.wsHeaderHost.trim()
        return buildList {
            if (host.isNotEmpty()) {
                add(Triple(host, sni, wsHost))
            }
            if (wsHost.isNotEmpty() && !wsHost.equals(host, ignoreCase = true)) {
                if (sni.isNotEmpty() && !sni.equals(wsHost, ignoreCase = true)) {
                    add(Triple(wsHost, sni, wsHost))
                }
                add(Triple(wsHost, wsHost, wsHost))
            }
        }
    }

    fun probeFirstWorking(profile: TunnelProfile, vpnService: VpnService?): TrojanEndpoint {
        val v2ray = profile.v2rayConfig
        val inject = profile.injectConfig
        val useTls = !v2ray.security.equals("none", ignoreCase = true)
        val useWs = !v2ray.transportNetwork.equals("TCP", ignoreCase = true)
        var lastError: Throwable? = null

        if (inject.enabled && inject.injectMode == InjectMode.PROXY_PAYLOAD && inject.proxyHost.isNotBlank()) {
            val proxyHost = inject.proxyHost.trim()
            val proxyLabel = if (profile.isLocked) "Locked Proxy" else "$proxyHost:${inject.proxyPort}"
            VpnLogManager.info("PROXY", "Resolving proxy host: $proxyLabel")
            val proxyAddresses = InetAddress.getAllByName(proxyHost)
                .sortedBy { if (it is Inet4Address) 0 else 1 }
            val effectiveSni = profile.effectiveSni()
            val targetHost = v2ray.host.trim().ifBlank { v2ray.wsHeaderHost.trim() }
            val placeholderAddress = runCatching { InetAddress.getByName(targetHost) }.getOrNull()

            for (resolvedProxy in proxyAddresses) {
                try {
                    val startNs = SystemClock.elapsedRealtimeNanos()
                    val serverAddr = placeholderAddress ?: resolvedProxy
                    val probe = TrojanWebSocketClient.connect(
                        vpnService = vpnService,
                        resolvedAddress = serverAddr,
                        port = v2ray.port,
                        sniHost = effectiveSni,
                        wsPath = v2ray.wsPath,
                        wsHostHeader = v2ray.wsHeaderHost.trim(),
                        connectTimeoutMs = 6_000,
                        readTimeoutMs = 6_000,
                        useTls = useTls,
                        useWebSocket = useWs,
                        injectConfig = inject,
                        resolvedProxyAddress = resolvedProxy,
                        targetHost = targetHost
                    )
                    val rttMs = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    probe.close()
                    val endpointLabel = if (profile.isLocked) {
                        "Locked Proxy"
                    } else {
                        "${resolvedProxy.hostAddress}:${inject.proxyPort}"
                    }
                    VpnLogManager.success(
                        "PROBE",
                        "Proxy endpoint reachable: $endpointLabel (${profile.protocol.label}/${v2ray.transportNetwork}, ${rttMs} ms)"
                    )
                    return TrojanEndpoint(
                        resolvedAddress = serverAddr,
                        sni = effectiveSni,
                        wsHost = v2ray.wsHeaderHost.trim(),
                        resolvedProxyAddress = resolvedProxy
                    )
                } catch (t: Throwable) {
                    val endpointLabel = if (profile.isLocked) "Locked Proxy" else "${resolvedProxy.hostAddress}:${inject.proxyPort}"
                    VpnLogManager.warn("PROBE", "Proxy candidate $endpointLabel failed: ${t.message ?: t.javaClass.simpleName}")
                    lastError = t
                }
            }
            throw (lastError ?: IllegalStateException("Unable to reach proxy endpoint"))
        }

        val candidates = buildCandidates(profile)
        for ((host, sni, wsHost) in candidates) {
            if (host.isEmpty()) continue
            try {
                val hostLabel = if (profile.isLocked) "Locked Server" else host
                VpnLogManager.info("DNS", "Resolving server host: $hostLabel")
                val addresses = InetAddress.getAllByName(host)
                    .sortedBy { if (it is Inet4Address) 0 else 1 }
                for (resolved in addresses) {
                    try {
                        val startNs = SystemClock.elapsedRealtimeNanos()
                        val probe = TrojanWebSocketClient.connect(
                            vpnService = vpnService,
                            resolvedAddress = resolved,
                            port = v2ray.port,
                            sniHost = sni,
                            wsPath = v2ray.wsPath,
                            wsHostHeader = wsHost,
                            connectTimeoutMs = 6_000,
                            readTimeoutMs = 6_000,
                            useTls = useTls,
                            useWebSocket = useWs,
                            injectConfig = inject,
                            resolvedProxyAddress = null,
                            targetHost = host
                        )
                        val rttMs = ((SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        probe.close()
                        val endpointLabel = if (profile.isLocked) {
                            "Locked Server"
                        } else {
                            "${resolved.hostAddress}:${v2ray.port}"
                        }
                        VpnLogManager.success(
                            "PROBE",
                            "Endpoint reachable: $endpointLabel (${profile.protocol.label}/${v2ray.transportNetwork}, ${rttMs} ms)"
                        )
                        return TrojanEndpoint(
                            resolvedAddress = resolved,
                            sni = sni,
                            wsHost = wsHost,
                            resolvedProxyAddress = null
                        )
                    } catch (t: Throwable) {
                        val endpointLabel = if (profile.isLocked) {
                            "Locked Server"
                        } else {
                            "${resolved.hostAddress}:${v2ray.port}"
                        }
                        VpnLogManager.warn("PROBE", "Candidate $endpointLabel failed: ${t.message ?: t.javaClass.simpleName}")
                        lastError = t
                    }
                }
            } catch (t: Throwable) {
                val hostLabel = if (profile.isLocked) "Locked Server" else host
                VpnLogManager.warn("DNS", "Failed resolving $hostLabel: ${t.message ?: t.javaClass.simpleName}")
                lastError = t
            }
        }
        throw (lastError ?: IllegalStateException("Unable to reach server endpoint"))
    }
}

private class IpKey(private val bytes: ByteArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is IpKey) return false
        return bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = bytes.contentHashCode()
}

private data class SessionKey(
    val protocol: Int,
    val srcIp: IpKey,
    val srcPort: Int,
    val dstIp: IpKey,
    val dstPort: Int
)

private class DnsQuestionKey(private val questionBytes: ByteArray) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DnsQuestionKey) return false
        return questionBytes.contentEquals(other.questionBytes)
    }

    override fun hashCode(): Int = questionBytes.contentHashCode()
}

private data class CachedDnsEntry(
    val responseBytes: ByteArray,
    val expiresAtMs: Long
)

private data class SentTcpSegment(
    val seqStart: Long,
    val seqEnd: Long,
    val payload: ByteArray,
    var sentAtMs: Long,
    var retries: Int = 0
)

class TunPacketEngine(
    private val vpnService: VpnService,
    private val tunFd: ParcelFileDescriptor,
    private val profile: TunnelProfile,
    initialEndpoint: TrojanEndpoint,
    private val scope: CoroutineScope,
    private val onTrafficUpdate: (txBytes: Long, rxBytes: Long) -> Unit,
    private val onEngineStopped: (Throwable?) -> Unit
) {
    private val passwordHashHex = TrojanProtocol.sha224Hex(profile.v2rayConfig.uuid)
    private val tunInput = FileInputStream(tunFd.fileDescriptor)
    private val tunOutput = FileOutputStream(tunFd.fileDescriptor)
    private val tunWriteLock = Any()

    // Dedicated executors prevent blocking TCP/UDP WebSockets from ever starving the TUN reader, DNS, or reaper
    private val controlExecutor = Executors.newFixedThreadPool(6)
    private val controlDispatcher = controlExecutor.asCoroutineDispatcher()
    private val sessionExecutor = Executors.newCachedThreadPool()
    private val sessionDispatcher = sessionExecutor.asCoroutineDispatcher()

    @Volatile
    private var activeEndpoint: TrojanEndpoint = initialEndpoint
    private val consecutiveConnectFailures = AtomicInteger(0)
    private val refreshingEndpoint = AtomicBoolean(false)
    @Volatile
    private var lastRefreshAttemptMs: Long = 0L

    private val tcpSessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val dnsCache = ConcurrentHashMap<DnsQuestionKey, CachedDnsEntry>()
    private val inFlightDns = ConcurrentHashMap<DnsQuestionKey, CompletableDeferred<ByteArray?>>()
    private val totalTx = AtomicLong(0L)
    private val totalRx = AtomicLong(0L)
    private val stopped = AtomicBoolean(false)

    private var readerJob: Job? = null
    private var reaperJob: Job? = null
    private var retransmitJob: Job? = null

    private companion object {
        // TUN MTU is 1500 (set in MoonVpnService) -> 1460 bytes of TCP payload per IPv4 packet
        const val TCP_MSS = 1460

        // We advertise a 65535 raw window with this shift (when the client supports scaling): 65535 << 3 ~= 512 KB
        const val OUR_WINDOW_SHIFT = 3

        // Never let a client-advertised window make us queue more than this in flight
        const val MAX_SEND_WINDOW = 2L * 1024L * 1024L

        // Give up on a flow whose client keeps its receive window closed for this long
        const val ZERO_WINDOW_GIVE_UP_MS = 120_000L
    }

    fun start() {
        readerJob = scope.launch(controlDispatcher) {
            var stopCause: Throwable? = null
            val buffer = ByteArray(32767)
            try {
                while (isActive && !stopped.get()) {
                    val len = tunInput.read(buffer)
                    if (len < 0) break
                    if (len < 20) continue

                    // Isolate packet handling so one malformed packet can never crash the VPN tunnel
                    runCatching {
                        val version = (buffer[0].toInt() ushr 4) and 0x0F
                        when (version) {
                            4 -> handleIpv4Packet(buffer, len)
                            6 -> if (len >= 40) handleIpv6Packet(buffer, len)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!stopped.get()) {
                    stopCause = t
                }
            } finally {
                stopInternal()
                onEngineStopped(stopCause)
            }
        }

        reaperJob = scope.launch(controlDispatcher) {
            while (isActive && !stopped.get()) {
                delay(10_000)
                val now = System.currentTimeMillis()
                udpSessions.entries.removeIf { (_, session) ->
                    val expired = session.isClosed() || (now - session.lastActivityMs > 30_000L)
                    if (expired) session.close()
                    expired
                }
                tcpSessions.entries.removeIf { (_, session) ->
                    val expired = session.isClosed() || (now - session.lastActivityMs > 90_000L)
                    if (expired) session.close()
                    expired
                }
                dnsCache.entries.removeIf { (_, entry) -> now > entry.expiresAtMs }
                onTrafficUpdate(totalTx.get(), totalRx.get())
            }
        }

        // Fast ticker: retransmits lost tail segments (RTO) and keeps pre-warmed tunnel transports fresh
        retransmitJob = scope.launch(controlDispatcher) {
            var tick = 0
            while (isActive && !stopped.get()) {
                delay(100)
                val now = System.currentTimeMillis()
                for (session in tcpSessions.values) {
                    session.checkRetransmit(now)
                }
                tick++
                if (tick % 10 == 0) {
                    runCatching { TransportPool.maintain() }
                }
            }
        }
    }

    fun refreshEndpointAsync(force: Boolean = false) {
        if (stopped.get()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAttemptMs < 3_000L) return
        if (!refreshingEndpoint.compareAndSet(false, true)) return

        scope.launch(controlDispatcher) {
            try {
                lastRefreshAttemptMs = System.currentTimeMillis()
                val updated = TrojanEndpointResolver.probeFirstWorking(profile, vpnService)
                activeEndpoint = updated
                consecutiveConnectFailures.set(0)
                DohOverTrojanClient.clearPool()
                TransportPool.clear()
            } catch (_: Throwable) {
                // Keep existing endpoint if network is temporarily offline; next trigger will retry
            } finally {
                refreshingEndpoint.set(false)
            }
        }
    }

    private fun openTrojanClient(
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 90_000
    ): TrojanWebSocketClient {
        val endpoint = activeEndpoint
        val useTls = !profile.v2rayConfig.security.equals("none", ignoreCase = true)
        val useWs = !profile.v2rayConfig.transportNetwork.equals("TCP", ignoreCase = true)
        return try {
            val client = TrojanWebSocketClient.connect(
                vpnService = vpnService,
                resolvedAddress = endpoint.resolvedAddress,
                port = profile.v2rayConfig.port,
                sniHost = endpoint.sni,
                wsPath = profile.v2rayConfig.wsPath,
                wsHostHeader = endpoint.wsHost,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                useTls = useTls,
                useWebSocket = useWs,
                injectConfig = profile.injectConfig,
                resolvedProxyAddress = endpoint.resolvedProxyAddress,
                targetHost = profile.v2rayConfig.host
            )
            consecutiveConnectFailures.set(0)
            client
        } catch (t: Throwable) {
            if (consecutiveConnectFailures.incrementAndGet() >= 3) {
                VpnLogManager.warn("ENGINE", "3 consecutive tunnel failures; refreshing endpoint")
                refreshEndpointAsync(force = false)
            }
            throw t
        }
    }

    private fun openProtocolTcpStream(
        dstAddress: ByteArray,
        dstPort: Int,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 90_000
    ): TunnelStreamClient {
        val endpoint = activeEndpoint
        return try {
            val stream = ProtocolStreamFactory.openTcpStream(
                vpnService = vpnService,
                resolvedAddress = endpoint.resolvedAddress,
                profile = profile,
                effectiveSni = endpoint.sni,
                effectiveWsHost = endpoint.wsHost,
                passwordHashHex = passwordHashHex,
                dstAddress = dstAddress,
                dstPort = dstPort,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                resolvedProxyAddress = endpoint.resolvedProxyAddress
            )
            consecutiveConnectFailures.set(0)
            stream
        } catch (t: Throwable) {
            if (consecutiveConnectFailures.incrementAndGet() >= 3) {
                VpnLogManager.warn("ENGINE", "3 consecutive stream failures; refreshing endpoint")
                refreshEndpointAsync(force = false)
            }
            throw t
        }
    }

    private fun handleIpv4Packet(buffer: ByteArray, len: Int) {
        val ihl = (buffer[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl) return

        val totalLen = IpPacketUtils.readU16(buffer, 2).coerceAtMost(len)
        val protocol = buffer[9].toInt() and 0xFF
        val srcIp = buffer.copyOfRange(12, 16)
        val dstIp = buffer.copyOfRange(16, 20)

        when (protocol) {
            IpPacketUtils.PROTO_TCP -> {
                if (totalLen >= ihl + 20) {
                    handleTcpPacket(buffer, ihl, totalLen, srcIp, dstIp)
                }
            }
            IpPacketUtils.PROTO_UDP -> {
                if (totalLen >= ihl + 8) {
                    handleUdpPacket(buffer, ihl, totalLen, srcIp, dstIp)
                }
            }
        }
    }

    private fun handleIpv6Packet(buffer: ByteArray, len: Int) {
        val payloadLen = IpPacketUtils.readU16(buffer, 4)
        val totalLen = (40 + payloadLen).coerceAtMost(len)
        val nextHeader = buffer[6].toInt() and 0xFF
        val srcIp = buffer.copyOfRange(8, 24)
        val dstIp = buffer.copyOfRange(24, 40)

        when (nextHeader) {
            IpPacketUtils.PROTO_TCP -> {
                if (totalLen >= 40 + 20) {
                    val srcPort = IpPacketUtils.readU16(buffer, 40)
                    val dstPort = IpPacketUtils.readU16(buffer, 42)
                    val seqNum = IpPacketUtils.readU32(buffer, 44)
                    val ackNum = IpPacketUtils.readU32(buffer, 48)
                    val tcpHeaderLen = ((buffer[52].toInt() ushr 4) and 0x0F) * 4
                    val flags = buffer[53].toInt() and 0x3F
                    if ((flags and IpPacketUtils.TCP_RST) != 0) return

                    val tcpPayloadLen = (totalLen - 40 - tcpHeaderLen).coerceAtLeast(0)
                    val isSyn = (flags and IpPacketUtils.TCP_SYN) != 0
                    val isFin = (flags and IpPacketUtils.TCP_FIN) != 0
                    val hasAck = (flags and IpPacketUtils.TCP_ACK) != 0
                    val rstPacket = if (hasAck) {
                        IpPacketUtils.buildIpv6TcpPacket(
                            srcIp = dstIp,
                            srcPort = dstPort,
                            dstIp = srcIp,
                            dstPort = srcPort,
                            seqNum = ackNum,
                            ackNum = 0L,
                            flags = IpPacketUtils.TCP_RST
                        )
                    } else {
                        val rstAck = (seqNum + tcpPayloadLen.toLong() + (if (isSyn) 1L else 0L) + (if (isFin) 1L else 0L)) and 0xFFFFFFFFL
                        IpPacketUtils.buildIpv6TcpPacket(
                            srcIp = dstIp,
                            srcPort = dstPort,
                            dstIp = srcIp,
                            dstPort = srcPort,
                            seqNum = 0L,
                            ackNum = rstAck,
                            flags = IpPacketUtils.TCP_RST or IpPacketUtils.TCP_ACK
                        )
                    }
                    writeTunPacket(rstPacket)
                }
            }
            IpPacketUtils.PROTO_UDP -> {
                if (totalLen >= 40 + 8) {
                    val dstPort = IpPacketUtils.readU16(buffer, 42)
                    if (dstPort == 53) {
                        handleUdpPacket(buffer, 40, totalLen, srcIp, dstIp)
                    }
                }
            }
        }
    }

    fun stop() {
        stopInternal()
        readerJob?.cancel()
        reaperJob?.cancel()
        retransmitJob?.cancel()
    }

    private fun stopInternal() {
        if (!stopped.compareAndSet(false, true)) return
        tcpSessions.values.forEach { it.close() }
        tcpSessions.clear()
        udpSessions.values.forEach { it.close() }
        udpSessions.clear()
        dnsCache.clear()
        inFlightDns.values.forEach { it.complete(null) }
        inFlightDns.clear()
        DohOverTrojanClient.clearPool()
        TransportPool.clear()
        runCatching { tunFd.close() }
        runCatching { controlExecutor.shutdownNow() }
        runCatching { sessionExecutor.shutdownNow() }
    }

    private fun writeTunPacket(packet: ByteArray) {
        if (stopped.get()) return
        synchronized(tunWriteLock) {
            if (!stopped.get()) {
                runCatching { tunOutput.write(packet) }
            }
        }
    }

    private fun buildTcpPacket(
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        mss: Int? = null,
        payload: ByteArray = ByteArray(0),
        payloadOffset: Int = 0,
        payloadLength: Int = payload.size,
        windowScale: Int? = null
    ): ByteArray {
        return if (srcIp.size == 16) {
            IpPacketUtils.buildIpv6TcpPacket(
                srcIp = srcIp,
                srcPort = srcPort,
                dstIp = dstIp,
                dstPort = dstPort,
                seqNum = seqNum,
                ackNum = ackNum,
                flags = flags,
                mss = mss,
                payload = payload,
                payloadOffset = payloadOffset,
                payloadLength = payloadLength
            )
        } else {
            IpPacketUtils.buildIpv4TcpPacket(
                srcIp = srcIp,
                srcPort = srcPort,
                dstIp = dstIp,
                dstPort = dstPort,
                seqNum = seqNum,
                ackNum = ackNum,
                flags = flags,
                mss = mss,
                payload = payload,
                payloadOffset = payloadOffset,
                payloadLength = payloadLength,
                windowScale = windowScale
            )
        }
    }

    private fun buildUdpPacket(
        srcIp: ByteArray,
        srcPort: Int,
        dstIp: ByteArray,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        return if (srcIp.size == 16) {
            IpPacketUtils.buildIpv6UdpPacket(
                srcIp = srcIp,
                srcPort = srcPort,
                dstIp = dstIp,
                dstPort = dstPort,
                payload = payload
            )
        } else {
            IpPacketUtils.buildIpv4UdpPacket(
                srcIp = srcIp,
                srcPort = srcPort,
                dstIp = dstIp,
                dstPort = dstPort,
                payload = payload
            )
        }
    }

    private fun recordTx(bytes: Int) {
        if (bytes > 0) {
            totalTx.addAndGet(bytes.toLong())
        }
    }

    private fun recordRx(bytes: Int) {
        if (bytes > 0) {
            totalRx.addAndGet(bytes.toLong())
        }
    }

    private fun handleTcpPacket(
        packet: ByteArray,
        ipHeaderLen: Int,
        totalLen: Int,
        srcIp: ByteArray,
        dstIp: ByteArray
    ) {
        val srcPort = IpPacketUtils.readU16(packet, ipHeaderLen)
        val dstPort = IpPacketUtils.readU16(packet, ipHeaderLen + 2)
        val seqNum = IpPacketUtils.readU32(packet, ipHeaderLen + 4)
        val ackNum = IpPacketUtils.readU32(packet, ipHeaderLen + 8)
        val tcpHeaderLen = ((packet[ipHeaderLen + 12].toInt() ushr 4) and 0x0F) * 4
        if (tcpHeaderLen < 20 || ipHeaderLen + tcpHeaderLen > totalLen) return

        val flags = packet[ipHeaderLen + 13].toInt() and 0x3F
        val rawWindow = IpPacketUtils.readU16(packet, ipHeaderLen + 14)
        val payloadOffset = ipHeaderLen + tcpHeaderLen
        val payloadLen = totalLen - payloadOffset

        val key = SessionKey(
            protocol = IpPacketUtils.PROTO_TCP,
            srcIp = IpKey(srcIp),
            srcPort = srcPort,
            dstIp = IpKey(dstIp),
            dstPort = dstPort
        )

        val isSyn = (flags and IpPacketUtils.TCP_SYN) != 0 && (flags and IpPacketUtils.TCP_ACK) == 0
        val isRst = (flags and IpPacketUtils.TCP_RST) != 0
        val isFin = (flags and IpPacketUtils.TCP_FIN) != 0

        if (isRst) {
            tcpSessions.remove(key)?.close()
            return
        }

        if (isSyn) {
            if (tcpSessions.containsKey(key)) return
            // Window scaling is only active if BOTH sides announce it, so we must echo the option in our SYN-ACK
            val announcedShift = IpPacketUtils.parseTcpWindowScaleOrNull(packet, ipHeaderLen, tcpHeaderLen)
            val windowShift = announcedShift ?: 0
            val session = TcpSession(
                key = key,
                clientIp = srcIp,
                clientPort = srcPort,
                remoteIp = dstIp,
                remotePort = dstPort,
                initialClientSeq = (seqNum + 1L) and 0xFFFFFFFFL,
                clientWindowShift = windowShift,
                clientSupportsWindowScale = announcedShift != null,
                initialWindow = rawWindow
            )
            if (tcpSessions.putIfAbsent(key, session) == null) {
                session.startConnect()
            }
            return
        }

        val session = tcpSessions[key] ?: run {
            val rst = buildTcpPacket(
                srcIp = dstIp,
                srcPort = dstPort,
                dstIp = srcIp,
                dstPort = srcPort,
                seqNum = if ((flags and IpPacketUtils.TCP_ACK) != 0) ackNum else 0L,
                ackNum = if ((flags and IpPacketUtils.TCP_ACK) != 0) 0L else ((seqNum + payloadLen.toLong() + if (isFin) 1L else 0L) and 0xFFFFFFFFL),
                flags = if ((flags and IpPacketUtils.TCP_ACK) != 0) IpPacketUtils.TCP_RST else (IpPacketUtils.TCP_RST or IpPacketUtils.TCP_ACK)
            )
            writeTunPacket(rst)
            return
        }

        session.onClientSegment(
            seqNum = seqNum,
            ackNum = ackNum,
            flags = flags,
            rawWindow = rawWindow,
            payload = if (payloadLen > 0) packet.copyOfRange(payloadOffset, totalLen) else ByteArray(0)
        )
    }

    private fun handleUdpPacket(
        packet: ByteArray,
        ipHeaderLen: Int,
        totalLen: Int,
        srcIp: ByteArray,
        dstIp: ByteArray
    ) {
        val srcPort = IpPacketUtils.readU16(packet, ipHeaderLen)
        val dstPort = IpPacketUtils.readU16(packet, ipHeaderLen + 2)
        val udpLen = IpPacketUtils.readU16(packet, ipHeaderLen + 4)
        val payloadOffset = ipHeaderLen + 8
        val payloadLen = (udpLen - 8).coerceAtMost(totalLen - payloadOffset)
        if (payloadLen <= 0) return

        val payload = packet.copyOfRange(payloadOffset, payloadOffset + payloadLen)
        if (dstPort == 53) {
            handleDnsQuery(
                clientIp = srcIp,
                clientPort = srcPort,
                dnsServerIp = dstIp,
                dnsQueryPayload = payload
            )
            return
        }

        // Reject QUIC (UDP 443 / 80) immediately with ICMP "port unreachable" so Facebook / Instagram / Chrome
        // fall back to TCP right away instead of waiting for QUIC timeouts (tunnelling QUIC over a WebSocket
        // is slow and causes stalls and glitchy video).
        if (dstPort == 443 || dstPort == 80) {
            if (srcIp.size == 4) {
                IpPacketUtils.buildIpv4IcmpPortUnreachable(packet, ipHeaderLen)?.let { writeTunPacket(it) }
            }
            return
        }

        if (udpSessions.size >= 64) {
            val oldest = udpSessions.entries.minByOrNull { it.value.lastActivityMs }
            if (oldest != null) {
                udpSessions.remove(oldest.key)?.close()
            }
        }

        val key = SessionKey(
            protocol = IpPacketUtils.PROTO_UDP,
            srcIp = IpKey(srcIp),
            srcPort = srcPort,
            dstIp = IpKey(dstIp),
            dstPort = dstPort
        )

        val session = udpSessions.computeIfAbsent(key) {
            UdpSession(
                key = key,
                clientIp = srcIp,
                clientPort = srcPort,
                remoteIp = dstIp,
                remotePort = dstPort
            ).also { it.start() }
        }
        session.enqueue(payload)
    }

    private fun handleDnsQuery(
        clientIp: ByteArray,
        clientPort: Int,
        dnsServerIp: ByteArray,
        dnsQueryPayload: ByteArray
    ) {
        val questionInfo = IpPacketUtils.parseDnsQuestion(dnsQueryPayload)
        if (questionInfo != null &&
            (questionInfo.qType == IpPacketUtils.DNS_TYPE_AAAA ||
                questionInfo.qType == IpPacketUtils.DNS_TYPE_HTTPS ||
                questionInfo.qType == IpPacketUtils.DNS_TYPE_SVCB)
        ) {
            val emptyReply = IpPacketUtils.buildEmptyNoErrorDnsResponse(dnsQueryPayload)
            if (emptyReply != null) {
                writeTunPacket(
                    buildUdpPacket(
                        srcIp = dnsServerIp,
                        srcPort = 53,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        payload = emptyReply
                    )
                )
                return
            }
        }

        val questionKey = if (dnsQueryPayload.size > 12) {
            DnsQuestionKey(dnsQueryPayload.copyOfRange(12, dnsQueryPayload.size))
        } else null

        if (questionKey != null && dnsQueryPayload.size >= 2) {
            val cached = dnsCache[questionKey]
            if (cached != null && System.currentTimeMillis() < cached.expiresAtMs && cached.responseBytes.size >= 2) {
                val reply = cached.responseBytes.copyOf()
                reply[0] = dnsQueryPayload[0]
                reply[1] = dnsQueryPayload[1]
                writeTunPacket(
                    buildUdpPacket(
                        srcIp = dnsServerIp,
                        srcPort = 53,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        payload = reply
                    )
                )
                return
            }
        }

        scope.launch(sessionDispatcher) {
            val dnsReply = if (questionKey != null) {
                val created = CompletableDeferred<ByteArray?>()
                val existing = inFlightDns.putIfAbsent(questionKey, created)
                if (existing != null) {
                    val shared = existing.await() ?: return@launch
                    if (shared.size < 2 || dnsQueryPayload.size < 2) return@launch
                    shared.copyOf().also {
                        it[0] = dnsQueryPayload[0]
                        it[1] = dnsQueryPayload[1]
                    }
                } else {
                    try {
                        val resolved = resolveDnsMultiStrategy(dnsServerIp, dnsQueryPayload)
                        if (resolved != null && resolved.size >= 12) {
                            dnsCache[questionKey] = CachedDnsEntry(
                                responseBytes = resolved,
                                expiresAtMs = System.currentTimeMillis() + 120_000L
                            )
                        }
                        created.complete(resolved)
                        resolved
                    } catch (_: Throwable) {
                        created.complete(null)
                        null
                    } finally {
                        inFlightDns.remove(questionKey, created)
                    }
                }
            } else {
                resolveDnsMultiStrategy(dnsServerIp, dnsQueryPayload)
            } ?: return@launch

            recordRx(dnsReply.size)
            writeTunPacket(
                buildUdpPacket(
                    srcIp = dnsServerIp,
                    srcPort = 53,
                    dstIp = clientIp,
                    dstPort = clientPort,
                    payload = dnsReply
                )
            )
        }
    }

    private fun resolveDnsMultiStrategy(
        dnsServerIp: ByteArray,
        dnsQueryPayload: ByteArray
    ): ByteArray? {
        recordTx(dnsQueryPayload.size)

        // Strategy 1: Pooled Keep-Alive DoH over Trojan port 443
        val endpoint = activeEndpoint
        runCatching {
            val dohReply = DohOverTrojanClient.query(
                vpnService = vpnService,
                resolvedServerAddress = endpoint.resolvedAddress,
                profile = profile,
                effectiveSni = endpoint.sni,
                effectiveWsHost = endpoint.wsHost,
                passwordHashHex = passwordHashHex,
                dnsQueryPayload = dnsQueryPayload,
                resolvedProxyAddress = endpoint.resolvedProxyAddress
            )
            if (dohReply.size >= 12) {
                consecutiveConnectFailures.set(0)
                return dohReply
            }
        }

        // Strategy 2: Trojan UDP ASSOCIATE (0x03) to 8.8.8.8:53
        val targetDnsV4 = if (dnsServerIp.size == 4) dnsServerIp else byteArrayOf(8, 8, 8, 8)
        if (profile.protocol == TunnelProtocol.TROJAN) {
            runCatching {
                val udpReply = queryDnsViaTrojanUdp(targetDnsV4, dnsQueryPayload)
                if (udpReply != null && udpReply.size >= 12) return udpReply
            }
        }

        // Strategy 3: Protocol TCP CONNECT DNS-over-TCP to 8.8.8.8:53
        runCatching {
            val tcpReply = queryDnsViaProtocolTcp(targetDnsV4, dnsQueryPayload)
            if (tcpReply != null && tcpReply.size >= 12) return tcpReply
        }

        if (consecutiveConnectFailures.incrementAndGet() >= 3) {
            refreshEndpointAsync(force = false)
        }
        return null
    }

    private fun queryDnsViaTrojanUdp(dnsIpV4: ByteArray, dnsQueryPayload: ByteArray): ByteArray? {
        val client = openTrojanClient(connectTimeoutMs = 5_000, readTimeoutMs = 6_000)
        try {
            val trojanHeader = TrojanProtocol.buildRequestHeader(
                passwordHashHex = passwordHashHex,
                command = TrojanProtocol.CMD_UDP_ASSOCIATE,
                dstAddress = dnsIpV4,
                dstPort = 53
            )
            client.sendBinary(trojanHeader)
            val udpFrame = TrojanProtocol.buildUdpPacketFrame(
                dstAddress = dnsIpV4,
                dstPort = 53,
                payload = dnsQueryPayload
            )
            client.sendBinary(udpFrame)

            val parser = TrojanUdpFrameParser()
            while (!stopped.get()) {
                val chunk = client.readBinary() ?: break
                if (chunk.isEmpty()) continue
                val datagrams = parser.appendAndParse(chunk)
                if (datagrams.isNotEmpty()) {
                    return datagrams.first().payload
                }
            }
            return null
        } finally {
            client.close()
        }
    }

    private fun queryDnsViaProtocolTcp(dnsIpV4: ByteArray, dnsQueryPayload: ByteArray): ByteArray? {
        val client = openProtocolTcpStream(
            dstAddress = dnsIpV4,
            dstPort = 53,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 6_000
        )
        try {
            val tcpFramedQuery = ByteArray(2 + dnsQueryPayload.size)
            IpPacketUtils.writeU16(tcpFramedQuery, 0, dnsQueryPayload.size)
            System.arraycopy(dnsQueryPayload, 0, tcpFramedQuery, 2, dnsQueryPayload.size)
            client.sendBinary(tcpFramedQuery)

            val responseBuf = ByteArrayOutputStream()
            var expectedLen = -1
            while (!stopped.get()) {
                val chunk = client.readBinary() ?: break
                if (chunk.isEmpty()) continue
                responseBuf.write(chunk)
                val bytes = responseBuf.toByteArray()
                if (expectedLen < 0 && bytes.size >= 2) {
                    expectedLen = IpPacketUtils.readU16(bytes, 0)
                }
                if (expectedLen >= 0 && bytes.size >= 2 + expectedLen) {
                    return bytes.copyOfRange(2, 2 + expectedLen)
                }
            }
            return null
        } finally {
            client.close()
        }
    }

    private fun seqDiff(a: Long, b: Long): Long = (a - b) and 0xFFFFFFFFL

    private inner class TcpSession(
        private val key: SessionKey,
        private val clientIp: ByteArray,
        private val clientPort: Int,
        private val remoteIp: ByteArray,
        private val remotePort: Int,
        initialClientSeq: Long,
        private val clientWindowShift: Int,
        private val clientSupportsWindowScale: Boolean,
        initialWindow: Int
    ) {
        @Volatile
        var lastActivityMs: Long = System.currentTimeMillis()

        @Volatile
        private var clientSeq: Long = initialClientSeq

        private val initialServerSeq: Long = (System.nanoTime() and 0x7FFFFFFFL)

        @Volatile
        private var serverSeq: Long = initialServerSeq

        @Volatile
        private var clientAckedSeq: Long = initialServerSeq

        @Volatile
        private var clientWindowBytes: Int = initialWindow.coerceAtLeast(16_384) // SYN windows are never scaled

        @Volatile
        private var established = false

        @Volatile
        private var finSentToClient = false

        private var dupAckCount = 0
        private val outOfOrderClient = TreeMap<Long, ByteArray>()
        private val unackedSegments = ArrayDeque<SentTcpSegment>()

        private val closed = AtomicBoolean(false)
        private val outboundChannel = kotlinx.coroutines.channels.Channel<ByteArray>(capacity = 2048)
        private var wsClient: TunnelStreamClient? = null
        private val stateLock = Any()
        private val flowLock = ReentrantLock()
        private val flowCondition = flowLock.newCondition()

        fun isClosed(): Boolean = closed.get()

        fun startConnect() {
            scope.launch(sessionDispatcher) {
                try {
                    val client = openProtocolTcpStream(
                        dstAddress = remoteIp,
                        dstPort = remotePort,
                        connectTimeoutMs = 8_000,
                        readTimeoutMs = 90_000
                    )
                    if (closed.get()) {
                        client.close()
                        return@launch
                    }
                    wsClient = client

                    synchronized(stateLock) {
                        if (closed.get()) return@launch
                        val synAck = buildTcpPacket(
                            srcIp = remoteIp,
                            srcPort = remotePort,
                            dstIp = clientIp,
                            dstPort = clientPort,
                            seqNum = serverSeq,
                            ackNum = clientSeq,
                            flags = IpPacketUtils.TCP_SYN or IpPacketUtils.TCP_ACK,
                            mss = TCP_MSS,
                            windowScale = if (clientSupportsWindowScale) OUR_WINDOW_SHIFT else null
                        )
                        serverSeq = (serverSeq + 1L) and 0xFFFFFFFFL
                        clientAckedSeq = serverSeq
                        established = true
                        writeTunPacket(synAck)
                    }

                    val writerJob = scope.launch(sessionDispatcher) {
                        try {
                            for (chunk in outboundChannel) {
                                if (closed.get()) break
                                client.sendBinary(chunk)
                                recordTx(chunk.size)
                                lastActivityMs = System.currentTimeMillis()
                            }
                        } catch (_: Throwable) {
                            closeWithReset()
                        }
                    }

                    val maxSegmentPayload = TCP_MSS
                    while (!closed.get()) {
                        val incoming = client.readBinary() ?: break
                        if (incoming.isEmpty()) continue
                        lastActivityMs = System.currentTimeMillis()
                        recordRx(incoming.size)

                        var offset = 0
                        while (offset < incoming.size && !closed.get()) {
                            waitForSendWindow()
                            if (closed.get()) break

                            val chunkSize = (incoming.size - offset).coerceAtMost(maxSegmentPayload)
                            val chunkBytes = incoming.copyOfRange(offset, offset + chunkSize)
                            synchronized(stateLock) {
                                if (closed.get()) return@synchronized
                                val segStart = serverSeq
                                val segEnd = (segStart + chunkSize.toLong()) and 0xFFFFFFFFL
                                val pkt = buildTcpPacket(
                                    srcIp = remoteIp,
                                    srcPort = remotePort,
                                    dstIp = clientIp,
                                    dstPort = clientPort,
                                    seqNum = segStart,
                                    ackNum = clientSeq,
                                    flags = IpPacketUtils.TCP_PSH or IpPacketUtils.TCP_ACK,
                                    payload = chunkBytes
                                )
                                serverSeq = segEnd
                                if (unackedSegments.size < 4096) {
                                    unackedSegments.addLast(
                                        SentTcpSegment(
                                            seqStart = segStart,
                                            seqEnd = segEnd,
                                            payload = chunkBytes,
                                            sentAtMs = System.currentTimeMillis()
                                        )
                                    )
                                }
                                writeTunPacket(pkt)
                            }
                            offset += chunkSize
                        }
                    }

                    sendFinToClient()
                    writerJob.cancel()
                } catch (_: Throwable) {
                    closeWithReset()
                } finally {
                    close()
                    tcpSessions.remove(key)
                }
            }
        }

        /**
         * Blocks until the client's receive window has room. The window is the client's real, advertised
         * window (honouring window scaling and zero-window), so we never overrun the app's socket buffer
         * and never force data into a closed window.
         */
        private fun waitForSendWindow() {
            val startedMs = System.currentTimeMillis()
            var lastProbeMs = startedMs
            while (!closed.get()) {
                var canSend = true
                synchronized(stateLock) {
                    val inFlight = seqDiff(serverSeq, clientAckedSeq)
                    val limit = clientWindowBytes.toLong().coerceAtMost(MAX_SEND_WINDOW)
                    if (inFlight in limit until 0x80000000L) {
                        canSend = false
                    }
                }
                if (canSend) return

                val now = System.currentTimeMillis()
                if (now - startedMs >= ZERO_WINDOW_GIVE_UP_MS) {
                    closeWithReset()
                    return
                }
                // Window probe: a bare ACK makes the client answer with its current window
                if (now - lastProbeMs >= 500L) {
                    lastProbeMs = now
                    val probe = synchronized(stateLock) {
                        buildTcpPacket(
                            srcIp = remoteIp,
                            srcPort = remotePort,
                            dstIp = clientIp,
                            dstPort = clientPort,
                            seqNum = serverSeq,
                            ackNum = clientSeq,
                            flags = IpPacketUtils.TCP_ACK
                        )
                    }
                    writeTunPacket(probe)
                }

                flowLock.withLock {
                    runCatching { flowCondition.await(50, TimeUnit.MILLISECONDS) }
                }
            }
        }

        /** RTO-based retransmission of the oldest unacknowledged segment (covers lost tail segments). */
        fun checkRetransmit(nowMs: Long) {
            if (closed.get() || !established) return
            var pkt: ByteArray? = null
            synchronized(stateLock) {
                val oldest = unackedSegments.firstOrNull() ?: return
                val rto = (300L shl oldest.retries.coerceAtMost(4)).coerceAtMost(4_000L)
                if (nowMs - oldest.sentAtMs >= rto) {
                    oldest.sentAtMs = nowMs
                    oldest.retries++
                    pkt = buildTcpPacket(
                        srcIp = remoteIp,
                        srcPort = remotePort,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        seqNum = oldest.seqStart,
                        ackNum = clientSeq,
                        flags = IpPacketUtils.TCP_PSH or IpPacketUtils.TCP_ACK,
                        payload = oldest.payload
                    )
                }
            }
            pkt?.let { writeTunPacket(it) }
        }

        fun onClientSegment(seqNum: Long, ackNum: Long, flags: Int, rawWindow: Int, payload: ByteArray) {
            if (closed.get()) return
            lastActivityMs = System.currentTimeMillis()

            val isFin = (flags and IpPacketUtils.TCP_FIN) != 0
            val hasAck = (flags and IpPacketUtils.TCP_ACK) != 0
            var notifyWindow = false
            var fastRetransmitPkt: ByteArray? = null

            synchronized(stateLock) {
                if (!established) return

                // Use the exact advertised window (including 0): this is the app's real socket-buffer room
                val advertised = rawWindow.toLong() shl clientWindowShift
                clientWindowBytes = advertised.coerceAtMost(MAX_SEND_WINDOW).toInt()
                notifyWindow = true

                if (hasAck) {
                    val adv = seqDiff(ackNum, clientAckedSeq)
                    val maxAdv = seqDiff(serverSeq, clientAckedSeq)
                    if (maxAdv < 0x80000000L && adv in 1L..maxAdv) {
                        clientAckedSeq = ackNum
                        dupAckCount = 0
                        notifyWindow = true
                        while (unackedSegments.isNotEmpty()) {
                            val head = unackedSegments.first()
                            if (seqDiff(ackNum, head.seqEnd) < 0x80000000L) {
                                unackedSegments.removeFirst()
                            } else {
                                break
                            }
                        }
                    } else if (payload.isEmpty() && !isFin && ackNum == clientAckedSeq && maxAdv in 1L until 0x80000000L) {
                        dupAckCount++
                        if (dupAckCount == 3) {
                            val oldest = unackedSegments.firstOrNull()
                            if (oldest != null) {
                                oldest.sentAtMs = System.currentTimeMillis()
                                fastRetransmitPkt = buildTcpPacket(
                                    srcIp = remoteIp,
                                    srcPort = remotePort,
                                    dstIp = clientIp,
                                    dstPort = clientPort,
                                    seqNum = oldest.seqStart,
                                    ackNum = clientSeq,
                                    flags = IpPacketUtils.TCP_PSH or IpPacketUtils.TCP_ACK,
                                    payload = oldest.payload
                                )
                            }
                        }
                    }
                }

                var clientAdvanced = false
                if (payload.isNotEmpty()) {
                    if (seqNum == clientSeq) {
                        if (outboundChannel.trySend(payload).isSuccess) {
                            clientSeq = (clientSeq + payload.size.toLong()) and 0xFFFFFFFFL
                            clientAdvanced = true
                            // Drain any buffered out-of-order client segments that are now contiguous
                            while (outOfOrderClient.isNotEmpty()) {
                                val nextData = outOfOrderClient.remove(clientSeq) ?: break
                                if (outboundChannel.trySend(nextData).isSuccess) {
                                    clientSeq = (clientSeq + nextData.size.toLong()) and 0xFFFFFFFFL
                                } else {
                                    outOfOrderClient[clientSeq] = nextData
                                    break
                                }
                            }
                        }
                    } else {
                        val ahead = seqDiff(seqNum, clientSeq)
                        if (ahead in 1L..262_144L && outOfOrderClient.size < 16) {
                            outOfOrderClient.putIfAbsent(seqNum, payload)
                        }
                    }

                    if (!isFin) {
                        val ack = buildTcpPacket(
                            srcIp = remoteIp,
                            srcPort = remotePort,
                            dstIp = clientIp,
                            dstPort = clientPort,
                            seqNum = serverSeq,
                            ackNum = clientSeq,
                            flags = IpPacketUtils.TCP_ACK
                        )
                        writeTunPacket(ack)
                    }
                }

                if (isFin) {
                    val expectedFinSeq = if (payload.isNotEmpty() && !clientAdvanced) -1L else clientSeq
                    if (seqNum == expectedFinSeq) {
                        clientSeq = (clientSeq + 1L) and 0xFFFFFFFFL
                    }
                    val ack = buildTcpPacket(
                        srcIp = remoteIp,
                        srcPort = remotePort,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        seqNum = serverSeq,
                        ackNum = clientSeq,
                        flags = IpPacketUtils.TCP_ACK
                    )
                    writeTunPacket(ack)
                    outboundChannel.close()
                    if (finSentToClient) {
                        close()
                        tcpSessions.remove(key)
                    }
                }
            }

            fastRetransmitPkt?.let { writeTunPacket(it) }
            if (notifyWindow) {
                flowLock.withLock {
                    flowCondition.signalAll()
                }
            }
        }

        private fun sendFinToClient() {
            synchronized(stateLock) {
                if (closed.get() || !established || finSentToClient) return
                finSentToClient = true
                val finAck = buildTcpPacket(
                    srcIp = remoteIp,
                    srcPort = remotePort,
                    dstIp = clientIp,
                    dstPort = clientPort,
                    seqNum = serverSeq,
                    ackNum = clientSeq,
                    flags = IpPacketUtils.TCP_FIN or IpPacketUtils.TCP_ACK
                )
                serverSeq = (serverSeq + 1L) and 0xFFFFFFFFL
                writeTunPacket(finAck)
            }
        }

        private fun closeWithReset() {
            synchronized(stateLock) {
                if (!closed.get()) {
                    val rst = buildTcpPacket(
                        srcIp = remoteIp,
                        srcPort = remotePort,
                        dstIp = clientIp,
                        dstPort = clientPort,
                        seqNum = serverSeq,
                        ackNum = clientSeq,
                        flags = IpPacketUtils.TCP_RST or IpPacketUtils.TCP_ACK
                    )
                    writeTunPacket(rst)
                }
            }
            close()
            tcpSessions.remove(key)
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            outboundChannel.close()
            wsClient?.close()
            flowLock.withLock {
                flowCondition.signalAll()
            }
        }
    }

    private inner class UdpSession(
        private val key: SessionKey,
        private val clientIp: ByteArray,
        private val clientPort: Int,
        private val remoteIp: ByteArray,
        private val remotePort: Int
    ) {
        @Volatile
        var lastActivityMs: Long = System.currentTimeMillis()

        private val closed = AtomicBoolean(false)
        private val outboundChannel = kotlinx.coroutines.channels.Channel<ByteArray>(capacity = 64)
        private var wsClient: TrojanWebSocketClient? = null

        fun isClosed(): Boolean = closed.get()

        fun enqueue(payload: ByteArray) {
            if (closed.get()) return
            lastActivityMs = System.currentTimeMillis()
            outboundChannel.trySend(payload)
        }

        fun start() {
            scope.launch(sessionDispatcher) {
                try {
                    val client = openTrojanClient(connectTimeoutMs = 6_000, readTimeoutMs = 35_000)
                    if (closed.get()) {
                        client.close()
                        return@launch
                    }
                    wsClient = client

                    val trojanUdpHeader = TrojanProtocol.buildRequestHeader(
                        passwordHashHex = passwordHashHex,
                        command = TrojanProtocol.CMD_UDP_ASSOCIATE,
                        dstAddress = remoteIp,
                        dstPort = remotePort
                    )
                    client.sendBinary(trojanUdpHeader)

                    val writerJob = scope.launch(sessionDispatcher) {
                        try {
                            for (payload in outboundChannel) {
                                if (closed.get()) break
                                val frame = TrojanProtocol.buildUdpPacketFrame(
                                    dstAddress = remoteIp,
                                    dstPort = remotePort,
                                    payload = payload
                                )
                                client.sendBinary(frame)
                                recordTx(payload.size)
                                lastActivityMs = System.currentTimeMillis()
                            }
                        } catch (_: Throwable) {
                            close()
                        }
                    }

                    val parser = TrojanUdpFrameParser()
                    while (!closed.get()) {
                        val incoming = client.readBinary() ?: break
                        if (incoming.isEmpty()) continue
                        lastActivityMs = System.currentTimeMillis()
                        val datagrams = parser.appendAndParse(incoming)
                        for (datagram in datagrams) {
                            val srcAddr = if (datagram.address.size == clientIp.size) datagram.address else remoteIp
                            val srcPort = datagram.port
                            recordRx(datagram.payload.size)
                            writeTunPacket(
                                buildUdpPacket(
                                    srcIp = srcAddr,
                                    srcPort = srcPort,
                                    dstIp = clientIp,
                                    dstPort = clientPort,
                                    payload = datagram.payload
                                )
                            )
                        }
                    }

                    writerJob.cancel()
                } catch (_: Throwable) {
                    // Closed or handshake failed
                } finally {
                    close()
                    udpSessions.remove(key)
                }
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            outboundChannel.close()
            wsClient?.close()
        }
    }
}

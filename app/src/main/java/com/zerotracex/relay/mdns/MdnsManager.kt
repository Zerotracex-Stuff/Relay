package com.zerotracex.relay.mdns

import android.content.Context
import android.net.wifi.WifiManager
import com.zerotracex.relay.net.HostnameRules
import com.zerotracex.relay.service.WlanBinding
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight mDNS responder that publishes one or more `.local` hostnames
 * (A records) plus an `_http._tcp` service for each, all pointing at the
 * phone's current WLAN/hotspot address. It never silently renames a site:
 * when another device already owns a name it reports the conflict through
 * [onConflict] so the app can move the site to the next free numbered name.
 */
class MdnsManager(
    context: Context,
    private val binding: WlanBinding,
    private val initialSites: List<Advertised>,
    private val initialPort: Int,
    private val onConflict: (siteId: String, hostname: String) -> Unit,
) {
    data class Advertised(val siteId: String, val hostname: String)

    private enum class State { PROBING, ACTIVE, CONFLICTED }

    private class Entry(
        val siteId: String,
        val hostname: String,
        val label: String,
        var state: State = State.PROBING,
        var lastAnnounced: Long = 0L,
    )

    val bindingKey: String = "${binding.networkInterface.name}|${binding.ip}"
    val isActive: Boolean get() = running.get()

    private val appContext = context.applicationContext
    private val localIp: ByteArray = binding.address.address
    private val running = AtomicBoolean(false)
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "relay-mdns").apply { isDaemon = true }
    }
    private val entries = LinkedHashMap<String, Entry>()
    private val conflicted = ConcurrentHashMap.newKeySet<String>()
    private val notified = HashSet<String>()
    private var port: Int = initialPort
    private var socket: MulticastSocket? = null
    private var receiveThread: Thread? = null
    private var refreshTask: ScheduledFuture<*>? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            acquireMulticastLock()
            val sock = openSocket()
            socket = sock
            startReceiver(sock)
            refreshTask = worker.scheduleWithFixedDelay({ refresh() }, REFRESH_TICK_MS, REFRESH_TICK_MS, TimeUnit.MILLISECONDS)
            val firstSites = initialSites.toList()
            worker.execute { sync(firstSites, initialPort) }
            true
        } catch (_: Exception) {
            running.set(false)
            runCatching { socket?.close() }
            socket = null
            releaseMulticastLock()
            worker.shutdownNow()
            false
        }
    }

    fun updateSites(sites: List<Advertised>, newPort: Int) {
        if (!running.get()) return
        val snapshot = sites.toList()
        worker.execute { sync(snapshot, newPort) }
    }

    /** Labels that another device on this network already claimed during this run. */
    fun conflictedLabels(): Set<String> = conflicted.toSet()

    fun stop() {
        if (!running.getAndSet(false)) return
        refreshTask?.cancel(false)
        refreshTask = null
        try {
            worker.submit {
                entries.values.forEach { entry ->
                    if (entry.state == State.ACTIVE || entry.state == State.PROBING) sendGoodbye(entry)
                }
                entries.clear()
                runCatching { socket?.close() }
                socket = null
            }.get(700, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            runCatching { socket?.close() }
            socket = null
        }
        releaseMulticastLock()
        worker.shutdownNow()
    }

    private fun openSocket(): MulticastSocket {
        val sock = MulticastSocket(null as InetSocketAddress?)
        sock.reuseAddress = true
        sock.bind(InetSocketAddress(MDNS_PORT))
        sock.networkInterface = binding.networkInterface
        sock.timeToLive = 255
        val group = InetAddress.getByName(GROUP_ADDRESS)
        try {
            sock.joinGroup(group)
        } catch (first: IOException) {
            // Some hotspot drivers need an explicit interface-scoped join.
            sock.joinGroup(InetSocketAddress(group, MDNS_PORT), binding.networkInterface)
        }
        return sock
    }

    private fun startReceiver(sock: MulticastSocket) {
        val thread = Thread({
            val buffer = ByteArray(MdnsProtocol.MAX_PACKET)
            while (running.get()) {
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    sock.receive(packet)
                    if (packet.length > 0) {
                        val data = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                        val from = packet.address ?: continue
                        val fromPort = packet.port
                        if (!running.get()) break
                        worker.execute { handlePacket(data, from, fromPort) }
                    }
                } catch (_: IOException) {
                    if (!running.get()) break
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "relay-mdns-rx").apply {
            isDaemon = true
            start()
        }
        receiveThread = thread
    }

    // ---- worker-thread state changes ----

    private fun sync(sites: List<Advertised>, newPort: Int) {
        if (!running.get()) return
        val portChanged = newPort != port
        port = newPort

        val wanted = LinkedHashMap<String, Advertised>()
        sites.forEach { site ->
            val host = MdnsProtocol.normalizeName(site.hostname)
            if (HostnameRules.labelFromHost(host).isNotEmpty()) wanted[site.siteId] = site.copy(hostname = host)
        }

        entries.values.toList().forEach { entry ->
            val want = wanted[entry.siteId]
            if (want == null || MdnsProtocol.normalizeName(want.hostname) != entry.hostname) {
                if (entry.state == State.ACTIVE) sendGoodbye(entry)
                entries.remove(entry.siteId)
                // Let a later re-enable report the same conflict again.
                notified.removeAll { it.startsWith("${entry.siteId}|") }
            }
        }

        wanted.forEach { (siteId, adv) ->
            val host = MdnsProtocol.normalizeName(adv.hostname)
            val label = HostnameRules.labelFromHost(host)
            if (label.isEmpty()) return@forEach
            val existing = entries[siteId]
            if (existing != null && existing.hostname == host) {
                if (existing.state == State.ACTIVE && portChanged) announce(existing)
                return@forEach
            }
            val entry = Entry(siteId, host, label)
            if (label in conflicted) {
                entry.state = State.CONFLICTED
                entries[siteId] = entry
                notifyConflict(siteId, host)
            } else {
                entries[siteId] = entry
                startProbe(entry, attempt = 1)
            }
        }
    }

    private fun startProbe(entry: Entry, attempt: Int) {
        if (!running.get() || entries[entry.siteId] !== entry) return
        entry.state = State.PROBING
        val query = MdnsProtocol.encodeQuery(
            questions = listOf(DnsQuestion(entry.hostname, DnsType.ANY, unicastResponse = true)),
            authorities = listOf(MdnsProtocol.aRecord(entry.hostname, localIp, ttl = MdnsProtocol.DEFAULT_TTL, cacheFlush = true)),
        )
        sendMulticast(query)
        if (attempt < PROBE_COUNT) {
            worker.schedule(
                { if (running.get() && entries[entry.siteId] === entry && entry.state == State.PROBING) startProbe(entry, attempt + 1) },
                PROBE_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        } else {
            worker.schedule(
                {
                    if (running.get() && entries[entry.siteId] === entry && entry.state == State.PROBING) {
                        entry.state = State.ACTIVE
                        announce(entry)
                        worker.schedule(
                            { if (running.get() && entries[entry.siteId] === entry && entry.state == State.ACTIVE) announce(entry) },
                            1_000,
                            TimeUnit.MILLISECONDS,
                        )
                    }
                },
                PROBE_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun announce(entry: Entry) {
        if (!running.get()) return
        entry.lastAnnounced = System.currentTimeMillis()
        sendMulticast(buildResponse(listOf(entry), MdnsProtocol.DEFAULT_TTL))
    }

    private fun sendGoodbye(entry: Entry) {
        if (socket == null) return
        sendMulticast(buildResponse(listOf(entry), ttl = 0L))
    }

    private fun refresh() {
        if (!running.get()) return
        val now = System.currentTimeMillis()
        val due = entries.values.filter { it.state == State.ACTIVE && now - it.lastAnnounced >= REFRESH_AFTER_MS }
        if (due.isEmpty()) return
        due.forEach { it.lastAnnounced = now }
        sendMulticast(buildResponse(due, MdnsProtocol.DEFAULT_TTL))
    }

    private fun handlePacket(data: ByteArray, from: InetAddress, fromPort: Int) {
        if (!running.get()) return
        val message = MdnsProtocol.parse(data) ?: return
        val claims = (message.answers + message.authorities + message.additionals).filter { record ->
            record.ttl > 0 && (record.type == DnsType.A || record.type == DnsType.AAAA) && record.data.isNotEmpty()
        }
        if (claims.isNotEmpty()) {
            entries.values.toList().forEach { entry ->
                val conflict = claims.any { record ->
                    record.name == entry.hostname &&
                        record.type == DnsType.A &&
                        record.data.size == 4 &&
                        !record.data.contentEquals(localIp)
                }
                if (!conflict) return@forEach
                if (entry.state == State.ACTIVE || entry.state == State.PROBING) {
                    entry.state = State.CONFLICTED
                    conflicted.add(entry.label)
                    notifyConflict(entry.siteId, entry.hostname)
                }
            }
        }
        if (message.isResponse || message.questions.isEmpty()) return

        val active = entries.values.filter { it.state == State.ACTIVE }
        if (active.isEmpty()) return

        // Someone is probing a name we already own: defend it immediately.
        val authorityNames = message.authorities.map { it.name }.toSet()
        active.filter { it.hostname in authorityNames }.forEach { announce(it) }

        val answers = ArrayList<DnsRecord>()
        message.questions.forEach { question ->
            val qname = MdnsProtocol.normalizeName(question.name)
            when {
                qname == "_services._dns-sd._udp.local" && (question.type == DnsType.PTR || question.type == DnsType.ANY) -> {
                    answers.add(MdnsProtocol.ptrRecord(qname, "_http._tcp.local"))
                }
                qname == "_http._tcp.local" && (question.type == DnsType.PTR || question.type == DnsType.ANY) -> {
                    active.forEach { entry -> answers.add(MdnsProtocol.ptrRecord(qname, instanceName(entry))) }
                }
                else -> {
                    val hostEntry = active.firstOrNull { it.hostname == qname }
                    if (hostEntry != null && (question.type == DnsType.A || question.type == DnsType.ANY)) {
                        answers.add(MdnsProtocol.aRecord(hostEntry.hostname, localIp, MdnsProtocol.DEFAULT_TTL, cacheFlush = true))
                    }
                    val serviceEntry = active.firstOrNull { instanceName(it) == qname }
                    if (serviceEntry != null) {
                        if (question.type == DnsType.SRV || question.type == DnsType.ANY) {
                            answers.add(srvRecord(serviceEntry))
                        }
                        if (question.type == DnsType.TXT || question.type == DnsType.ANY) {
                            answers.add(txtRecord(serviceEntry))
                        }
                    }
                }
            }
        }
        if (answers.isEmpty()) return

        val legacyUnicast = fromPort != MDNS_PORT
        val wantedUnicast = legacyUnicast || message.questions.any { it.unicastResponse }
        val response = MdnsProtocol.encodeResponse(
            answers = if (legacyUnicast) answers.map(MdnsProtocol::legacyRecord) else answers,
            id = if (legacyUnicast) message.id else 0,
            questions = if (legacyUnicast) {
                // Echo the question in standard DNS form, without the mDNS QU bit.
                message.questions.map { it.copy(unicastResponse = false) }
            } else {
                emptyList()
            },
        )
        if (wantedUnicast) sendUnicast(response, from, fromPort) else sendMulticast(response)
    }

    private fun notifyConflict(siteId: String, hostname: String) {
        val key = "$siteId|$hostname"
        if (notified.add(key)) {
            runCatching { onConflict(siteId, hostname) }
        }
    }

    // ---- packet builders ----

    private fun instanceName(entry: Entry): String = "${entry.label}._http._tcp.local"

    private fun buildResponse(items: Collection<Entry>, ttl: Long): ByteArray {
        val records = ArrayList<DnsRecord>()
        val alive = ttl > 0L
        if (items.isNotEmpty() && alive) {
            records.add(MdnsProtocol.ptrRecord("_services._dns-sd._udp.local", "_http._tcp.local", ttl))
        }
        items.forEach { entry ->
            val instance = instanceName(entry)
            records.add(MdnsProtocol.aRecord(entry.hostname, localIp, ttl, cacheFlush = alive))
            records.add(MdnsProtocol.ptrRecord("_http._tcp.local", instance, ttl))
            records.add(MdnsProtocol.srvRecord(instance, entry.hostname, port, ttl, cacheFlush = alive))
            records.add(MdnsProtocol.txtRecord(instance, listOf("path=/"), ttl, cacheFlush = alive))
        }
        return MdnsProtocol.encodeResponse(answers = records)
    }

    private fun srvRecord(entry: Entry): DnsRecord =
        MdnsProtocol.srvRecord(instanceName(entry), entry.hostname, port, MdnsProtocol.DEFAULT_TTL, cacheFlush = true)

    private fun txtRecord(entry: Entry): DnsRecord =
        MdnsProtocol.txtRecord(instanceName(entry), listOf("path=/"), MdnsProtocol.DEFAULT_TTL, cacheFlush = true)

    private fun sendMulticast(bytes: ByteArray) {
        val sock = socket ?: return
        runCatching {
            val packet = DatagramPacket(bytes, bytes.size, InetAddress.getByName(GROUP_ADDRESS), MDNS_PORT)
            sock.send(packet)
        }
    }

    private fun sendUnicast(bytes: ByteArray, to: InetAddress, port: Int) {
        val sock = socket ?: return
        runCatching {
            sock.send(DatagramPacket(bytes, bytes.size, to, port))
        }
    }

    private fun acquireMulticastLock() {
        runCatching {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wifi?.createMulticastLock("relay-mdns")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
    }

    private fun releaseMulticastLock() {
        runCatching { multicastLock?.release() }
        multicastLock = null
    }

    companion object {
        const val GROUP_ADDRESS = "224.0.0.251"
        const val MDNS_PORT = 5353
        private const val PROBE_COUNT = 2
        private const val PROBE_INTERVAL_MS = 250L
        private const val REFRESH_TICK_MS = 30_000L
        private const val REFRESH_AFTER_MS = 60_000L
    }
}

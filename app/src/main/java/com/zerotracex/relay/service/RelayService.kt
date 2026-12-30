package com.zerotracex.relay.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.HostedSiteInfo
import com.zerotracex.relay.data.RelayStore
import com.zerotracex.relay.data.ServerPhase
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.StartErrorKind
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.mdns.MdnsManager
import com.zerotracex.relay.net.HostnameRules
import com.zerotracex.relay.net.LocalAccess
import com.zerotracex.relay.net.UrlFormat
import com.zerotracex.relay.server.ActivityTracker
import com.zerotracex.relay.server.IdlePolicy
import com.zerotracex.relay.server.PortProbe
import com.zerotracex.relay.server.PortProbeResult
import com.zerotracex.relay.server.RelayHttpServer
import com.zerotracex.relay.server.ShareManager
import com.zerotracex.relay.server.StartErrors
import com.zerotracex.relay.share.NsdDiscovery
import com.zerotracex.relay.widget.WidgetPrefs
import com.zerotracex.relay.widget.WidgetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RelayService : Service() {
    private val exceptionHandler = CoroutineExceptionHandler { _, error ->
        val kind = if (error is CancellationException) null else StartErrors.classify(error)
        if (kind != null) {
            val message = StartErrors.message(kind, currentSettings.port)
            failStart(message, kind)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val ops = Mutex()
    private lateinit var store: RelayStore
    private lateinit var shareManager: ShareManager
    private lateinit var nsdManager: NsdManager
    private var httpServer: RelayHttpServer? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var idleJob: Job? = null
    private var wlanJob: Job? = null
    private var mdnsManager: MdnsManager? = null
    private var currentBindingKey: String? = null
    private var networkCallbackRegistered = false

    @Volatile private var foregroundActive = false
    @Volatile private var running = false
    @Volatile private var starting = false
    @Volatile private var currentSettings = AppSettings()
    @Volatile private var currentPort = RelayStore.DEFAULT_PORT
    @Volatile private var lastError: String? = null
    @Volatile private var lastErrorKind: StartErrorKind = StartErrorKind.NONE
    @Volatile private var lastStopReason: String? = null
    @Volatile private var mdnsMessage: String? = null
    private val deviceName: String by lazy {
        val cleaned = Build.MODEL.replace(Regex("[^A-Za-z0-9 _.-]"), " ").trim()
        cleaned.take(32).ifBlank { "Android device" }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleNetworkCheck()
        override fun onLost(network: Network) = scheduleNetworkCheck()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) =
            scheduleNetworkCheck()
    }

    private fun scheduleNetworkCheck() {
        if (!running) return
        scope.launch { handleNetworkChange() }
    }

    override fun onCreate() {
        super.onCreate()
        store = RelayStore(this)
        shareManager = ShareManager(applicationContext)
        nsdManager = getSystemService(Context.NSD_SERVICE) as NsdManager
        NotificationHelper.createChannels(this)
        shareManager.onApprovalRequested = { request ->
            NotificationHelper.showApproval(applicationContext, request)
            val current = RelayRuntime.snapshot.value
            RelayRuntime.publish(current.copy(pendingApprovals = shareManager.pendingApprovals.value))
        }
        shareManager.onApprovalResolved = { requestId ->
            NotificationHelper.cancelApproval(applicationContext, requestId)
            val current = RelayRuntime.snapshot.value
            RelayRuntime.publish(current.copy(pendingApprovals = shareManager.pendingApprovals.value))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null) {
            if (!running && !starting) stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_START -> startServerAction(shareSiteId = null)
            ACTION_START_SHARE -> startServerAction(shareSiteId = intent.getStringExtra(EXTRA_SITE_ID))
            ACTION_STOP -> scope.launch { ops.withLock { stopServerNow(reason = null) } }
            ACTION_REFRESH -> scope.launch { handleRefresh() }
            ACTION_STOP_SHARE -> scope.launch {
                ops.withLock { handleStopShare() }
                if (!running && !starting && !foregroundActive) stopSelf()
            }
            ACTION_ALLOW -> shareManager.respond(intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty(), true)
            ACTION_DENY -> shareManager.respond(intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty(), false)
        }
        return START_NOT_STICKY
    }

    private fun startServerAction(shareSiteId: String?) {
        if (ensureForeground()) {
            scope.launch { handleStart(shareSiteId) }
        } else {
            val message = StartErrors.message(StartErrorKind.FOREGROUND_BLOCKED, currentSettings.port)
            failStart(message, StartErrorKind.FOREGROUND_BLOCKED)
        }
    }

    private fun ensureForeground(): Boolean {
        if (foregroundActive) return true
        return try {
            val initial = RelayRuntime.snapshot.value.copy(phase = ServerPhase.Starting, port = currentSettings.port)
            val notification = NotificationHelper.buildServerNotification(applicationContext, initial)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NotificationHelper.SERVER_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NotificationHelper.SERVER_NOTIFICATION_ID, notification)
            }
            foregroundActive = true
            true
        } catch (_: Exception) {
            foregroundActive = false
            false
        }
    }

    private suspend fun handleStart(shareSiteId: String?) = ops.withLock {
        if (running) {
            if (shareSiteId != null) beginShareLocked(shareSiteId)
            return@withLock
        }
        if (starting) {
            if (shareSiteId != null) {
                var waited = 0
                while (starting && waited < 10_000) {
                    delay(100)
                    waited += 100
                }
                if (running) beginShareLocked(shareSiteId)
            }
            return@withLock
        }
        starting = true
        lastError = null
        lastErrorKind = StartErrorKind.NONE
        lastStopReason = null
        val settings = store.settings.first()
        currentSettings = settings
        currentPort = settings.port
        val hosted = settings.hostedSites
        if (hosted.isEmpty()) {
            failStart(
                StartErrors.message(StartErrorKind.NO_SITES, settings.port),
                StartErrorKind.NO_SITES,
            )
            return@withLock
        }
        when (PortProbe.check(settings.port)) {
            PortProbeResult.DENIED -> {
                failStart(
                    StartErrors.message(StartErrorKind.PORT_DENIED, settings.port),
                    StartErrorKind.PORT_DENIED,
                )
                return@withLock
            }
            PortProbeResult.IN_USE -> {
                failStart(
                    StartErrors.message(StartErrorKind.PORT_IN_USE, settings.port),
                    StartErrorKind.PORT_IN_USE,
                )
                return@withLock
            }
            PortProbeResult.AVAILABLE -> Unit
        }
        val ip = NetworkUtils.wlanIp(this)
        RelayRuntime.publish(
            ServerSnapshot(
                phase = ServerPhase.Starting,
                port = settings.port,
                hostedSites = hostedInfos(hosted, settings.port),
                wlanIp = ip,
            )
        )
        updateNotification()
        val server = RelayHttpServer(applicationContext, settings.port, hosted, deviceName, shareManager)
        try {
            server.start()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val kind = StartErrors.classify(error)
            failStart(StartErrors.message(kind, settings.port), kind)
            return@withLock
        }
        httpServer = server
        running = true
        starting = false
        lastError = null
        lastErrorKind = StartErrorKind.NONE
        ActivityTracker.reset()
        startBackgroundLoops()
        registerNetworkCallback()
        startMdns(NetworkUtils.wlanBinding(this))
        publishLive()
        updateNotification()
        syncWidget()
        if (shareSiteId != null) beginShareLocked(shareSiteId)
        Unit
    }

    private suspend fun handleRefresh() = ops.withLock {
        val settings = store.settings.first()
        val previous = currentSettings
        currentSettings = settings

        if (!running && !starting) {
            currentPort = settings.port
            lastError = null
            lastErrorKind = StartErrorKind.NONE
            lastStopReason = null
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = settings.port,
                    wlanIp = NetworkUtils.wlanIp(this),
                    hostedSites = hostedInfos(settings.hostedSites, settings.port),
                )
            )
            syncWidget()
            stopSelf()
            return@withLock
        }
        if (starting) return@withLock

        val hosted = settings.hostedSites
        val hostedChanged = hosted.map { it.id to it.hostname } !=
            previous.hostedSites.map { it.id to it.hostname }
        val portChanged = settings.port != previous.port

        if (!hostedChanged && !portChanged) {
            ActivityTracker.touch()
            syncShareWithLibrary(settings, reRegister = false)
            publishLive()
            updateNotification()
            syncWidget()
            return@withLock
        }

        // A new port is probed before tearing down the old listener so an
        // occupied or privileged port gets a clear message and never reaches Ktor.
        if (portChanged) {
            val probe = PortProbe.check(settings.port)
            if (probe != PortProbeResult.AVAILABLE) {
                val kind = if (probe == PortProbeResult.DENIED) {
                    StartErrorKind.PORT_DENIED
                } else {
                    StartErrorKind.PORT_IN_USE
                }
                lastError = StartErrors.message(kind, settings.port)
                lastErrorKind = kind
                stopServerNow(reason = null)
                return@withLock
            }
        }

        if (hosted.isEmpty()) {
            // Nothing left to host (all sites turned off or removed). Stop cleanly
            // instead of reporting a start error.
            val reason = if (settings.sites.isEmpty()) "Stopped because the last site was removed"
            else "Stopped because no sites are turned on to host"
            stopServerNow(reason = reason)
            return@withLock
        }

        // Hosted sites or hostnames changed on the same port: swap the routing
        // table in place, no listener restart and no dropped connections.
        if (!portChanged) {
            httpServer?.updateSites(hosted)
            hosted.forEach { site -> shareManager.updateSite(site) }
            syncShareWithLibrary(settings, reRegister = false)
            mdnsManager?.updateSites(advertised(hosted), currentPort)
            ActivityTracker.touch()
            publishLive()
            updateNotification()
            syncWidget()
            return@withLock
        }

        // Port changed while the server was live. Restart cleanly.
        val oldServer = httpServer
        httpServer = null
        running = false
        runCatching { oldServer?.stop() }

        currentPort = settings.port
        val server = RelayHttpServer(applicationContext, settings.port, hosted, deviceName, shareManager)
        try {
            server.start()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val kind = StartErrors.classify(error)
            failStart(StartErrors.message(kind, settings.port), kind)
            return@withLock
        }
        httpServer = server
        running = true
        starting = false
        lastError = null
        lastErrorKind = StartErrorKind.NONE
        lastStopReason = null

        mdnsManager?.updateSites(advertised(hosted), currentPort)
        syncShareWithLibrary(settings, reRegister = true)
        ActivityTracker.touch()
        startBackgroundLoops()
        publishLive()
        updateNotification()
        syncWidget()
        Unit
    }

    private fun syncShareWithLibrary(settings: AppSettings, reRegister: Boolean) {
        val share = shareManager.currentSession ?: return
        val fresh = settings.sites.firstOrNull { it.id == share.site.id && it.origin == SiteOrigin.UPLOADED }
        if (fresh == null) {
            stopShareInternal(updateUi = false)
            return
        }
        shareManager.updateSite(fresh)
        if (reRegister) {
            unregisterNsd()
            registerNsd()
        }
    }

    /** Keeps mDNS pointed at the current WLAN/Ethernet address without restarting HTTP. */
    private suspend fun handleNetworkChange() = ops.withLock {
        if (!running || starting) return@withLock
        val binding = NetworkUtils.wlanBinding(this)
        val key = binding?.let { bindingKey(it) }
        if (key == currentBindingKey) return@withLock
        currentBindingKey = key
        restartMdns(binding)
        publishLive()
        updateNotification()
        syncWidget()
    }

    private fun bindingKey(binding: WlanBinding): String =
        "${binding.networkInterface.name}|${binding.ip}"

    private fun advertised(sites: List<Site>): List<MdnsManager.Advertised> =
        sites.map { MdnsManager.Advertised(it.id, it.hostname) }

    private fun hostedInfos(sites: List<Site>, port: Int): List<HostedSiteInfo> =
        sites.map { site ->
            HostedSiteInfo(
                siteId = site.id,
                name = site.name,
                hostname = site.hostname,
                url = UrlFormat.origin(site.hostname.ifBlank { "localhost" }, port),
                localUrl = LocalAccess.url(site.hostname, port),
                origin = site.origin,
                backendStatus = site.backendStatus,
            )
        }

    /** Starts (or restarts) mDNS on the given interface, sending goodbyes for the old one first. */
    private fun startMdns(binding: WlanBinding?) {
        mdnsManager?.stop()
        mdnsManager = null
        mdnsMessage = null
        currentBindingKey = binding?.let { bindingKey(it) }
        if (binding == null) {
            mdnsMessage = "No Wi-Fi or hotspot yet, so .local names can't be announced. Use the on-phone link below."
            return
        }
        val manager = MdnsManager(
            context = applicationContext,
            binding = binding,
            initialSites = advertised(currentSettings.hostedSites),
            initialPort = currentPort,
            onConflict = { siteId, hostname -> scheduleConflict(siteId, hostname) },
        )
        if (manager.start()) {
            mdnsManager = manager
        } else {
            mdnsMessage = "Couldn't announce .local names on this network. IP addresses still work."
        }
    }

    private fun restartMdns(binding: WlanBinding?) {
        startMdns(binding)
    }

    private fun scheduleConflict(siteId: String, hostname: String) {
        scope.launch { handleHostnameConflict(siteId, hostname) }
    }

    /**
     * Another device on the LAN already answers for [hostname]. Move the site to
     * the next free numbered name. This is the only path that may rename a
     * received site, and only because two names on the network cannot coexist.
     */
    private suspend fun handleHostnameConflict(siteId: String, hostname: String) = ops.withLock {
        val before = store.settings.first()
        val site = before.sites.firstOrNull { it.id == siteId } ?: return@withLock
        val oldLabel = HostnameRules.labelFromHost(site.hostname)
        if (oldLabel.isBlank() || oldLabel != HostnameRules.labelFromHost(hostname)) {
            // A newer rename already moved this site; ignore the stale conflict.
            return@withLock
        }
        val newHostname = store.resolveHostname(siteId, oldLabel) ?: return@withLock
        val settings = store.settings.first()
        currentSettings = settings
        val hosted = settings.hostedSites
        httpServer?.updateSites(hosted)
        settings.sites.firstOrNull { it.id == siteId }?.let { shareManager.updateSite(it) }
        if (running) mdnsManager?.updateSites(advertised(hosted), currentPort)
        publishLive()
        updateNotification()
        syncWidget()
        RelayRuntime.notice("\"${site.name}\" is now at $newHostname because $hostname is already in use on this network")
        Unit
    }

    private suspend fun beginShareLocked(siteId: String) {
        val settings = store.settings.first()
        currentSettings = settings
        val site = settings.sites.firstOrNull { it.id == siteId }
        if (site == null) {
            lastError = "That site is no longer in your library"
            lastErrorKind = StartErrorKind.NONE
            publishLive()
            return
        }
        if (!site.shareable) {
            lastError = "Only sites you uploaded can be shared"
            lastErrorKind = StartErrorKind.NONE
            publishLive()
            return
        }
        unregisterNsd()
        shareManager.pendingApprovals.value.forEach { NotificationHelper.cancelApproval(applicationContext, it.requestId) }
        val session = shareManager.startShare(site)
        if (session == null) {
            lastError = "This site's files could not be found"
            lastErrorKind = StartErrorKind.NONE
            publishLive()
            return
        }
        lastError = null
        lastErrorKind = StartErrorKind.NONE
        registerNsd()
        publishLive()
        updateNotification()
    }

    private suspend fun handleStopShare() {
        stopShareInternal(updateUi = true)
    }

    private fun stopShareInternal(updateUi: Boolean) {
        unregisterNsd()
        shareManager.pendingApprovals.value.forEach { NotificationHelper.cancelApproval(applicationContext, it.requestId) }
        shareManager.stopShare()
        if (updateUi && (running || starting)) {
            publishLive()
            updateNotification()
        }
    }

    private fun registerNsd() {
        val session = shareManager.currentSession ?: return
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                if (shareManager.currentSession?.sessionId == session.sessionId) {
                    lastError = "Nearby discovery failed. Receivers can enter your WLAN address manually."
                    lastErrorKind = StartErrorKind.NONE
                    publishLive()
                }
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        val info = NsdServiceInfo().apply {
            val safeDevice = deviceName.replace(Regex("[^A-Za-z0-9_-]"), "-").take(18)
            serviceName = "Relay-$safeDevice-${session.sessionId.take(6)}"
            serviceType = NsdDiscovery.SERVICE_TYPE
            port = currentPort
            runCatching {
                setAttribute("sid", session.sessionId)
                setAttribute("site", session.site.name.take(60))
                setAttribute("device", deviceName.take(40))
            }
        }
        nsdListener = registration
        runCatching { nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }
            .onFailure {
                nsdListener = null
                lastError = "Nearby discovery failed. Receivers can enter your WLAN address manually."
                lastErrorKind = StartErrorKind.NONE
                publishLive()
            }
    }

    private fun unregisterNsd() {
        val listener = nsdListener
        nsdListener = null
        if (listener != null) runCatching { nsdManager.unregisterService(listener) }
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        runCatching { manager.registerNetworkCallback(request, networkCallback) }
            .onSuccess { networkCallbackRegistered = true }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        networkCallbackRegistered = false
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { manager.unregisterNetworkCallback(networkCallback) }
    }

    private fun startBackgroundLoops() {
        idleJob?.cancel()
        wlanJob?.cancel()
        idleJob = scope.launch {
            while (isActive && running) {
                delay(1_000)
                val settings = currentSettings
                if (!running || !settings.autoStopEnabled || ActivityTracker.appVisible) continue
                if (shareManager.pendingApprovals.value.isNotEmpty() || ActivityTracker.activeTransfers.get() > 0) {
                    ActivityTracker.touch()
                    continue
                }
                val timeoutMs = IdlePolicy.idleTimeoutMs(settings.autoStopMinutes)
                val idleFor = SystemClock.elapsedRealtime() - ActivityTracker.lastActivityElapsed
                if (IdlePolicy.shouldStop(
                        enabled = settings.autoStopEnabled,
                        appVisible = ActivityTracker.appVisible,
                        pendingApprovals = shareManager.pendingApprovals.value.size,
                        activeTransfers = ActivityTracker.activeTransfers.get(),
                        elapsedSinceActivityMs = idleFor,
                        timeoutMs = timeoutMs,
                    )
                ) {
                    ops.withLock {
                        stopServerNow("Stopped after ${IdlePolicy.clampMinutes(settings.autoStopMinutes)} min idle")
                    }
                    break
                }
            }
        }
        // Fallback for devices where ConnectivityManager callbacks are late or
        // missing: notice WLAN/Ethernet address changes within three seconds.
        wlanJob = scope.launch {
            while (isActive && running) {
                delay(3_000)
                if (!running) break
                val binding = NetworkUtils.wlanBinding(this@RelayService)
                val key = binding?.let { bindingKey(it) }
                if (key != currentBindingKey) {
                    handleNetworkChange()
                }
            }
        }
    }

    private fun failStart(message: String, kind: StartErrorKind = StartErrorKind.SERVER_START) {
        running = false
        starting = false
        lastError = message
        lastErrorKind = kind
        lastStopReason = null
        runCatching { cleanupResources() }
        runCatching {
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = currentSettings.port,
                    wlanIp = NetworkUtils.wlanIp(this),
                    hostedSites = hostedInfos(currentSettings.hostedSites, currentSettings.port),
                    error = message,
                    errorKind = kind,
                )
            )
        }
        runCatching { syncWidget() }
        runCatching { NotificationHelper.showError(applicationContext, message) }
        runCatching { removeForeground() }
        runCatching { stopSelf() }
    }

    private suspend fun stopServerNow(reason: String?) {
        val shouldPublish = running || starting || foregroundActive || RelayRuntime.snapshot.value.phase != ServerPhase.Stopped
        val port = currentSettings.port
        lastStopReason = reason
        if (reason != null) {
            lastError = null
            lastErrorKind = StartErrorKind.NONE
        }
        cleanupResources()
        if (shouldPublish) {
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = port,
                    wlanIp = NetworkUtils.wlanIp(this),
                    hostedSites = hostedInfos(currentSettings.hostedSites, port),
                    stopReason = reason,
                    error = lastError,
                    errorKind = lastErrorKind,
                )
            )
            syncWidget()
        }
        removeForeground()
        stopSelf()
    }

    private fun cleanupResources() {
        running = false
        starting = false
        idleJob?.cancel()
        idleJob = null
        wlanJob?.cancel()
        wlanJob = null
        unregisterNetworkCallback()
        mdnsManager?.stop()
        mdnsManager = null
        mdnsMessage = null
        currentBindingKey = null
        unregisterNsd()
        shareManager.pendingApprovals.value.forEach { NotificationHelper.cancelApproval(applicationContext, it.requestId) }
        shareManager.stopShare()
        val server = httpServer
        httpServer = null
        runCatching { server?.stop() }
    }

    private fun publishLive() {
        val ip = NetworkUtils.wlanIp(this)
        val phase = when {
            running -> ServerPhase.Running
            starting -> ServerPhase.Starting
            else -> ServerPhase.Stopped
        }
        val hosted = currentSettings.hostedSites
        RelayRuntime.publish(
            ServerSnapshot(
                phase = phase,
                port = currentPort,
                wlanIp = ip,
                hostedSites = hostedInfos(hosted, currentPort),
                mdnsActive = phase == ServerPhase.Running && mdnsManager?.isActive == true,
                mdnsMessage = if (phase == ServerPhase.Running) mdnsMessage else null,
                error = lastError,
                errorKind = lastErrorKind,
                stopReason = lastStopReason,
                share = if (phase == ServerPhase.Stopped) null else shareManager.snapshotFor(currentPort, ip),
                pendingApprovals = if (phase == ServerPhase.Stopped) emptyList() else shareManager.pendingApprovals.value,
            )
        )
    }

    private fun updateNotification() {
        if (!foregroundActive) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        runCatching {
            manager.notify(
                NotificationHelper.SERVER_NOTIFICATION_ID,
                NotificationHelper.buildServerNotification(applicationContext, RelayRuntime.snapshot.value),
            )
        }
    }

    private fun syncWidget() {
        val hosted = currentSettings.hostedSites
        val summary = when (hosted.size) {
            0 -> "No sites turned on"
            1 -> hosted.first().name
            else -> "${hosted.size} sites hosted"
        }
        WidgetPrefs.write(
            applicationContext,
            WidgetState(
                running = running,
                siteName = summary,
                port = if (running || starting) currentPort else currentSettings.port,
                canStart = hosted.isNotEmpty(),
            ),
        )
    }

    private fun removeForeground() {
        if (foregroundActive) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            foregroundActive = false
        }
    }

    override fun onDestroy() {
        idleJob?.cancel()
        wlanJob?.cancel()
        unregisterNetworkCallback()
        mdnsManager?.stop()
        mdnsManager = null
        unregisterNsd()
        shareManager.pendingApprovals.value.forEach { NotificationHelper.cancelApproval(applicationContext, it.requestId) }
        shareManager.stopShare()
        val server = httpServer
        httpServer = null
        runCatching { server?.stop() }
        running = false
        starting = false
        foregroundActive = false
        if (RelayRuntime.snapshot.value.phase != ServerPhase.Stopped) {
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = currentSettings.port,
                    wlanIp = NetworkUtils.wlanIp(this),
                    hostedSites = hostedInfos(currentSettings.hostedSites, currentSettings.port),
                )
            )
            syncWidget()
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.zerotracex.relay.action.START"
        const val ACTION_STOP = "com.zerotracex.relay.action.STOP"
        const val ACTION_REFRESH = "com.zerotracex.relay.action.REFRESH"
        const val ACTION_START_SHARE = "com.zerotracex.relay.action.START_SHARE"
        const val ACTION_STOP_SHARE = "com.zerotracex.relay.action.STOP_SHARE"
        const val ACTION_ALLOW = "com.zerotracex.relay.action.ALLOW"
        const val ACTION_DENY = "com.zerotracex.relay.action.DENY"
        const val EXTRA_SITE_ID = "site_id"
        const val EXTRA_REQUEST_ID = "request_id"
    }
}

package com.zerotracex.relay.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.RelayStore
import com.zerotracex.relay.data.ServerPhase
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.server.ActivityTracker
import com.zerotracex.relay.server.IdlePolicy
import com.zerotracex.relay.server.PortProbe
import com.zerotracex.relay.server.RelayHttpServer
import com.zerotracex.relay.server.ShareManager
import com.zerotracex.relay.share.NsdDiscovery
import com.zerotracex.relay.widget.WidgetPrefs
import com.zerotracex.relay.widget.WidgetState
import java.net.BindException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RelayService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var store: RelayStore
    private lateinit var shareManager: ShareManager
    private lateinit var nsdManager: NsdManager
    private var httpServer: RelayHttpServer? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var idleJob: Job? = null
    private var wlanJob: Job? = null

    @Volatile private var foregroundActive = false
    @Volatile private var running = false
    @Volatile private var starting = false
    @Volatile private var currentSettings = AppSettings()
    @Volatile private var currentPort = RelayStore.DEFAULT_PORT
    @Volatile private var lastError: String? = null
    @Volatile private var lastStopReason: String? = null
    private val deviceName: String by lazy {
        val cleaned = Build.MODEL.replace(Regex("[^A-Za-z0-9 _.-]"), " ").trim()
        cleaned.take(32).ifBlank { "Android device" }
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
            ACTION_START -> {
                ensureForeground()
                scope.launch { handleStart(shareSiteId = null) }
            }
            ACTION_START_SHARE -> {
                ensureForeground()
                scope.launch { handleStart(shareSiteId = intent.getStringExtra(EXTRA_SITE_ID)) }
            }
            ACTION_STOP -> scope.launch { stopServerNow(reason = null) }
            ACTION_REFRESH -> scope.launch { handleRefresh() }
            ACTION_STOP_SHARE -> scope.launch {
                handleStopShare()
                if (!running && !starting && !foregroundActive) stopSelf()
            }
            ACTION_ALLOW -> shareManager.respond(intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty(), true)
            ACTION_DENY -> shareManager.respond(intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty(), false)
        }
        return START_NOT_STICKY
    }

    private fun ensureForeground() {
        if (foregroundActive) return
        foregroundActive = true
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
    }

    private suspend fun handleStart(shareSiteId: String?) {
        if (running) {
            if (shareSiteId != null) beginShare(shareSiteId)
            return
        }
        if (starting) {
            if (shareSiteId != null) {
                var waited = 0
                while (starting && waited < 10_000) {
                    delay(100)
                    waited += 100
                }
                if (running) beginShare(shareSiteId)
            }
            return
        }
        starting = true
        lastError = null
        lastStopReason = null
        val settings = store.settings.first()
        currentSettings = settings
        currentPort = settings.port
        val site = settings.selectedSite
        if (site == null) {
            failStart("Add a site before starting the server")
            return
        }
        if (PortProbe.isInUse(settings.port)) {
            failStart(portInUseMessage(settings.port))
            return
        }
        val ip = NetworkUtils.wlanIp(this)
        RelayRuntime.publish(
            ServerSnapshot(
                phase = ServerPhase.Starting,
                port = settings.port,
                siteId = site.id,
                siteName = site.name,
                siteOrigin = site.origin,
                wlanIp = ip,
            )
        )
        updateNotification()
        val server = RelayHttpServer(applicationContext, settings.port, site, deviceName, shareManager)
        try {
            server.start()
        } catch (error: Exception) {
            failStart(startErrorMessage(error, settings.port))
            return
        }
        httpServer = server
        running = true
        starting = false
        ActivityTracker.reset()
        startBackgroundLoops()
        publishLive()
        updateNotification()
        syncWidget()
        if (shareSiteId != null) beginShare(shareSiteId)
    }

    private suspend fun handleRefresh() {
        val settings = store.settings.first()
        val previous = currentSettings
        currentSettings = settings

        if (!running && !starting) {
            currentPort = settings.port
            lastError = null
            lastStopReason = null
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = settings.port,
                    wlanIp = NetworkUtils.wlanIp(this),
                )
            )
            syncWidget()
            stopSelf()
            return
        }
        if (starting) return

        val siteChanged = settings.selectedSiteId != previous.selectedSiteId ||
            settings.selectedSite?.id != previous.selectedSite?.id
        val portChanged = settings.port != previous.port

        if (!siteChanged && !portChanged) {
            ActivityTracker.touch()
            val share = shareManager.currentSession
            if (share != null && settings.sites.none { it.id == share.site.id && it.origin == SiteOrigin.UPLOADED }) {
                stopShareInternal(updateUi = false)
            }
            publishLive()
            updateNotification()
            syncWidget()
            return
        }

        // A new port is probed before tearing down the old listener so an
        // occupied port gets a clear message and never reaches Ktor.
        if (portChanged && PortProbe.isInUse(settings.port)) {
            lastError = portInUseMessage(settings.port)
            stopServerNow(reason = null)
            return
        }

        // Content or port changed while the server was live. Restart cleanly.
        val oldServer = httpServer
        httpServer = null
        running = false
        runCatching { oldServer?.stop() }

        val site = settings.selectedSite
        if (site == null) {
            // Removing the last site leaves nothing to host. Stop cleanly
            // (which also ends any share) instead of reporting a start error.
            stopServerNow(reason = "Stopped because the last site was removed")
            return
        }
        currentPort = settings.port
        val server = RelayHttpServer(applicationContext, settings.port, site, deviceName, shareManager)
        try {
            server.start()
        } catch (error: Exception) {
            failStart(startErrorMessage(error, settings.port))
            return
        }
        httpServer = server
        running = true
        starting = false
        lastError = null
        lastStopReason = null

        val share = shareManager.currentSession
        if (share != null) {
            if (settings.sites.none { it.id == share.site.id && it.origin == SiteOrigin.UPLOADED }) {
                stopShareInternal(updateUi = false)
            } else {
                unregisterNsd()
                registerNsd()
            }
        }
        ActivityTracker.touch()
        startBackgroundLoops()
        publishLive()
        updateNotification()
        syncWidget()
    }

    private suspend fun beginShare(siteId: String) {
        val settings = store.settings.first()
        currentSettings = settings
        val site = settings.sites.firstOrNull { it.id == siteId }
        if (site == null) {
            lastError = "That site is no longer in your library"
            publishLive()
            return
        }
        if (!site.shareable) {
            lastError = "Only sites you uploaded can be shared"
            publishLive()
            return
        }
        unregisterNsd()
        shareManager.pendingApprovals.value.forEach { NotificationHelper.cancelApproval(applicationContext, it.requestId) }
        val session = shareManager.startShare(site)
        if (session == null) {
            lastError = "This site's files could not be found"
            publishLive()
            return
        }
        lastError = null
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
                publishLive()
            }
    }

    private fun unregisterNsd() {
        val listener = nsdListener
        nsdListener = null
        if (listener != null) runCatching { nsdManager.unregisterService(listener) }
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
                    stopServerNow("Stopped after ${IdlePolicy.clampMinutes(settings.autoStopMinutes)} min idle")
                    break
                }
            }
        }
        wlanJob = scope.launch {
            while (isActive && running) {
                delay(3_000)
                val snapshot = RelayRuntime.snapshot.value
                val newIp = NetworkUtils.wlanIp(this@RelayService)
                if (running && newIp != snapshot.wlanIp) {
                    publishLive()
                    updateNotification()
                }
            }
        }
    }

    private fun startErrorMessage(error: Throwable, port: Int): String {
        var cause: Throwable? = error
        val isBind = buildString {
            while (cause != null) {
                append(cause.message.orEmpty()).append(' ')
                append(cause.javaClass.name).append(' ')
                if (cause is BindException) return@buildString
                cause = cause.cause
            }
        }
        return if (isBind.contains("Address already in use", ignoreCase = true) ||
            isBind.contains("BindException", ignoreCase = true) ||
            isBind.contains("bind", ignoreCase = true)
        ) {
            portInUseMessage(port)
        } else {
            "Could not start the server on port $port."
        }
    }

    private fun portInUseMessage(port: Int): String = "Port $port is already in use. Pick another port."

    private fun failStart(message: String) {
        running = false
        starting = false
        lastError = message
        lastStopReason = null
        cleanupResources()
        RelayRuntime.publish(
            ServerSnapshot(
                phase = ServerPhase.Stopped,
                port = currentSettings.port,
                wlanIp = NetworkUtils.wlanIp(this),
                error = message,
            )
        )
        syncWidget()
        NotificationHelper.showError(applicationContext, message)
        removeForeground()
        stopSelf()
    }

    private suspend fun stopServerNow(reason: String?) {
        val shouldPublish = running || starting || foregroundActive || RelayRuntime.snapshot.value.phase != ServerPhase.Stopped
        val port = currentSettings.port
        lastStopReason = reason
        if (reason != null) lastError = null
        cleanupResources()
        if (shouldPublish) {
            RelayRuntime.publish(
                ServerSnapshot(
                    phase = ServerPhase.Stopped,
                    port = port,
                    wlanIp = NetworkUtils.wlanIp(this),
                    stopReason = reason,
                    error = lastError,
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
        val site = currentSettings.selectedSite
        RelayRuntime.publish(
            ServerSnapshot(
                phase = phase,
                port = currentPort,
                siteId = if (phase == ServerPhase.Stopped) null else site?.id,
                siteName = if (phase == ServerPhase.Stopped) null else site?.name,
                siteOrigin = if (phase == ServerPhase.Stopped) null else site?.origin,
                wlanIp = ip,
                error = lastError,
                stopReason = lastStopReason,
                share = if (phase == ServerPhase.Stopped) null else shareManager.snapshotFor(currentPort, ip),
                pendingApprovals = if (phase == ServerPhase.Stopped) emptyList() else shareManager.pendingApprovals.value,
            )
        )
    }

    private fun updateNotification() {
        if (!foregroundActive) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notify(
            NotificationHelper.SERVER_NOTIFICATION_ID,
            NotificationHelper.buildServerNotification(applicationContext, RelayRuntime.snapshot.value),
        )
    }

    private fun syncWidget() {
        val selected = currentSettings.selectedSite
        WidgetPrefs.write(
            applicationContext,
            WidgetState(
                running = running,
                siteName = selected?.name ?: "No site selected",
                port = if (running || starting) currentPort else currentSettings.port,
                canStart = selected != null,
            ),
        )
    }

    private fun removeForeground() {
        if (foregroundActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundActive = false
        }
    }

    override fun onDestroy() {
        idleJob?.cancel()
        wlanJob?.cancel()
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

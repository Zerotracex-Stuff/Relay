package com.zerotracex.relay.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImportException
import com.zerotracex.relay.data.SiteImporter
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.data.RelayStore
import com.zerotracex.relay.net.HostnameRules
import com.zerotracex.relay.service.RelayRuntime
import com.zerotracex.relay.service.RelayService
import com.zerotracex.relay.share.AccessResult
import com.zerotracex.relay.share.DiscoveredShare
import com.zerotracex.relay.share.NsdDiscovery
import com.zerotracex.relay.share.RemoteShare
import com.zerotracex.relay.share.ShareClient
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ReceiveUi {
    data object Idle : ReceiveUi
    data class Working(val stage: String, val detail: String) : ReceiveUi
    data class Denied(val message: String) : ReceiveUi
    data class Failed(val message: String) : ReceiveUi
    data class Done(
        val siteName: String,
        val from: String,
        val hostname: String = "",
        val numbered: Boolean = false,
    ) : ReceiveUi
}

data class DiscoveryUi(
    val scanning: Boolean = false,
    val shares: List<DiscoveredShare> = emptyList(),
    val error: String? = null,
)

class RelayViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.applicationContext
    private val store = RelayStore(app)
    private val client = ShareClient()
    private var nsd: NsdDiscovery? = null

    val settings: StateFlow<AppSettings> = store.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val snapshot: StateFlow<ServerSnapshot> = RelayRuntime.snapshot

    private val _discovery = MutableStateFlow(DiscoveryUi())
    val discovery: StateFlow<DiscoveryUi> = _discovery.asStateFlow()

    private val _receive = MutableStateFlow<ReceiveUi>(ReceiveUi.Idle)
    val receive: StateFlow<ReceiveUi> = _receive.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun notify(text: String) {
        _messages.tryEmit(text)
    }

    private fun sendService(
        action: String,
        foreground: Boolean = false,
        configure: Intent.() -> Unit = {},
    ) {
        val intent = Intent(app, RelayService::class.java).setAction(action).apply(configure)
        runCatching {
            if (foreground) {
                ContextCompat.startForegroundService(app, intent)
            } else {
                app.startService(intent)
            }
        }.onFailure {
            notify("Relay couldn't reach the server service. Try again from the app.")
        }
    }

    fun startServer() = sendService(RelayService.ACTION_START, foreground = true)

    fun stopServer() = sendService(RelayService.ACTION_STOP)

    fun refreshService() = sendService(RelayService.ACTION_REFRESH)

    fun startShare(siteId: String) = sendService(RelayService.ACTION_START_SHARE, foreground = true) {
        putExtra(RelayService.EXTRA_SITE_ID, siteId)
    }

    fun stopShare() = sendService(RelayService.ACTION_STOP_SHARE)

    fun respondApproval(requestId: String, allow: Boolean) = sendService(
        if (allow) RelayService.ACTION_ALLOW else RelayService.ACTION_DENY
    ) {
        putExtra(RelayService.EXTRA_REQUEST_ID, requestId)
    }

    fun importZip(uri: Uri) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = "Unpacking your site…"
            try {
                val displayName = withContext(Dispatchers.IO) { SiteImporter.getDisplayName(app, uri) }
                val site = withContext(Dispatchers.IO) {
                    val stream = app.contentResolver.openInputStream(uri)
                        ?: throw SiteImportException("Could not open that ZIP file")
                    stream.use { input ->
                        SiteImporter.importZip(app, input, displayName, SiteOrigin.UPLOADED)
                    }
                }
                val added = store.addSite(site, hosted = true)
                refreshService()
                notify("Added ${added.name} at ${added.hostname}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify(error.message ?: "Could not add that ZIP file")
            } finally {
                _busy.value = null
            }
        }
    }

    fun importFolder(treeUri: Uri) {
        if (_busy.value != null) return
        viewModelScope.launch {
            _busy.value = "Copying your folder…"
            try {
                val displayName = withContext(Dispatchers.IO) {
                    DocumentFile.fromTreeUri(app, treeUri)?.name
                }?.takeIf { it.isNotBlank() } ?: "Site"
                val site = withContext(Dispatchers.IO) {
                    SiteImporter.importFolder(app, treeUri, displayName)
                }
                val added = store.addSite(site, hosted = true)
                refreshService()
                notify("Added ${added.name} at ${added.hostname}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify(error.message ?: "Could not add that folder")
            } finally {
                _busy.value = null
            }
        }
    }

    fun setHosted(siteId: String, hosted: Boolean) {
        viewModelScope.launch {
            store.setHosted(siteId, hosted)
            refreshService()
        }
    }

    /** Only uploaded sites can be renamed; received sites keep the sender's hostname. */
    fun renameHostname(site: Site, raw: String) {
        if (!site.shareable) {
            notify("Received sites keep their .local name")
            return
        }
        val (label, error) = HostnameRules.validateInput(raw)
        if (label == null) {
            notify(error ?: "Enter a valid .local name")
            return
        }
        viewModelScope.launch {
            val result = store.renameSite(site.id, label)
            if (result == null) {
                notify("Received sites keep their .local name")
                return@launch
            }
            refreshService()
            notify(
                if (result.numbered) "${HostnameRules.host(label)} is taken here — saved as ${result.hostname}"
                else "Hostname saved: ${result.hostname}"
            )
        }
    }

    fun deleteSite(site: Site) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { SiteImporter.deleteSiteFiles(app, site.id) }
            store.deleteSite(site.id)
            refreshService()
            notify("Removed ${site.name}")
        }
    }

    fun setPort(port: Int) {
        viewModelScope.launch {
            store.setPort(port)
            refreshService()
            notify("Port set to $port")
        }
    }

    fun setAutoStop(enabled: Boolean, minutes: Int? = null) {
        viewModelScope.launch {
            store.setAutoStop(enabled, minutes)
            refreshService()
        }
    }

    // ---- Receiving over WLAN ----

    fun resetReceive() {
        if (_receive.value !is ReceiveUi.Working) _receive.value = ReceiveUi.Idle
    }

    fun startDiscovery() {
        nsd?.stop()
        _discovery.value = DiscoveryUi(scanning = true)
        val scanner = NsdDiscovery(
            context = app,
            client = client,
            onChanged = { list -> _discovery.update { it.copy(shares = list) } },
            onError = { message -> _discovery.update { it.copy(scanning = false, error = message) } },
        )
        nsd = scanner
        scanner.start()
    }

    fun stopDiscovery() {
        nsd?.stop()
        nsd = null
        _discovery.value = DiscoveryUi()
    }

    override fun onCleared() {
        nsd?.stop()
        nsd = null
        super.onCleared()
    }

    fun receiveFromDiscovered(share: DiscoveredShare) {
        beginReceive { client.fetchShareInfo(share.baseUrl) }
    }

    fun receiveFromAddress(input: String) {
        beginReceive {
            val base = client.normalizeBaseUrl(input)
            client.fetchShareInfo(base)
        }
    }

    fun dismissReceiveResult() {
        if (_receive.value !is ReceiveUi.Working) _receive.value = ReceiveUi.Idle
    }

    private fun beginReceive(fetchShare: suspend () -> RemoteShare) {
        if (_receive.value is ReceiveUi.Working) return
        viewModelScope.launch {
            _receive.value = ReceiveUi.Working("Connecting", "Looking for a Relay sender on your WLAN")
            val share = try {
                withContext(Dispatchers.IO) { fetchShare() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                _receive.value = ReceiveUi.Failed(error.message ?: "Could not reach the sender")
                return@launch
            } catch (error: Exception) {
                _receive.value = ReceiveUi.Failed(error.message ?: "Could not reach the sender")
                return@launch
            }

            _receive.value = ReceiveUi.Working(
                stage = "Waiting for approval",
                detail = "${share.deviceName} needs to approve your request to receive \"${share.siteName}\"",
            )
            val result = withContext(Dispatchers.IO) { client.requestAccess(share, receiverName()) }
            when (result) {
                is AccessResult.Denied -> _receive.value = ReceiveUi.Denied(result.message)
                is AccessResult.Failed -> _receive.value = ReceiveUi.Failed(result.message)
                is AccessResult.Approved -> {
                    _receive.value = ReceiveUi.Working(
                        stage = "Receiving",
                        detail = "Downloading \"${share.siteName}\" from ${share.deviceName}",
                    )
                    val temp = File(app.cacheDir, "receive-${UUID.randomUUID()}.zip")
                    try {
                        val ok = withContext(Dispatchers.IO) { client.download(share, result.token, temp) }
                        if (!ok) {
                            _receive.value = ReceiveUi.Failed("The sender stopped sharing before the download finished")
                            return@launch
                        }
                        val site = withContext(Dispatchers.IO) {
                            temp.inputStream().use { input ->
                                SiteImporter.importZip(
                                    context = app,
                                    input = input,
                                    displayName = result.siteName,
                                    origin = SiteOrigin.RECEIVED,
                                    receivedFrom = share.deviceName,
                                    preferredHostname = result.hostname,
                                )
                            }
                        }
                        val added = store.addSite(site, hosted = true)
                        refreshService()
                        val wanted = HostnameRules.labelFromHost(result.hostname)
                        val numbered = wanted.isNotBlank() && HostnameRules.labelFromHost(added.hostname) != wanted
                        if (numbered) {
                            notify("${HostnameRules.host(wanted)} is already used here — saved as ${added.hostname}")
                        }
                        _receive.value = ReceiveUi.Done(
                            siteName = added.name,
                            from = share.deviceName,
                            hostname = added.hostname,
                            numbered = numbered,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        _receive.value = ReceiveUi.Failed(error.message ?: "The download could not be saved")
                    } finally {
                        temp.delete()
                    }
                }
            }
        }
    }

    private fun receiverName(): String {
        val cleaned = Build.MODEL.replace(Regex("[^A-Za-z0-9 ._-]"), " ").trim()
        return cleaned.take(32).ifBlank { "Android phone" }
    }
}

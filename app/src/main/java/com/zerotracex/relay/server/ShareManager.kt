package com.zerotracex.relay.server

import com.zerotracex.relay.data.ApprovalRequest
import com.zerotracex.relay.data.ShareSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImporter
import com.zerotracex.relay.data.SiteOrigin
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

class ShareManager(private val context: android.content.Context) {
    data class ShareSession(
        val sessionId: String,
        val site: Site,
        val directory: File,
    )

    private class PendingApproval(
        val id: String,
        val receiverName: String,
        val siteName: String,
        val deferred: CompletableDeferred<Boolean>,
    )

    @Volatile private var session: ShareSession? = null
    private val tokens = ConcurrentHashMap.newKeySet<String>()
    private val pending = ConcurrentHashMap<String, PendingApproval>()
    private val _pendingApprovals = MutableStateFlow<List<ApprovalRequest>>(emptyList())
    val pendingApprovals: StateFlow<List<ApprovalRequest>> = _pendingApprovals.asStateFlow()

    var onApprovalRequested: ((ApprovalRequest) -> Unit)? = null
    var onApprovalResolved: ((String) -> Unit)? = null

    val currentSession: ShareSession? get() = session

    /** Keeps the active share in sync when a site is renamed by the user or by a network conflict. */
    fun updateSite(site: Site) {
        val active = session ?: return
        if (active.site.id == site.id) {
            session = active.copy(site = site)
        }
    }

    /** Only original uploads can open a share session. */
    fun startShare(site: Site): ShareSession? {
        if (site.origin != SiteOrigin.UPLOADED) return null
        stopShare()
        val directory = SiteImporter.siteDir(context, site.id)
        if (!directory.isDirectory) return null
        val newSession = ShareSession(UUID.randomUUID().toString(), site, directory)
        session = newSession
        return newSession
    }

    fun stopShare() {
        session = null
        tokens.clear()
        pending.values.forEach { it.deferred.complete(false) }
        pending.clear()
        publishPending()
    }

    fun snapshotFor(port: Int, wlanIp: String?): ShareSnapshot? {
        val active = session ?: return null
        val host = wlanIp ?: "127.0.0.1"
        return ShareSnapshot(
            siteId = active.site.id,
            siteName = active.site.name,
            sessionId = active.sessionId,
            address = com.zerotracex.relay.net.UrlFormat.origin(host, port),
        )
    }

    suspend fun awaitApproval(sessionId: String, receiverName: String): Boolean {
        val active = session ?: return false
        if (active.sessionId != sessionId) return false
        val cleanName = receiverName.trim().take(48).ifBlank { "Nearby device" }
        val request = PendingApproval(
            id = UUID.randomUUID().toString(),
            receiverName = cleanName,
            siteName = active.site.name,
            deferred = CompletableDeferred(),
        )
        pending[request.id] = request
        publishPending()
        onApprovalRequested?.invoke(ApprovalRequest(request.id, cleanName, active.site.name, active.site.hostname))
        return try {
            val approved = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { request.deferred.await() } ?: false
            approved && session?.sessionId == sessionId
        } finally {
            pending.remove(request.id)
            publishPending()
            onApprovalResolved?.invoke(request.id)
        }
    }

    fun respond(requestId: String, approved: Boolean) {
        pending[requestId]?.deferred?.complete(approved)
    }

    fun issueToken(sessionId: String): String? {
        if (session?.sessionId != sessionId) return null
        val token = UUID.randomUUID().toString().replace("-", "")
        tokens.add(token)
        return token
    }

    /** A download token works once, and only while the same share session is active. */
    fun consumeToken(sessionId: String, token: String): ShareSession? {
        val active = session ?: return null
        if (active.sessionId != sessionId) return null
        if (!tokens.remove(token)) return null
        return active
    }

    private fun publishPending() {
        _pendingApprovals.value = pending.values.map { ApprovalRequest(it.id, it.receiverName, it.siteName) }
    }

    companion object {
        const val APPROVAL_TIMEOUT_MS = 120_000L
    }
}

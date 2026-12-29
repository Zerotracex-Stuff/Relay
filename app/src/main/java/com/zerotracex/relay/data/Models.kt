package com.zerotracex.relay.data

enum class SiteOrigin { UPLOADED, RECEIVED }

data class Site(
    val id: String,
    val name: String,
    val origin: SiteOrigin,
    val receivedFrom: String? = null,
    val sizeBytes: Long = 0L,
    val addedAt: Long = 0L,
) {
    val shareable: Boolean get() = origin == SiteOrigin.UPLOADED
}

data class AppSettings(
    val port: Int = 8080,
    val selectedSiteId: String? = null,
    val autoStopEnabled: Boolean = false,
    val autoStopMinutes: Int = 15,
    val sites: List<Site> = emptyList(),
) {
    val selectedSite: Site? get() = sites.firstOrNull { it.id == selectedSiteId } ?: sites.firstOrNull()
}

sealed interface ServerPhase {
    data object Stopped : ServerPhase
    data object Starting : ServerPhase
    data object Running : ServerPhase
}

data class ShareSnapshot(
    val siteId: String,
    val siteName: String,
    val sessionId: String,
    val address: String?,
)

data class ApprovalRequest(
    val requestId: String,
    val receiverName: String,
    val siteName: String,
)

data class ServerSnapshot(
    val phase: ServerPhase = ServerPhase.Stopped,
    val port: Int = 8080,
    val siteId: String? = null,
    val siteName: String? = null,
    val siteOrigin: SiteOrigin? = null,
    val wlanIp: String? = null,
    val error: String? = null,
    val stopReason: String? = null,
    val share: ShareSnapshot? = null,
    val pendingApprovals: List<ApprovalRequest> = emptyList(),
) {
    val isRunning: Boolean get() = phase == ServerPhase.Running
}

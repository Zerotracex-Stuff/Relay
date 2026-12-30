package com.zerotracex.relay.data

enum class SiteOrigin { UPLOADED, RECEIVED }

enum class BackendStatus { NONE, LOCAL, SHARED_PROTECTED }

enum class StartErrorKind {
    NONE,
    NO_SITES,
    PORT_DENIED,
    PORT_IN_USE,
    SERVER_START,
    FOREGROUND_BLOCKED;

    val isPortProblem: Boolean get() = this == PORT_DENIED || this == PORT_IN_USE || this == SERVER_START
}

data class Site(
    val id: String,
    val name: String,
    val origin: SiteOrigin,
    val receivedFrom: String? = null,
    val sizeBytes: Long = 0L,
    val addedAt: Long = 0L,
    val hostname: String = "",
    val hosted: Boolean = false,
    val backendStatus: BackendStatus = BackendStatus.NONE,
    val secretNames: List<String> = emptyList(),
) {
    /** Only sites uploaded on this phone can be renamed or shared onward. */
    val shareable: Boolean get() = origin == SiteOrigin.UPLOADED
    val hasBackend: Boolean get() = backendStatus != BackendStatus.NONE
}

data class AppSettings(
    val port: Int = RelayStore.DEFAULT_PORT,
    val autoStopEnabled: Boolean = false,
    val autoStopMinutes: Int = 15,
    val sites: List<Site> = emptyList(),
) {
    val hostedSites: List<Site> get() = sites.filter { it.hosted }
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
    val protectedBackend: Boolean = false,
)

data class HostedSiteInfo(
    val siteId: String,
    val name: String,
    val hostname: String,
    val url: String,
    val localUrl: String = "",
    val origin: SiteOrigin = SiteOrigin.UPLOADED,
    val backendStatus: BackendStatus = BackendStatus.NONE,
)

data class ApprovalRequest(
    val requestId: String,
    val receiverName: String,
    val siteName: String,
    val hostname: String = "",
    val verificationCode: String = "",
    val hasProtectedBackend: Boolean = false,
)

data class ServerSnapshot(
    val phase: ServerPhase = ServerPhase.Stopped,
    val port: Int = RelayStore.DEFAULT_PORT,
    val wlanIp: String? = null,
    val hostedSites: List<HostedSiteInfo> = emptyList(),
    val mdnsActive: Boolean = false,
    val mdnsMessage: String? = null,
    val error: String? = null,
    val errorKind: StartErrorKind = StartErrorKind.NONE,
    val stopReason: String? = null,
    val share: ShareSnapshot? = null,
    val pendingApprovals: List<ApprovalRequest> = emptyList(),
) {
    val isRunning: Boolean get() = phase == ServerPhase.Running
}

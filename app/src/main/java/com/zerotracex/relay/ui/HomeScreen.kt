package com.zerotracex.relay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.BackendStatus
import com.zerotracex.relay.data.HostedSiteInfo
import com.zerotracex.relay.data.ServerPhase
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.data.StartErrorKind
import com.zerotracex.relay.net.LocalAccess
import com.zerotracex.relay.net.UrlFormat
import com.zerotracex.relay.server.StartErrors
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoAddress
import com.zerotracex.relay.ui.theme.MonoSmall

@Composable
fun HomeScreen(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onSetPort: (Int) -> Unit,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onStopShare: () -> Unit,
    onReceive: () -> Unit,
) {
    val c = LocalRelayColors.current
    val hosted = settings.hostedSites
    val running = snapshot.isRunning
    val starting = snapshot.phase == ServerPhase.Starting
    var showPortDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LineIcon(RelayIcon.Server, tint = c.accent, size = 22.dp)
            Spacer(Modifier.width(8.dp))
            Text("Relay", style = MaterialTheme.typography.titleLarge, color = c.ink, modifier = Modifier.weight(1f))
            AutoStopBadge(settings)
        }
        Spacer(Modifier.height(16.dp))

        StatusPlate(
            settings = settings,
            snapshot = snapshot,
            onCopy = onCopy,
            onOpen = onOpen,
        )

        Spacer(Modifier.height(16.dp))

        when {
            running -> SecondaryButton(
                text = "Stop server",
                onClick = onStop,
                modifier = Modifier.fillMaxWidth(),
                icon = RelayIcon.Stop,
            )
            else -> PrimaryButton(
                text = "Start server",
                onClick = onStart,
                modifier = Modifier.fillMaxWidth(),
                enabled = hosted.isNotEmpty(),
                icon = RelayIcon.Play,
                loading = starting,
            )
        }

        val stopReason = snapshot.stopReason
        if (!running && !starting && stopReason != null) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(RelayIcon.Clock, size = 16.dp, tint = c.inkMuted)
                Spacer(Modifier.width(6.dp))
                Text(stopReason, style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }
        if (!running && !starting && hosted.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (settings.sites.isEmpty()) {
                    "Add a site in the Sites tab before starting the server."
                } else {
                    "Turn on at least one site in the Sites tab to host it."
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted,
            )
        }

        if (snapshot.error != null) {
            val kind = snapshot.errorKind
            val title = when (kind) {
                StartErrorKind.PORT_DENIED -> "This phone won't allow port ${snapshot.port}"
                StartErrorKind.PORT_IN_USE -> "Port ${snapshot.port} is already in use"
                StartErrorKind.SERVER_START -> "Couldn't start the server"
                StartErrorKind.FOREGROUND_BLOCKED -> "Android blocked the server service"
                StartErrorKind.NO_SITES -> "Nothing to host yet"
                StartErrorKind.NONE -> "Server notice"
            }
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.raised,
                border = BorderStroke(1.dp, c.hairlineStrong),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp)) {
                    NoteRow(
                        title = title,
                        body = snapshot.error,
                        icon = RelayIcon.Info,
                        iconTint = c.accent,
                        titleColor = c.accent,
                    )
                    if (kind.isPortProblem) {
                        Spacer(Modifier.height(12.dp))
                        SecondaryButton(
                            text = "Change port",
                            onClick = { showPortDialog = true },
                            modifier = Modifier.fillMaxWidth(),
                            icon = RelayIcon.Settings,
                        )
                    }
                }
            }
        }

        if (running || snapshot.share != null) {
            Spacer(Modifier.height(24.dp))
            ShareSection(
                snapshot = snapshot,
                hosted = hosted,
                onShare = onShare,
                onStopShare = onStopShare,
            )
        }

        Spacer(Modifier.height(24.dp))
        RelayCard(onClick = onReceive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(RelayIcon.Receive, size = 20.dp, tint = c.inkSecondary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Receive a site", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Ask a nearby Relay sender to transfer a site over WLAN.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.inkSecondary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                LineIcon(RelayIcon.ChevronRight, size = 18.dp, tint = c.inkMuted)
            }
        }

        Spacer(Modifier.height(24.dp))
        Hairline()
        Spacer(Modifier.height(16.dp))
        Text("Home screen widget", style = MaterialTheme.typography.labelLarge, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text(
            "Long-press your home screen, open Widgets, and add Relay to start or stop the server without opening the app.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkSecondary,
        )
        Spacer(Modifier.height(28.dp))
    }

    if (showPortDialog) {
        PortDialog(
            current = snapshot.port,
            initial = StartErrors.suggestedAlternative(snapshot.port),
            onDismiss = { showPortDialog = false },
            onSave = { port ->
                showPortDialog = false
                onSetPort(port)
            },
        )
    }
}

@Composable
private fun AutoStopBadge(settings: AppSettings) {
    val c = LocalRelayColors.current
    if (!settings.autoStopEnabled) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        LineIcon(RelayIcon.Clock, size = 15.dp, tint = c.inkMuted)
        Spacer(Modifier.width(5.dp))
        Text("Stops after ${settings.autoStopMinutes} min idle", style = MonoSmall, color = c.inkMuted)
    }
}

@Composable
private fun StatusPlate(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
) {
    val c = LocalRelayColors.current
    val running = snapshot.isRunning
    val starting = snapshot.phase == ServerPhase.Starting
    val hosted = settings.hostedSites
    val liveHosted: List<HostedSiteInfo> = snapshot.hostedSites.ifEmpty {
        hosted.map { site ->
            HostedSiteInfo(
                siteId = site.id,
                name = site.name,
                hostname = site.hostname,
                url = UrlFormat.origin(site.hostname, snapshot.port),
                localUrl = LocalAccess.url(site.hostname, snapshot.port),
                origin = site.origin,
            )
        }
    }

    val statusLabel = when {
        running -> "Server running"
        starting -> "Starting server"
        else -> "Server stopped"
    }
    val title = when {
        running || starting -> when (hosted.size) {
            0 -> "No sites hosted"
            1 -> hosted.first().name
            else -> "${hosted.size} sites hosted"
        }
        hosted.isEmpty() -> "No sites turned on"
        hosted.size == 1 -> hosted.first().name
        else -> "${hosted.size} sites ready"
    }
    val subtitle = when {
        running -> when {
            hosted.size != 1 -> "Hosted on this phone"
            hosted.first().origin == SiteOrigin.RECEIVED -> "Received site · hosted on this phone"
            else -> "Uploaded site · hosted on this phone"
        }
        starting -> "Opening port ${snapshot.port}"
        hosted.isNotEmpty() -> "Ready to serve on port ${snapshot.port}"
        else -> "Turn on a site in the Sites tab to begin"
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = c.plate,
        border = BorderStroke(1.dp, c.plateBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (running) c.plateDot else c.onPlateMuted.copy(alpha = 0.55f))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onPlate,
                    modifier = Modifier.weight(1f),
                )
                if (snapshot.share != null) {
                    Text("Sharing", style = MonoSmall, color = c.plateDot)
                } else if (running) {
                    Text("port ${snapshot.port}", style = MonoSmall, color = c.onPlateMuted)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = c.onPlate,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = c.onPlateMuted,
            )
            Spacer(Modifier.height(16.dp))

            if (running) {
                val wlanUrl = snapshot.wlanIp?.let { UrlFormat.origin(it, snapshot.port) }
                if (liveHosted.isNotEmpty()) {
                    Text(
                        text = if (wlanUrl != null) "On this Wi-Fi or hotspot" else "On this phone",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.onPlateMuted,
                    )
                    Spacer(Modifier.height(4.dp))
                    liveHosted.forEach { site ->
                        val address = if (wlanUrl != null) {
                            site.url
                        } else {
                            site.localUrl.ifBlank { LocalAccess.url(site.hostname, snapshot.port) }
                        }
                        PlateAddress(
                            label = site.name,
                            address = address,
                            onCopy = { onCopy(address) },
                            onOpen = { onOpen(address) },
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
                if (wlanUrl != null) {
                    if (!snapshot.mdnsActive) {
                        Text(
                            text = snapshot.mdnsMessage
                                ?: "Local .local names aren't being announced right now. The IP address still works.",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.onPlateMuted,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    PlateRule()
                    PlateAddress(
                        label = "IP address (all hosted sites)",
                        address = wlanUrl,
                        onCopy = { onCopy(wlanUrl) },
                        onOpen = { onOpen(wlanUrl) },
                    )
                    Spacer(Modifier.height(4.dp))
                    val localUrl = UrlFormat.origin("127.0.0.1", snapshot.port)
                    PlateAddress(
                        label = "On this phone (all hosted sites)",
                        address = localUrl,
                        onCopy = { onCopy(localUrl) },
                        onOpen = { onOpen(localUrl) },
                    )
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "No Wi-Fi or hotspot. .local names and other devices need one; these .localhost links work here on this phone. Turn on your phone's hotspot to share without a Wi-Fi network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onPlateMuted,
                    )
                }
            } else if (!starting) {
                if (liveHosted.isNotEmpty()) {
                    Text(
                        text = "Ready to host at",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.onPlateMuted,
                    )
                    Spacer(Modifier.height(6.dp))
                    hosted.forEach { site ->
                        Text(
                            text = UrlFormat.origin(site.hostname, snapshot.port),
                            style = MonoAddress,
                            color = c.onPlate,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    text = "Start the server to open these .local names on Wi-Fi or hotspot, use the IP address, or open them on this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onPlateMuted,
                )
            }
        }
    }
}

@Composable
private fun PlateRule() {
    val c = LocalRelayColors.current
    Spacer(Modifier.height(8.dp))
    Hairline(color = c.plateHairline)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun PlateAddress(
    label: String,
    address: String,
    onCopy: () -> Unit,
    onOpen: () -> Unit,
) {
    val c = LocalRelayColors.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = c.onPlateMuted,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(icon = RelayIcon.Copy, label = "Copy $label address", onClick = onCopy, tint = c.onPlateMuted)
            IconAction(icon = RelayIcon.Open, label = "Open $label address in browser", onClick = onOpen, tint = c.onPlate)
        }
        Text(
            text = address,
            style = MonoAddress,
            color = c.onPlate,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}

@Composable
private fun ShareSection(
    snapshot: ServerSnapshot,
    hosted: List<Site>,
    onShare: (String) -> Unit,
    onStopShare: () -> Unit,
) {
    val c = LocalRelayColors.current
    val share = snapshot.share
    when {
        share != null -> RelayCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(c.accent)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Sharing over WLAN",
                    style = MaterialTheme.typography.labelLarge,
                    color = c.ink,
                    modifier = Modifier.weight(1f),
                )
                Text("Live", style = MonoSmall, color = c.inkMuted)
            }
            Spacer(Modifier.height(10.dp))
            Text(share.siteName, style = MaterialTheme.typography.titleMedium, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (share.protectedBackend) {
                    "Nearby Relay users can find this phone in Receive. You approve every request before anything downloads. The backend and its keys are sent only inside an encrypted envelope for the approved receiver."
                } else {
                    "Nearby Relay users can find this phone in Receive. You approve every request before anything downloads."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
            if (share.protectedBackend) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(RelayIcon.Lock, size = 14.dp, tint = c.accent)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Protected backend included",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.accent,
                    )
                }
            }
            share.address?.let { address ->
                Spacer(Modifier.height(8.dp))
                Text("Or share this address: $address", style = MonoSmall, color = c.inkMuted)
            }
            Spacer(Modifier.height(14.dp))
            SecondaryButton(
                text = "Stop sharing",
                onClick = onStopShare,
                modifier = Modifier.fillMaxWidth(),
                icon = RelayIcon.Stop,
            )
        }
        snapshot.isRunning -> {
            val shareable = hosted.filter { it.shareable }
            if (shareable.size == 1) {
                val site = shareable.first()
                RelayCard {
                    NoteRow(
                        icon = RelayIcon.Share,
                        title = "Share with a nearby Relay user",
                        body = "They'll see \"${site.name}\" on the same Wi-Fi or hotspot and ask you for access." +
                            if (site.backendStatus == BackendStatus.LOCAL) " Its encrypted backend goes with it in protected form." else "",
                    )
                    Spacer(Modifier.height(14.dp))
                    SecondaryButton(
                        text = "Share this site",
                        onClick = { onShare(site.id) },
                        modifier = Modifier.fillMaxWidth(),
                        icon = RelayIcon.Share,
                    )
                }
            } else {
                RelayCard {
                    NoteRow(
                        icon = RelayIcon.Share,
                        title = "Share a site",
                        body = if (shareable.isEmpty()) {
                            "Only sites you uploaded can be shared. Received sites stay on this phone for hosting only."
                        } else {
                            "Open Sites and tap Share on any site you uploaded. Received sites stay locked from sharing."
                        },
                    )
                }
            }
        }
    }
}

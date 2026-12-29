package com.zerotracex.relay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.ServerPhase
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoAddress
import com.zerotracex.relay.ui.theme.MonoSmall

@Composable
fun HomeScreen(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCopy: (String) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onStopShare: () -> Unit,
    onReceive: () -> Unit,
) {
    val c = LocalRelayColors.current
    val selected = settings.selectedSite
    val running = snapshot.isRunning
    val starting = snapshot.phase == ServerPhase.Starting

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
                enabled = selected != null,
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
        if (!running && !starting && selected == null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Add a site in the Sites tab before starting the server.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted,
            )
        }

        if (snapshot.error != null) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.raised,
                border = BorderStroke(1.dp, c.hairlineStrong),
                modifier = Modifier.fillMaxWidth(),
            ) {
                NoteRow(
                    title = "Server notice",
                    body = snapshot.error,
                    icon = RelayIcon.Info,
                    iconTint = c.accent,
                    titleColor = c.accent,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        if (running || snapshot.share != null) {
            Spacer(Modifier.height(24.dp))
            ShareSection(
                snapshot = snapshot,
                selected = selected,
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
    val selected = settings.selectedSite

    val statusLabel = when {
        running -> "Server running"
        starting -> "Starting server"
        else -> "Server stopped"
    }
    val title = when {
        running || starting -> snapshot.siteName ?: selected?.name ?: "No site"
        else -> selected?.name ?: "No site selected"
    }
    val subtitle = when {
        running -> when {
            snapshot.siteOrigin == SiteOrigin.RECEIVED -> "Received site · hosted on this phone"
            snapshot.siteOrigin == SiteOrigin.UPLOADED -> "Uploaded site · hosted on this phone"
            else -> "Hosted on this phone"
        }
        starting -> "Opening port ${snapshot.port}"
        selected != null -> "Ready to serve on port ${snapshot.port}"
        else -> "Add a site in the Sites tab to begin"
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
                val localUrl = "http://127.0.0.1:${snapshot.port}"
                PlateAddress(
                    label = "On this device",
                    address = localUrl,
                    onCopy = { onCopy(localUrl) },
                    onOpen = { onOpen(localUrl) },
                )
                PlateRule()
                val wlanUrl = snapshot.wlanIp?.let { "http://$it:${snapshot.port}" }
                if (wlanUrl != null) {
                    PlateAddress(
                        label = "On your Wi-Fi or hotspot",
                        address = wlanUrl,
                        onCopy = { onCopy(wlanUrl) },
                        onOpen = { onOpen(wlanUrl) },
                    )
                } else {
                    Column {
                        Text(
                            text = "On your Wi-Fi or hotspot",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.onPlateMuted,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Not connected to Wi-Fi. Other devices can't reach this phone yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onPlate,
                        )
                    }
                }
            } else if (!starting) {
                Text(
                    text = "Start the server to get a link for this phone and another for devices on your Wi-Fi or hotspot.",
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
    selected: Site?,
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
                text = "Nearby Relay users can find this phone in Receive. You approve every request before anything downloads.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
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
        snapshot.isRunning && selected != null && !selected.shareable -> RelayCard {
            NoteRow(
                icon = RelayIcon.Lock,
                title = "Sharing locked",
                body = "Received sites stay on this phone for hosting only. Relay won't share them onward.",
            )
        }
        snapshot.isRunning && selected != null -> RelayCard {
            NoteRow(
                icon = RelayIcon.Share,
                title = "Share with a nearby Relay user",
                body = "They'll see \"${selected.name}\" on the same Wi-Fi or hotspot and ask you for access.",
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton(
                text = "Share this site",
                onClick = { onShare(selected.id) },
                modifier = Modifier.fillMaxWidth(),
                icon = RelayIcon.Share,
            )
        }
    }
}

package com.zerotracex.relay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImporter
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoSmall

@Composable
fun SitesScreen(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onSelect: (String) -> Unit,
    onShare: (String) -> Unit,
    onStopShare: () -> Unit,
    onDelete: (Site) -> Unit,
) {
    val c = LocalRelayColors.current
    val sites = settings.sites
    val selectedId = settings.selectedSite?.id
    var menuOpen by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Site?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Sites", style = MaterialTheme.typography.titleLarge, color = c.ink)
                Text(
                    text = when (sites.size) {
                        0 -> "Your library is empty"
                        1 -> "1 site on this phone"
                        else -> "${sites.size} sites on this phone"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkMuted,
                )
            }
            Box {
                SecondaryButton(
                    text = "Add site",
                    onClick = { menuOpen = true },
                    icon = RelayIcon.Add,
                )
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Upload ZIP file", color = c.ink) },
                        leadingIcon = { LineIcon(RelayIcon.Add, tint = c.inkSecondary, size = 18.dp) },
                        onClick = {
                            menuOpen = false
                            onImportZip()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Upload folder", color = c.ink) },
                        leadingIcon = { LineIcon(RelayIcon.Sites, tint = c.inkSecondary, size = 18.dp) },
                        onClick = {
                            menuOpen = false
                            onImportFolder()
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        if (sites.isEmpty()) {
            EmptyLibrary(onImportZip = onImportZip, onImportFolder = onImportFolder)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                sites.forEach { site ->
                    val selected = site.id == selectedId
                    val sharing = snapshot.share?.siteId == site.id
                    SiteCard(
                        site = site,
                        selected = selected,
                        serving = selected && snapshot.isRunning,
                        sharing = sharing,
                        onSelect = { onSelect(site.id) },
                        onShare = { onShare(site.id) },
                        onStopShare = onStopShare,
                        onDelete = { pendingDelete = site },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Tap a site to serve it. Only uploaded sites can be shared; received sites stay locked from sharing but can still be hosted here.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted,
            )
        }
        Spacer(Modifier.height(28.dp))
    }

    val deleteTarget = pendingDelete
    if (deleteTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = c.raised,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Remove site?", style = MaterialTheme.typography.titleLarge, color = c.ink) },
            text = {
                Text(
                    text = "\"${deleteTarget.name}\" will be deleted from this phone. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDelete = null
                        onDelete(deleteTarget)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accentFill, contentColor = c.onAccentFill),
                ) {
                    Text("Remove", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDelete = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = c.inkSecondary),
                ) {
                    Text("Keep it")
                }
            },
        )
    }
}

@Composable
private fun SiteCard(
    site: Site,
    selected: Boolean,
    serving: Boolean,
    sharing: Boolean,
    onSelect: () -> Unit,
    onShare: () -> Unit,
    onStopShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalRelayColors.current
    val meta = buildString {
        if (site.origin == SiteOrigin.RECEIVED) {
            append("Received from ")
            append(site.receivedFrom?.takeIf { it.isNotBlank() } ?: "a nearby Relay user")
            append(" · ")
        } else {
            append("Uploaded · ")
        }
        append(SiteImporter.formatBytes(site.sizeBytes))
    }
    val status = when {
        sharing -> "Sharing"
        serving -> "Serving now"
        selected -> "Selected"
        else -> null
    }

    RelayCard(
        onClick = onSelect,
        borderColor = if (selected) c.accent.copy(alpha = 0.55f) else c.hairline,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = site.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(text = meta, style = MaterialTheme.typography.bodySmall, color = c.inkSecondary)
            }
            if (status != null) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) c.accent else c.inkMuted,
                )
            }
        }

        if (!site.shareable) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(RelayIcon.Lock, size = 15.dp, tint = c.inkMuted)
                Spacer(Modifier.width(6.dp))
                Text("Sharing locked", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            if (site.shareable) {
                if (sharing) {
                    TextAction(
                        text = "Stop sharing",
                        onClick = onStopShare,
                        icon = RelayIcon.Stop,
                        tint = c.accent,
                    )
                } else {
                    TextAction(
                        text = "Share",
                        onClick = onShare,
                        icon = RelayIcon.Share,
                        tint = c.ink,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TextAction(
                text = "Delete",
                onClick = onDelete,
                icon = RelayIcon.Delete,
                tint = c.inkMuted,
            )
        }
    }
}

@Composable
private fun EmptyLibrary(
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
) {
    val c = LocalRelayColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.raised,
            border = BorderStroke(1.dp, c.hairline),
            modifier = Modifier.size(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                LineIcon(RelayIcon.Sites, size = 24.dp, tint = c.inkSecondary)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("No sites yet", style = MaterialTheme.typography.titleLarge, color = c.ink)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Add a ZIP file or a folder with an index.html at its root. Relay keeps a copy on this phone and serves one site at a time.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkSecondary,
        )
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            text = "Upload ZIP file",
            onClick = onImportZip,
            modifier = Modifier.fillMaxWidth(),
            icon = RelayIcon.Add,
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            text = "Upload folder",
            onClick = onImportFolder,
            modifier = Modifier.fillMaxWidth(),
            icon = RelayIcon.Sites,
        )
    }
}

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.BackendStatus
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImporter
import com.zerotracex.relay.data.SiteOrigin
import com.zerotracex.relay.net.HostnameRules
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoAddress
import com.zerotracex.relay.ui.theme.MonoSmall

@Composable
fun SitesScreen(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onImportZip: () -> Unit,
    onImportFolder: () -> Unit,
    onToggleHost: (String, Boolean) -> Unit,
    onRenameHostname: (Site, String) -> Unit,
    onShare: (String) -> Unit,
    onStopShare: () -> Unit,
    onDelete: (Site) -> Unit,
    onSaveSecret: (Site, String, String) -> Unit,
    onRemoveSecret: (Site, String) -> Unit,
) {
    val c = LocalRelayColors.current
    val sites = settings.sites
    val hostedCount = settings.hostedSites.size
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
                        else -> "${sites.size} sites · $hostedCount turned on to host"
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
                    val hosted = site.hosted
                    val serving = hosted && snapshot.isRunning &&
                        snapshot.hostedSites.any { it.siteId == site.id }
                    val sharing = snapshot.share?.siteId == site.id
                    SiteCard(
                        site = site,
                        hosted = hosted,
                        serving = serving,
                        sharing = sharing,
                        onToggleHost = { onToggleHost(site.id, it) },
                        onRename = { label -> onRenameHostname(site, label) },
                        onShare = { onShare(site.id) },
                        onStopShare = onStopShare,
                        onDelete = { pendingDelete = site },
                        onSaveSecret = { name, value -> onSaveSecret(site, name, value) },
                        onRemoveSecret = { name -> onRemoveSecret(site, name) },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Turn on the sites you want to host. Each hosted site gets its own .local name on the same port. A backend in a site's backend folder is moved out of the public files and stored encrypted; only sites you uploaded can be renamed or shared.",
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
    hosted: Boolean,
    serving: Boolean,
    sharing: Boolean,
    onToggleHost: (Boolean) -> Unit,
    onRename: (String) -> Unit,
    onShare: () -> Unit,
    onStopShare: () -> Unit,
    onDelete: () -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onRemoveSecret: (String) -> Unit,
) {
    val c = LocalRelayColors.current
    var showRename by remember { mutableStateOf(false) }
    var showAddSecret by remember { mutableStateOf(false) }
    var secretToRemove by remember { mutableStateOf<String?>(null) }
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
        hosted -> "Hosted"
        else -> null
    }

    RelayCard(
        borderColor = if (hosted) c.accent.copy(alpha = 0.55f) else c.hairline,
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
                    color = if (hosted) c.accent else c.inkMuted,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            LineIcon(RelayIcon.Server, size = 15.dp, tint = if (hosted) c.accent else c.inkMuted)
            Spacer(Modifier.width(6.dp))
            Text(
                text = site.hostname.ifBlank { HostnameRules.host(site.name) },
                style = MonoAddress,
                color = c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (site.shareable) {
                TextAction(
                    text = "Change",
                    onClick = { showRename = true },
                    tint = c.ink,
                )
            } else {
                LineIcon(RelayIcon.Lock, size = 14.dp, tint = c.inkMuted)
                Spacer(Modifier.width(4.dp))
                Text("Name locked", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
            }
        }

        if (!site.shareable) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(RelayIcon.Lock, size = 15.dp, tint = c.inkMuted)
                Spacer(Modifier.width(6.dp))
                Text(
                    "Sharing locked · received sites stay on this phone for hosting only",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkMuted,
                )
            }
        }

        if (site.backendStatus == BackendStatus.SHARED_PROTECTED) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.raised,
                border = BorderStroke(1.dp, c.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LineIcon(RelayIcon.Lock, size = 15.dp, tint = c.accent)
                        Spacer(Modifier.width(6.dp))
                        Text("Protected backend included", style = MaterialTheme.typography.labelLarge, color = c.ink)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "An encrypted copy for hosting only. It can't be opened, edited, exported or shared onward.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary,
                    )
                    if (site.secretNames.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${site.secretNames.size} protected ${if (site.secretNames.size == 1) "key" else "keys"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkMuted,
                        )
                    }
                }
            }
        } else if (site.backendStatus == BackendStatus.LOCAL) {
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.raised,
                border = BorderStroke(1.dp, c.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LineIcon(RelayIcon.Server, size = 15.dp, tint = c.accent)
                        Spacer(Modifier.width(6.dp))
                        Text("Small backend · encrypted", style = MaterialTheme.typography.labelLarge, color = c.ink)
                        Spacer(Modifier.weight(1f))
                        TextAction(
                            text = if (site.secretNames.isEmpty()) "Add key" else "Add key",
                            onClick = { showAddSecret = true },
                            icon = RelayIcon.Add,
                            tint = c.accent,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "server.js and keys sit outside the public files in encrypted storage. Keys are only handed to the backend when it runs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary,
                    )
                    if (site.secretNames.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        site.secretNames.forEach { name ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = name,
                                    style = MonoSmall,
                                    color = c.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                TextAction(
                                    text = "Remove",
                                    onClick = { secretToRemove = name },
                                    tint = c.inkMuted,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text("No keys yet", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Hairline()
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Host on this phone", style = MaterialTheme.typography.labelLarge, color = c.ink)
                Text(
                    text = if (hosted) {
                        "Served at ${site.hostname} while the server runs"
                    } else {
                        "Off · not served right now"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = hosted,
                onCheckedChange = onToggleHost,
                colors = relaySwitchColors(),
            )
        }

        Spacer(Modifier.height(6.dp))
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

    if (showRename) {
        HostnameDialog(
            site = site,
            onDismiss = { showRename = false },
            onSave = { label ->
                showRename = false
                onRename(label)
            },
        )
    }

    if (showAddSecret) {
        AddSecretDialog(
            site = site,
            onDismiss = { showAddSecret = false },
            onSave = { name, value ->
                showAddSecret = false
                onSaveSecret(name, value)
            },
        )
    }

    val removing = secretToRemove
    if (removing != null) {
        AlertDialog(
            onDismissRequest = { secretToRemove = null },
            containerColor = c.raised,
            shape = RoundedCornerShape(20.dp),
            title = { Text("Remove key?", style = MaterialTheme.typography.titleLarge, color = c.ink) },
            text = {
                Text(
                    "The key \"$removing\" will be removed from this backend. This can't be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        secretToRemove = null
                        onRemoveSecret(removing)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accentFill, contentColor = c.onAccentFill),
                ) {
                    Text("Remove", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { secretToRemove = null },
                    colors = ButtonDefaults.textButtonColors(contentColor = c.inkSecondary),
                ) {
                    Text("Keep it")
                }
            },
        )
    }
}

@Composable
private fun AddSecretDialog(
    site: Site,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    val c = LocalRelayColors.current
    var name by remember(site.id) { mutableStateOf("") }
    var value by remember(site.id) { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val cleanName = name.trim()
        val problem = when {
            cleanName.isBlank() -> "Enter a key name"
            !Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$").matches(cleanName) ->
                "Start with a letter or underscore. Use letters, numbers and underscores only."
            value.toByteArray(Charsets.UTF_8).size > 8 * 1024 -> "That value is too long"
            else -> null
        }
        if (problem != null) {
            error = problem
        } else {
            onSave(cleanName, value)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.raised,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Add backend key", style = MaterialTheme.typography.titleLarge, color = c.ink) },
        text = {
            Column {
                Text(
                    "Keys are stored encrypted and appear in server.js as env.KEY_NAME. Using an existing name replaces its value.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 64) { name = it; error = null } },
                    label = { Text("Key name") },
                    placeholder = { Text("API_KEY") },
                    singleLine = true,
                    isError = error != null,
                    shape = RoundedCornerShape(12.dp),
                    colors = relayFieldColors(),
                    textStyle = MonoAddress.copy(color = c.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { if (it.length <= 8192) { value = it; error = null } },
                    label = { Text("Value") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(12.dp),
                    colors = relayFieldColors(),
                    textStyle = MonoAddress.copy(color = c.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(error ?: "", style = MaterialTheme.typography.bodySmall, color = c.danger)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accentFill, contentColor = c.onAccentFill),
            ) {
                Text("Save key", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = c.inkSecondary),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun HostnameDialog(
    site: Site,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val c = LocalRelayColors.current
    var input by remember(site.id) { mutableStateOf(HostnameRules.labelFromHost(site.hostname).ifBlank { HostnameRules.sanitizeBase(site.name) }) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val (label, message) = HostnameRules.validateInput(input)
        if (label == null) {
            error = message
        } else {
            onSave(label)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.raised,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Site hostname", style = MaterialTheme.typography.titleLarge, color = c.ink) },
        text = {
            Column {
                Text(
                    text = "Visitors on this Wi-Fi or hotspot open this site at its .local name. Lowercase letters, numbers and hyphens only, up to 63 characters. If the name is already used in your library, Relay adds the next number (name2, name3…).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
                Spacer(Modifier.height(14.dp))
                val message = error
                OutlinedTextField(
                    value = input,
                    onValueChange = { value ->
                        if (value.length <= 70) {
                            input = value
                            error = null
                        }
                    },
                    label = { Text("Name") },
                    suffix = { Text(".local", style = MonoSmall, color = c.inkMuted) },
                    singleLine = true,
                    isError = message != null,
                    supportingText = if (message != null) {
                        { Text(message) }
                    } else {
                        null
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = relayFieldColors(),
                    textStyle = MonoAddress.copy(color = c.ink),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { submit() },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accentFill, contentColor = c.onAccentFill),
            ) {
                Text("Save name", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColors(contentColor = c.inkSecondary),
            ) {
                Text("Cancel")
            }
        },
    )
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
            text = "Add a ZIP file or a folder with an index.html at its root. Relay keeps a copy on this phone and hosts each site at its own .local name on the same port.",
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

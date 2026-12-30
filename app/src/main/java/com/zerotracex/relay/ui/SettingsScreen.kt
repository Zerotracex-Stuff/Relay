package com.zerotracex.relay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.zerotracex.relay.BuildConfig
import com.zerotracex.relay.data.AppSettings
import com.zerotracex.relay.data.PortRules
import com.zerotracex.relay.data.RelayStore
import com.zerotracex.relay.data.ServerSnapshot
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoAddress
import com.zerotracex.relay.ui.theme.MonoSmall

private val IDLE_PRESETS = listOf(5, 15, 30, 60)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    snapshot: ServerSnapshot,
    onSetPort: (Int) -> Unit,
    onSetAutoStop: (Boolean, Int?) -> Unit,
) {
    val c = LocalRelayColors.current
    val focusManager = LocalFocusManager.current
    var showPortDialog by remember { mutableStateOf(false) }
    var customText by rememberSaveable(settings.autoStopMinutes) {
        mutableStateOf(
            if (settings.autoStopMinutes in IDLE_PRESETS) "" else settings.autoStopMinutes.toString()
        )
    }
    var customError by remember { mutableStateOf<String?>(null) }

    fun applyCustomMinutes() {
        val parsed = customText.trim().toIntOrNull()
        if (parsed == null || parsed !in RelayStore.MIN_IDLE_MINUTES..RelayStore.MAX_IDLE_MINUTES) {
            customError = "Use a number from ${RelayStore.MIN_IDLE_MINUTES} to ${RelayStore.MAX_IDLE_MINUTES}"
            return
        }
        customError = null
        focusManager.clearFocus()
        onSetAutoStop(true, parsed)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Text("Settings", style = MaterialTheme.typography.titleLarge, color = c.ink)

        // ---- Server ----
        GroupLabel("Server")
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Port", style = MaterialTheme.typography.titleMedium, color = c.ink)
                Text(
                    text = "${RelayStore.STANDARD_PORT}, or ${RelayStore.MIN_PORT} to ${RelayStore.MAX_PORT}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary,
                )
            }
            Text("${settings.port}", style = MonoAddress, color = c.ink)
            Spacer(Modifier.width(4.dp))
            TextAction(text = "Change", onClick = { showPortDialog = true }, tint = c.ink)
        }
        Hairline()
        Text(
            text = if (snapshot.isRunning) {
                "The server is live on port ${snapshot.port}. Saving a new port restarts it there."
            } else {
                "Port ${RelayStore.STANDARD_PORT} is the default, so .local addresses need no port number. If this phone refuses port ${RelayStore.STANDARD_PORT}, pick one from ${RelayStore.MIN_PORT} to ${RelayStore.MAX_PORT}. On other ports .local links include :port."
            },
            style = MaterialTheme.typography.bodySmall,
            color = c.inkMuted,
            modifier = Modifier.padding(top = 10.dp),
        )

        // ---- Auto-stop ----
        GroupLabel("Idle auto-stop")
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Stop when idle", style = MaterialTheme.typography.titleMedium, color = c.ink)
                Text(
                    text = if (settings.autoStopEnabled) "On · after ${settings.autoStopMinutes} min without activity" else "Off · the server runs until you stop it",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = settings.autoStopEnabled,
                onCheckedChange = { enabled ->
                    customError = null
                    onSetAutoStop(enabled, null)
                },
                colors = relaySwitchColors(),
            )
        }
        Hairline()

        if (settings.autoStopEnabled) {
            Text(
                text = "Stop after",
                style = MaterialTheme.typography.labelMedium,
                color = c.inkSecondary,
                modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IDLE_PRESETS.forEach { minutes ->
                    ChoiceChip(
                        label = "$minutes min",
                        selected = settings.autoStopMinutes == minutes,
                        onClick = {
                            customError = null
                            focusManager.clearFocus()
                            onSetAutoStop(true, minutes)
                        },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            val message = customError
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { value ->
                        if (value.length <= 4 && value.all { it.isDigit() }) {
                            customText = value
                            customError = null
                        }
                    },
                    placeholder = { Text("Custom") },
                    suffix = { Text("min", style = MaterialTheme.typography.bodySmall, color = c.inkMuted) },
                    singleLine = true,
                    isError = message != null,
                    shape = RoundedCornerShape(12.dp),
                    colors = relayFieldColors(),
                    textStyle = MonoAddress.copy(color = c.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { applyCustomMinutes() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                SecondaryButton(
                    text = "Set",
                    onClick = { applyCustomMinutes() },
                    enabled = customText.isNotBlank(),
                )
            }
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.danger,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Page visits, downloads, share requests and time with Relay open all count as activity. When the idle time runs out, the server stops on its own and the widget shows it as stopped.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted,
            )
            Spacer(Modifier.height(12.dp))
        } else {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Turn this on to stop the server after a quiet stretch. Nothing stops while Relay is open on screen or a transfer is running.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkMuted,
            )
        }

        // ---- Widget ----
        GroupLabel("Home screen widget")
        Hairline()
        NoteRow(
            icon = RelayIcon.Server,
            title = "Start and stop without opening Relay",
            body = "Long-press an empty spot on your home screen, open Widgets, then drag Relay into place. It shows how many sites are hosted and whether the server is running.",
            modifier = Modifier.padding(vertical = 14.dp),
        )
        Hairline()

        // ---- About ----
        GroupLabel("About")
        Hairline()
        Column(Modifier.padding(vertical = 14.dp)) {
            Text("Relay ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelLarge, color = c.ink)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Sites live on this phone and move only across your local Wi-Fi or hotspot between Relay users. No accounts, no cloud, no tracking.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Typefaces: Space Grotesk and JetBrains Mono, SIL Open Font License 1.1.",
                style = MonoSmall,
                color = c.inkMuted,
            )
        }
        Spacer(Modifier.height(28.dp))
    }

    if (showPortDialog) {
        PortDialog(
            current = settings.port,
            onDismiss = { showPortDialog = false },
            onSave = { port ->
                showPortDialog = false
                onSetPort(port)
            },
        )
    }
}

@Composable
private fun GroupLabel(text: String) {
    val c = LocalRelayColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = c.inkSecondary,
        modifier = Modifier.padding(top = 28.dp, bottom = 8.dp),
    )
}

@Composable
private fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalRelayColors.current
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .height(48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) c.accentFill else c.raised)
            .border(1.dp, if (selected) c.accentFill else c.hairlineStrong, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) c.onAccentFill else c.ink,
            maxLines = 1,
        )
    }
}

@Composable
internal fun PortDialog(
    current: Int,
    initial: Int = current,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    val c = LocalRelayColors.current
    val focusManager = LocalFocusManager.current
    var input by remember { mutableStateOf(initial.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        val (port, message) = PortRules.validate(input)
        if (port == null) {
            error = message
        } else {
            focusManager.clearFocus()
            onSave(port)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.raised,
        shape = RoundedCornerShape(20.dp),
        title = { Text("Server port", style = MaterialTheme.typography.titleLarge, color = c.ink) },
        text = {
            Column {
                Text(
                    text = "Choose ${RelayStore.STANDARD_PORT} for plain http://name.local links, or any port from ${RelayStore.MIN_PORT} to ${RelayStore.MAX_PORT}. If the server is running, Relay moves it to the new port.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
                Spacer(Modifier.height(14.dp))
                val message = error
                OutlinedTextField(
                    value = input,
                    onValueChange = { value ->
                        if (value.length <= 5 && value.all { it.isDigit() }) {
                            input = value
                            error = null
                        }
                    },
                    label = { Text("Port") },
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
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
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
                Text("Save port", fontWeight = FontWeight.Medium)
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

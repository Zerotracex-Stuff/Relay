package com.zerotracex.relay.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotracex.relay.share.DiscoveredShare
import com.zerotracex.relay.ui.theme.LocalRelayColors
import com.zerotracex.relay.ui.theme.MonoAddress

@Composable
fun ReceiveScreen(
    discovery: DiscoveryUi,
    receive: ReceiveUi,
    onBack: () -> Unit,
    onAsk: (DiscoveredShare) -> Unit,
    onConnectAddress: (String) -> Unit,
    onDismissResult: () -> Unit,
    onViewSites: () -> Unit,
) {
    val c = LocalRelayColors.current
    val working = receive is ReceiveUi.Working
    var address by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(icon = RelayIcon.Back, label = "Back", onClick = onBack, tint = c.ink)
            Spacer(Modifier.width(4.dp))
            Text("Receive a site", style = MaterialTheme.typography.titleLarge, color = c.ink)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Sites arrive straight from another Relay user on your Wi-Fi or hotspot. The sender approves every transfer.",
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkSecondary,
        )

        if (receive !is ReceiveUi.Idle) {
            Spacer(Modifier.height(20.dp))
            ReceiveStatusCard(
                receive = receive,
                onDismiss = onDismissResult,
                onViewSites = onViewSites,
            )
        }

        Text(
            text = "Nearby senders",
            style = MaterialTheme.typography.labelMedium,
            color = c.inkSecondary,
            modifier = Modifier.padding(top = 28.dp, bottom = 10.dp),
        )

        when {
            discovery.shares.isNotEmpty() -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    discovery.shares.forEach { share ->
                        DiscoveredRow(
                            share = share,
                            enabled = !working,
                            onClick = { onAsk(share) },
                        )
                    }
                }
                if (discovery.scanning) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(c.accent, size = 6.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Looking for more senders",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkMuted,
                        )
                    }
                }
            }
            discovery.scanning -> Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(c.accent, size = 6.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Looking for Relay senders on this Wi-Fi",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
            }
            else -> Text(
                text = "No senders found yet. Keep the sender on Relay with sharing on, both phones on the same Wi-Fi, then try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
        }
        discovery.error?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall, color = c.danger)
        }

        Text(
            text = "Or enter the sender's address",
            style = MaterialTheme.typography.labelMedium,
            color = c.inkSecondary,
            modifier = Modifier.padding(top = 28.dp, bottom = 6.dp),
        )
        Text(
            text = "It's the Wi-Fi link on the sender's Home screen, like 192.168.1.24 (or 192.168.1.24:8080 if they changed the port).",
            style = MaterialTheme.typography.bodySmall,
            color = c.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            placeholder = { Text("192.168.1.24") },
            singleLine = true,
            enabled = !working,
            shape = RoundedCornerShape(12.dp),
            colors = relayFieldColors(),
            textStyle = MonoAddress.copy(fontSize = 15.sp, color = c.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = {
                if (address.isNotBlank() && !working) onConnectAddress(address)
            }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            text = "Connect to sender",
            onClick = { onConnectAddress(address) },
            enabled = address.isNotBlank() && !working,
            modifier = Modifier.fillMaxWidth(),
            icon = RelayIcon.Receive,
        )

        Spacer(Modifier.height(20.dp))
        Text(
            text = "Received sites are saved with the sender's name and .local name. The name stays locked, sharing stays locked, and a protected backend can only be hosted — never opened, edited, exported or re-shared. You can turn hosting on or off in Sites.",
            style = MaterialTheme.typography.bodySmall,
            color = c.inkMuted,
        )
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun DiscoveredRow(
    share: DiscoveredShare,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalRelayColors.current
    RelayCard(onClick = if (enabled) onClick else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LineIcon(RelayIcon.Share, size = 20.dp, tint = if (enabled) c.inkSecondary else c.inkMuted)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = share.siteName,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "From ${share.deviceName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (share.hasBackend) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LineIcon(RelayIcon.Lock, size = 13.dp, tint = c.inkMuted)
                    Spacer(Modifier.width(4.dp))
                    Text("Protected backend", style = MaterialTheme.typography.bodySmall, color = c.inkMuted)
                }
                Spacer(Modifier.width(10.dp))
            }
            Text(
                text = "Ask",
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) c.accent else c.inkMuted,
            )
        }
    }
}

@Composable
private fun ReceiveStatusCard(
    receive: ReceiveUi,
    onDismiss: () -> Unit,
    onViewSites: () -> Unit,
) {
    val c = LocalRelayColors.current
    when (receive) {
        is ReceiveUi.Idle -> Unit
        is ReceiveUi.Working -> RelayCard {
            Text(
                text = receive.stage,
                style = MaterialTheme.typography.titleMedium,
                color = c.ink,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = receive.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
            if (receive.code.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Verification code for the sender's approval dialog",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkMuted,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = receive.code,
                    style = MonoAddress,
                    color = c.ink,
                )
            }
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = c.accent,
                trackColor = c.hairline,
            )
        }
        is ReceiveUi.Done -> RelayCard(borderColor = c.accent.copy(alpha = 0.45f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(RelayIcon.Check, size = 20.dp, tint = c.accent)
                Spacer(Modifier.width(8.dp))
                Text("Added to your library", style = MaterialTheme.typography.titleMedium, color = c.ink)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = buildString {
                    append("\"${receive.siteName}\" from ${receive.from}. It's saved as a received site")
                    if (receive.hostname.isNotBlank()) {
                        append(" at ${receive.hostname}")
                        if (receive.numbered) append(" (numbered because that name was already used here)")
                    }
                    if (receive.protectedBackend) {
                        append(". Its protected backend arrived encrypted and is locked for hosting only")
                    }
                    append(", locked from sharing, and ready to host from Sites.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton(
                    text = "Open Sites",
                    onClick = onViewSites,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TextAction(text = "Close", onClick = onDismiss, tint = c.inkSecondary)
            }
        }
        is ReceiveUi.Denied -> RelayCard {
            NoteRow(
                icon = RelayIcon.Info,
                title = "Request declined",
                body = receive.message,
            )
            Spacer(Modifier.height(6.dp))
            TextAction(text = "Dismiss", onClick = onDismiss, tint = c.inkSecondary)
        }
        is ReceiveUi.Failed -> RelayCard {
            NoteRow(
                icon = RelayIcon.Info,
                title = "Couldn't receive the site",
                body = receive.message,
                iconTint = c.accent,
                titleColor = c.accent,
            )
            Spacer(Modifier.height(6.dp))
            TextAction(text = "Dismiss", onClick = onDismiss, tint = c.inkSecondary)
        }
    }
}

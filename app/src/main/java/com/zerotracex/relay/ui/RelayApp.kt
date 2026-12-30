package com.zerotracex.relay.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zerotracex.relay.data.ApprovalRequest
import com.zerotracex.relay.service.RelayRuntime
import com.zerotracex.relay.ui.theme.LocalRelayColors
import kotlinx.coroutines.flow.collectLatest

@Composable
fun RelayApp(
    viewModel: RelayViewModel,
    onStartRequested: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snapshot by viewModel.snapshot.collectAsStateWithLifecycle()
    val discovery by viewModel.discovery.collectAsStateWithLifecycle()
    val receive by viewModel.receive.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var receiveOpen by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importZip)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::importFolder)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshService()
    }
    LaunchedEffect(Unit) {
        viewModel.messages.collectLatest { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }
    LaunchedEffect(Unit) {
        RelayRuntime.notices.collectLatest { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val closeReceive: () -> Unit = {
        viewModel.stopDiscovery()
        receiveOpen = false
    }
    val openReceive: () -> Unit = {
        viewModel.resetReceive()
        viewModel.startDiscovery()
        receiveOpen = true
    }

    BackHandler(enabled = receiveOpen) { closeReceive() }
    BackHandler(enabled = !receiveOpen && tab != 0) { tab = 0 }

    val copyAddress: (String) -> Unit = { text ->
        clipboard.setText(AnnotatedString(text))
        viewModel.notify("Address copied")
    }
    val openBrowser: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            viewModel.notify("No browser is available for this link")
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) { data ->
                    val c = LocalRelayColors.current
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.plate,
                        border = BorderStroke(1.dp, c.plateBorder),
                    ) {
                        Text(
                            text = data.visuals.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.onPlate,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            },
            bottomBar = {
                if (!receiveOpen) {
                    Column {
                        Hairline()
                        RelayBottomBar(selected = tab, onSelect = { tab = it })
                    }
                }
            },
        ) { inner ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(inner),
            ) {
                when {
                    receiveOpen -> ReceiveScreen(
                        discovery = discovery,
                        receive = receive,
                        onBack = closeReceive,
                        onAsk = viewModel::receiveFromDiscovered,
                        onConnectAddress = viewModel::receiveFromAddress,
                        onDismissResult = viewModel::dismissReceiveResult,
                        onViewSites = {
                            viewModel.dismissReceiveResult()
                            viewModel.stopDiscovery()
                            receiveOpen = false
                            tab = 1
                        },
                    )
                    tab == 0 -> HomeScreen(
                        settings = settings,
                        snapshot = snapshot,
                        onStart = onStartRequested,
                        onStop = viewModel::stopServer,
                        onSetPort = viewModel::setPort,
                        onCopy = copyAddress,
                        onOpen = openBrowser,
                        onShare = viewModel::startShare,
                        onStopShare = viewModel::stopShare,
                        onReceive = openReceive,
                    )
                    tab == 1 -> SitesScreen(
                        settings = settings,
                        snapshot = snapshot,
                        onImportZip = {
                            zipPicker.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream",
                                )
                            )
                        },
                        onImportFolder = { folderPicker.launch(null) },
                        onToggleHost = viewModel::setHosted,
                        onRenameHostname = viewModel::renameHostname,
                        onShare = viewModel::startShare,
                        onStopShare = viewModel::stopShare,
                        onDelete = viewModel::deleteSite,
                        onSaveSecret = viewModel::saveBackendSecret,
                        onRemoveSecret = viewModel::removeBackendSecret,
                    )
                    else -> SettingsScreen(
                        settings = settings,
                        snapshot = snapshot,
                        onSetPort = viewModel::setPort,
                        onSetAutoStop = { enabled, minutes -> viewModel.setAutoStop(enabled, minutes) },
                    )
                }
            }
        }

        val busyMessage = busy
        if (busyMessage != null) {
            BusyDialog(message = busyMessage)
        }

        val pending = snapshot.pendingApprovals.firstOrNull()
        if (pending != null) {
            ApprovalDialog(
                request = pending,
                onAllow = { viewModel.respondApproval(pending.requestId, true) },
                onDeny = { viewModel.respondApproval(pending.requestId, false) },
            )
        }
    }
}

@Composable
private fun RelayBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    val c = LocalRelayColors.current
    val items = listOf(
        Triple("Home", RelayIcon.Home, 0),
        Triple("Sites", RelayIcon.Sites, 1),
        Triple("Settings", RelayIcon.Settings, 2),
    )
    NavigationBar(
        containerColor = c.background,
        tonalElevation = 0.dp,
    ) {
        items.forEach { (label, icon, index) ->
            val isSelected = selected == index
            NavigationBarItem(
                selected = isSelected,
                onClick = { onSelect(index) },
                icon = {
                    LineIcon(
                        icon = icon,
                        size = 22.dp,
                        tint = if (isSelected) c.ink else c.inkMuted,
                    )
                },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        fontSize = 12.sp,
                    )
                },
                alwaysShowLabel = true,
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = c.ink,
                    selectedTextColor = c.ink,
                    indicatorColor = c.hairline,
                    unselectedIconColor = c.inkMuted,
                    unselectedTextColor = c.inkMuted,
                ),
            )
        }
    }
}

@Composable
private fun ApprovalDialog(
    request: ApprovalRequest,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val c = LocalRelayColors.current
    var answered by remember(request.requestId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {
            if (!answered) {
                answered = true
                onDeny()
            }
        },
        containerColor = c.raised,
        shape = RoundedCornerShape(20.dp),
        title = {
            Text(
                text = "Allow this download?",
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
            )
        },
        text = {
            Column {
                Text(
                    text = "${request.receiverName} wants to receive",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "\"${request.siteName}\"",
                    style = MaterialTheme.typography.titleMedium,
                    color = c.ink,
                )
                Spacer(Modifier.height(8.dp))
                if (request.hostname.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Their copy will use the name ${request.hostname}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkMuted,
                    )
                }
                if (request.hasProtectedBackend) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.background,
                        border = BorderStroke(1.dp, c.hairline),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                text = "Protected backend included",
                                style = MaterialTheme.typography.labelLarge,
                                color = c.ink,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "server.js and its keys travel encrypted and can only be unlocked on their phone for hosting. They won't be able to open, edit, export or re-share them.",
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkSecondary,
                            )
                        }
                    }
                }
                if (request.verificationCode.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Check this code matches the one on their phone:",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkMuted,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = request.verificationCode,
                        style = com.zerotracex.relay.ui.theme.MonoAddress,
                        color = c.ink,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "over your Wi-Fi. Nothing leaves this phone unless you allow it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!answered) {
                        answered = true
                        onAllow()
                    }
                },
                enabled = !answered,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accentFill,
                    contentColor = c.onAccentFill,
                    disabledContainerColor = c.accentFill.copy(alpha = 0.5f),
                    disabledContentColor = c.onAccentFill,
                ),
            ) {
                Text("Allow", fontWeight = FontWeight.Medium)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (!answered) {
                        answered = true
                        onDeny()
                    }
                },
                enabled = !answered,
                colors = ButtonDefaults.textButtonColors(contentColor = c.inkSecondary),
            ) {
                Text("Deny")
            }
        },
    )
}

@Composable
private fun BusyDialog(message: String) {
    val c = LocalRelayColors.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.raised,
            border = BorderStroke(1.dp, c.hairlineStrong),
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = c.accent,
                    strokeWidth = 2.dp,
                    trackColor = c.hairline,
                )
                Spacer(Modifier.width(14.dp))
                Text(message, style = MaterialTheme.typography.bodyMedium, color = c.ink)
            }
        }
    }
}

package com.zerotracex.relay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.zerotracex.relay.server.ActivityTracker
import com.zerotracex.relay.ui.RelayApp
import com.zerotracex.relay.ui.RelayViewModel
import com.zerotracex.relay.ui.theme.RelayTheme

class MainActivity : ComponentActivity() {
    private val viewModel: RelayViewModel by viewModels()
    private var startAfterPermission = false

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Start either way. Notifications are a convenience for share approvals, not a requirement.
        if (startAfterPermission) {
            startAfterPermission = false
            viewModel.startServer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RelayTheme {
                RelayApp(
                    viewModel = viewModel,
                    onStartRequested = ::requestStart,
                )
            }
        }
    }

    private fun requestStart() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            startAfterPermission = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startServer()
        }
    }

    override fun onStart() {
        super.onStart()
        ActivityTracker.appVisible = true
        ActivityTracker.touch()
    }

    override fun onStop() {
        super.onStop()
        ActivityTracker.appVisible = false
        ActivityTracker.touch()
    }
}

package com.zerotracex.relay.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.zerotracex.relay.MainActivity
import com.zerotracex.relay.R
import com.zerotracex.relay.data.ApprovalRequest
import com.zerotracex.relay.data.ServerSnapshot

object NotificationHelper {
    const val SERVER_NOTIFICATION_ID = 1001
    const val ERROR_NOTIFICATION_ID = 1002
    const val SERVER_CHANNEL = "relay_server"
    const val APPROVAL_CHANNEL = "relay_approvals"
    const val ALERT_CHANNEL = "relay_alerts"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(SERVER_CHANNEL, "Server status", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Keeps the Relay web server and share session running"
                setShowBadge(false)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(APPROVAL_CHANNEL, "Share requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Asks you to approve a nearby device before it downloads a site"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL, "Server alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Startup problems and server notices"
            }
        )
    }

    fun buildServerNotification(context: Context, snapshot: ServerSnapshot): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            600,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            context,
            601,
            Intent(context, RelayService::class.java).setAction(RelayService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val share = snapshot.share
        val hosted = snapshot.hostedSites
        val title = when {
            snapshot.phase == com.zerotracex.relay.data.ServerPhase.Starting -> "Relay is starting"
            share != null -> "Sharing ${share.siteName}"
            hosted.size == 1 -> "Serving ${hosted.first().name}"
            hosted.size > 1 -> "Serving ${hosted.size} sites"
            else -> "Relay server"
        }
        val wlan = snapshot.wlanIp
        val urls = hosted.joinToString("\n") { it.url }
        val text = when {
            snapshot.phase == com.zerotracex.relay.data.ServerPhase.Starting -> "Opening port ${snapshot.port}"
            share != null -> "Waiting for receivers · ${share.address ?: "WLAN unavailable"}"
            hosted.size == 1 -> {
                val ipLine = wlan?.let { " · IP $it" } ?: " · WLAN unavailable"
                hosted.first().url + ipLine
            }
            hosted.size > 1 -> "${hosted.size} sites · ${hosted.first().url} +${hosted.size - 1} more"
            wlan != null -> "localhost:${snapshot.port} · $wlan:${snapshot.port}"
            else -> "localhost:${snapshot.port} · WLAN unavailable"
        }
        val bigText = when {
            share == null && urls.isNotEmpty() -> urls
            else -> text
        }
        val builder = NotificationCompat.Builder(context, SERVER_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_relay)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop server", stopIntent)
        return builder.build()
    }

    fun showApproval(context: Context, request: ApprovalRequest) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val allow = PendingIntent.getService(
            context,
            approvalId(request.requestId),
            Intent(context, RelayService::class.java)
                .setAction(RelayService.ACTION_ALLOW)
                .putExtra(RelayService.EXTRA_REQUEST_ID, request.requestId),
            flags,
        )
        val deny = PendingIntent.getService(
            context,
            approvalId(request.requestId) + 1,
            Intent(context, RelayService::class.java)
                .setAction(RelayService.ACTION_DENY)
                .putExtra(RelayService.EXTRA_REQUEST_ID, request.requestId),
            flags,
        )
        val openIntent = PendingIntent.getActivity(
            context,
            610,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags,
        )
        val notification = NotificationCompat.Builder(context, APPROVAL_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_relay)
            .setContentTitle("Allow a nearby download?")
            .setContentText(
                "${request.receiverName} wants to receive \"${request.siteName}\"" +
                    (if (request.hasProtectedBackend) " (protected backend included)" else "") +
                    " over WLAN"
            )
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "${request.receiverName} wants to receive \"${request.siteName}\"" +
                        (if (request.hasProtectedBackend) " with its protected backend" else "") +
                        " over WLAN. Code: ${request.verificationCode}"
                )
            )
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .addAction(0, "Deny", deny)
            .addAction(0, "Allow", allow)
            .build()
        manager.notify(approvalId(request.requestId), notification)
    }

    fun cancelApproval(context: Context, requestId: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.cancel(approvalId(requestId))
    }

    fun approvalId(requestId: String): Int = 2000 + (requestId.hashCode() and 0x0FFFFFFF) % 100000

    fun showError(context: Context, message: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = PendingIntent.getActivity(
            context,
            620,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_relay)
            .setContentTitle("Relay couldn't start the server")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        manager.notify(ERROR_NOTIFICATION_ID, notification)
    }
}

package com.zerotracex.relay.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.zerotracex.relay.MainActivity
import com.zerotracex.relay.service.RelayService

class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TOGGLE) return
        val state = WidgetPrefs.read(context)
        if (state.running) {
            val stop = Intent(context, RelayService::class.java).setAction(RelayService.ACTION_STOP)
            runCatching { context.startService(stop) }
            return
        }
        if (!state.canStart) {
            val open = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(open)
            return
        }
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RelayService::class.java).setAction(RelayService.ACTION_START),
            )
        }.onFailure {
            val open = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            runCatching { context.startActivity(open) }
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.zerotracex.relay.widget.TOGGLE"
    }
}

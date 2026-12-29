package com.zerotracex.relay.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.zerotracex.relay.MainActivity
import com.zerotracex.relay.R

class RelayWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { widgetId -> updateWidget(context, appWidgetManager, widgetId) }
    }

    override fun onEnabled(context: Context) {
        updateAll(context)
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RelayWidgetProvider::class.java))
            ids.forEach { id -> updateWidget(context, manager, id) }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val state = WidgetPrefs.read(context)
            val views = RemoteViews(context.packageName, R.layout.widget_relay)

            views.setTextViewText(R.id.widget_site, state.siteName)
            views.setViewVisibility(R.id.widget_dot, View.VISIBLE)
            views.setInt(
                R.id.widget_dot,
                "setBackgroundResource",
                if (state.running) R.drawable.widget_dot_running else R.drawable.widget_dot_stopped,
            )
            if (state.running) {
                views.setTextViewText(R.id.widget_status, "Running · port ${state.port}")
                views.setTextViewText(R.id.widget_action, "Stop server")
                views.setInt(R.id.widget_action, "setBackgroundResource", R.drawable.widget_button_stop_bg)
                views.setTextColor(R.id.widget_action, 0xFFF4F1EA.toInt())
            } else {
                views.setTextViewText(
                    R.id.widget_status,
                    if (state.canStart) "Server stopped · port ${state.port}" else "Turn on a site in Relay to begin",
                )
                views.setTextViewText(R.id.widget_action, "Start server")
                views.setInt(R.id.widget_action, "setBackgroundResource", R.drawable.widget_button_bg)
                views.setTextColor(R.id.widget_action, 0xFF1B1A17.toInt())
            }

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_root,
                PendingIntent.getActivity(context, 702, openIntent, flags),
            )
            val toggleIntent = Intent(context, WidgetActionReceiver::class.java).setAction(WidgetActionReceiver.ACTION_TOGGLE)
            views.setOnClickPendingIntent(
                R.id.widget_action,
                PendingIntent.getBroadcast(context, 701, toggleIntent, flags),
            )
            manager.updateAppWidget(widgetId, views)
        }
    }
}

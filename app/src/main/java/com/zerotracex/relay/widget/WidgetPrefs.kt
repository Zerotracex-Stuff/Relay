package com.zerotracex.relay.widget

import android.content.Context

data class WidgetState(
    val running: Boolean = false,
    val siteName: String = "No sites turned on",
    val port: Int = 80,
    val canStart: Boolean = false,
)

object WidgetPrefs {
    private const val FILE = "relay_widget"
    private const val KEY_RUNNING = "running"
    private const val KEY_SITE = "site"
    private const val KEY_PORT = "port"
    private const val KEY_CAN_START = "can_start"

    fun read(context: Context): WidgetState {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return WidgetState(
            running = prefs.getBoolean(KEY_RUNNING, false),
            siteName = prefs.getString(KEY_SITE, "No sites turned on") ?: "No sites turned on",
            port = prefs.getInt(KEY_PORT, 80),
            canStart = prefs.getBoolean(KEY_CAN_START, false),
        )
    }

    fun write(context: Context, state: WidgetState) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, state.running)
            .putString(KEY_SITE, state.siteName)
            .putInt(KEY_PORT, state.port)
            .putBoolean(KEY_CAN_START, state.canStart)
            .apply()
        RelayWidgetProvider.updateAll(context.applicationContext)
    }
}

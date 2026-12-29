package com.zerotracex.relay.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.relayDataStore: DataStore<Preferences> by preferencesDataStore(name = "relay_store")

class RelayStore(context: Context) {
    private val appContext = context.applicationContext
    private val store = appContext.relayDataStore

    private object Keys {
        val port = intPreferencesKey("port")
        val selectedSiteId = stringPreferencesKey("selected_site_id")
        val sites = stringPreferencesKey("sites_json")
        val autoStopEnabled = booleanPreferencesKey("auto_stop_enabled")
        val autoStopMinutes = intPreferencesKey("auto_stop_minutes")
    }

    val settings: Flow<AppSettings> = store.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs ->
            AppSettings(
                port = prefs[Keys.port] ?: 8080,
                selectedSiteId = prefs[Keys.selectedSiteId],
                autoStopEnabled = prefs[Keys.autoStopEnabled] ?: false,
                autoStopMinutes = prefs[Keys.autoStopMinutes] ?: 15,
                sites = decodeSites(prefs[Keys.sites]),
            )
        }

    suspend fun addSite(site: Site, makeSelected: Boolean) {
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites])
            val updated = current + site
            prefs[Keys.sites] = encodeSites(updated)
            if (makeSelected || prefs[Keys.selectedSiteId].isNullOrBlank()) {
                prefs[Keys.selectedSiteId] = site.id
            }
        }
    }

    suspend fun deleteSite(siteId: String) {
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites])
            val updated = current.filterNot { it.id == siteId }
            prefs[Keys.sites] = encodeSites(updated)
            if (prefs[Keys.selectedSiteId] == siteId) {
                val replacement = updated.firstOrNull()?.id
                if (replacement == null) prefs.remove(Keys.selectedSiteId) else prefs[Keys.selectedSiteId] = replacement
            }
        }
    }

    suspend fun selectSite(siteId: String) {
        store.edit { prefs -> prefs[Keys.selectedSiteId] = siteId }
    }

    suspend fun setPort(port: Int) {
        store.edit { prefs -> prefs[Keys.port] = port }
    }

    suspend fun setAutoStop(enabled: Boolean, minutes: Int? = null) {
        store.edit { prefs ->
            prefs[Keys.autoStopEnabled] = enabled
            if (minutes != null) prefs[Keys.autoStopMinutes] = minutes
        }
    }

    private fun decodeSites(raw: String?): List<Site> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id")
                    if (id.isBlank()) continue
                    add(
                        Site(
                            id = id,
                            name = item.optString("name", "Site"),
                            origin = if (item.optString("origin") == SiteOrigin.RECEIVED.name) SiteOrigin.RECEIVED else SiteOrigin.UPLOADED,
                            receivedFrom = item.optString("receivedFrom").takeIf { it.isNotBlank() && it != "null" },
                            sizeBytes = item.optLong("sizeBytes", 0L),
                            addedAt = item.optLong("addedAt", 0L),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeSites(sites: List<Site>): String {
        val array = JSONArray()
        sites.forEach { site ->
            array.put(
                JSONObject()
                    .put("id", site.id)
                    .put("name", site.name)
                    .put("origin", site.origin.name)
                    .put("receivedFrom", site.receivedFrom)
                    .put("sizeBytes", site.sizeBytes)
                    .put("addedAt", site.addedAt)
            )
        }
        return array.toString()
    }

    companion object {
        const val DEFAULT_PORT = 8080
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        const val DEFAULT_IDLE_MINUTES = 15
        const val MIN_IDLE_MINUTES = com.zerotracex.relay.server.IdlePolicy.MIN_MINUTES
        const val MAX_IDLE_MINUTES = com.zerotracex.relay.server.IdlePolicy.MAX_MINUTES
    }
}

object PortRules {
    fun validate(input: String): Pair<Int?, String?> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null to "Enter a port number"
        val port = trimmed.toIntOrNull() ?: return null to "Use numbers only"
        if (port !in RelayStore.MIN_PORT..RelayStore.MAX_PORT) {
            return null to "Use a port between 1024 and 65535"
        }
        return port to null
    }
}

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
import com.zerotracex.relay.net.HostnameRules
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.relayDataStore: DataStore<Preferences> by preferencesDataStore(name = "relay_store")

class RelayStore(context: Context) {
    data class RenameResult(val hostname: String, val label: String, val numbered: Boolean)

    private val appContext = context.applicationContext
    private val store = appContext.relayDataStore

    private object Keys {
        val port = intPreferencesKey("port")
        // Kept only to migrate libraries saved before sites could be hosted individually.
        val legacySelectedSiteId = stringPreferencesKey("selected_site_id")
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
                port = prefs[Keys.port] ?: RelayStore.DEFAULT_PORT,
                autoStopEnabled = prefs[Keys.autoStopEnabled] ?: false,
                autoStopMinutes = prefs[Keys.autoStopMinutes] ?: 15,
                sites = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId]),
            )
        }

    /** Adds a site and returns the copy that was stored, with its final unique hostname. */
    suspend fun addSite(site: Site, hosted: Boolean): Site {
        var added = site
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            val taken = takenLabels(current)
            val base = HostnameRules.labelFromHost(site.hostname).ifBlank { HostnameRules.sanitizeBase(site.name) }
            val label = HostnameRules.nextAvailable(base, taken)
            added = site.copy(hostname = HostnameRules.host(label), hosted = hosted)
            prefs[Keys.sites] = encodeSites(current + added)
        }
        return added
    }

    suspend fun deleteSite(siteId: String) {
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            prefs[Keys.sites] = encodeSites(current.filterNot { it.id == siteId })
        }
    }

    suspend fun setHosted(siteId: String, hosted: Boolean) {
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            prefs[Keys.sites] = encodeSites(current.map { if (it.id == siteId) it.copy(hosted = hosted) else it })
        }
    }

    suspend fun updateSecretNames(siteId: String, secretNames: List<String>) {
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            prefs[Keys.sites] = encodeSites(current.map { site ->
                if (site.id == siteId) site.copy(secretNames = secretNames) else site
            })
        }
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

    /**
     * Renames a site's `.local` label. Only uploaded sites can be renamed by the
     * user; if the requested name is taken the next numbered variant is used.
     * Returns null when the site is missing or is a received site.
     */
    suspend fun renameSite(siteId: String, requestedLabel: String): RenameResult? {
        var result: RenameResult? = null
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            val site = current.firstOrNull { it.id == siteId } ?: return@edit
            if (site.origin != SiteOrigin.UPLOADED) return@edit
            val outcome = assignHostnameLocked(current, site, requestedLabel)
            prefs[Keys.sites] = encodeSites(current.map { if (it.id == siteId) it.copy(hostname = outcome.hostname) else it })
            result = outcome
        }
        return result
    }

    /**
     * Moves a site (uploaded or received) to the next free name. Used only for
     * on-network mDNS conflicts, never for user edits of received sites.
     */
    suspend fun resolveHostname(siteId: String, requestedLabel: String): String? {
        var assigned: String? = null
        store.edit { prefs ->
            val current = decodeSites(prefs[Keys.sites], prefs[Keys.legacySelectedSiteId])
            val site = current.firstOrNull { it.id == siteId } ?: return@edit
            // The site's current name is treated as taken so a conflict always
            // moves it to the next number (x -> x2 -> x3 ...).
            val own = HostnameRules.labelFromHost(site.hostname).takeIf { it.isNotBlank() }?.let { setOf(it) }.orEmpty()
            val outcome = assignHostnameLocked(current, site, requestedLabel, own)
            prefs[Keys.sites] = encodeSites(current.map { if (it.id == siteId) it.copy(hostname = outcome.hostname) else it })
            assigned = outcome.hostname
        }
        return assigned
    }

    // Callers hold a store.edit transaction and pass the current decoded list.
    private fun assignHostnameLocked(
        current: List<Site>,
        site: Site,
        requestedLabel: String,
        extraTaken: Set<String> = emptySet(),
    ): RenameResult {
        val taken = takenLabels(current.filter { it.id != site.id }) + extraTaken
        val base = HostnameRules.labelFromHost(requestedLabel).ifBlank { HostnameRules.sanitizeBase(requestedLabel) }
        val label = HostnameRules.nextAvailable(base, taken)
        val hostname = HostnameRules.host(label)
        return RenameResult(hostname = hostname, label = label, numbered = label != base)
    }

    private fun takenLabels(sites: List<Site>): Set<String> = sites.mapNotNull { site ->
        HostnameRules.labelFromHost(site.hostname).takeIf { it.isNotBlank() }
    }.toSet()

    private fun decodeSites(raw: String?, legacySelectedId: String?): List<Site> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val objects = ArrayList<JSONObject>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optString("id").isNotBlank()) objects.add(item)
            }
            val hasHostedFlag = objects.any { it.has("hosted") }
            val ids = objects.map { it.optString("id") }.toSet()
            val fallbackSelected = legacySelectedId?.takeIf { it.isNotBlank() && it in ids }
                ?: objects.firstOrNull()?.optString("id")
            val used = HashSet<String>()
            val result = ArrayList<Site>(objects.size)
            for (item in objects) {
                val id = item.optString("id")
                val name = item.optString("name", "Site")
                val origin = if (item.optString("origin") == SiteOrigin.RECEIVED.name) SiteOrigin.RECEIVED else SiteOrigin.UPLOADED
                val rawHost = item.optString("hostname", "")
                val base = HostnameRules.labelFromHost(rawHost).ifBlank { HostnameRules.sanitizeBase(name) }
                val label = HostnameRules.nextAvailable(base, used)
                used.add(label)
                val hosted = if (hasHostedFlag) item.optBoolean("hosted", false) else id == fallbackSelected
                val backendStatus = when (item.optString("backendStatus")) {
                    BackendStatus.LOCAL.name -> BackendStatus.LOCAL
                    BackendStatus.SHARED_PROTECTED.name -> BackendStatus.SHARED_PROTECTED
                    else -> BackendStatus.NONE
                }
                val secretArray = item.optJSONArray("secretNames")
                val secretNames = if (secretArray == null) emptyList() else buildList {
                    for (index in 0 until secretArray.length()) {
                        secretArray.optString(index).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
                result.add(
                    Site(
                        id = id,
                        name = name,
                        origin = origin,
                        receivedFrom = item.optString("receivedFrom").takeIf { it.isNotBlank() && it != "null" },
                        sizeBytes = item.optLong("sizeBytes", 0L),
                        addedAt = item.optLong("addedAt", 0L),
                        hostname = HostnameRules.host(label),
                        hosted = hosted,
                        backendStatus = backendStatus,
                        secretNames = if (backendStatus == BackendStatus.NONE) emptyList() else secretNames,
                    )
                )
            }
            result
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
                    .put("hostname", site.hostname)
                    .put("hosted", site.hosted)
                    .put("backendStatus", site.backendStatus.name)
                    .put("secretNames", JSONArray(site.secretNames))
            )
        }
        return array.toString()
    }

    companion object {
        const val STANDARD_PORT = 80
        const val DEFAULT_PORT = STANDARD_PORT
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
        if (port != RelayStore.STANDARD_PORT && port !in RelayStore.MIN_PORT..RelayStore.MAX_PORT) {
            return null to "Use 80 or a port between 1024 and 65535"
        }
        return port to null
    }
}

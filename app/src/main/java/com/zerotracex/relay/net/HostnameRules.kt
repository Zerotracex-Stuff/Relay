package com.zerotracex.relay.net

import java.util.Locale

/**
 * Rules for per-site `.local` hostnames. Only the label in front of `.local`
 * is stored/validated; the full hostname is always `label.local`.
 */
object HostnameRules {
    const val SUFFIX = ".local"
    private val LABEL = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")
    private val TRAILING_NUMBER = Regex("^(.*?)(\\d+)$")

    fun host(label: String): String = "$label$SUFFIX"

    fun labelFromHost(host: String): String {
        var value = host.trim().lowercase(Locale.US).trimEnd('.')
        if (value.endsWith(SUFFIX)) value = value.removeSuffix(SUFFIX)
        return if (value.isNotEmpty() && LABEL.matches(value)) value else ""
    }

    /** Validates user input like `portfolio` or `portfolio.local`. Returns the label or an error. */
    fun validateInput(raw: String): Pair<String?, String?> {
        var value = raw.trim().lowercase(Locale.US).trimEnd('.')
        if (value.endsWith(SUFFIX)) value = value.removeSuffix(SUFFIX)
        if (value.isBlank()) return null to "Enter a name like portfolio.local"
        if (value.contains('.')) return null to "Use one name before .local, like portfolio.local"
        if (value.length > 63) return null to "Keep the name to 63 characters or fewer"
        if (value.any { ch -> !(ch in 'a'..'z' || ch in '0'..'9' || ch == '-') }) {
            return null to "Use letters, numbers and hyphens only"
        }
        if (value.startsWith('-') || value.endsWith('-')) {
            return null to "Start and end with a letter or number"
        }
        if (!LABEL.matches(value)) return null to "Use letters, numbers and hyphens only"
        return value to null
    }

    /** Turns a site/folder name into a safe DNS label. */
    fun sanitizeBase(name: String): String {
        val value = name.trim().lowercase(Locale.US).removeSuffix(".local").removeSuffix(".zip").removeSuffix(".local")
        val cleaned = buildString {
            value.forEach { ch ->
                if (ch in 'a'..'z' || ch in '0'..'9') append(ch) else append('-')
            }
        }
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(63)
            .trimEnd('-')
        return cleaned.ifBlank { "site" }
    }

    /**
     * Returns `base` if free, otherwise the next free numbered variant:
     * `x` -> `x2`, `x3`, ... and `x2` -> `x3`, ...
     */
    fun nextAvailable(base: String, taken: Set<String>): String {
        val start = labelFromHost(base).ifBlank { sanitizeBase(base) }
        val used = taken.map { it.trim().lowercase(Locale.US).removeSuffix(SUFFIX) }.toSet()
        if (start !in used) return start
        val match = TRAILING_NUMBER.matchEntire(start)
        val stem: String
        val first: Int
        if (match != null && match.groupValues[1].isNotBlank()) {
            stem = match.groupValues[1].trimEnd('-')
            val number = match.groupValues[2].toIntOrNull() ?: 1
            first = (number + 1).coerceAtLeast(2)
        } else {
            stem = start
            first = 2
        }
        var n = first
        while (n < 1_000_000) {
            val suffix = n.toString()
            val room = (63 - suffix.length).coerceAtLeast(1)
            val trimmed = stem.take(room).trimEnd('-').ifBlank { "site" }
            val candidate = trimmed + suffix
            if (candidate !in used) return candidate
            n++
        }
        return "site${System.currentTimeMillis() % 100_000}"
    }

    fun isAdvertisable(host: String): Boolean = labelFromHost(host).isNotEmpty()
}

object UrlFormat {
    const val STANDARD_PORT = 80

    fun origin(host: String, port: Int): String {
        val formatted = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return if (port == STANDARD_PORT) "http://$formatted" else "http://$formatted:$port"
    }
}

data class RoutableSite(val siteId: String, val hostname: String)

/** Routing for the HTTP Host header so several `.local` sites share one port. */
object HostRouting {
    fun hostOnly(header: String?): String {
        var value = header?.trim()?.lowercase(Locale.US).orEmpty()
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end > 0) value = value.substring(1, end)
        } else {
            val colon = value.indexOf(':')
            if (colon >= 0 && value.indexOf(':', colon + 1) < 0) value = value.substring(0, colon)
        }
        return value.trimEnd('.')
    }

    fun matchSite(header: String?, sites: List<RoutableSite>): RoutableSite? {
        val host = hostOnly(header)
        if (host.isBlank()) return null
        val exact = sites.firstOrNull { site ->
            site.hostname.trim().lowercase(Locale.US).trimEnd('.') == host
        }
        if (exact != null) return exact
        // On-phone aliases: `we.localhost` resolves to loopback on Android and
        // Chrome without Wi-Fi, and routes to the `we.local` site.
        if (host.endsWith(".localhost")) {
            val label = host.removeSuffix(".localhost")
            if (label.isNotEmpty() && !label.contains('.')) {
                return sites.firstOrNull { site -> HostnameRules.labelFromHost(site.hostname) == label }
            }
        }
        return null
    }

    /** True for localhost/loopback requests. */
    fun isLoopback(header: String?): Boolean {
        val host = hostOnly(header)
        return host.isBlank() || host == "localhost" || host == "127.0.0.1" || host == "::1"
    }

    /** True for direct IP or localhost requests, which get the directory page. */
    fun isLocalOrIp(header: String?): Boolean {
        val host = hostOnly(header)
        if (host.isBlank() || host == "localhost" || host == "::1") return true
        val parts = host.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() }
        }
    }
}

/**
 * Access to hosted sites on the phone itself with no Wi-Fi or hotspot at all.
 * Android resolves `*.localhost` to loopback, so `<label>.localhost` reaches the
 * same site as `<label>.local` while keeping root-absolute asset paths intact.
 * The `/__relay/local/<siteId>/` path form is a raw browser fallback.
 */
object LocalAccess {
    const val PREFIX = "/__relay/local/"

    fun hostnameFor(siteHostname: String): String {
        val label = HostnameRules.labelFromHost(siteHostname)
        return if (label.isBlank()) "localhost" else "$label.localhost"
    }

    fun url(siteHostname: String, port: Int): String = UrlFormat.origin(hostnameFor(siteHostname), port)

    fun path(siteId: String): String = "$PREFIX$siteId/"

    /** Splits `/__relay/local/<siteId>/rest` into the site id and `/rest`. */
    fun parse(path: String): Pair<String, String>? {
        if (!path.startsWith(PREFIX)) return null
        val rest = path.removePrefix(PREFIX)
        val siteId = rest.substringBefore('/')
        if (siteId.isBlank()) return null
        val tail = rest.substringAfter('/', "")
        return siteId to ("/" + tail)
    }
}

fun escapeHtml(value: String): String = buildString(value.length + 16) {
    value.forEach { ch ->
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}

package com.zerotracex.relay.server

import android.content.Context
import com.zerotracex.relay.backend.BackendBundle
import com.zerotracex.relay.backend.BackendRequest
import com.zerotracex.relay.backend.BackendResponse
import com.zerotracex.relay.backend.BackendResult
import com.zerotracex.relay.backend.BackendRuntime
import com.zerotracex.relay.backend.MAX_BACKEND_REQUEST_BYTES
import com.zerotracex.relay.backend.isBlockedBackendPath
import com.zerotracex.relay.data.BackendStatus
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImporter
import com.zerotracex.relay.net.HostRouting
import com.zerotracex.relay.net.LocalAccess
import com.zerotracex.relay.net.RoutableSite
import com.zerotracex.relay.net.UrlFormat
import com.zerotracex.relay.net.escapeHtml
import com.zerotracex.relay.share.ShareCrypto
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveText
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

class RelayHttpServer(
    context: Context,
    private val port: Int,
    initialSites: List<Site>,
    private val deviceName: String,
    private val shareManager: ShareManager,
) {
    private val appContext = context.applicationContext
    private val backendRuntime = BackendRuntime(appContext)
    private var server: ApplicationEngine? = null

    @Volatile private var activeSites: List<Site> = initialSites

    /** Updates the hosted sites without restarting the listener. */
    fun updateSites(sites: List<Site>) {
        activeSites = sites
    }

    /** Throws if the port cannot be bound. */
    fun start() {
        if (server != null) return
        val engine = embeddedServer(CIO, port = port, host = LISTEN_HOST) {
            intercept(ApplicationCallPipeline.Call) {
                ActivityTracker.touch()
                try {
                    call.dispatch()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    runCatching {
                        call.respondText(
                            "Relay could not serve this request",
                            ContentType.Text.Plain,
                            HttpStatusCode.InternalServerError,
                        )
                    }
                }
            }
        }
        try {
            engine.start(wait = false)
        } catch (error: Throwable) {
            runCatching { engine.stop(gracePeriodMillis = 0, timeoutMillis = 200) }
            throw error
        }
        server = engine
    }

    fun stop() {
        val engine = server
        server = null
        runCatching { engine?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000) }
    }

    private suspend fun ApplicationCall.dispatch() {
        val path = request.uri.substringBefore('?')
        val method = request.httpMethod
        when {
            path == "/__relay/share/info" && method == HttpMethod.Get -> respondShareInfo()
            path == "/__relay/share/request" && method == HttpMethod.Post -> handleShareRequest()
            path == "/__relay/share/download" && method == HttpMethod.Get -> handleShareDownload()
            path.startsWith(LocalAccess.PREFIX) -> serveLocalSite(path, method)
            path.startsWith("/__relay/") -> respondText("Not found", ContentType.Text.Plain, HttpStatusCode.NotFound)
            else -> serveSite(path, method)
        }
    }

    private suspend fun ApplicationCall.respondShareInfo() {
        val active = shareManager.currentSession
        val body = if (active == null) {
            JSONObject().put("active", false)
        } else {
            JSONObject()
                .put("active", true)
                .put("sessionId", active.sessionId)
                .put("siteId", active.site.id)
                .put("siteName", active.site.name)
                .put("hostname", active.site.hostname)
                .put("deviceName", deviceName)
                .put("hasBackend", shareManager.hasProtectedBackend(active.site))
        }
        respondText(body.toString(), ContentType.Application.Json)
    }

    private suspend fun ApplicationCall.handleShareRequest() {
        val body = runCatching { JSONObject(receiveText()) }.getOrNull()
        if (body == null) {
            respondText(JSONObject().put("approved", false).put("message", "Invalid request").toString(), ContentType.Application.Json, HttpStatusCode.BadRequest)
            return
        }
        val sessionId = body.optString("sessionId")
        val active = shareManager.currentSession
        if (active == null || active.sessionId != sessionId) {
            respondText(
                JSONObject().put("approved", false).put("message", "This share is no longer available").toString(),
                ContentType.Application.Json,
                HttpStatusCode.NotFound,
            )
            return
        }
        val receiverKey = body.optString("receiverKey")
        if (!ShareCrypto.isValidPublicKey(receiverKey)) {
            respondText(
                JSONObject().put("approved", false).put("message", "This receiver key is not valid").toString(),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest,
            )
            return
        }
        val approved = shareManager.awaitApproval(sessionId, body.optString("receiverName"), receiverKey)
        val token = if (approved) shareManager.issueToken(sessionId, receiverKey) else null
        if (token == null) {
            respondText(
                JSONObject().put("approved", false).put("message", "The sender did not approve this request").toString(),
                ContentType.Application.Json,
                HttpStatusCode.Forbidden,
            )
            return
        }
        respondText(
            JSONObject()
                .put("approved", true)
                .put("token", token)
                .put("siteName", active.site.name)
                .put("hostname", active.site.hostname)
                .put("protectedBackend", shareManager.hasProtectedBackend(active.site))
                .toString(),
            ContentType.Application.Json,
        )
    }

    private suspend fun ApplicationCall.handleShareDownload() {
        val sessionId = request.queryParameters["session"].orEmpty()
        val token = request.queryParameters["token"].orEmpty()
        val consumed = shareManager.consumeToken(sessionId, token)
        if (consumed == null) {
            respondText("This download link is no longer valid", ContentType.Text.Plain, HttpStatusCode.Forbidden)
            return
        }
        val active = consumed.session
        val envelope: String? = if (active.site.backendStatus == BackendStatus.LOCAL) {
            val bundle = backendRuntime.loadBundle(active.site.id)
            if (bundle == null) {
                respondText("The sender could not prepare the protected backend", ContentType.Text.Plain, HttpStatusCode.InternalServerError)
                return
            }
            try {
                ShareCrypto.sealForReceiver(
                    plain = bundle.toJson().toByteArray(Charsets.UTF_8),
                    receiverPublicKeyBase64 = consumed.receiverPublicKey,
                )
            } catch (_: Exception) {
                respondText("The sender could not prepare the protected backend", ContentType.Text.Plain, HttpStatusCode.InternalServerError)
                return
            }
        } else {
            null
        }
        val safeName = active.site.name.replace(Regex("[^A-Za-z0-9 _.-]"), "_").ifBlank { "site" }
        response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"$safeName.zip\"")
        response.header(HttpHeaders.CacheControl, "no-store")
        ActivityTracker.beginTransfer()
        try {
            respondOutputStream(ContentType.Application.Zip, HttpStatusCode.OK) {
                val zip = ZipOutputStream(this)
                try {
                    active.directory.walkTopDown()
                        .filter { it.isFile }
                        .forEach { file ->
                            val entryName = file.relativeTo(active.directory).invariantSeparatorsPath
                            if (isBlockedBackendPath(entryName)) return@forEach
                            zip.putNextEntry(ZipEntry(entryName))
                            file.inputStream().use { input -> input.copyTo(zip) }
                            zip.closeEntry()
                        }
                    if (envelope != null) {
                        zip.putNextEntry(ZipEntry(BackendBundle.SHARED_ENTRY))
                        zip.write(envelope.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                    zip.finish()
                    zip.flush()
                } finally {
                    runCatching { zip.close() }
                }
            }
        } finally {
            ActivityTracker.endTransfer()
        }
    }

    private suspend fun ApplicationCall.serveSite(rawPath: String, method: HttpMethod) {
        val sites = activeSites
        if (sites.isEmpty()) {
            if (method != HttpMethod.Get && method != HttpMethod.Head) {
                respondText("Method not allowed", ContentType.Text.Plain, HttpStatusCode.MethodNotAllowed)
                return
            }
            respondHtml(HttpStatusCode.ServiceUnavailable, "Nothing to serve", "Turn on a site in Relay and start the server again.")
            return
        }
        val hostHeader = request.headers[HttpHeaders.Host]
        val match = HostRouting.matchSite(hostHeader, sites.map { RoutableSite(it.id, it.hostname) })
        val site = match?.let { found -> sites.firstOrNull { it.id == found.siteId } }
        if (site == null) {
            val decodedPath = runCatching {
                URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
            }.getOrNull().orEmpty().trim('/')
            if (decodedPath.isBlank() && HostRouting.isLocalOrIp(hostHeader)) {
                if (method != HttpMethod.Get && method != HttpMethod.Head) {
                    respondText("Method not allowed", ContentType.Text.Plain, HttpStatusCode.MethodNotAllowed)
                    return
                }
                respondDirectory(sites, loopback = HostRouting.isLoopback(hostHeader))
            } else if (decodedPath.isBlank()) {
                val names = sites.joinToString(", ") { "${it.hostname} (${it.name})" }
                respondHtml(
                    HttpStatusCode.NotFound,
                    "Unknown address",
                    "${HostRouting.hostOnly(hostHeader)} is not hosted here. Open a site by its .local name: $names.",
                )
            } else {
                val names = sites.joinToString(", ") { "${it.hostname} (${it.name})" }
                respondHtml(
                    HttpStatusCode.NotFound,
                    "Unknown address",
                    "Open a site by its .local name instead: $names.",
                )
            }
            return
        }
        serveSiteRequest(site, rawPath, method)
    }

    /** Serves a site directly by id, for browsers that cannot use `.local` names. */
    private suspend fun ApplicationCall.serveLocalSite(rawPath: String, method: HttpMethod) {
        val parsed = LocalAccess.parse(rawPath)
        if (parsed == null) {
            respondHtml(HttpStatusCode.NotFound, "Not found", "That on-phone address is not valid.")
            return
        }
        val site = activeSites.firstOrNull { it.id == parsed.first }
        if (site == null) {
            respondHtml(HttpStatusCode.NotFound, "Site not hosted", "That site is not hosted right now.")
            return
        }
        serveSiteRequest(site, parsed.second, method)
    }

    private suspend fun ApplicationCall.serveSiteRequest(site: Site, rawPath: String, method: HttpMethod) {
        val decoded = runCatching {
            URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
        }.getOrNull()
        if (decoded == null || decoded.indexOf('\u0000') >= 0 || decoded.indexOf('\\') >= 0) {
            respondHtml(HttpStatusCode.BadRequest, "Bad request", "This address could not be read.")
            return
        }
        val relative = decoded.trimStart('/')
        if (isBlockedBackendPath(relative)) {
            respondHtml(HttpStatusCode.NotFound, "Not found", "That file is not part of this site.")
            return
        }
        if (site.hasBackend) {
            if (method.value !in ALLOWED_BACKEND_METHODS) {
                respondText("Method not allowed", ContentType.Text.Plain, HttpStatusCode.MethodNotAllowed)
                return
            }
            when (val result = executeBackend(site, rawPath, relative, method)) {
                is BackendResult.Response -> respondBackendResponse(result.response)
                BackendResult.Fallback -> if (method == HttpMethod.Get || method == HttpMethod.Head) {
                    serveStatic(site, relative)
                } else {
                    respondText("Not found", ContentType.Text.Plain, HttpStatusCode.NotFound)
                }
                is BackendResult.Error -> respondText(
                    result.message,
                    ContentType.Text.Plain,
                    HttpStatusCode.fromValue(result.status),
                )
            }
            return
        }
        if (method != HttpMethod.Get && method != HttpMethod.Head) {
            respondText("Method not allowed", ContentType.Text.Plain, HttpStatusCode.MethodNotAllowed)
            return
        }
        serveStatic(site, relative)
    }

    private suspend fun ApplicationCall.executeBackend(
        site: Site,
        rawPath: String,
        relative: String,
        method: HttpMethod,
    ): BackendResult {
        val declaredLength = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declaredLength != null && declaredLength > MAX_BACKEND_REQUEST_BYTES) {
            return BackendResult.Error(413, "Request body is too large")
        }
        val bodyBytes = request.receiveChannel().readRemaining((MAX_BACKEND_REQUEST_BYTES + 1).toLong()).readBytes()
        if (bodyBytes.size > MAX_BACKEND_REQUEST_BYTES) {
            return BackendResult.Error(413, "Request body is too large")
        }
        val query = LinkedHashMap<String, String>()
        request.queryParameters.entries().forEach { (key, values) ->
            if (query.size < 64 && key.length <= 256) {
                query[key] = values.firstOrNull().orEmpty().take(2048)
            }
        }
        val headers = LinkedHashMap<String, String>()
        request.headers.entries().forEach { (name, values) ->
            if (headers.size < 64 && name.length <= 64) {
                headers[name.lowercase(Locale.US)] = values.joinToString(", ").take(2048)
            }
        }
        val host = request.headers[HttpHeaders.Host]?.takeIf { it.isNotBlank() } ?: site.hostname
        val queryString = request.uri.substringAfter('?', "")
        val url = buildString {
            append("http://")
            append(host)
            append(rawPath.ifBlank { "/" })
            if (queryString.isNotEmpty()) {
                append('?')
                append(queryString)
            }
        }
        val backendRequest = BackendRequest(
            method = method.value,
            url = url,
            path = "/" + relative,
            headers = headers,
            query = query,
            body = String(bodyBytes, Charsets.UTF_8),
        )
        return backendRuntime.execute(site, backendRequest)
    }

    private suspend fun ApplicationCall.respondBackendResponse(backendResponse: BackendResponse) {
        val contentTypeHeader = backendResponse.headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
        val contentType = contentTypeHeader
            ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
            ?: ContentType.Text.Plain.withParameter("charset", "utf-8")
        backendResponse.headers.forEach { (name, value) ->
            if (!name.equals("Content-Type", ignoreCase = true) && name.lowercase(Locale.US) !in BLOCKED_RESPONSE_HEADERS) {
                runCatching { response.header(name, value) }
            }
        }
        if (backendResponse.headers.keys.none { it.equals("Cache-Control", ignoreCase = true) }) {
            response.header(HttpHeaders.CacheControl, "no-store")
        }
        if (backendResponse.headers.keys.none { it.equals("X-Content-Type-Options", ignoreCase = true) }) {
            response.header("X-Content-Type-Options", "nosniff")
        }
        respondText(
            text = backendResponse.body,
            contentType = contentType,
            status = HttpStatusCode.fromValue(backendResponse.status.coerceIn(200, 599)),
        )
    }

    private suspend fun ApplicationCall.serveStatic(site: Site, relativePath: String) {
        if (isBlockedBackendPath(relativePath)) {
            respondHtml(HttpStatusCode.NotFound, "Not found", "That file is not part of this site.")
            return
        }
        val base = SiteImporter.siteDir(appContext, site.id).canonicalFile
        if (!File(base, "index.html").isFile) {
            respondHtml(HttpStatusCode.ServiceUnavailable, "Site files missing", "Re-upload this site in Relay.")
            return
        }
        val relative = relativePath.ifBlank { "index.html" }
        var target = File(base, relative).canonicalFile
        if (target != base && !target.path.startsWith(base.path + File.separator)) {
            respondHtml(HttpStatusCode.NotFound, "Not found", "That file is not part of this site.")
            return
        }
        if (target.isDirectory) target = File(target, "index.html")
        if (!target.isFile) {
            val lastSegment = relative.substringAfterLast('/')
            val looksLikeFile = lastSegment.contains('.')
            val fallback = File(base, "index.html")
            if (!looksLikeFile && fallback.isFile) {
                target = fallback
            } else {
                respondHtml(HttpStatusCode.NotFound, "Not found", "That file is not part of this site.")
                return
            }
        }
        val contentType = contentTypeFor(target.name)
        val cacheControl = if (target.name.equals("index.html", ignoreCase = true)) "no-cache" else "public, max-age=300"
        response.header(HttpHeaders.CacheControl, cacheControl)
        response.header("X-Content-Type-Options", "nosniff")
        respondOutputStream(contentType, HttpStatusCode.OK, target.length()) {
            target.inputStream().use { input -> input.copyTo(this) }
        }
    }

    private suspend fun ApplicationCall.respondDirectory(sites: List<Site>, loopback: Boolean) {
        val cards = sites.joinToString("\n") { site ->
            val url = if (loopback) {
                LocalAccess.url(site.hostname, port)
            } else {
                UrlFormat.origin(site.hostname.ifBlank { "localhost" }, port)
            }
            val shownHost = if (loopback) LocalAccess.hostnameFor(site.hostname) else site.hostname
            val label = escapeHtml(site.name)
            val host = escapeHtml(shownHost)
            """<li><a href="${escapeHtml(url)}"><strong>$label</strong><span>$host</span></a></li>"""
        }
        val hint = if (loopback) {
            "Open a hosted site on this phone. On Wi-Fi or hotspot, its .local name works too."
        } else {
            "Open a site by its local name on this Wi-Fi or hotspot."
        }
        val html = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>Relay · hosted sites</title>
            <style>
            body{margin:0;min-height:100vh;background:#F4F1EA;color:#1B1A17;font:16px/1.5 system-ui,sans-serif;display:grid;place-items:center}
            main{width:min(32rem,100%);box-sizing:border-box;padding:32px}
            h1{font-size:1.8rem;margin:0 0 4px}
            p{color:#5C564D;margin:0 0 20px}
            ul{list-style:none;margin:0;padding:0;display:grid;gap:10px}
            a{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:14px 16px;border:1px solid rgba(27,26,23,.18);border-radius:14px;background:#FBF9F4;color:#1B1A17;text-decoration:none}
            span{font:13px ui-monospace,monospace;color:#A63E1C}
            </style>
            </head><body><main><h1>Hosted by Relay</h1><p>$hint</p><ul>$cards</ul></main></body></html>
        """.trimIndent()
        respondText(html, ContentType.Text.Html.withParameter("charset", "utf-8"), HttpStatusCode.OK)
    }

    private suspend fun ApplicationCall.respondHtml(status: HttpStatusCode, title: String, message: String) {
        val safeTitle = escapeHtml(title)
        val safeMessage = escapeHtml(message)
        val html = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>$safeTitle · Relay</title>
            <style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#F4F1EA;color:#1B1A17;font:16px/1.5 system-ui,sans-serif}main{max-width:32rem;padding:32px}p{color:#5C564D}h1{font-size:2rem;margin:0 0 8px}</style>
            </head><body><main><h1>$safeTitle</h1><p>$safeMessage</p></main></body></html>
        """.trimIndent()
        respondText(html, ContentType.Text.Html.withParameter("charset", "utf-8"), status)
    }

    companion object {
        const val LISTEN_HOST = "0.0.0.0"
        private val ALLOWED_BACKEND_METHODS = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        private val BLOCKED_RESPONSE_HEADERS = setOf(
            "content-length", "transfer-encoding", "connection", "keep-alive", "upgrade", "trailer", "te",
        )

        fun contentTypeFor(fileName: String): ContentType {
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
            val value = when (ext) {
                "html", "htm" -> "text/html; charset=utf-8"
                "css" -> "text/css; charset=utf-8"
                "js", "mjs", "cjs" -> "application/javascript; charset=utf-8"
                "json", "map" -> "application/json; charset=utf-8"
                "webmanifest" -> "application/manifest+json; charset=utf-8"
                "txt" -> "text/plain; charset=utf-8"
                "xml" -> "application/xml; charset=utf-8"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "avif" -> "image/avif"
                "ico" -> "image/x-icon"
                "woff" -> "font/woff"
                "woff2" -> "font/woff2"
                "ttf" -> "font/ttf"
                "otf" -> "font/otf"
                "eot" -> "application/vnd.ms-fontobject"
                "wasm" -> "application/wasm"
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "ogg" -> "audio/ogg"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                else -> "application/octet-stream"
            }
            return ContentType.parse(value)
        }
    }
}

package com.zerotracex.relay.server

import android.content.Context
import com.zerotracex.relay.data.Site
import com.zerotracex.relay.data.SiteImporter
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
import io.ktor.server.request.receiveText
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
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
    initialSite: Site?,
    private val deviceName: String,
    private val shareManager: ShareManager,
) {
    private val appContext = context.applicationContext
    private var server: ApplicationEngine? = null

    @Volatile private var activeSite: Site? = initialSite

    fun updateSite(site: Site?) {
        activeSite = site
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
        engine.start(wait = false)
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
            path.startsWith("/__relay/") -> respondText("Not found", ContentType.Text.Plain, HttpStatusCode.NotFound)
            method == HttpMethod.Get || method == HttpMethod.Head -> serveSite(path)
            else -> respondText("Method not allowed", ContentType.Text.Plain, HttpStatusCode.MethodNotAllowed)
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
                .put("deviceName", deviceName)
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
        val approved = shareManager.awaitApproval(sessionId, body.optString("receiverName"))
        val token = if (approved) shareManager.issueToken(sessionId) else null
        if (token == null) {
            respondText(
                JSONObject().put("approved", false).put("message", "The sender did not approve this request").toString(),
                ContentType.Application.Json,
                HttpStatusCode.Forbidden,
            )
            return
        }
        respondText(
            JSONObject().put("approved", true).put("token", token).put("siteName", active.site.name).toString(),
            ContentType.Application.Json,
        )
    }

    private suspend fun ApplicationCall.handleShareDownload() {
        val sessionId = request.queryParameters["session"].orEmpty()
        val token = request.queryParameters["token"].orEmpty()
        val active = shareManager.consumeToken(sessionId, token)
        if (active == null) {
            respondText("This download link is no longer valid", ContentType.Text.Plain, HttpStatusCode.Forbidden)
            return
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
                            zip.putNextEntry(ZipEntry(entryName))
                            file.inputStream().use { input -> input.copyTo(zip) }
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

    private suspend fun ApplicationCall.serveSite(rawPath: String) {
        val site = activeSite
        if (site == null) {
            respondHtml(HttpStatusCode.ServiceUnavailable, "Nothing to serve", "Add a site in Relay and start the server again.")
            return
        }
        val base = SiteImporter.siteDir(appContext, site.id).canonicalFile
        if (!File(base, "index.html").isFile) {
            respondHtml(HttpStatusCode.ServiceUnavailable, "Site files missing", "Re-upload this site in Relay.")
            return
        }
        val decoded = runCatching {
            URLDecoder.decode(rawPath.replace("+", "%2B"), "UTF-8")
        }.getOrNull()
        if (decoded == null) {
            respondHtml(HttpStatusCode.BadRequest, "Bad request", "This address could not be read.")
            return
        }
        val relative = decoded.trimStart('/').ifBlank { "index.html" }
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

    private suspend fun ApplicationCall.respondHtml(status: HttpStatusCode, title: String, message: String) {
        val html = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>$title · Relay</title>
            <style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#F4F1EA;color:#1B1A17;font:16px/1.5 system-ui,sans-serif}main{max-width:32rem;padding:32px}p{color:#5C564D}h1{font-size:2rem;margin:0 0 8px}</style>
            </head><body><main><h1>$title</h1><p>$message</p></main></body></html>
        """.trimIndent()
        respondText(html, ContentType.Text.Html.withParameter("charset", "utf-8"), status)
    }

    companion object {
        const val LISTEN_HOST = "0.0.0.0"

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

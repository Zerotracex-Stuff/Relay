package com.zerotracex.relay.backend

import android.content.Context
import com.zerotracex.relay.data.Site
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

sealed interface BackendResult {
    data class Response(val response: BackendResponse) : BackendResult
    data object Fallback : BackendResult
    data class Error(val status: Int, val message: String) : BackendResult
}

const val MAX_BACKEND_REQUEST_BYTES = 1024 * 1024
const val MAX_FETCH_RESPONSE_BYTES = 512 * 1024
private const val MAX_FETCH_BODY_BYTES = 256 * 1024
private const val MAX_FETCH_HEADERS = 32
private const val MAX_FETCH_HEADER_VALUE = 2048

/**
 * Runs one site's small JavaScript backend in-process and fetches approved
 * outbound HTTPS APIs. Only one request at a time is decrypted and executed per
 * site; concurrency and payloads are capped so hosting stays light.
 */
class BackendRuntime(context: Context) {
    private val appContext = context.applicationContext
    private val vault = BackendVault(appContext)
    private val permits = Semaphore(MAX_CONCURRENT_BACKENDS)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun loadBundle(siteId: String): BackendBundle? = vault.load(siteId)

    fun exists(siteId: String): Boolean = vault.exists(siteId)

    suspend fun execute(site: Site, request: BackendRequest): BackendResult = withContext(Dispatchers.IO) {
        val bundle = vault.load(site.id) ?: return@withContext BackendResult.Error(503, "Backend files missing")
        if (!permits.tryAcquire()) {
            return@withContext BackendResult.Error(503, "Backend is busy")
        }
        try {
            val response = BackendScript.execute(
                serverJs = bundle.serverJs,
                request = request,
                secrets = bundle.secrets,
                timeoutMs = BACKEND_TIMEOUT_MS,
                fetcher = BackendFetcher { url, method, headers, body ->
                    fetchOutbound(url, method, headers, body)
                },
            )
            if (response == null) BackendResult.Fallback else BackendResult.Response(response)
        } catch (error: BackendTimeoutException) {
            BackendResult.Error(504, "Backend timed out")
        } catch (error: BackendScriptException) {
            BackendResult.Error(500, "Backend error")
        } catch (error: Exception) {
            BackendResult.Error(500, "Backend error")
        } finally {
            permits.release()
        }
    }

    private fun fetchOutbound(
        urlText: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): FetchedResponse {
        val url = urlText.trim().toHttpUrlOrNull() ?: throw IOException("Invalid URL")
        if (!url.isHttps) throw IOException("Only HTTPS URLs can be fetched")
        if (isBlockedHost(url.host)) throw IOException("That host is not allowed")
        val safeMethod = method.uppercase(Locale.US)
        if (safeMethod !in ALLOWED_FETCH_METHODS) throw IOException("Method not allowed")

        val builder = Request.Builder().url(url)
        headers.entries.take(MAX_FETCH_HEADERS).forEach { (key, value) ->
            val name = key.trim()
            if (name.isNotEmpty() && name.lowercase(Locale.US) !in BLOCKED_FETCH_REQUEST_HEADERS && value.length <= MAX_FETCH_HEADER_VALUE) {
                runCatching { builder.header(name, value.replace("\r", "").replace("\n", "")) }
            }
        }
        val requestBody = when (safeMethod) {
            "GET", "HEAD", "OPTIONS" -> null
            else -> {
                val text = body ?: ""
                if (text.toByteArray(Charsets.UTF_8).size > MAX_FETCH_BODY_BYTES) {
                    throw IOException("Request body is too large")
                }
                val contentType = headers.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value
                    ?.let { runCatching { it.toMediaTypeOrNull() }.getOrNull() }
                    ?: "application/json; charset=utf-8".toMediaType()
                text.toRequestBody(contentType)
            }
        }
        if (safeMethod == "GET") builder.get()
        else if (safeMethod == "HEAD") builder.head()
        else builder.method(safeMethod, requestBody)

        httpClient.newCall(builder.build()).execute().use { response ->
            val bytes = if (safeMethod == "HEAD") {
                ByteArray(0)
            } else {
                readLimited(response.body?.byteStream(), MAX_FETCH_RESPONSE_BYTES, "API response is too large")
            }
            val outHeaders = LinkedHashMap<String, String>()
            for (name in response.headers.names()) {
                if (outHeaders.size >= MAX_FETCH_HEADERS) break
                val lower = name.lowercase(Locale.US)
                if (lower in BLOCKED_FETCH_RESPONSE_HEADERS) continue
                val value = response.headers.values(name).joinToString(", ").replace("\r", "").replace("\n", "")
                if (value.length <= MAX_FETCH_HEADER_VALUE) outHeaders[name] = value
            }
            return FetchedResponse(response.code, outHeaders, String(bytes, Charsets.UTF_8))
        }
    }

    private fun readLimited(input: InputStream?, limit: Int, message: String): ByteArray {
        if (input == null) return ByteArray(0)
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                if (output.size() + read > limit) throw IOException(message)
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    private fun isBlockedHost(rawHost: String): Boolean {
        val host = rawHost.lowercase(Locale.US).trimEnd('.')
        if (host.isBlank()) return true
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost")) return true
        if (host.contains(':') && (host == "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80"))) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) }) {
            val octets = parts.map { it.toIntOrNull() ?: 256 }
            if (octets.any { it !in 0..255 }) return true
            val first = octets[0]
            val second = octets[1]
            if (first == 0 || first == 10 || first == 127) return true
            if (first == 169 && second == 254) return true
            if (first == 172 && second in 16..31) return true
            if (first == 192 && second == 168) return true
            if (first == 100 && second in 64..127) return true
        }
        return false
    }

    companion object {
        const val MAX_CONCURRENT_BACKENDS = 4
        const val BACKEND_TIMEOUT_MS = 3000L
        private val ALLOWED_FETCH_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")
        private val BLOCKED_FETCH_REQUEST_HEADERS = setOf(
            "host", "content-length", "connection", "transfer-encoding", "upgrade", "proxy-authorization", "proxy-connection", "te", "trailer",
        )
        private val BLOCKED_FETCH_RESPONSE_HEADERS = setOf(
            "content-length", "connection", "transfer-encoding", "keep-alive", "upgrade", "set-cookie",
        )
    }
}

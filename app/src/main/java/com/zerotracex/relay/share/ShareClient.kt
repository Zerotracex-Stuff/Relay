package com.zerotracex.relay.share

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class RemoteShare(
    val siteName: String,
    val deviceName: String,
    val sessionId: String,
    val baseUrl: String,
    val hostname: String = "",
    val hasBackend: Boolean = false,
)

sealed interface AccessResult {
    data class Approved(
        val token: String,
        val siteName: String,
        val hostname: String = "",
        val protectedBackend: Boolean = false,
    ) : AccessResult
    data class Denied(val message: String) : AccessResult
    data class Failed(val message: String) : AccessResult
}

class ShareClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(135, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun normalizeBaseUrl(input: String): String {
        var value = input.trim()
        if (value.isBlank()) throw IOException("Enter the sender address")
        if (!value.startsWith("http://") && !value.startsWith("https://")) value = "http://$value"
        val parsed = runCatching { value.toHttpUrlOrNull() }.getOrNull()
            ?: throw IOException("Use an address like 192.168.1.24 or 192.168.1.24:8080")
        if (parsed.host.isBlank() || parsed.port == 0) {
            throw IOException("Use an address like 192.168.1.24 or 192.168.1.24:8080")
        }
        return if (parsed.port == 80 && parsed.scheme == "http") {
            "http://${parsed.host}"
        } else {
            "${parsed.scheme}://${parsed.host}:${parsed.port}"
        }
    }

    fun fetchShareInfo(baseUrl: String): RemoteShare {
        val request = Request.Builder().url("${baseUrl.trimEnd('/')}/__relay/share/info").get().build()
        val body = try {
            apiClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("No Relay server answered at $baseUrl")
                response.body?.string().orEmpty()
            }
        } catch (error: IOException) {
            throw IOException("Could not reach a Relay share at $baseUrl. Check the address and WLAN.")
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: throw IOException("That address is not a Relay share")
        if (!json.optBoolean("active", false)) throw IOException("No active share is running at that address")
        val sessionId = json.optString("sessionId")
        if (sessionId.isBlank()) throw IOException("That address is not a Relay share")
        return RemoteShare(
            siteName = json.optString("siteName", "Shared site"),
            deviceName = json.optString("deviceName", "Nearby device"),
            sessionId = sessionId,
            baseUrl = baseUrl.trimEnd('/'),
            hostname = json.optString("hostname", ""),
            hasBackend = json.optBoolean("hasBackend", false) || json.optBoolean("protectedBackend", false),
        )
    }

    fun requestAccess(share: RemoteShare, receiverName: String, receiverPublicKey: String): AccessResult {
        val payload = JSONObject()
            .put("sessionId", share.sessionId)
            .put("receiverName", receiverName)
            .put("receiverKey", receiverPublicKey)
            .toString()
        val request = Request.Builder()
            .url("${share.baseUrl}/__relay/share/request")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        return try {
            apiClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                val approved = json?.optBoolean("approved", false) == true
                val token = json?.optString("token").orEmpty()
                when {
                    approved && token.isNotBlank() -> AccessResult.Approved(
                        token = token,
                        siteName = json?.optString("siteName", share.siteName)?.takeIf { it.isNotBlank() } ?: share.siteName,
                        hostname = json?.optString("hostname", "").orEmpty().ifBlank { share.hostname },
                        protectedBackend = json?.optBoolean("protectedBackend", false) == true,
                    )
                    response.code == 400 || response.code == 403 || response.code == 404 -> AccessResult.Denied(
                        json?.optString("message").orEmpty().ifBlank { "The sender did not approve this request" }
                    )
                    else -> AccessResult.Failed("The sender could not start the transfer (${response.code})")
                }
            }
        } catch (error: IOException) {
            AccessResult.Failed("Lost the connection to the sender while asking for approval")
        }
    }

    fun download(share: RemoteShare, token: String, destination: File): Boolean {
        val url = "${share.baseUrl}/__relay/share/download?session=${share.sessionId}&token=$token"
        val request = Request.Builder().url(url).get().build()
        destination.parentFile?.mkdirs()
        return try {
            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("The sender stopped sharing before the download finished")
                val sink = response.body?.byteStream() ?: throw IOException("The sender returned an empty transfer")
                destination.outputStream().use { output -> sink.copyTo(output) }
                destination.length() > 0L
            }
        } catch (_: IOException) {
            false
        }
    }
}

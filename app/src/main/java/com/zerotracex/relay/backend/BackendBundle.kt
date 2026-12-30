package com.zerotracex.relay.backend

import org.json.JSONObject

/** The backend code and secret values that belong to one site. */
data class BackendBundle(
    val serverJs: String,
    val secrets: Map<String, String> = emptyMap(),
) {
    fun withSecret(name: String, value: String): BackendBundle {
        validateSecret(name, value)
        val next = LinkedHashMap(secrets)
        next[name] = value
        if (next.size > MAX_SECRETS) {
            throw IllegalArgumentException("Use at most $MAX_SECRETS secrets per backend")
        }
        return copy(secrets = next)
    }

    fun withoutSecret(name: String): BackendBundle = copy(secrets = secrets - name)

    fun toJson(): String {
        val secretsJson = JSONObject()
        secrets.forEach { (key, value) -> secretsJson.put(key, value) }
        return JSONObject()
            .put("version", VERSION)
            .put("serverJs", serverJs)
            .put("secrets", secretsJson)
            .toString()
    }

    companion object {
        const val SHARED_ENTRY = ".relay-backend"
        const val VERSION = 1
        const val MAX_SERVER_BYTES = 256 * 1024
        const val MAX_SECRETS = 32
        const val MAX_SECRET_VALUE = 8 * 1024
        const val MAX_BUNDLE_BYTES = 512 * 1024

        private val SECRET_NAME = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")

        fun isValidSecretName(name: String): Boolean = SECRET_NAME.matches(name)

        fun parseSecretsJson(raw: String): Map<String, String> {
            if (raw.toByteArray(Charsets.UTF_8).size > MAX_BUNDLE_BYTES) {
                throw IllegalArgumentException("secrets.json is too large")
            }
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw IllegalArgumentException("secrets.json must be a JSON object of name and value pairs")
            return parseSecretsObject(json)
        }

        fun fromJson(raw: String): BackendBundle {
            if (raw.toByteArray(Charsets.UTF_8).size > MAX_BUNDLE_BYTES) {
                throw IllegalArgumentException("Backend bundle is too large")
            }
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw IllegalArgumentException("Backend bundle is damaged")
            val serverJs = json.optString("serverJs", "")
            validateServerJs(serverJs)
            val secretsJson = json.optJSONObject("secrets") ?: JSONObject()
            return BackendBundle(serverJs, parseSecretsObject(secretsJson))
        }

        fun validateServerJs(serverJs: String) {
            if (serverJs.isBlank()) throw IllegalArgumentException("server.js is empty")
            if (serverJs.toByteArray(Charsets.UTF_8).size > MAX_SERVER_BYTES) {
                throw IllegalArgumentException("server.js is larger than 256 KB")
            }
        }

        fun validateSecret(name: String, value: String) {
            if (!isValidSecretName(name)) {
                throw IllegalArgumentException("Use letters, numbers and underscores for the secret name")
            }
            if (value.length > MAX_SECRET_VALUE) {
                throw IllegalArgumentException("Secret $name is too long")
            }
            if (value.indexOf('\u0000') >= 0) {
                throw IllegalArgumentException("Secret $name contains an invalid character")
            }
        }

        private fun parseSecretsObject(json: JSONObject): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            val names = json.keys()
            while (names.hasNext()) {
                val name = names.next()
                if (!isValidSecretName(name)) {
                    throw IllegalArgumentException("Invalid secret name: $name")
                }
                if (result.size >= MAX_SECRETS) {
                    throw IllegalArgumentException("Use at most $MAX_SECRETS secrets per backend")
                }
                val value = when (val raw = json.opt(name)) {
                    null -> ""
                    is String -> raw
                    is Number, is Boolean -> raw.toString()
                    else -> throw IllegalArgumentException("Secret $name must be a string, number or true/false")
                }
                if (value.length > MAX_SECRET_VALUE) {
                    throw IllegalArgumentException("Secret $name is too long")
                }
                if (value.indexOf('\u0000') >= 0) {
                    throw IllegalArgumentException("Secret $name contains an invalid character")
                }
                result[name] = value
            }
            return result
        }
    }
}

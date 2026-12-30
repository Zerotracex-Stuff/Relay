package com.zerotracex.relay.server

import com.zerotracex.relay.data.StartErrorKind

/** Classifies server startup failures into user-actionable messages. */
object StartErrors {
    private const val MIN_USER_PORT = 1024
    private const val MAX_USER_PORT = 65535

    fun looksLikePermissionDenied(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("permission denied") ||
            lower.contains("eacces") ||
            lower.contains("not permitted") ||
            lower.contains("operation not permitted") ||
            lower.contains("accessdenied")
    }

    fun looksLikePortInUse(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("address already in use") ||
            lower.contains("eaddrinuse") ||
            lower.contains("bind failed") ||
            lower.contains("bindexception")
    }

    fun classify(error: Throwable): StartErrorKind {
        val text = buildString {
            var cause: Throwable? = error
            var depth = 0
            while (cause != null && depth < 8) {
                append(cause.message.orEmpty()).append(' ')
                append(cause.javaClass.name).append(' ')
                cause = cause.cause
                depth++
            }
        }
        return when {
            looksLikePermissionDenied(text) -> StartErrorKind.PORT_DENIED
            looksLikePortInUse(text) -> StartErrorKind.PORT_IN_USE
            else -> StartErrorKind.SERVER_START
        }
    }

    fun message(kind: StartErrorKind, port: Int): String = when (kind) {
        StartErrorKind.PORT_DENIED ->
            "This phone won't allow Relay to use port $port. Choose a port from $MIN_USER_PORT to $MAX_USER_PORT, then start the server again."
        StartErrorKind.PORT_IN_USE ->
            "Port $port is already in use. Choose another port, then start the server again."
        StartErrorKind.SERVER_START ->
            "Could not start the server on port $port. Try another port from $MIN_USER_PORT to $MAX_USER_PORT."
        StartErrorKind.NO_SITES -> "Add a site and turn it on before starting the server."
        StartErrorKind.FOREGROUND_BLOCKED ->
            "Android blocked Relay's background server service. Open Relay and try again."
        StartErrorKind.NONE -> ""
    }

    fun suggestedAlternative(current: Int): Int =
        listOf(8080, 8081, 8000, 3000).firstOrNull { it != current } ?: 8080
}

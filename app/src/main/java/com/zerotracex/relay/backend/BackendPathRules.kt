package com.zerotracex.relay.backend

/** Request paths that must never be served or handed to the backend. */
fun isBlockedBackendPath(decodedRelativePath: String): Boolean {
    val normalized = decodedRelativePath.replace('\\', '/')
    val parts = normalized.split('/').filter { it.isNotBlank() }
    if (parts.any { it == ".." }) return true
    if (parts.any { it.startsWith(".") }) return true
    return parts.firstOrNull()?.equals("backend", ignoreCase = true) == true
}

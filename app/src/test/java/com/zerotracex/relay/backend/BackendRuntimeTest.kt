package com.zerotracex.relay.backend

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendRuntimeTest {
    @Test
    fun blocksBackendFolderAndHiddenFiles() {
        assertTrue(isBlockedBackendPath("backend/server.js"))
        assertTrue(isBlockedBackendPath("Backend/secrets.json"))
        assertTrue(isBlockedBackendPath("backend"))
        assertTrue(isBlockedBackendPath(".git/config"))
        assertTrue(isBlockedBackendPath("assets/.hidden.js"))
        assertTrue(isBlockedBackendPath("a/../b"))
        assertFalse(isBlockedBackendPath("index.html"))
        assertFalse(isBlockedBackendPath("assets/app.js"))
        assertFalse(isBlockedBackendPath("my-backend/app.js"))
    }
}

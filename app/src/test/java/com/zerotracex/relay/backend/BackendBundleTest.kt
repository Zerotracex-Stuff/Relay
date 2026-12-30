package com.zerotracex.relay.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendBundleTest {
    @Test
    fun parsesStringNumberAndBooleanSecrets() {
        val secrets = BackendBundle.parseSecretsJson(
            """{"API_KEY":"abc","RETRIES":3,"DEBUG":true}"""
        )
        assertEquals("abc", secrets["API_KEY"])
        assertEquals("3", secrets["RETRIES"])
        assertEquals("true", secrets["DEBUG"])
    }

    @Test
    fun rejectsInvalidSecretNamesAndNestedValues() {
        assertThrows(IllegalArgumentException::class.java) {
            BackendBundle.parseSecretsJson("""{"bad-name":"x"}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackendBundle.parseSecretsJson("""{"nested":{"a":"b"}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackendBundle.parseSecretsJson("not json")
        }
    }

    @Test
    fun roundTripsAndUpdatesSecrets() {
        val original = BackendBundle(
            serverJs = "export default { fetch() { return null } }",
            secrets = mapOf("A" to "1"),
        )
        val updated = original.withSecret("B", "two").withoutSecret("A")
        assertEquals(mapOf("B" to "two"), updated.secrets)
        val restored = BackendBundle.fromJson(updated.toJson())
        assertEquals(updated, restored)
    }

    @Test
    fun validatesSecretValues() {
        assertTrue(BackendBundle.isValidSecretName("API_KEY_2"))
        assertFalse(BackendBundle.isValidSecretName("2BAD"))
        assertFalse(BackendBundle.isValidSecretName("has-dash"))
        val tooMany = (1..(BackendBundle.MAX_SECRETS + 1)).joinToString(prefix = "{", postfix = "}") { i ->
            "\"K$i\":\"v\""
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackendBundle.parseSecretsJson(tooMany)
        }
    }
}

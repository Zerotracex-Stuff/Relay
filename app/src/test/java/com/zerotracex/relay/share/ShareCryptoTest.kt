package com.zerotracex.relay.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCryptoTest {
    @Test
    fun sealsAndOpensForTheReceiver() {
        val receiver = ShareCrypto.generateReceiverKey()
        val plain = "server.js and secrets".toByteArray()
        val envelope = ShareCrypto.sealForReceiver(plain, receiver.publicKeyBase64)
        assertTrue(envelope.startsWith("v1|"))
        val opened = ShareCrypto.openWithReceiverKey(envelope, receiver.privateKey)
        assertNotNull(opened)
        assertEquals(String(plain), String(opened!!))
    }

    @Test
    fun otherKeyCannotOpenEnvelope() {
        val receiver = ShareCrypto.generateReceiverKey()
        val other = ShareCrypto.generateReceiverKey()
        val envelope = ShareCrypto.sealForReceiver("secret".toByteArray(), receiver.publicKeyBase64)
        assertNull(ShareCrypto.openWithReceiverKey(envelope, other.privateKey))
        assertNull(ShareCrypto.openWithReceiverKey("junk", receiver.privateKey))
    }

    @Test
    fun publicKeyValidationAndVerificationCode() {
        val receiver = ShareCrypto.generateReceiverKey()
        assertTrue(ShareCrypto.isValidPublicKey(receiver.publicKeyBase64))
        assertFalse(ShareCrypto.isValidPublicKey("not-a-key"))
        val code = ShareCrypto.verificationCode(receiver.publicKeyBase64)
        assertEquals(9, code.length)
        assertEquals('-', code[4])
        assertEquals(code, ShareCrypto.verificationCode(receiver.publicKeyBase64))
    }
}

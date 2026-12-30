package com.zerotracex.relay.share

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption for a shared backend. The receiver generates an
 * ephemeral EC P-256 key for the transfer, the sender wraps the backend with
 * AES-256-GCM using an ECDH-derived key, and only the receiver can unlock it.
 */
object ShareCrypto {
    private const val CURVE = "secp256r1"
    private const val ENVELOPE_PREFIX = "v1"
    private const val KEY_LABEL = "relay-protected-backend-v1"

    data class ReceiverKey(
        val privateKey: PrivateKey,
        val publicKeyBase64: String,
    )

    fun generateReceiverKey(): ReceiverKey {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE), SecureRandom())
        val pair = generator.generateKeyPair()
        return ReceiverKey(pair.private, encode(pair.public.encoded))
    }

    fun isValidPublicKey(publicKeyBase64: String): Boolean {
        return runCatching { decodePublicKey(publicKeyBase64) }.isSuccess
    }

    /** Short code both phones can show so the owner can compare it before approving. */
    fun verificationCode(publicKeyBase64: String): String {
        val bytes = runCatching { decodePublicKey(publicKeyBase64).encoded }.getOrNull() ?: return ""
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = digest.take(4).joinToString("") { byte -> "%02X".format(byte.toInt() and 0xFF) }
        return "${hex.substring(0, 4)}-${hex.substring(4)}"
    }

    /** Returns a text envelope with the sender ephemeral public key, IV and ciphertext. */
    fun sealForReceiver(plain: ByteArray, receiverPublicKeyBase64: String): String {
        val receiverPublic = decodePublicKey(receiverPublicKeyBase64)
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec(CURVE), SecureRandom())
        val senderPair = generator.generateKeyPair()
        val key = deriveKey(senderPair.private, receiverPublic)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plain)
        return listOf(
            ENVELOPE_PREFIX,
            encode(senderPair.public.encoded),
            encode(iv),
            encode(encrypted),
        ).joinToString("|")
    }

    fun openWithReceiverKey(envelope: String, receiverPrivateKey: PrivateKey): ByteArray? {
        return runCatching {
            val parts = envelope.trim().split("|")
            if (parts.size != 4 || parts[0] != ENVELOPE_PREFIX) return null
            val senderPublic = decodePublicKey(parts[1])
            val iv = Base64.getDecoder().decode(parts[2])
            val encrypted = Base64.getDecoder().decode(parts[3])
            if (iv.size != 12) return null
            val key = deriveKey(receiverPrivateKey, senderPublic)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted)
        }.getOrNull()
    }

    private fun deriveKey(privateKey: PrivateKey, publicKey: PublicKey): SecretKeySpec {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(publicKey, true)
        val shared = agreement.generateSecret()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(shared)
        digest.update(KEY_LABEL.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest.digest(), "AES")
    }

    private fun decodePublicKey(encoded: String): PublicKey {
        val bytes = Base64.getDecoder().decode(encoded.trim())
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}

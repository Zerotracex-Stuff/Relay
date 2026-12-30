package com.zerotracex.relay.backend

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores each site's backend as one AES-GCM encrypted file. The wrapping key
 * lives in Android Keystore and never leaves it, so backend files and keys are
 * not present as readable files in app storage.
 */
class BackendVault(context: Context) {
    private val appContext = context.applicationContext
    private val directory: File
        get() = File(appContext.filesDir, "backend_vault").apply { mkdirs() }

    fun save(siteId: String, bundle: BackendBundle) {
        val plain = bundle.toJson().toByteArray(Charsets.UTF_8)
        if (plain.size > BackendBundle.MAX_BUNDLE_BYTES) {
            throw IllegalArgumentException("Backend is too large to store")
        }
        val encrypted = encrypt(plain)
        val target = bundleFile(siteId)
        val temp = File(directory, "${safeId(siteId)}.tmp")
        temp.writeBytes(encrypted)
        if (!temp.renameTo(target)) {
            target.writeBytes(encrypted)
            temp.delete()
        }
    }

    fun load(siteId: String): BackendBundle? {
        val file = bundleFile(siteId)
        if (!file.isFile) return null
        return runCatching {
            val plain = decrypt(file.readBytes())
            BackendBundle.fromJson(String(plain, Charsets.UTF_8))
        }.getOrNull()
    }

    fun exists(siteId: String): Boolean = bundleFile(siteId).isFile

    fun delete(siteId: String) {
        bundleFile(siteId).delete()
        File(directory, "${safeId(siteId)}.tmp").delete()
    }

    private fun bundleFile(siteId: String): File = File(directory, "${safeId(siteId)}.bin")

    private fun safeId(siteId: String): String = siteId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun encrypt(plain: ByteArray): ByteArray = synchronized(lock) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, vaultKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plain)
        ByteArrayOutputStream().use { bytes ->
            DataOutputStream(bytes).use { out ->
                out.writeByte(FORMAT_VERSION)
                out.writeByte(iv.size)
                out.write(iv)
                out.write(encrypted)
            }
            bytes.toByteArray()
        }
    }

    private fun decrypt(payload: ByteArray): ByteArray = synchronized(lock) {
        DataInputStream(ByteArrayInputStream(payload)).use { input ->
            val version = input.readUnsignedByte()
            if (version != FORMAT_VERSION) throw IllegalStateException("Unsupported vault format")
            val ivLength = input.readUnsignedByte()
            if (ivLength !in 1..32) throw IllegalStateException("Bad vault format")
            val iv = ByteArray(ivLength)
            input.readFully(iv)
            val encrypted = input.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, vaultKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(encrypted)
        }
    }

    private fun vaultKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "relay_backend_vault_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION = 1
        private val lock = Any()
    }
}

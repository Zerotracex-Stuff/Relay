package com.zerotracex.relay.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.zerotracex.relay.backend.BackendBundle
import com.zerotracex.relay.net.HostnameRules
import com.zerotracex.relay.share.ShareCrypto
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.PrivateKey
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SiteImportException(message: String) : Exception(message)

data class ImportedBackend(
    val bundle: BackendBundle,
    val protected: Boolean,
)

data class ImportedSite(
    val site: Site,
    val backend: ImportedBackend? = null,
)

object SiteImporter {
    private const val MAX_ENTRIES = 4_000
    private const val MAX_TOTAL_BYTES = 300L * 1024L * 1024L
    private const val MAX_SHARED_ENVELOPE_BYTES = 2 * 1024 * 1024

    fun sitesRoot(context: Context): File = File(context.filesDir, "sites").apply { mkdirs() }

    fun siteDir(context: Context, siteId: String): File = File(sitesRoot(context), siteId)

    fun safeRelativePath(raw: String): String {
        val replaced = raw.replace('\\', '/').trim()
        if (replaced.isBlank()) throw SiteImportException("The archive contains an empty file name")
        if (replaced.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(replaced)) {
            throw SiteImportException("The archive contains an unsafe path")
        }
        val parts = replaced.split('/').filter { it.isNotBlank() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) {
            throw SiteImportException("The archive contains an unsafe path")
        }
        return parts.joinToString("/")
    }

    suspend fun importZip(
        context: Context,
        input: InputStream,
        displayName: String,
        origin: SiteOrigin,
        receivedFrom: String? = null,
        preferredHostname: String = "",
        receiverPrivateKey: PrivateKey? = null,
    ): ImportedSite = withContext(Dispatchers.IO) {
        val root = sitesRoot(context)
        val temp = File(root, ".import-${UUID.randomUUID()}")
        temp.mkdirs()
        try {
            var entries = 0
            var total = 0L
            var sharedEnvelope: ByteArray? = null
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = safeRelativePath(entry.name)
                    if (isJunk(path)) continue
                    if (entry.isDirectory) {
                        File(temp, path).mkdirs()
                        continue
                    }
                    if (path == BackendBundle.SHARED_ENTRY) {
                        if (sharedEnvelope != null) {
                            throw SiteImportException("The archive contains more than one protected backend")
                        }
                        sharedEnvelope = readEntryBytes(zip, MAX_SHARED_ENVELOPE_BYTES, "The protected backend is too large")
                        continue
                    }
                    entries += 1
                    if (entries > MAX_ENTRIES) throw SiteImportException("This archive has too many files")
                    val target = File(temp, path)
                    if (!target.canonicalPath.startsWith(temp.canonicalPath + File.separator)) {
                        throw SiteImportException("The archive contains an unsafe path")
                    }
                    target.parentFile?.mkdirs()
                    FileOutputStream(target).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_TOTAL_BYTES) throw SiteImportException("This site is larger than 300 MB")
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (entries == 0 && sharedEnvelope == null) throw SiteImportException("The archive is empty")
            finishImport(
                context = context,
                temp = temp,
                displayName = displayName,
                origin = origin,
                receivedFrom = receivedFrom,
                preferredHostname = preferredHostname,
                receiverPrivateKey = receiverPrivateKey,
                sharedEnvelope = sharedEnvelope,
            )
        } catch (error: SiteImportException) {
            temp.deleteRecursively()
            throw error
        } catch (error: IOException) {
            temp.deleteRecursively()
            throw SiteImportException("Could not read the archive. Check the file and try again.")
        } catch (error: Exception) {
            temp.deleteRecursively()
            throw error
        }
    }

    suspend fun importFolder(
        context: Context,
        treeUri: Uri,
        displayName: String,
        preferredHostname: String = "",
    ): ImportedSite = withContext(Dispatchers.IO) {
        val root = sitesRoot(context)
        val temp = File(root, ".import-${UUID.randomUUID()}")
        temp.mkdirs()
        try {
            val tree = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw SiteImportException("Could not open the selected folder")
            if (!tree.isDirectory) throw SiteImportException("Choose a folder that contains index.html")
            val counter = longArrayOf(0L)
            copyDocumentTree(context, tree, temp, counter)
            if (temp.listFiles().isNullOrEmpty()) throw SiteImportException("The selected folder is empty")
            finishImport(
                context = context,
                temp = temp,
                displayName = displayName,
                origin = SiteOrigin.UPLOADED,
                receivedFrom = null,
                preferredHostname = preferredHostname,
                receiverPrivateKey = null,
                sharedEnvelope = null,
            )
        } catch (error: SiteImportException) {
            temp.deleteRecursively()
            throw error
        } catch (error: IOException) {
            temp.deleteRecursively()
            throw SiteImportException("Could not read the selected folder")
        } catch (error: Exception) {
            temp.deleteRecursively()
            throw error
        }
    }

    private fun copyDocumentTree(context: Context, source: DocumentFile, target: File, total: LongArray) {
        val children = source.listFiles()
        for (child in children) {
            val safeName = child.name?.takeIf { it.isNotBlank() } ?: continue
            if (safeName == "." || safeName == "..") continue
            val out = File(target, safeName)
            if (child.isDirectory) {
                out.mkdirs()
                copyDocumentTree(context, child, out, total)
            } else if (child.isFile) {
                val stream = context.contentResolver.openInputStream(child.uri)
                    ?: throw SiteImportException("Could not read ${child.name}")
                stream.use { input ->
                    FileOutputStream(out).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total[0] += read
                            if (total[0] > MAX_TOTAL_BYTES) throw SiteImportException("This site is larger than 300 MB")
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
    }

    private fun finishImport(
        context: Context,
        temp: File,
        displayName: String,
        origin: SiteOrigin,
        receivedFrom: String?,
        preferredHostname: String,
        receiverPrivateKey: PrivateKey?,
        sharedEnvelope: ByteArray?,
    ): ImportedSite {
        val contentRoot = findContentRoot(temp)
        val localBackend = extractLocalBackend(contentRoot)
        val receivedBackend = sharedEnvelope?.let { envelope ->
            val key = receiverPrivateKey
                ?: throw SiteImportException("Protected backends can only be unlocked by the receiving Relay phone during sharing")
            val plain = ShareCrypto.openWithReceiverKey(String(envelope, Charsets.UTF_8), key)
                ?: throw SiteImportException("The protected backend could not be unlocked. Ask the sender to share again.")
            val bundle = try {
                BackendBundle.fromJson(String(plain, Charsets.UTF_8))
            } catch (error: Exception) {
                throw SiteImportException(error.message ?: "The protected backend is damaged")
            }
            ImportedBackend(bundle, protected = true)
        }
        if (localBackend != null && receivedBackend != null) {
            throw SiteImportException("The archive contains more than one backend")
        }
        val importedBackend = receivedBackend ?: localBackend?.let { ImportedBackend(it, protected = false) }
        val id = UUID.randomUUID().toString()
        val target = siteDir(context, id)
        if (!contentRoot.renameTo(target)) {
            contentRoot.copyRecursively(target, overwrite = true)
            contentRoot.deleteRecursively()
        }
        temp.deleteRecursively()
        val name = displayName.trim().ifBlank { "Site" }.removeSuffix(".zip").ifBlank { "Site" }
        val label = HostnameRules.labelFromHost(preferredHostname).ifBlank { HostnameRules.sanitizeBase(name) }
        val site = Site(
            id = id,
            name = name,
            origin = origin,
            receivedFrom = receivedFrom,
            sizeBytes = directorySize(target),
            addedAt = System.currentTimeMillis(),
            hostname = HostnameRules.host(label),
            backendStatus = when {
                importedBackend == null -> BackendStatus.NONE
                importedBackend.protected -> BackendStatus.SHARED_PROTECTED
                else -> BackendStatus.LOCAL
            },
            secretNames = importedBackend?.bundle?.secrets?.keys?.toList().orEmpty(),
        )
        return ImportedSite(site, importedBackend)
    }

    /** Moves `backend/` out of the public site folder into an encrypted bundle. */
    private fun extractLocalBackend(contentRoot: File): BackendBundle? {
        val backendDir = File(contentRoot, "backend")
        if (!backendDir.exists()) return null
        if (!backendDir.isDirectory) {
            throw SiteImportException("backend must be a folder containing server.js")
        }
        val serverFile = File(backendDir, "server.js")
        if (!serverFile.isFile) {
            throw SiteImportException("backend/server.js is required when using a backend")
        }
        if (serverFile.length() > BackendBundle.MAX_SERVER_BYTES) {
            throw SiteImportException("backend/server.js is larger than 256 KB")
        }
        val serverJs = serverFile.readText(Charsets.UTF_8)
        try {
            BackendBundle.validateServerJs(serverJs)
        } catch (error: IllegalArgumentException) {
            throw SiteImportException(error.message ?: "Invalid backend/server.js")
        }
        val secretsFile = File(backendDir, "secrets.json")
        val secrets = if (secretsFile.isFile) {
            if (secretsFile.length() > BackendBundle.MAX_BUNDLE_BYTES) {
                throw SiteImportException("backend/secrets.json is too large")
            }
            try {
                BackendBundle.parseSecretsJson(secretsFile.readText(Charsets.UTF_8))
            } catch (error: IllegalArgumentException) {
                throw SiteImportException(error.message ?: "Invalid backend/secrets.json")
            }
        } else {
            emptyMap()
        }
        val bundle = BackendBundle(serverJs, secrets)
        if (bundle.toJson().toByteArray(Charsets.UTF_8).size > BackendBundle.MAX_BUNDLE_BYTES) {
            throw SiteImportException("The backend is larger than 512 KB")
        }
        backendDir.deleteRecursively()
        return bundle
    }

    private fun readEntryBytes(input: InputStream, limit: Int, tooLargeMessage: String): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            if (output.size() + read > limit) throw SiteImportException(tooLargeMessage)
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun findContentRoot(dir: File): File {
        if (File(dir, "index.html").isFile) return dir
        val entries = dir.listFiles()?.filterNot { it.name == "__MACOSX" || it.name == ".DS_Store" } ?: emptyList()
        val folders = entries.filter { it.isDirectory }
        if (entries.size == 1 && folders.size == 1) {
            val nested = folders.first()
            if (File(nested, "index.html").isFile) return nested
        }
        throw SiteImportException("Add an index.html file at the site root before uploading")
    }

    fun deleteSiteFiles(context: Context, siteId: String) {
        siteDir(context, siteId).deleteRecursively()
    }

    fun directorySize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun getDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val value = cursor.getString(0)
                if (!value.isNullOrBlank()) return value
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Site"
    }

    private fun isJunk(path: String): Boolean {
        val first = path.substringBefore('/')
        val last = path.substringAfterLast('/')
        return first == "__MACOSX" || last == ".DS_Store" || last == "Thumbs.db"
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}

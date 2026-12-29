package com.zerotracex.relay.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.zerotracex.relay.net.HostnameRules
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SiteImportException(message: String) : Exception(message)

object SiteImporter {
    private const val MAX_ENTRIES = 4_000
    private const val MAX_TOTAL_BYTES = 300L * 1024L * 1024L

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
    ): Site = withContext(Dispatchers.IO) {
        val root = sitesRoot(context)
        val temp = File(root, ".import-${UUID.randomUUID()}")
        temp.mkdirs()
        try {
            var entries = 0
            var total = 0L
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = safeRelativePath(entry.name)
                    if (isJunk(path)) continue
                    if (entry.isDirectory) {
                        File(temp, path).mkdirs()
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
            if (entries == 0) throw SiteImportException("The archive is empty")
            finishImport(context, temp, displayName, origin, receivedFrom, preferredHostname)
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
    ): Site = withContext(Dispatchers.IO) {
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
            finishImport(context, temp, displayName, SiteOrigin.UPLOADED, null, preferredHostname)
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
    ): Site {
        val contentRoot = findContentRoot(temp)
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
        )
        return site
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

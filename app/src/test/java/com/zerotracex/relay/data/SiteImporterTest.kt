package com.zerotracex.relay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SiteImporterTest {
    @Test
    fun normalizesSeparatorsAndCurrentDirectorySegments() {
        assertEquals("assets/css/site.css", SiteImporter.safeRelativePath("assets\\css\\.\\site.css"))
        assertEquals("index.html", SiteImporter.safeRelativePath("  index.html  "))
        assertEquals("a/b.txt", SiteImporter.safeRelativePath("./a//b.txt"))
    }

    @Test
    fun rejectsPathTraversalAndAbsolutePaths() {
        val unsafe = listOf(
            "../secret.txt",
            "assets/../../secret.txt",
            "a/..",
            "/etc/passwd",
            "\\\\server\\share\\file.txt",
            "C:\\Windows\\win.ini",
            "D:/files/index.html",
            "",
            "   ",
            ".",
            "./",
        )
        unsafe.forEach { raw ->
            assertThrows(raw, SiteImportException::class.java) {
                SiteImporter.safeRelativePath(raw)
            }
        }
    }

    @Test
    fun formatsByteSizesForTheLibrary() {
        assertEquals("0 B", SiteImporter.formatBytes(0))
        assertEquals("512 B", SiteImporter.formatBytes(512))
        assertEquals("1 KB", SiteImporter.formatBytes(1024))
        assertEquals("1.0 MB", SiteImporter.formatBytes(1024L * 1024L))
        assertEquals("2.5 MB", SiteImporter.formatBytes(5L * 1024L * 1024L / 2L))
        assertEquals("1.5 GB", SiteImporter.formatBytes(3L * 1024L * 1024L * 1024L / 2L))
    }
}

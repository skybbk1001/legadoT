package io.legado.app.utils

import io.legado.app.ProjectSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFileNameSanitizeTest {

    @Test
    fun normalBookAndAuthorKeepReadableFormat() {
        assertEquals(
            "诡秘之主 作者：爱潜水的乌贼.txt",
            buildSafeFileName("诡秘之主 作者：爱潜水的乌贼", "txt")
        )
    }

    @Test
    fun illegalFilesystemCharsAreMappedToFullWidth() {
        val result = buildSafeFileName("a\\b/c:d*e?f\"g<h>i|j", "epub")
        assertEquals("a＼b／c：d＊e？f＂g＜h＞i｜j.epub", result)
        assertEquals(
            "Re：从零开始／外传？ (精校).epub",
            buildSafeFileName("Re:从零开始/外传?\r\n(精校)", "epub")
        )
    }

    @Test
    fun controlCharactersAreFoldedOrRemoved() {
        val result = buildSafeFileName("book\r\n\t\u0000\u007F\u2028\u2029name", "txt")
        assertEquals("book name.txt", result)
        assertEquals("a b.txt", buildSafeFileName("a \n b", "txt"))
    }

    @Test
    fun normalizeFileNameKeepsUnderscoreForLegacyCompatibility() {
        assertEquals("a_b_c_d", "a/b:c\nd".normalizeFileName())
    }

    @Test
    fun leadingAndTrailingDotsAndWhitespaceAreTrimmedWithFallback() {
        assertEquals("书名.txt", buildSafeFileName("  ..书名..  ", "txt"))
        assertEquals("book.txt", buildSafeFileName("..", "txt"))
        assertEquals("book.txt", buildSafeFileName("   ", "txt"))
        assertEquals("chapter", "...   ...".sanitizeFileNameSegment("chapter"))
    }

    @Test
    fun pathTraversalIsFlattened() {
        val result = buildSafeFileName("../../etc/passwd", "txt")
        assertFalse(result.contains('/'))
        assertFalse(result.contains('\\'))
        assertEquals("／..／etc／passwd.txt", result)
    }

    @Test
    fun windowsReservedDeviceNamesAreSuffixed() {
        assertEquals("CON_.txt", buildSafeFileName("CON", "txt"))
        assertEquals("nul_.epub", buildSafeFileName("nul", "epub"))
        assertEquals("com1_.pdf", buildSafeFileName("com1", "pdf"))
        assertEquals("LPT9_", "LPT9".sanitizeFileNameSegment())
    }

    @Test
    fun utf8ByteTruncationPreservesCjkAndSurrogatePairs() {
        val mixed = "汉".repeat(50) + "\uD83D\uDE00".repeat(30)
        val truncated = mixed.sanitizeFileNameSegment(maxUtf8Bytes = 40)
        val bytes = truncated.encodeToByteArray()
        assertTrue("UTF-8 bytes (${bytes.size}) should be <= 40", bytes.size <= 40)
        val lastChar = truncated.last()
        assertFalse("Last char should not be an unpaired high surrogate", lastChar.isHighSurrogate())

        val emojiOnly = "\uD83D\uDE00".repeat(5)
        val emojiTruncated = emojiOnly.sanitizeFileNameSegment(maxUtf8Bytes = 7)
        assertEquals("\uD83D\uDE00", emojiTruncated)
    }

    @Test
    fun suffixLeadingDotDoesNotProduceDoubleDot() {
        assertEquals("书名.epub", buildSafeFileName("书名", ".epub"))
    }

    @Test
    fun exportCallSitesUseSanitizationHelpers() {
        val bookExt = ProjectSources.app("src/main/java/io/legado/app/help/book/BookExtensionsAndroid.kt")
        assertTrue(
            "BookExtensionsAndroid should use buildSafeFileName in both getExportFileName overloads",
            bookExt.split("buildSafeFileName(").size >= 5
        )
        assertFalse(
            "BookExtensionsAndroid should not return unsanitized default in epubIndex overload",
            bookExt.contains("val default = \"\$name 作者：\${getRealAuthor()} [\${epubIndex}].\$suffix\"")
        )

        val exportService = ProjectSources.app("src/main/java/io/legado/app/service/ExportBookService.kt")
        assertTrue(
            "ExportBookService should sanitize book/author subdir",
            exportService.contains("\"\${book.name}_\${book.author}\".sanitizeFileNameSegment(\"book\")")
        )
        assertTrue(
            "ExportBookService should sanitize chapterTitle subdir",
            exportService.contains("it.chapterTitle.sanitizeFileNameSegment(\"chapter\")")
        )

        val webDav = ProjectSources.app("src/main/java/io/legado/app/help/AppWebDav.kt")
        assertTrue(
            "AppWebDav.exportWebDav should encode fileName with UrlUtil.replaceReservedChar",
            webDav.split("exportsWebDavUrl + UrlUtil.replaceReservedChar(fileName)").size == 3
        )

        val tocVm = ProjectSources.app("src/main/java/io/legado/app/ui/book/toc/TocViewModel.kt")
        assertTrue(
            "TocViewModel.saveBookmark should use buildSafeFileName",
            tocVm.contains("buildSafeFileName(\"bookmark-\${book.name} \${book.author}\", \"json\", fallback = \"bookmark\")")
        )
        assertTrue(
            "TocViewModel.saveBookmarkMd should use buildSafeFileName",
            tocVm.contains("buildSafeFileName(\"bookmark-\${book.name} \${book.author}\", \"md\", fallback = \"bookmark\")")
        )
    }
}

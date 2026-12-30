package com.pocketmind.documents

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class OfficeDocumentReaderTest {
    @Test
    fun readsOpenDocumentTextParagraphsAndHeadings() {
        val content = """
            <office:document-content
              xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
              xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0">
              <office:body><office:text>
                <text:h>Quarterly report</text:h>
                <text:p>Stored <text:span>offline</text:span> on device.</text:p>
              </office:text></office:body>
            </office:document-content>
        """.trimIndent()

        val text = readArchive("odt", "content.xml" to content)

        assertTrue(text.contains("Quarterly report"))
        assertTrue(text.contains("Stored offline on device."))
    }

    @Test
    fun readsOpenDocumentSpreadsheetRowsAndCells() {
        val content = """
            <office:document-content
              xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
              xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
              xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0">
              <office:body><office:spreadsheet><table:table>
                <table:table-row>
                  <table:table-cell><text:p>Item</text:p></table:table-cell>
                  <table:table-cell><text:p>Amount</text:p></table:table-cell>
                </table:table-row>
                <table:table-row>
                  <table:table-cell><text:p>Books</text:p></table:table-cell>
                  <table:table-cell><text:p>42</text:p></table:table-cell>
                </table:table-row>
              </table:table></office:spreadsheet></office:body>
            </office:document-content>
        """.trimIndent()

        val text = readArchive("ods", "content.xml" to content)

        assertTrue(text.contains("Item"))
        assertTrue(text.contains("Amount"))
        assertTrue(text.contains("Books"))
        assertTrue(text.contains("42"))
    }

    @Test
    fun readsOpenDocumentPresentationSlides() {
        val content = """
            <office:document-content
              xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
              xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
              xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0">
              <office:body><office:presentation>
                <draw:page><text:p>Welcome</text:p></draw:page>
                <draw:page><text:p>Next steps</text:p></draw:page>
              </office:presentation></office:body>
            </office:document-content>
        """.trimIndent()

        val text = readArchive("odp", "content.xml" to content)

        assertTrue(text.contains("Slide 1"))
        assertTrue(text.contains("Welcome"))
        assertTrue(text.contains("Slide 2"))
        assertTrue(text.contains("Next steps"))
    }

    @Test
    fun followsEpubSpineRatherThanZipEntryOrder() {
        val container = """
            <container xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles>
            </container>
        """.trimIndent()
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf">
              <manifest>
                <item id="later" href="chapter2.xhtml" media-type="application/xhtml+xml"/>
                <item id="first" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine><itemref idref="first"/><itemref idref="later"/></spine>
            </package>
        """.trimIndent()
        val first = "<html><body><p>First chapter</p></body></html>"
        val second = "<html><body><p>Second chapter</p></body></html>"
        val text = readArchive(
            "epub",
            "OPS/chapter2.xhtml" to second,
            "META-INF/container.xml" to container,
            "OPS/book.opf" to opf,
            "OPS/chapter1.xhtml" to first
        )

        assertTrue(text.indexOf("First chapter") in 0 until text.indexOf("Second chapter"))
    }


    @Test
    fun epubSpineExcludesUnreferencedNavigationHtml() {
        val container = """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>"""
        val opf = """<package><manifest>
            <item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/>
            <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml"/>
            </manifest><spine><itemref idref="chapter"/></spine></package>"""
        val text = readArchive(
            "epub",
            "OPS/nav.xhtml" to "<html><body><p>Navigation only</p></body></html>",
            "OPS/chapter.xhtml" to "<html><body><p>Actual chapter</p></body></html>",
            "META-INF/container.xml" to container,
            "OPS/book.opf" to opf
        )
        assertTrue(text.contains("Actual chapter"))
        org.junit.Assert.assertFalse(text.contains("Navigation only"))
    }

    @Test
    fun rejectsMalformedXmlInsteadOfRenderingPartialContent() {
        val malformed = "<office:document-content><office:body>"
        try {
            readArchive("odt", "content.xml" to malformed)
            throw AssertionError("Malformed XML should be rejected")
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            // Expected: invalid XML is not silently presented as a complete document.
        }
    }

    @Test
    fun rejectsZipWithoutRecognizedDocumentParts() {
        try {
            readArchive("docx", "word/media/image1.png" to "not a document part")
            throw AssertionError("Archive without a document body should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: no supported document content.
        }
    }


    @Test
    fun rejectsZipEntryPathTraversal() {
        try {
            readArchive(
                "docx",
                "../outside.txt" to "must not escape",
                "word/document.xml" to "<document><p>safe</p></document>"
            )
            throw AssertionError("Path traversal entry should be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: every archive path is normalized and checked before use.
        }
    }

    @Test
    fun rejectsArchivesWithTooManyEntries() {
        val entries = ArrayList<Pair<String, String>>()
        entries.add("word/document.xml" to "<document><p>safe</p></document>")
        repeat(4096) { index -> entries.add("extra/$index.bin" to "") }
        try {
            readArchive("docx", *entries.toTypedArray())
            throw AssertionError("Archive entry-count limit should be enforced")
        } catch (_: IllegalArgumentException) {
            // Expected: limits prevent metadata-only ZIP resource exhaustion.
        }
    }

    @Test
    fun rejectsOversizedDecompressedArchive() {
        val large = "x".repeat(24 * 1024 * 1024 + 1)
        try {
            readArchive("docx", "word/document.xml" to large)
            throw AssertionError("Decompressed archive limit should be enforced")
        } catch (_: IllegalArgumentException) {
            // Expected: decompressed bytes, not just compressed size, are bounded.
        }
    }


    @Test
    fun rejectsXmlWithMultipleDocumentRoots() {
        val malformed = "<document><body/></document><second/>"
        try {
            readArchive("odt", "content.xml" to malformed)
            throw AssertionError("XML with multiple roots should be rejected")
        } catch (_: org.xmlpull.v1.XmlPullParserException) {
            // XML packages must contain exactly one complete document root.
        }
    }

    @Test
    fun rejectsAbsoluteArchivePaths() {
        assertUnsafeEntryRejected("/outside.txt")
    }

    @Test
    fun rejectsWindowsDriveArchivePaths() {
        assertUnsafeEntryRejected("C:/outside.txt")
    }

    @Test
    fun rejectsBackslashArchivePaths() {
        assertUnsafeEntryRejected("word\\..\\outside.txt")
    }

    @Test
    fun rejectsNonCanonicalArchivePathAliases() {
        assertUnsafeEntryRejected("word/./document.xml")
    }

    private fun assertUnsafeEntryRejected(path: String) {
        try {
            readArchive(
                "docx",
                path to "must not be accepted",
                "word/document.xml" to "<document><p>safe</p></document>"
            )
            throw AssertionError("Unsafe archive entry should be rejected: $path")
        } catch (_: IllegalArgumentException) {
            // Every entry path is checked, including entries unrelated to the document body.
        }
    }

    private fun readArchive(extension: String, vararg entries: Pair<String, String>): String {
        val bytes = ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }
        return OfficeDocumentReader.read(ByteArrayInputStream(bytes), extension)
    }
}

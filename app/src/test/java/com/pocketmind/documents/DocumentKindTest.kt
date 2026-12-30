package com.pocketmind.documents

import org.junit.Assert.assertEquals
import org.junit.Test

class DocumentKindTest {
    @Test
    fun detectsPdfByExtensionAndMimeType() {
        assertEquals(DocumentKind.PDF, DocumentKind.detect("report.PDF", null))
        assertEquals(DocumentKind.PDF, DocumentKind.detect("report.bin", "application/pdf"))
    }

    @Test
    fun detectsTextFormatsForOfflinePreview() {
        assertEquals(DocumentKind.TEXT, DocumentKind.detect("notes.md", null))
        assertEquals(DocumentKind.TEXT, DocumentKind.detect("data.csv", "application/octet-stream"))
        assertEquals(DocumentKind.TEXT, DocumentKind.detect("data.bin", "application/json"))
    }

    @Test
    fun identifiesOfficeFormatsWithoutClaimingTheyArePreviewable() {
        assertEquals(DocumentKind.WORD, DocumentKind.detect("report.docx", null))
        assertEquals(DocumentKind.SPREADSHEET, DocumentKind.detect("budget.xlsx", null))
        assertEquals(DocumentKind.PRESENTATION, DocumentKind.detect("slides.pptx", null))
    }

    @Test
    fun detectsOpenDocumentFormatsForOfflineTextPreview() {
        assertEquals(DocumentKind.WORD, DocumentKind.detect("notes.odt", null))
        assertEquals(DocumentKind.SPREADSHEET, DocumentKind.detect("budget.ods", null))
        assertEquals(DocumentKind.PRESENTATION, DocumentKind.detect("slides.odp", null))
    }

    @Test
    fun detectsRtfForOfflineTextPreview() {
        assertEquals(DocumentKind.RTF, DocumentKind.detect("notes.rtf", null))
        assertEquals(DocumentKind.RTF, DocumentKind.detect("notes.bin", "application/rtf"))
    }

    @Test
    fun leavesLegacyBinaryOfficeFormatsUnsupported() {
        assertEquals(DocumentKind.UNSUPPORTED, DocumentKind.detect("old.doc", null))
        assertEquals(DocumentKind.UNSUPPORTED, DocumentKind.detect("old.xls", null))
        assertEquals(DocumentKind.UNSUPPORTED, DocumentKind.detect("old.ppt", null))
    }

    @Test
    fun detectsEpubAndUnknownFiles() {
        assertEquals(DocumentKind.EPUB, DocumentKind.detect("book.epub", null))
        assertEquals(DocumentKind.UNSUPPORTED, DocumentKind.detect("archive.unknown", null))
    }
}

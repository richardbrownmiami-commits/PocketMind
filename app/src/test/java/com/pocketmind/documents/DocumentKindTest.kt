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
    fun detectsEpubAndUnknownFiles() {
        assertEquals(DocumentKind.EPUB, DocumentKind.detect("book.epub", null))
        assertEquals(DocumentKind.UNSUPPORTED, DocumentKind.detect("archive.unknown", null))
    }
}

package com.pocketmind.documents

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayInputStream

/**
 * Bounded, offline text extraction for documents attached to Chat.
 * Uses the same format detection and archive/RTF readers as Documents.
 */
internal object ChatDocumentReader {
    private const val MAX_FILE_BYTES = 5 * 1024 * 1024
    private const val MAX_TEXT_CHARS = 250_000

    fun read(context: Context, resolver: ContentResolver, uri: Uri, displayName: String, mimeType: String?): String {
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_FILE_BYTES) { "Files must be 5 MB or smaller." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("PocketMind couldn't open this file. Choose it again and retry.")

        require(bytes.isNotEmpty()) { "The selected file is empty." }
        val extension = displayName.substringAfterLast('.', "").lowercase()
        val kind = DocumentKind.detect(displayName, mimeType)
        val extracted = when (kind) {
            DocumentKind.TEXT -> {
                require(bytes.none { it == 0.toByte() }) { "This file doesn't contain readable text." }
                String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
            }
            DocumentKind.RTF -> RtfDocumentReader.read(ByteArrayInputStream(bytes))
            DocumentKind.PDF -> {
                PDFBoxResourceLoader.init(context.applicationContext)
                PDDocument.load(ByteArrayInputStream(bytes)).use { document ->
                    require(!document.isEncrypted) { "This PDF is password-protected and can't be read in Chat." }
                    PDFTextStripper().getText(document)
                }
            }
            DocumentKind.WORD, DocumentKind.SPREADSHEET, DocumentKind.PRESENTATION, DocumentKind.EPUB -> {
                require(extension in setOf(
                    "docx", "docm", "dotx", "xlsx", "xlsm", "xltx",
                    "pptx", "pptm", "ppsx", "potx", "epub",
                    "odt", "ott", "ods", "ots", "odp", "otp"
                )) { "This older Office format isn't supported in Chat yet. Try saving it as DOCX, XLSX, or PPTX." }
                OfficeDocumentReader.read(ByteArrayInputStream(bytes), extension)
            }
            DocumentKind.UNSUPPORTED -> error("This file type isn't supported in Chat. Try PDF, TXT, DOCX, XLSX, PPTX, RTF, EPUB, CSV, or Markdown.")
        }
        val text = extracted.trim()
        require(text.isNotBlank()) { "No selectable text was found. Scanned/image-only PDFs aren't readable in Chat yet." }
        require(text.length <= MAX_TEXT_CHARS) { "This document contains too much text for one Chat message. Please use a shorter document." }
        return text
    }
}

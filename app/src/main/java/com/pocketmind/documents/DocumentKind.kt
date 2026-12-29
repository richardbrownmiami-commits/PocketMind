package com.pocketmind.documents

import java.util.Locale

/**
 * Format routing adapted from Gander's FileKind.kt.
 *
 * Gander: https://github.com/mokshablr/gander
 * Copyright (c) 2026 Arjun Maniyani; MIT licence.
 *
 * PocketMind currently previews PDF and plain-text formats. Office and EPUB formats
 * are identified here so the UI can explain their status without misclassifying them.
 */
internal enum class DocumentKind {
    PDF,
    TEXT,
    WORD,
    SPREADSHEET,
    PRESENTATION,
    EPUB,
    UNSUPPORTED;

    companion object {
        private val textExtensions = setOf(
            "txt", "log", "json", "xml", "yaml", "yml", "md", "markdown",
            "ini", "toml", "cfg", "conf", "properties", "csv", "tsv",
            "html", "htm", "srt", "vtt", "kt", "java", "py", "js", "ts",
            "css", "sh", "bash", "c", "cpp", "h", "hpp", "rs", "go",
            "rb", "php", "sql", "swift", "dart", "gradle"
        )
        private val wordExtensions = setOf("doc", "docx", "docm", "dotx", "odt", "ott", "rtf")
        private val spreadsheetExtensions = setOf("xlsx", "xlsm", "xltx", "ods", "ots")
        private val presentationExtensions = setOf("pptx", "pptm", "ppsx", "potx", "odp", "otp")

        fun detect(displayName: String?, mimeType: String?): DocumentKind {
            val extension = displayName
                ?.substringAfterLast('.', "")
                ?.lowercase(Locale.ROOT)
                .orEmpty()
            val mime = mimeType
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase(Locale.ROOT)

            return when {
                extension == "pdf" || mime == "application/pdf" -> PDF
                extension in textExtensions || mime in textMimeTypes -> TEXT
                extension in wordExtensions || mime in wordMimeTypes -> WORD
                extension in spreadsheetExtensions || mime in spreadsheetMimeTypes -> SPREADSHEET
                extension in presentationExtensions || mime in presentationMimeTypes -> PRESENTATION
                extension == "epub" || mime == "application/epub+zip" -> EPUB
                else -> UNSUPPORTED
            }
        }

        private val textMimeTypes = setOf(
            "text/plain", "text/markdown", "text/x-markdown", "text/csv",
            "text/tab-separated-values", "text/html", "application/json",
            "application/xml", "application/x-yaml", "application/javascript",
            "application/x-subrip", "application/x-ruby", "application/x-sql"
        )
        private val wordMimeTypes = setOf(
            "application/msword",
            "application/rtf",
            "text/rtf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.text-template"
        )
        private val spreadsheetMimeTypes = setOf(
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.spreadsheet-template"
        )
        private val presentationMimeTypes = setOf(
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
            "application/vnd.oasis.opendocument.presentation",
            "application/vnd.oasis.opendocument.presentation-template"
        )
    }
}

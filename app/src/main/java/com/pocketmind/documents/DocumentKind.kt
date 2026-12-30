package com.pocketmind.documents

import java.util.Locale

/**
 * Format routing adapted from Gander's FileKind.kt.
 *
 * Gander: https://github.com/mokshablr/gander
 * Copyright (c) 2026 Arjun Maniyani; MIT licence.
 *
 * Routes formats to the bundled offline readers; legacy Word, Excel and PowerPoint use Gander's readers.
 */
internal enum class DocumentKind {
    PDF,
    TEXT,
    WORD,
    SPREADSHEET,
    PRESENTATION,
    EPUB,
    RTF,
    UNSUPPORTED;

    companion object {
        private val textExtensions = setOf(
            "txt", "log", "json", "xml", "yaml", "yml", "md", "markdown",
            "ini", "toml", "cfg", "conf", "properties", "csv", "tsv",
            "html", "htm", "srt", "vtt", "kt", "java", "py", "js", "ts",
            "css", "sh", "bash", "c", "cpp", "h", "hpp", "rs", "go",
            "rb", "php", "sql", "swift", "dart", "gradle"
        )
        private val wordExtensions = setOf("doc", "dot", "docx", "docm", "dotx", "odt", "ott", "fodt")
        private val spreadsheetExtensions = setOf("xls", "xlt", "xlsx", "xlsm", "xlsb", "xltx", "ods", "ots")
        private val presentationExtensions = setOf("ppt", "pps", "pot", "pptx", "pptm", "ppsx", "potx", "odp", "otp")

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
                extension == "rtf" || mime == "application/rtf" || mime == "text/rtf" -> RTF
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
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/vnd.oasis.opendocument.text",
            "application/vnd.oasis.opendocument.text-template"
        )
        private val spreadsheetMimeTypes = setOf(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template",
            "application/vnd.oasis.opendocument.spreadsheet",
            "application/vnd.oasis.opendocument.spreadsheet-template"
        )
        private val presentationMimeTypes = setOf(
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
            "application/vnd.openxmlformats-officedocument.presentationml.template",
            "application/vnd.oasis.opendocument.presentation",
            "application/vnd.oasis.opendocument.presentation-template"
        )
    }
}

package com.pocketmind.documents

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.Charset

/**
 * Bounded RTF text reader. It honours groups, common formatting controls, Unicode escapes,
 * escaped literals and destination groups. Formatting is intentionally normalized to text.
 */
internal object RtfDocumentReader {
    private const val MAX_INPUT_BYTES = 4 * 1024 * 1024
    private const val MAX_OUTPUT_CHARS = 1_000_000
    private val skippedDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "header",
        "headerl", "headerr", "footer", "footerl", "footerr", "filetbl", "listtable",
        "listoverridetable", "revtbl", "xmlnstbl", "datastore", "themedata"
    )

    fun read(resolver: ContentResolver, uri: Uri): String {
        val input = resolver.openInputStream(uri) ?: error("Cannot open selected file")
        return input.use { read(it) }
    }

    internal fun read(input: InputStream): String {
        val bytes = ByteArrayOutputStream().use { out ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_INPUT_BYTES) { "RTF document exceeds the preview size limit" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        val source = bytes.toString(Charset.forName("ISO-8859-1"))
        require(source.trimStart().startsWith("{\\rtf")) { "Invalid RTF document" }
        return parse(source).take(MAX_OUTPUT_CHARS).ifBlank { "No readable text was found." }
    }

    private fun parse(source: String): String {
        val out = StringBuilder()
        val skipStack = ArrayList<Boolean>()
        var skip = false
        var i = 0
        var ucSkip = 1
        var fallback = 0
        var atGroupStart = false

        fun emit(value: String) {
            if (!skip && out.length < MAX_OUTPUT_CHARS) out.append(value)
        }

        while (i < source.length && out.length < MAX_OUTPUT_CHARS) {
            when (val ch = source[i]) {
                '{' -> {
                    skipStack.add(skip)
                    atGroupStart = true
                    i++
                }
                '}' -> {
                    if (skipStack.isNotEmpty()) skip = skipStack.removeAt(skipStack.lastIndex)
                    atGroupStart = false
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= source.length) break
                    val next = source[i]
                    when {
                        next == '\\' || next == '{' || next == '}' -> {
                            if (fallback > 0) fallback-- else emit(next.toString())
                            atGroupStart = false
                            i++
                        }
                        next == '\'' -> {
                            if (i + 2 < source.length) {
                                val hex = source.substring(i + 1, i + 3)
                                val value = hex.toIntOrNull(16)
                                if (fallback > 0) fallback-- else if (value != null) {
                                    emit(byteArrayOf(value.toByte()).toString(Charset.forName("windows-1252")))
                                }
                                i += 3
                            } else i = source.length
                            atGroupStart = false
                        }
                        next == '*' -> {
                            skip = true
                            i++
                            while (i < source.length && source[i].isWhitespace()) i++
                            val start = i
                            while (i < source.length && source[i].isLetter()) i++
                            if (i > start && source.substring(start, i).lowercase() in skippedDestinations) skip = true
                            atGroupStart = false
                        }
                        next.isLetter() -> {
                            val start = i
                            while (i < source.length && source[i].isLetter()) i++
                            val word = source.substring(start, i).lowercase()
                            var sign = 1
                            if (i < source.length && source[i] == '-') { sign = -1; i++ }
                            val numberStart = i
                            while (i < source.length && source[i].isDigit()) i++
                            val number = if (i > numberStart) source.substring(numberStart, i).toIntOrNull()?.times(sign) else null
                            if (i < source.length && source[i] == ' ') i++
                            when (word) {
                                "fonttbl", "colortbl", "stylesheet", "info", "pict", "object",
                                "header", "headerl", "headerr", "footer", "footerl", "footerr",
                                "filetbl", "listtable", "listoverridetable", "revtbl", "xmlnstbl" -> skip = true
                                "uc" -> ucSkip = (number ?: 1).coerceIn(0, 16)
                                "u" -> {
                                    val code = number ?: 0
                                    emit(code.toChar().toString())
                                    fallback = ucSkip
                                }
                                "par", "line" -> { emit("\n"); fallback = 0 }
                                "tab" -> { emit("\t"); fallback = 0 }
                                "emdash" -> emit("—")
                                "endash" -> emit("–")
                                "bullet" -> emit("•")
                                "lquote" -> emit("‘")
                                "rquote" -> emit("’")
                                "ldblquote" -> emit("“")
                                "rdblquote" -> emit("”")
                                "bin" -> {
                                    val count = (number ?: 0).coerceAtLeast(0)
                                    i = (i + count).coerceAtMost(source.length)
                                }
                            }
                            atGroupStart = false
                        }
                        next == '~' -> { if (fallback > 0) fallback-- else emit("\u00a0"); i++; atGroupStart = false }
                        next == '_' -> { if (fallback > 0) fallback-- else emit("‑"); i++; atGroupStart = false }
                        next == '-' -> { if (fallback > 0) fallback-- else emit(""); i++; atGroupStart = false }
                        else -> { i++; atGroupStart = false }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (fallback > 0) fallback-- else if (!skip) emit(ch.toString())
                    atGroupStart = false
                    i++
                }
            }
        }
        return out.toString().replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n").trim()
    }
}

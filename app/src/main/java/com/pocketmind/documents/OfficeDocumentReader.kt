package com.pocketmind.documents

import android.content.ContentResolver
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Bounded, offline text extraction for selected OOXML and EPUB archives. */
internal object OfficeDocumentReader {
    private const val MAX_PART = 4 * 1024 * 1024
    private const val MAX_TOTAL = 24 * 1024 * 1024
    private const val MAX_CHARS = 1_000_000

    fun read(resolver: ContentResolver, uri: Uri, extension: String): String {
        val parts = LinkedHashMap<String, ByteArray>()
        var total = 0
        val stream = resolver.openInputStream(uri) ?: error("Cannot open selected file")
        ZipInputStream(stream).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    // Count every decompressed entry, including entries we do not parse, so
                    // closeEntry() cannot silently inflate an unbounded zip-bomb payload.
                    val bytes = zip.readLimited(MAX_TOTAL - total)
                    total += bytes.size
                    require(total <= MAX_TOTAL) { "Document exceeds the preview size limit" }
                    if (isNeeded(entry.name, extension)) {
                        require(bytes.size <= MAX_PART) { "Embedded document part exceeds the preview size limit" }
                        parts[entry.name] = bytes
                    }
                }
                zip.closeEntry()
            }
        }
        require(parts.isNotEmpty()) { "No readable document content was found" }
        val text = when (extension) {
            "docx", "docm", "dotx" -> parts.entries.sortedBy { it.key }
                .joinToString("\n\n") { xmlText(it.value, setOf("t")) }
            "xlsx", "xlsm", "xltx" -> workbookText(parts)
            "pptx", "pptm", "ppsx", "potx" -> parts.entries.sortedBy {
                it.key.substringAfter("slide").substringBefore(".").toIntOrNull() ?: Int.MAX_VALUE
            }.mapIndexed { index, item -> "Slide " + (index + 1) + "\n" + xmlText(item.value, setOf("t")) }
                .joinToString("\n\n")
            "epub" -> parts.filterKeys { it.endsWith(".xhtml") || it.endsWith(".html") || it.endsWith(".htm") }
                .toSortedMap().entries.joinToString("\n\n") {
                    it.key.substringAfterLast("/") + "\n" +
                        xmlText(it.value, setOf("p", "h1", "h2", "h3", "h4", "li", "blockquote", "title"))
                }
            else -> error("Legacy binary Office files are not supported by this reader")
        }
        return text.take(MAX_CHARS).ifBlank { "No readable text was found." }
    }

    private fun isNeeded(path: String, extension: String): Boolean {
        val p = path.lowercase()
        return when (extension) {
            "docx", "docm", "dotx" -> p == "word/document.xml" || p.startsWith("word/header") || p.startsWith("word/footer")
            "xlsx", "xlsm", "xltx" -> p == "xl/sharedstrings.xml" ||
                Regex("xl/worksheets/sheet[0-9]+\\.xml").matches(p)
            "pptx", "pptm", "ppsx", "potx" -> Regex("ppt/slides/slide[0-9]+\\.xml").matches(p)
            "epub" -> p.endsWith(".xhtml") || p.endsWith(".html") || p.endsWith(".htm")
            else -> false
        }
    }

    private fun workbookText(parts: Map<String, ByteArray>): String {
        val shared = parts["xl/sharedStrings.xml"]?.let { sharedStrings(it) }.orEmpty()
        return parts.filterKeys { it.startsWith("xl/worksheets/sheet") }.toSortedMap()
            .entries.joinToString("\n\n") { (path, bytes) ->
                val rows = ArrayList<String>()
                var cells = ArrayList<String>()
                var inCell = false
                var cellType = ""
                var value = ""
                val p = newParser(bytes)
                while (p.eventType != XmlPullParser.END_DOCUMENT) {
                    if (p.eventType == XmlPullParser.START_TAG) {
                        when (p.name.substringAfter(":")) {
                            "row" -> cells = ArrayList()
                            "c" -> {
                                inCell = true
                                cellType = p.getAttributeValue(null, "t").orEmpty()
                                value = ""
                            }
                            "v", "t" -> if (inCell) value = p.nextText()
                        }
                    } else if (p.eventType == XmlPullParser.END_TAG) {
                        when (p.name.substringAfter(":")) {
                            "c" -> {
                                cells.add(if (cellType == "s") shared.getOrNull(value.toIntOrNull() ?: -1).orEmpty() else value)
                                inCell = false
                            }
                            "row" -> rows.add(cells.joinToString("\t"))
                        }
                    }
                    p.next()
                }
                "Sheet " + path.substringAfterLast("/") + "\n" + rows.joinToString("\n")
            }
    }

    private fun sharedStrings(bytes: ByteArray): List<String> {
        val values = ArrayList<String>()
        val p = newParser(bytes)
        var inItem = false
        val current = StringBuilder()
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            if (p.eventType == XmlPullParser.START_TAG && p.name.substringAfter(":") == "si") {
                inItem = true
                current.setLength(0)
            } else if (p.eventType == XmlPullParser.START_TAG && inItem && p.name.substringAfter(":") == "t") {
                current.append(p.nextText())
            } else if (p.eventType == XmlPullParser.END_TAG && p.name.substringAfter(":") == "si") {
                values.add(current.toString())
                inItem = false
            }
            p.next()
        }
        return values
    }

    private fun xmlText(bytes: ByteArray, tags: Set<String>): String {
        val p = newParser(bytes)
        val out = StringBuilder()
        var capture = false
        while (p.eventType != XmlPullParser.END_DOCUMENT && out.length < MAX_CHARS) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = p.name.substringAfter(":").lowercase()
                    if (tag in tags) capture = true
                    if (tag in setOf("p", "tr", "h1", "h2", "h3", "h4", "li")) out.append('\n')
                }
                XmlPullParser.TEXT -> if (capture) out.append(p.text).append(' ')
                XmlPullParser.END_TAG -> {
                    val tag = p.name.substringAfter(":").lowercase()
                    if (tag in tags) capture = false
                    if (tag in setOf("p", "tr", "h1", "h2", "h3", "h4", "li")) out.append('\n')
                }
            }
            p.next()
        }
        return out.toString().replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun newParser(bytes: ByteArray): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        setInput(ByteArrayInputStream(bytes), "UTF-8")
    }

    private fun ZipInputStream.readLimited(limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var count = 0
        while (true) {
            val n = read(buffer)
            if (n < 0) break
            count += n
            require(count <= limit) { "Document exceeds the preview size limit" }
            output.write(buffer, 0, n)
        }
        return output.toByteArray()
    }
}

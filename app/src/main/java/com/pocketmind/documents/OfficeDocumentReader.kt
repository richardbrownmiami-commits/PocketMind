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
    private const val MAX_ENTRIES = 4096
    private const val MAX_CHARS = 1_000_000

    fun read(resolver: ContentResolver, uri: Uri, extension: String): String {
        val stream = resolver.openInputStream(uri) ?: error("Cannot open selected file")
        return read(stream, extension)
    }

    /** Stream entry point kept separate so archive parsing can be exercised with JVM fixtures. */
    internal fun read(input: java.io.InputStream, extension: String): String {
        val parts = LinkedHashMap<String, ByteArray>()
        val seenEntries = HashSet<String>()
        var total = 0
        var entryCount = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ENTRIES) { "Document archive contains too many entries" }
                val rawName = entry.name
                require(rawName.isNotBlank() && !rawName.startsWith("/") &&
                    !rawName.contains('\\\\') && !rawName.contains('\\u0000') &&
                    !Regex("^[A-Za-z]:").containsMatchIn(rawName)
                ) { "Document archive contains an unsafe entry path" }
                val normalizedName = normalizeArchivePath(rawName.trimEnd('/'))
                require(normalizedName != null && normalizedName == rawName.trimEnd('/') &&
                    seenEntries.add(normalizedName)
                ) { "Document archive contains an unsafe or duplicate entry path" }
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
            "epub" -> epubText(parts)
            "odt", "ott" -> openDocumentText(parts.values.first(), "document")
            "ods", "ots" -> openDocumentText(parts.values.first(), "spreadsheet")
            "odp", "otp" -> openDocumentText(parts.values.first(), "presentation")
            else -> error("This Office format is not supported by the offline reader")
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
            "epub" -> p == "meta-inf/container.xml" || p.endsWith(".opf") ||
                p.endsWith(".xhtml") || p.endsWith(".html") || p.endsWith(".htm")
            "odt", "ott", "ods", "ots", "odp", "otp" -> p == "content.xml"
            else -> false
        }
    }

    /**
     * EPUB chapters must follow the package document's spine, not ZIP entry or
     * filename order (for example, chapter10.xhtml may precede chapter2.xhtml).
     * Fall back to a stable path order only for malformed/incomplete packages.
     */
    private fun epubText(parts: Map<String, ByteArray>): String {
        val container = parts.entries.firstOrNull { it.key.equals("META-INF/container.xml", true) }?.value
        val opfPath = container?.let { bytes ->
            val parser = newParser(bytes)
            var found: String? = null
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG &&
                    parser.name.substringAfter(":").equals("rootfile", true)) {
                    found = parser.getAttributeValue(null, "full-path")
                    if (!found.isNullOrBlank()) break
                }
                parser.next()
            }
            found
        }
        val opf = opfPath?.let { path -> parts.entries.firstOrNull { it.key == path }?.value }
        val orderedPaths = if (opf != null && opfPath != null) {
            val manifest = LinkedHashMap<String, String>()
            val spine = ArrayList<String>()
            val parser = newParser(opf)
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name.substringAfter(":")) {
                        "item" -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            if (!id.isNullOrBlank() && !href.isNullOrBlank()) manifest[id] = href
                        }
                        "itemref" -> parser.getAttributeValue(null, "idref")?.let { spine.add(it) }
                    }
                }
                parser.next()
            }
            val base = opfPath.substringBeforeLast("/", "")
            spine.mapNotNull { manifest[it] }.mapNotNull { href ->
                val decoded = UriPath.decode(href.substringBefore("#"))
                normalizeArchivePath(if (base.isEmpty()) decoded else "$base/$decoded")
            }
        } else emptyList()
        val chapterPaths = orderedPaths.filter { path ->
            parts.keys.any { it == path } &&
                path.substringAfterLast(".", "").lowercase() in setOf("xhtml", "html", "htm")
        }.distinct()
        val fallback = parts.keys.filter {
            it.substringAfterLast(".", "").lowercase() in setOf("xhtml", "html", "htm")
        }.sorted()
        // When a valid spine exists, render only its resources. Navigation pages and
        // unreferenced HTML files are not part of the reading sequence.
        val paths = if (chapterPaths.isNotEmpty()) chapterPaths else fallback
        return paths.joinToString("\n\n") { path ->
            path.substringAfterLast("/") + "\n" + htmlText(parts.getValue(path))
        }
    }

    /**
     * Extract readable paragraphs, table cells and slide text from OpenDocument packages.
     * The archive is still subject to the same decompressed-byte limits as OOXML/EPUB.
     * This is a text reader, not a layout-faithful office renderer.
     */
    private fun openDocumentText(bytes: ByteArray, kind: String): String {
        val parser = newParser(bytes)
        val out = StringBuilder()
        var inCell = false
        var inParagraph = false
        var rowOpen = false
        var slide = 0
        while (parser.eventType != XmlPullParser.END_DOCUMENT && out.length < MAX_CHARS) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.name.substringAfter(":").lowercase()) {
                    "page" -> {
                        if (kind == "presentation") {
                            slide++
                            out.append("\n\nSlide ").append(slide).append("\n")
                        }
                    }
                    "table-row" -> {
                        if (kind == "spreadsheet") {
                            if (rowOpen) out.append('\n')
                            rowOpen = true
                        }
                    }
                    "table-cell", "covered-table-cell" -> {
                        if (kind == "spreadsheet") {
                            if (inCell) out.append('\t')
                            inCell = true
                        }
                    }
                    "p", "h" -> {
                        if (out.isNotEmpty() && out.last() != '\n' && out.last() != '\t') out.append('\n')
                        inParagraph = true
                    }
                    "tab" -> if (inParagraph) out.append('\t')
                    "line-break" -> if (inParagraph) out.append('\n')
                    "s" -> if (inParagraph) {
                        val count = parser.getAttributeValue(null, "c")?.toIntOrNull()?.coerceIn(1, 32) ?: 1
                        repeat(count) { out.append(' ') }
                    }
                }
                XmlPullParser.TEXT -> if (inParagraph) out.append(parser.text)
                XmlPullParser.END_TAG -> when (parser.name.substringAfter(":").lowercase()) {
                    "p", "h" -> {
                        inParagraph = false
                        if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                    }
                    "table-cell", "covered-table-cell" -> inCell = false
                    "table-row" -> {
                        rowOpen = false
                        if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
                    }
                }
            }
            parser.next()
        }
        return out.toString()
            .replace(Regex("[ \\t]+\\n"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
            .ifBlank { "No readable text was found." }
    }

    private fun htmlText(bytes: ByteArray): String {
        val parser = newParser(bytes)
        val out = StringBuilder()
        val ignored = ArrayList<String>()
        val blocks = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "br")
        while (parser.eventType != XmlPullParser.END_DOCUMENT && out.length < MAX_CHARS) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.substringAfter(":").lowercase()
                    if (tag == "script" || tag == "style") ignored.add(tag)
                    if (tag in blocks) out.append('\n')
                }
                XmlPullParser.TEXT -> if (ignored.isEmpty()) out.append(parser.text)
                XmlPullParser.END_TAG -> {
                    val tag = parser.name.substringAfter(":").lowercase()
                    if ((tag == "script" || tag == "style") && ignored.lastOrNull() == tag) ignored.removeAt(ignored.lastIndex)
                    if (tag in blocks) out.append('\n')
                }
            }
            parser.next()
        }
        return out.toString().replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    private fun normalizeArchivePath(path: String): String? {
        val stack = ArrayList<String>()
        path.replace('\\', '/').split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (stack.isEmpty()) return null
                    stack.removeAt(stack.lastIndex)
                }
                else -> stack.add(part)
            }
        }
        return stack.joinToString("/")
    }

    private object UriPath {
        fun decode(path: String): String = java.net.URLDecoder.decode(
            path.replace("+", "%2B"), Charsets.UTF_8.name()
        )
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

    /**
     * Android's pull parser can reach END_DOCUMENT for a truncated XML stream
     * without reporting an unclosed element. Validate the complete document
     * before any extractor consumes it, so malformed archive parts fail closed.
     */
    private fun newParser(bytes: ByteArray): XmlPullParser {
        val validator = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(ByteArrayInputStream(bytes), "UTF-8")
        }
        var depth = 0
        var roots = 0
        while (true) {
            when (validator.next()) {
                XmlPullParser.START_TAG -> {
                    if (depth == 0) roots++
                    depth++
                }
                XmlPullParser.END_TAG -> {
                    depth--
                    if (depth < 0) {
                        throw org.xmlpull.v1.XmlPullParserException("Unexpected closing XML element")
                    }
                }
                XmlPullParser.END_DOCUMENT -> break
            }
        }
        if (depth != 0 || roots != 1) {
            throw org.xmlpull.v1.XmlPullParserException("Incomplete or invalid XML document")
        }
        return Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(ByteArrayInputStream(bytes), "UTF-8")
        }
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

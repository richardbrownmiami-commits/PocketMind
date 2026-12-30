package com.pocketmind.documents

/** Safe local HTML presentation for content extracted from office archives. */
internal object OfficeHtmlRenderer {
    fun render(content: String, extension: String): String {
        val body = when (extension.lowercase()) {
            "xlsx", "xlsm", "xltx", "ods", "ots" -> renderSheets(content)
            "pptx", "pptm", "ppsx", "potx", "odp", "otp" -> renderSlides(content)
            else -> renderParagraphs(content)
        }
        return """
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              * { box-sizing: border-box; }
              body { margin: 0; padding: 18px; font: 16px/1.65 sans-serif;
                     color: #202124; background: #fff; overflow-wrap: anywhere; }
              article { max-width: 900px; margin: 0 auto; }
              h1 { font-size: 1.35rem; line-height: 1.3; margin: 0 0 18px; }
              h2 { font-size: 1.12rem; margin: 24px 0 10px; padding-bottom: 6px; border-bottom: 1px solid #d5d9df; }
              p { margin: 0 0 12px; white-space: pre-wrap; }
              .sheet { overflow-x: auto; margin: 12px 0 24px; }
              table { border-collapse: collapse; width: 100%; font-size: .92rem; }
              td { border: 1px solid #c8ccd2; padding: 7px 9px; min-width: 70px; vertical-align: top; }
              tr:first-child td { font-weight: 600; background: #edf0f4; }
              .slide { border: 1px solid #c8ccd2; border-radius: 10px; padding: 18px; margin: 14px 0; min-height: 110px; }
            </style></head><body><article>$body</article></body></html>
        """.trimIndent()
    }

    private fun renderParagraphs(content: String): String =
        content.trim().lines().filter { it.isNotBlank() }
            .joinToString("") { "<p>\${escape(it)}</p>" }
            .ifBlank { "<p>No readable text was found.</p>" }

    private fun renderSheets(content: String): String {
        val out = StringBuilder()
        var rows = ArrayList<String>()
        fun flush() {
            if (rows.isEmpty()) return
            out.append("<div class=\\"sheet\\"><table>")
            rows.forEach { row ->
                out.append("<tr>")
                row.split('\\t').forEach { cell -> out.append("<td>").append(escape(cell)).append("</td>") }
                out.append("</tr>")
            }
            out.append("</table></div>")
            rows = ArrayList()
        }
        content.lines().forEach { line ->
            if (line.startsWith("Sheet ")) {
                flush()
                out.append("<h2>").append(escape(line)).append("</h2>")
            } else if (line.contains('\\t')) rows.add(line)
            else if (line.isNotBlank()) {
                if (rows.isEmpty()) out.append("<h2>").append(escape(line)).append("</h2>")
                else rows.add(line)
            }
        }
        flush()
        return out.toString().ifBlank { renderParagraphs(content) }
    }

    private fun renderSlides(content: String): String {
        val out = StringBuilder()
        var open = false
        content.lines().forEach { line ->
            if (line.startsWith("Slide ")) {
                if (open) out.append("</section>")
                out.append("<section class=\\"slide\\"><h1>").append(escape(line)).append("</h1>")
                open = true
            } else if (line.isNotBlank()) {
                if (!open) { out.append("<section class=\\"slide\\">"); open = true }
                out.append("<p>").append(escape(line)).append("</p>")
            }
        }
        if (open) out.append("</section>")
        return out.toString().ifBlank { renderParagraphs(content) }
    }

    private fun escape(value: String): String = buildString(value.length) {
        value.forEach { c ->
            append(when (c) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                39.toChar() -> "&#39;"
                else -> c.toString()
            })
        }
    }
}

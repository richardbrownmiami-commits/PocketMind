package com.pocketmind

/** Explicit opt-in syntax for internet searches. Other chat messages never enter this route. */
object OnlineSearchCommand {
    data class Request(val query: String)

    private val prefix = Regex(
        """(?is)^\s*search\s+(?:online|web|internet)(?:\s+for)?(?:\s+(.*))?\s*$"""
    )

    fun parse(message: String): Request? {
        val match = prefix.matchEntire(message) ?: return null
        return Request(match.groupValues.getOrNull(1).orEmpty().trim())
    }

    fun formatResults(query: String, response: org.json.JSONObject): String {
        val results = response.optJSONArray("results") ?: org.json.JSONArray()
        if (results.length() == 0) return "No online results found for: $query"

        val answer = response.optString("answer").trim()
        val output = StringBuilder()
        if (answer.isNotBlank()) {
            output.append(answer).append("\n\n")
        } else {
            output.append("I found relevant pages, but couldn't extract a reliable answer. Here are the sources:\n\n")
        }
        output.append("Sources:\n")
        for (index in 0 until minOf(results.length(), 5)) {
            val item = results.optJSONObject(index) ?: continue
            val title = item.optString("title").ifBlank { "Untitled result" }.take(180)
            val url = item.optString("url").take(2048)
            output.append(index + 1).append(". ").append(title)
            val date = item.optString("sourceDate").takeIf { it.isNotBlank() }
            val dateType = item.optString("sourceDateType").takeIf { it.isNotBlank() }
            if (date != null) output.append("\n").append(dateType ?: "Date").append(": ").append(date)
            if (url.startsWith("https://")) output.append("\n").append(url)
            output.append("\n")
        }
        return output.toString().take(7800)
    }
}

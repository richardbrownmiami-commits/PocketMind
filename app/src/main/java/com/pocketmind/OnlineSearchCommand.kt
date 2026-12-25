package com.pocketmind

/** Explicit opt-in syntax for internet searches. Other chat messages never enter this route. */
object OnlineSearchCommand {
    data class Request(val query: String)

    private val prefix = Regex(
        """(?is)^\\s*search\\s+(?:online|web|internet)(?:\\s+for)?(?:\\s+(.*))?\\s*$"""
    )

    fun parse(message: String): Request? {
        val match = prefix.matchEntire(message) ?: return null
        return Request(match.groupValues.getOrNull(1).orEmpty().trim())
    }

    fun formatResults(query: String, response: org.json.JSONObject): String {
        val results = response.optJSONArray("results") ?: org.json.JSONArray()
        if (results.length() == 0) return "No online results found for: $query"

        val output = StringBuilder("Online search results for: $query\n")
        for (index in 0 until minOf(results.length(), 5)) {
            val item = results.optJSONObject(index) ?: continue
            val title = item.optString("title").ifBlank { "Untitled result" }.take(180)
            val snippet = item.optString("snippet").trim().take(500)
            val url = item.optString("url").take(2048)
            output.append("\n").append(index + 1).append(". ").append(title)
            if (snippet.isNotBlank()) output.append("\n").append(snippet)
            if (url.startsWith("https://")) output.append("\n").append(url)
            output.append("\n")
        }
        output.append("\nSource results retrieved from public SearXNG.")
        return output.toString().take(7800)
    }
}

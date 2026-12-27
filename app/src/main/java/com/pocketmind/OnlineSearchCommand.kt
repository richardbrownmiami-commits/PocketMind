package com.pocketmind

import org.json.JSONArray
import org.json.JSONObject

/** Explicit opt-in syntax for internet searches. Other chat messages never enter this route. */
object OnlineSearchCommand {
    const val MESSAGE_PREFIX = "PM_WEB_RESEARCH_V1:"

    data class Request(val query: String)

    private val prefix = Regex(
        """(?is)^\\s*search\\s+(?:online|web|internet)(?:\\s+for)?(?:\\s+(.*))?\\s*$"""
    )

    fun parse(message: String): Request? {
        val match = prefix.matchEntire(message) ?: return null
        return Request(match.groupValues.getOrNull(1).orEmpty().trim())
    }

    /** Persist structured data so ChatScreen can render a distinct answer and clickable source cards. */
    fun formatResults(query: String, response: JSONObject): String {
        val results = response.optJSONArray("results") ?: JSONArray()
        val sources = JSONArray()
        for (index in 0 until minOf(results.length(), 5)) {
            val item = results.optJSONObject(index) ?: continue
            val url = item.optString("url").take(2048)
            if (!url.startsWith("https://")) continue
            val publisher = item.optString("publisher").ifBlank {
                runCatching { java.net.URI(url).host.removePrefix("www.") }.getOrDefault("Source")
            }
            sources.put(JSONObject()
                .put("title", item.optString("title").ifBlank { "Untitled result" }.take(180))
                .put("url", url)
                .put("publisher", publisher)
                .put("sourceDate", item.optString("sourceDate"))
                .put("sourceDateType", item.optString("sourceDateType")))
        }
        val answer = response.optString("answer").trim().ifBlank {
            "I found search results, but could not extract readable article text. Open a source below to read the original."
        }
        return MESSAGE_PREFIX + JSONObject()
            .put("query", query.take(200))
            .put("answer", answer)
            .put("sources", sources)
            .toString()
    }
}

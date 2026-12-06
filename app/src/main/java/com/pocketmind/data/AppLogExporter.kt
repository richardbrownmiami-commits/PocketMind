package com.pocketmind.data

import org.json.JSONArray
import org.json.JSONObject

/** Exports bounded diagnostics without names, raw question text, or raw query entities. */
class AppLogExporter {
    fun toJsonLines(rows: List<AppLogEntity>): String = rows
        .sortedBy { it.timestamp }
        .takeLast(5000)
        .joinToString("\n") { row ->
            val rawSpec = runCatching { JSONObject(row.querySpecsJson) }.getOrDefault(JSONObject())
            val safeSpec = JSONObject()
                .put("eventTypes", rawSpec.optJSONArray("eventTypes") ?: JSONArray())
                .put("aggregation", rawSpec.optString("aggregation"))
                .put("since", if (rawSpec.isNull("since")) JSONObject.NULL else rawSpec.optLong("since"))
                .put("until", if (rawSpec.isNull("until")) JSONObject.NULL else rawSpec.optLong("until"))
                .put("status", rawSpec.optString("status"))
                .put("groupBy", rawSpec.optString("groupBy"))
                .put("limit", rawSpec.optInt("limit", 20))
            JSONObject()
                .put("timestamp", row.timestamp)
                .put("questionHash", row.questionHash)
                .put("route", row.route)
                .put("confidence", row.confidence)
                .put("reasons", row.reasons.take(500))
                .put("querySpec", safeSpec)
                .put("sqlText", row.sqlText.take(4000))
                .put("argCount", row.argCount)
                .put("resultCount", row.resultCount)
                .put("answerSource", row.answerSource)
                .put("elapsedMs", row.elapsedMs)
                .put("errorPresent", row.error != null)
                .toString()
        }
}

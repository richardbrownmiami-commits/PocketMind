package com.pocketmind

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Per-chat carry-forward state. Persistence is deliberately bounded. */
data class ConversationState(
    var lastRoute: String? = null,
    val lastQuerySpecs: MutableList<String> = mutableListOf(),
    val lastResolvedEntities: MutableMap<String, String> = mutableMapOf(),
    val lastResultRowIds: MutableList<Long> = mutableListOf(),
    var lastResultSummary: String = "",
    var pendingClarification: String? = null,
    var turnsSinceData: Int = 0
) {
    fun rememberQuery(specJson: String, rowIds: List<Long>, summary: String) {
        lastQuerySpecs.add(specJson)
        while (lastQuerySpecs.size > 3) lastQuerySpecs.removeAt(0)
        lastResultRowIds.clear()
        lastResultRowIds.addAll(rowIds.take(50))
        lastResultSummary = summary.take(1000)
        turnsSinceData = 0
    }
}

class ConversationStateStore(private val preferences: SharedPreferences) {
    fun load(): ConversationState {
        val raw = preferences.getString(KEY, null) ?: return ConversationState()
        return runCatching {
            val j = JSONObject(raw)
            ConversationState(
                lastRoute = j.optString("route").takeIf { it.isNotBlank() },
                lastQuerySpecs = j.optJSONArray("specs").strings().takeLast(3).toMutableList(),
                lastResolvedEntities = j.optJSONObject("entities").stringMap(),
                lastResultRowIds = j.optJSONArray("rows").longs().take(50).toMutableList(),
                lastResultSummary = j.optString("summary").take(1000),
                pendingClarification = j.optString("clarification").takeIf { it.isNotBlank() },
                turnsSinceData = j.optInt("turns").coerceIn(0,5)
            )
        }.getOrDefault(ConversationState())
    }
    fun save(s: ConversationState) {
        val specs = JSONArray().also { a -> s.lastQuerySpecs.takeLast(3).forEach(a::put) }
        val rows = JSONArray().also { a -> s.lastResultRowIds.take(50).forEach(a::put) }
        val entities = JSONObject().also { o -> s.lastResolvedEntities.forEach { (k,v) -> o.put(k,v.take(100)) } }
        preferences.edit().putString(KEY, JSONObject().put("route",s.lastRoute).put("specs",specs)
            .put("entities",entities).put("rows",rows).put("summary",s.lastResultSummary.take(1000))
            .put("clarification",s.pendingClarification).put("turns",s.turnsSinceData.coerceIn(0,5)).toString()).apply()
    }
    private companion object { const val KEY = "question_pipeline_conversation_state_v1" }
}
private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
private fun JSONArray?.longs(): List<Long> = if (this == null) emptyList() else (0 until length()).map { optLong(it) }
private fun JSONObject?.stringMap(): MutableMap<String,String> = mutableMapOf<String,String>().also { m ->
    if (this != null) keys().forEach { k -> m[k] = optString(k).take(100) }
}
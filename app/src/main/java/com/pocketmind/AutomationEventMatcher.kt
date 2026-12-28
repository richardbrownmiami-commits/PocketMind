package com.pocketmind

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Short-lived event data for local rule evaluation. Raw event text is never written to automation history. */
internal data class AutomationMatchEvent(
    val source: String,
    val text: String = "",
    val senderName: String = "",
    val contactName: String = "",
    val number: String = "",
    val appName: String = "",
    val packageName: String = "",
    val callType: String = "",
    val timestamp: Long
)

internal object AutomationEventMatcher {
    private const val PREFS = "pocketmind_automations"
    private const val DEDUPE_PREFS = "pocketmind_automation_event_dedupe"
    private val lock = Any()

    internal fun matches(rule: JSONObject, event: AutomationMatchEvent): Boolean {
        if (!rule.optBoolean("enabled", false) || rule.optString("scheduleMode", "Daily") != "On match") return false
        if (event.source !in stringList(rule.optJSONArray("sources"))) return false
        if (event.source == "Calls") {
            val types = stringList(rule.optJSONArray("callTypes"))
            if (types.isNotEmpty() && event.callType !in types) return false
        } else {
            val keywords = stringList(rule.optJSONArray("keywords"))
            if (keywords.isNotEmpty()) {
                val text = event.text.lowercase()
                val found = keywords.map { text.contains(it.lowercase()) }
                if (rule.optBoolean("matchAll", false) && found.any { !it }) return false
                if (!rule.optBoolean("matchAll", false) && found.none { it }) return false
            }
            if (stringList(rule.optJSONArray("excludedWords")).any { event.text.contains(it, ignoreCase = true) }) return false
        }
        val sender = rule.optString("senderNameFilter").trim()
        if (sender.isNotEmpty() && !matchesText(sender, event.senderName, event.contactName)) return false
        val contact = rule.optString("contactFilter").trim()
        if (contact.isNotEmpty() && !matchesText(contact, event.contactName, event.senderName)) return false
        val number = rule.optString("senderFilter").trim()
        if (number.isNotEmpty() && !matchesNumber(number, event.number)) return false
        val app = rule.optString("appFilter").trim()
        if (app.isNotEmpty() && !matchesText(app, event.appName, event.packageName)) return false
        return true
    }

    fun process(context: Context, event: AutomationMatchEvent) = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val drafts = runCatching { JSONArray(prefs.getString("drafts", "[]")) }.getOrDefault(JSONArray())
        val history = runCatching { JSONArray(prefs.getString("history", "[]")) }.getOrDefault(JSONArray())
        val dedupePrefs = context.getSharedPreferences(DEDUPE_PREFS, Context.MODE_PRIVATE)
        val recent = runCatching { JSONArray(dedupePrefs.getString("recent", "[]")) }.getOrDefault(JSONArray())
        val known = (0 until recent.length()).map { recent.optString(it) }.toMutableSet()
        val newKeys = known.toMutableList()
        var historyChanged = false
        var draftsChanged = false

        for (index in 0 until drafts.length()) {
            val rule = drafts.optJSONObject(index) ?: continue
            if (!matches(rule, event)) continue
            val id = rule.optLong("id")
            val key = fingerprint(id, event)
            if (rule.optBoolean("ignoreDuplicates", true) && key in known) continue
            val maxRuns = rule.optInt("maxExecutions", 0)
            val completed = prefs.getInt("executions_$id", 0)
            if (maxRuns > 0 && completed >= maxRuns) {
                rule.put("enabled", false)
                draftsChanged = true
                continue
            }

            val notice = JSONObject(rule.toString()).put("action", actionSummary(rule, event))
            AutomationAlarmScheduler.notifyDue(context, notice)
            history.put(JSONObject().put("id", id).put("title", rule.optString("title"))
                .put("source", event.source).put("result", "Matched ${event.source} rule")
                .put("executedAt", event.timestamp).put("eventKey", key))
            historyChanged = true
            prefs.edit().putInt("executions_$id", completed + 1).apply()
            if (rule.optBoolean("ignoreDuplicates", true)) {
                known.add(key)
                newKeys.add(key)
            }
            if (rule.optBoolean("pauseAfterMatch", false) || (maxRuns > 0 && completed + 1 >= maxRuns)) {
                rule.put("enabled", false)
                draftsChanged = true
            }
        }

        if (historyChanged) {
            val trimmed = JSONArray()
            for (i in (history.length() - 50).coerceAtLeast(0) until history.length()) trimmed.put(history.getJSONObject(i))
            prefs.edit().putString("history", trimmed.toString()).apply()
        }
        if (draftsChanged) prefs.edit().putString("drafts", drafts.toString()).apply()
        if (newKeys.size != known.size || newKeys.size > 200) {
            val trimmed = JSONArray()
            newKeys.takeLast(200).forEach(trimmed::put)
            dedupePrefs.edit().putString("recent", trimmed.toString()).apply()
        }
    }

    private fun actionSummary(rule: JSONObject, event: AutomationMatchEvent): String {
        val title = rule.optString("taskTitle").ifBlank { rule.optString("title") }
        return when (rule.optString("category", "Alert")) {
            "Reminder" -> "Reminder matched: $title"
            "Task" -> "Task matched: $title"
            "Focus" -> "Focus session matched (${rule.optInt("focusDurationMinutes", 25)} minutes)"
            "Briefing" -> "Briefing rule matched: " + rule.optString("taskDescription").ifBlank { title }
            else -> rule.optString("taskDescription").ifBlank { "Alert matched from ${event.source}" }
        }
    }

    private fun fingerprint(id: Long, event: AutomationMatchEvent): String {
        val raw = listOf(id.toString(), event.source, event.timestamp.toString(), event.number,
            event.senderName, event.appName, event.packageName, event.callType, event.text).joinToString("|")
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun stringList(array: JSONArray?): List<String> =
        array?.let { (0 until it.length()).map { i -> it.optString(i).trim() }.filter(String::isNotEmpty) }.orEmpty()

    private fun matchesText(filter: String, vararg candidates: String): Boolean =
        candidates.any { it.contains(filter, ignoreCase = true) }

    private fun matchesNumber(filter: String, candidate: String): Boolean {
        val wanted = filter.filter(Char::isDigit)
        val actual = candidate.filter(Char::isDigit)
        return if (wanted.isNotEmpty()) actual.contains(wanted) else candidate.contains(filter, ignoreCase = true)
    }
}

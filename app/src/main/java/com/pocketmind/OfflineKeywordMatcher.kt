package com.pocketmind

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class OfflineMatchStatus { NO_MATCH, BLOCKED, CLARIFY, READY }

data class OfflineMatchResult(
    val status: OfflineMatchStatus,
    val score: Int,
    val meaningfulMatches: Int,
    val matchedGroups: Set<String> = emptySet(),
    val category: String? = null,
    val source: String? = null,
    val sender: String? = null,
    val duration: String? = null,
    val callStatus: String? = null,
    val clarification: String? = null
)

/**
 * Deterministic first gate for PocketMind's local-data requests.
 * A match selects a candidate only; it never executes SQL or an Android operation.
 */
class OfflineKeywordMatcher(indexJson: String) {
    private val index = JSONObject(indexJson)
    private val minimumMatches = index.optInt("minimum_meaningful_matches", 3)
    private val activationScore = index.optInt("activation_score", 80)
    private val pointsPerGroup = index.optInt("points_per_match", 30)

    fun match(rawText: String, previous: OfflineMatchResult? = null): OfflineMatchResult {
        if (rawText.isBlank() || rawText.length > 4000) return noMatch()
        val text = normalize(rawText)
        if (matchesAny(text, phrases("stop_phrases"))) {
            return OfflineMatchResult(OfflineMatchStatus.BLOCKED, 0, 0)
        }

        val activePrevious = previous?.takeIf {
            it.status == OfflineMatchStatus.CLARIFY && "ACTION" in it.matchedGroups
        }

        val groups = linkedSetOf<String>()
        val actionNow = matchesAny(text, phrases("action_phrases"))
        if (actionNow || activePrevious != null) groups += "ACTION"

        val categoryMatches = findCategories(text)
        val currentCategory = categoryMatches.singleOrNull()
        val sourceNow = findAlias(text, index.optJSONObject("source_aliases"))
        val senderNow = if (sourceNow == null) extractSender(text) else null
        val durationNow = findDuration(text)
        val statusNow = findAlias(text, index.optJSONObject("call_status_aliases"))

        val hasFollowUpValue = categoryMatches.isNotEmpty() || sourceNow != null ||
            senderNow != null || durationNow != null || statusNow != null
        if (activePrevious != null && !actionNow && !hasFollowUpValue) return noMatch()

        var category = currentCategory ?: activePrevious?.category
        val source = sourceNow ?: activePrevious?.source
        val sender = senderNow ?: activePrevious?.sender
        val duration = durationNow ?: activePrevious?.duration
        val callStatus = statusNow ?: activePrevious?.callStatus

        // If the user answers "WhatsApp" to a generic-message clarification, treat it as
        // an app notification source. SMS and the Notifications page can be named directly.
        if (category == "GENERIC_MESSAGES" && source != null) category = "NOTIFICATIONS"
        if (activePrevious?.category == "GENERIC_MESSAGES" && categoryMatches.isEmpty() && sourceNow != null) {
            category = "NOTIFICATIONS"
        }

        activePrevious?.matchedGroups?.let(groups::addAll)
        if (categoryMatches.isNotEmpty()) groups += "DATA_TYPE"
        if (sourceNow != null) groups += "SOURCE"
        if (senderNow != null) groups += "SENDER"
        if (duration != null && category != null) groups += "DURATION"
        if (callStatus != null && category == "CALLS") groups += "CALL_STATUS"

        val score = (groups.size * pointsPerGroup).coerceAtMost(100)
        val resultBase = OfflineMatchResult(
            status = OfflineMatchStatus.NO_MATCH,
            score = score,
            meaningfulMatches = groups.size,
            matchedGroups = groups,
            category = category,
            source = source,
            sender = sender,
            duration = duration,
            callStatus = callStatus
        )

        if ("ACTION" !in groups) return resultBase
        if (categoryMatches.size > 1) {
            return clarify(resultBase, "multiple_categories")
        }
        if (category == "GENERIC_MESSAGES") return clarify(resultBase, "message_source")
        if (category == null) return resultBase

        val hasMinimum = groups.size >= minimumMatches
        val hasScore = score >= activationScore
        if (!hasMinimum || !hasScore) {
            val question = if (category == "CALLS") "call_type_and_duration" else "duration"
            return clarify(resultBase, question)
        }

        val missingQuestion = when (category) {
            "CALLS" -> when {
                callStatus == null -> "call_type"
                duration == null -> "duration"
                else -> null
            }
            "NOTIFICATIONS", "SMS" -> if (duration == null) "duration" else null
            "REMINDERS", "ALARMS", "TASKS", "CONTACTS" -> null
            else -> "message_source"
        }
        if (missingQuestion != null) return clarify(resultBase, missingQuestion)
        return resultBase.copy(status = OfflineMatchStatus.READY)
    }

    private fun findCategories(text: String): List<String> {
        val result = mutableListOf<String>()
        val types = index.optJSONObject("data_types") ?: return result
        val keys = types.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (matchesAny(text, stringList(types.optJSONArray(key)))) result += key
        }
        return result
    }

    private fun findDuration(text: String): String? {
        phrases("duration_phrases").sortedByDescending { it.length }
            .firstOrNull { containsPhrase(text, it) }?.let { return it }
        val relative = Regex("\\b(?:(last|past|in|for|within)\\s+)?(\\d{1,5})\\s+(minutes?|mins?|hours?|hrs?|days?|weeks?)\\b")
            .find(text) ?: return null
        val prefix = relative.groupValues[1]
        val amount = relative.groupValues[2]
        val unit = relative.groupValues[3]
        return if (prefix.isBlank() || prefix in setOf("in", "for", "within")) "last $amount $unit"
        else "$prefix $amount $unit"
    }

    private fun extractSender(text: String): String? {
        val explicit = Regex("\\b(?:from|by|sender)\\s+([\\p{L}][\\p{L}\\p{N}'_-]*(?:\\s+[\\p{L}][\\p{L}\\p{N}'_-]*){0,2})\\b")
            .find(text)?.groupValues?.getOrNull(1)
        if (!explicit.isNullOrBlank() && explicit !in setOf("me", "my", "the", "another", "this", "last", "past") &&
            !explicit.startsWith("last ") && !explicit.startsWith("past ") &&
            !explicit.startsWith("in ") && !explicit.startsWith("for ") && !explicit.startsWith("within ")) return explicit

        val messageIndex = text.indexOf(" messages")
        if (messageIndex < 0) return null
        val prefix = text.substring(0, messageIndex).trim()
        val actionPhrase = phrases("action_phrases").sortedByDescending { it.length }
            .firstOrNull { prefix.startsWith("$it ") } ?: return null
        val candidate = prefix.removePrefix(actionPhrase).trim()
        if (candidate.isBlank() || candidate in setOf("my", "me", "all", "the", "our")) return null
        if (candidate.split(' ').size > 3) return null
        return candidate
    }

    private fun findAlias(text: String, aliases: JSONObject?): String? {
        if (aliases == null) return null
        val keys = aliases.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (matchesAny(text, stringList(aliases.optJSONArray(key)))) return key
        }
        return null
    }

    private fun clarify(base: OfflineMatchResult, key: String): OfflineMatchResult =
        base.copy(status = OfflineMatchStatus.CLARIFY,
            clarification = index.optJSONObject("clarifications")?.optString(key))

    private fun phrases(key: String): List<String> = stringList(index.optJSONArray(key))

    private fun stringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
    }

    private fun matchesAny(text: String, values: List<String>): Boolean =
        values.any { containsPhrase(text, normalize(it)) }

    private fun containsPhrase(text: String, phrase: String): Boolean {
        if (phrase.isBlank()) return false
        return Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])")
            .containsMatchIn(text)
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace('’', '\'')
        .replace(Regex("[^\\p{L}\\p{N}' ]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun noMatch() = OfflineMatchResult(OfflineMatchStatus.NO_MATCH, 0, 0)
}

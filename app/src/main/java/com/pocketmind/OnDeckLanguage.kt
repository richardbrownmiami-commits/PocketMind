package com.pocketmind

/**
 * Deterministic command recognizer for schedule lookup and deletion.
 * Listing is intentionally triggered only by the phrase "on deck".
 */
object OnDeckLanguage {
    private val onDeckPattern = Regex("(?i)\\bon\\s+deck\\b")

    fun isOnDeckRequest(text: String): Boolean =
        text.length <= 4000 && onDeckPattern.containsMatchIn(text)

    fun isDeleteRequest(text: String): Boolean {
        if (text.length > 4000) return false
        val normalized = text.trim().lowercase()
        val startsWithDeleteVerb =
            Regex("^(?:please\\s+)?(?:delete|remove|cancel|erase)\\b").containsMatchIn(normalized)
        val namesScheduleItem = Regex("\\b(?:alarms?|reminders?|timers?)\\b").containsMatchIn(normalized)
        return startsWithDeleteVerb && namesScheduleItem
    }
}

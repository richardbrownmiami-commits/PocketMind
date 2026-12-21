package com.pocketmind

/**
 * Small deterministic command recognizer for the schedule deck.
 * Listing is deliberately gated by the exact phrase "on deck"; it is not a
 * generic synonym matcher for every question about the future.
 */
object OnDeckLanguage {
    private val onDeckPattern = Regex("(?i)\\bon\\s+deck\\b")

    fun isOnDeckRequest(text: String): Boolean =
        text.length <= 4000 && onDeckPattern.containsMatchIn(text)

    fun isDeleteRequest(text: String): Boolean {
        if (text.length > 4000) return false
        val normalized = text.trim().lowercase()
        val startsWithDeleteVerb = Regex("^(?:please\\s+)?(?:delete|remove|cancel|erase)\\b").containsMatchIn(normalized)
        val namesScheduleItem = Regex("\\b(?:alarms?|reminders?|timers?)\\b").containsMatchIn(normalized)
        return startsWithDeleteVerb && namesScheduleItem
    }
}

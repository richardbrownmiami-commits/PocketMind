package com.pocketmind

import com.pocketmind.data.LearningExampleEntity
import com.pocketmind.data.PocketMindDao
import java.util.Locale

/**
 * Tiny, deterministic on-device intent generalizer.
 *
 * It stores only a fixed vocabulary of intent words, never the original utterance,
 * contact names, phone numbers, message text, or notification content.
 * Predictions can only select one of the existing read-only local query types.
 */
class PocketMindLearning(private val dao: PocketMindDao) {
    suspend fun learn(text: String, intent: LocalIntentKind) {
        if (intent !in READ_ONLY_INTENTS) return
        val tokens = safeTokens(text)
        if (tokens.isEmpty()) return
        dao.insertLearningExample(
            LearningExampleEntity(tokens = tokens.sorted().joinToString(","), intent = intent.name)
        )
        dao.trimLearningExamples()
    }

    suspend fun predict(text: String): LocalIntent? {
        val input = safeTokens(text)
        if (input.isEmpty()) return null
        val examples = dao.recentLearningExamples()
        if (examples.isEmpty()) return null

        val bestByIntent = mutableMapOf<LocalIntentKind, Double>()
        for (example in examples) {
            val kind = runCatching { LocalIntentKind.valueOf(example.intent) }.getOrNull() ?: continue
            if (kind !in READ_ONLY_INTENTS) continue
            val learned = example.tokens.split(',').filter { it in VOCABULARY }.toSet()
            if (learned.isEmpty()) continue
            val overlap = input.intersect(learned).size.toDouble()
            val score = overlap / minOf(input.size, learned.size).coerceAtLeast(1)
            val previous = bestByIntent[kind] ?: 0.0
            if (score > previous) bestByIntent[kind] = score
        }
        val ranked = bestByIntent.entries.sortedByDescending { it.value }
        val winner = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)?.value ?: 0.0
        // Conservative threshold and margin prevent weak/ambiguous matches from hijacking chat.
        if (winner.value < 0.67 || winner.value - runnerUp < 0.15) return null

        return when (winner.key) {
            LocalIntentKind.CALLS -> LocalIntent(LocalIntentKind.CALLS)
            LocalIntentKind.SMS -> LocalIntent(LocalIntentKind.SMS)
            LocalIntentKind.NOTIFICATIONS -> LocalIntent(LocalIntentKind.NOTIFICATIONS)
            LocalIntentKind.INBOX_SUMMARY -> LocalIntent(LocalIntentKind.INBOX_SUMMARY)
            else -> null
        }
    }

    private fun safeTokens(text: String): Set<String> =
        Regex("[a-z]{2,20}").findAll(text.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it in VOCABULARY }
            .toSet()

    companion object {
        private val READ_ONLY_INTENTS = setOf(
            LocalIntentKind.CALLS, LocalIntentKind.SMS,
            LocalIntentKind.NOTIFICATIONS, LocalIntentKind.INBOX_SUMMARY
        )
        // A deliberately small vocabulary prevents personal names and message content being stored.
        private val VOCABULARY = setOf(
            "show", "list", "find", "get", "read", "check", "latest", "recent", "last",
            "count", "many", "number", "who", "what", "any", "my", "me", "inbox",
            "call", "calls", "called", "calling", "rang", "ring", "missed", "incoming",
            "received", "outgoing", "rejected", "blocked", "sms", "text", "texts",
            "message", "messages", "messaged", "texted", "unread", "notification",
            "notifications", "alerts", "alert", "today", "yesterday", "morning",
            "evening", "afternoon", "week", "month", "summary", "activity"
        )
    }
}

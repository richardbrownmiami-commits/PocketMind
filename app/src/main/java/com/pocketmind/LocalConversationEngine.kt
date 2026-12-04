package com.pocketmind

import org.json.JSONObject
import java.time.Clock
import java.util.Locale

enum class LocalIntentKind { CALLS, SMS, NOTIFICATIONS, INBOX_SUMMARY, CALCULATION }

data class LocalIntent(
    val kind: LocalIntentKind,
    val datePhrase: String? = null,
    val contact: String? = null,
    val callType: Int? = null,
    val expression: String? = null
)

data class LocalEngineResult(
    val handled: Boolean,
    val response: String? = null,
    val nextContext: LocalIntent? = null
)

/**
 * Conservative, deterministic local request classifier.
 *
 * Topic mentions and personal statements are deliberately not enough to trigger device-data access.
 * Only recognizable retrieval questions/commands are routed locally.
 */
class LocalConversationGate {
    private val conversationalOpeners = listOf(
        "i wonder ", "i was wondering ", "i'm worried ", "im worried ",
        "i think ", "i feel ", "i got ", "i received ", "i missed ",
        "i hate ", "i love ", "i wish ", "i hope ", "i remember ",
        "i heard ", "i saw ", "why do people ", "tell me about ",
        "talk about ", "just saying "
    )

    fun classify(text: String, previous: LocalIntent? = null): LocalIntent? {
        if (text.isBlank() || text.length > 4000) return null
        val normalized = text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()
        if (conversationalOpeners.any { normalized.startsWith(it) }) return null

        val followUp = Regex("^(?:and |what about |how about |since )?(today|yesterday|this morning|yesterday evening|last night|last week)\\??$")
            .matchEntire(normalized)
        if (previous != null && followUp != null) {
            return previous.copy(datePhrase = followUp.groupValues[1])
        }

        parseCalculation(normalized)?.let { return LocalIntent(LocalIntentKind.CALCULATION, expression = it) }

        val date = listOf(
            "yesterday evening", "this morning", "last night", "last week",
            "after lunch", "yesterday", "today", "tonight"
        ).firstOrNull { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(normalized) }

        val callRequest = listOf(
            Regex("\\bwho\\s+(?:called|rang)\\b"),
            Regex("\\b(?:did|has|have)\\s+(?:anyone|[a-z][a-z'-]{1,30})\\s+(?:try\\s+to\\s+)?(?:call|ring)\\b"),
            Regex("\\b(?:any|show|check|list|find|read|count|how many)\\b.{0,45}\\b(?:missed calls?|call log|call history|recent calls?)\\b"),
            Regex("\\bhow many calls?\\b.{0,35}\\b(?:missed|did i miss)\\b"),
            Regex("\\bmissed calls?\\b.*\\?$")
        ).any { it.containsMatchIn(normalized) }
        if (callRequest) {
            val missed = Regex("\\bmissed calls?\\b|\\bdid i miss\\b|\\bdidn't answer\\b|\\bdid not answer\\b").containsMatchIn(normalized)
            val contact = Regex("\\b(?:did|has|have)\\s+([a-z][a-z'-]{1,30})\\s+(?:try\\s+to\\s+)?(?:call|ring)\\b")
                .find(normalized)?.groupValues?.get(1)
                ?: Regex("\\bfrom\\s+([a-z][a-z'-]{1,30})\\b").find(normalized)?.groupValues?.get(1)
            return LocalIntent(
                LocalIntentKind.CALLS, date, contact,
                if (missed) android.provider.CallLog.Calls.MISSED_TYPE else null
            )
        }

        val smsRequest = listOf(
            Regex("\\b(?:read|show|check|find|list|open)\\b.{0,40}\\b(?:sms|texts?|text messages?)\\b"),
            Regex("\\b(?:latest|recent)\\s+(?:sms|texts?|text messages?)\\b"),
            Regex("\\bwho\\s+(?:texted|messaged)\\b"),
            Regex("\\bwhat\\s+(?:sms|text messages?)\\b.{0,35}\\b(?:today|yesterday|received)\\b")
        ).any { it.containsMatchIn(normalized) }
        if (smsRequest) {
            val sender = Regex("\\bfrom\\s+([a-z][a-z'-]{1,30})\\b").find(normalized)?.groupValues?.get(1)
            return LocalIntent(LocalIntentKind.SMS, date, sender)
        }

        val notificationRequest = listOf(
            Regex("\\bwhat notifications?\\b.{0,45}\\b(?:did i get|have i got|received|today|yesterday)\\b"),
            Regex("\\b(?:show|check|read|list|find)\\b.{0,40}\\bnotifications?\\b"),
            Regex("\\b(?:latest|recent) notifications?\\b")
        ).any { it.containsMatchIn(normalized) }
        if (notificationRequest) {
            return LocalIntent(LocalIntentKind.NOTIFICATIONS, date)
        }

        val summaryRequest = Regex("\\b(?:summari[sz]e|summary|overview)\\b.{0,35}\\b(?:inbox|messages|calls|notifications)\\b")
            .containsMatchIn(normalized) ||
            Regex("\\bhow many\\b.{0,45}\\b(?:notifications|sms|texts|calls)\\b").containsMatchIn(normalized)
        if (summaryRequest) return LocalIntent(LocalIntentKind.INBOX_SUMMARY, date)

        return null
    }

    private fun parseCalculation(text: String): String? {
        val prefix = Regex("^(?:what is|what's|whats|calculate|compute|work out|how much is)\\s+")
        var expression = prefix.replaceFirst(text.removeSuffix("?").trim(), "")
        expression = expression
            .replace(Regex("\\bpercent(?:age)?\\b"), "%")
            .replace(Regex("\\bplus\\b"), "+")
            .replace(Regex("\\bminus\\b"), "-")
            .replace(Regex("\\b(?:times|multiplied by)\\b"), "*")
            .replace(Regex("\\b(?:divided by)\\b"), "/")
            .trim()
        if (!Regex("^[0-9\\s().+*/×÷%^%-]+(?:of[0-9\\s().+*/×÷%^%-]+)?$", RegexOption.IGNORE_CASE).matches(expression)) return null
        if (Regex("\\d").findAll(expression).count() < 2) return null
        if (!Regex("[+*/×÷%^%-]|\\bof\\b").containsMatchIn(expression)) return null
        return expression.takeIf { it.length <= 256 }
    }
}

/** Local-first response engine. Unsupported or ambiguous messages return to the normal chat path. */
class LocalAnswerEngine(
    private val registry: ToolRegistry,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val gate: LocalConversationGate = LocalConversationGate()
) {
    suspend fun answer(text: String, previous: LocalIntent? = null): LocalEngineResult {
        val intent = gate.classify(text, previous) ?: return LocalEngineResult(handled = false)
        return try {
            val response = when (intent.kind) {
                LocalIntentKind.CALCULATION -> "The answer is ${Calculator.evaluate(intent.expression!!)}."
                LocalIntentKind.CALLS -> answerCalls(intent)
                LocalIntentKind.SMS -> answerSms(intent)
                LocalIntentKind.NOTIFICATIONS -> answerNotifications(intent)
                LocalIntentKind.INBOX_SUMMARY -> answerSummary()
            }
            LocalEngineResult(true, response, intent.takeIf { it.kind != LocalIntentKind.CALCULATION })
        } catch (_: Exception) {
            LocalEngineResult(true, "I couldn't complete that local lookup. Please try asking in a different way.")
        }
    }

    private suspend fun answerCalls(intent: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        intent.callType?.let { args.put("type", it) }
        intent.contact?.let { args.put("contact", it) }
        addDateRange(args, intent.datePhrase)
        val data = toolData("recent_calls", args)
        val rows = data.optJSONArray("items")
        val count = rows?.length() ?: 0
        val dateLabel = intent.datePhrase?.let { " $it" }.orEmpty()
        val typeLabel = if (intent.callType == android.provider.CallLog.Calls.MISSED_TYPE) "missed call" else "call"
        if (count == 0) return emptyLookup(data, "I couldn't find any $typeLabel records$dateLabel in PocketMind's captured call history.")
        val names = (0 until count).map { rows!!.getJSONObject(it).optString("contact", "Unknown caller") }
        val people = names.take(4).joinToString(", ")
        val suffix = if (count > 4) " and ${count - 4} more" else ""
        return "You have ${count} $typeLabel${if (count == 1) "" else "s"}$dateLabel: $people$suffix."
    }

    private suspend fun answerSms(intent: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        intent.contact?.let { args.put("sender", it) }
        addDateRange(args, intent.datePhrase)
        val data = toolData("recent_sms", args)
        val rows = data.optJSONArray("items")
        val count = rows?.length() ?: 0
        if (count == 0) return emptyLookup(data, "I couldn't find any captured text messages.")
        val latest = rows!!.getJSONObject(0)
        val sender = latest.optString("sender", "Unknown sender")
        val body = latest.optString("body").take(240)
        return if (count == 1) "Your latest text is from $sender: “$body”"
        else "I found $count text messages. The latest is from $sender: “$body”"
    }

    private suspend fun answerNotifications(intent: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        addDateRange(args, intent.datePhrase)
        val data = toolData("recent_notifications", args)
        val rows = data.optJSONArray("items")
        val count = rows?.length() ?: 0
        if (count == 0) return emptyLookup(data, "I couldn't find any captured notifications.")
        val latest = rows!!.getJSONObject(0)
        return "You received $count notification${if (count == 1) "" else "s"}${intent.datePhrase?.let { " $it" }.orEmpty()}. Latest: ${latest.optString("app", "App")} — ${latest.optString("title", "Notification")}."
    }

    private suspend fun answerSummary(): String {
        val data = toolData("inbox_summary", JSONObject())
        return "Your PocketMind Inbox has ${data.optInt("calls")} calls, ${data.optInt("sms")} text messages, and ${data.optInt("notifications")} notifications. ${data.optInt("unread_notifications")} notifications are unread."
    }

    private suspend fun toolData(name: String, args: JSONObject): JSONObject {
        val result = registry.execute(name, args)
        check(result.succeeded) { "Local tool failed" }
        return JSONObject(result.json).getJSONObject("data")
    }

    private fun addDateRange(args: JSONObject, phrase: String?) {
        if (phrase == null) return
        val range = LocalTimeParser.parse(phrase, clock)
        args.put("since", range.startMillis).put("until", range.endMillis)
    }

    private fun emptyLookup(data: JSONObject, fallback: String): String {
        val fix = data.optString("fix")
        return if (fix.isNotBlank()) "$fallback $fix" else fallback
    }
}

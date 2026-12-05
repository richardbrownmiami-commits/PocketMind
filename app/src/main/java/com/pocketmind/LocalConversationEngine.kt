package com.pocketmind

import org.json.JSONObject
import java.time.Clock
import java.util.Locale

enum class LocalIntentKind { CALLS, SMS, NOTIFICATIONS, INBOX_SUMMARY, CALCULATION }
enum class LocalQueryAction { LIST, COUNT, LATEST, SEARCH }

data class LocalIntent(
    val kind: LocalIntentKind,
    val datePhrase: String? = null,
    val contact: String? = null,
    val callType: Int? = null,
    val expression: String? = null,
    val source: String? = null,
    val action: LocalQueryAction = LocalQueryAction.LIST
)

data class LocalEngineResult(
    val handled: Boolean,
    val response: String? = null,
    val nextContext: LocalIntent? = null
)

/**
 * The only conversation-vs-device-data routing layer.
 *
 * It first recognizes a stored-data entity (calls, SMS, notifications, Inbox), then extracts
 * query intent and available slots (person/sender, app/source, time, call type). It does not
 * recognize complete question phrases and never creates SQL from user text.
 */
class LocalQuestionParser {
    private val datePhrases = listOf(
        "yesterday evening", "yesterday morning", "this morning", "this afternoon",
        "last night", "last week", "this week", "last month", "this month",
        "yesterday", "today", "tonight"
    )

    fun parse(text: String, previous: LocalIntent? = null): LocalIntent? {
        if (text.isBlank() || text.length > 4000) return null
        val normalized = text.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(Regex("[\\t\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        parseCalculation(normalized)?.let {
            return LocalIntent(LocalIntentKind.CALCULATION, expression = it)
        }

        val followUp = Regex("^(?:and |what about |how about |since )?(today|yesterday|this morning|yesterday evening|last night|last week|this week)\\??$")
            .matchEntire(normalized)
        if (previous != null && previous.kind != LocalIntentKind.CALCULATION && followUp != null) {
            return previous.copy(datePhrase = followUp.groupValues[1])
        }

        val kind = when {
            Regex("\\b(?:calls?|called|calling|rang|ring|call log|call history)\\b").containsMatchIn(normalized) -> LocalIntentKind.CALLS
            Regex("\\b(?:sms|texts?|text messages?|messaged|messaged me|texted)\\b").containsMatchIn(normalized) -> LocalIntentKind.SMS
            Regex("\\b(?:notifications?|alerts?)\\b").containsMatchIn(normalized) -> LocalIntentKind.NOTIFICATIONS
            Regex("\\b(?:inbox|messages and calls)\\b").containsMatchIn(normalized) -> LocalIntentKind.INBOX_SUMMARY
            else -> return null
        }

        // Conceptual questions and ordinary statements stay in chat. A stored-data entity alone
        // is never enough: require a retrieval/count question or an explicit retrieval command.
        val whyOrConceptual = Regex("^(?:why|how do|how does|what is a |what are )\\b").containsMatchIn(normalized)
        if (whyOrConceptual) return null
        val explicitAction = Regex("\\b(?:show|check|list|find|read|open|get|fetch|display|retrieve|search|count|summari[sz]e|overview)\\b")
            .containsMatchIn(normalized)
        val howToOrAdvice = Regex("^(?:how do i|how can i|where can i|where do i|what should i|who should i|when should i)\\b")
            .containsMatchIn(normalized)
        if (howToOrAdvice) return null
        val eventQuestion = Regex("\\b(?:called|call|rang|texted|messaged|sent|received|got|missed|notifications?|alerts?|calls?|texts?|sms|text messages?)\\b")
            .containsMatchIn(normalized)
        val questionIntent = Regex("^(?:did|does|do|has|have|any|is there|are there|how many)\\b")
            .containsMatchIn(normalized) ||
            (Regex("^(?:who|what|which|when|where)\\b").containsMatchIn(normalized) && eventQuestion)
        val latestIntent = Regex("\\b(?:latest|recent|last)\\b").containsMatchIn(normalized) &&
            Regex("\\b(?:my|me|i|mine)\\b").containsMatchIn(normalized)
        if (!explicitAction && !questionIntent && !latestIntent) return null
        if (kind == LocalIntentKind.INBOX_SUMMARY && !explicitAction &&
            !Regex("\\b(?:how many|what is|what's|overview|summary|any|do i have|is there|are there)\\b").containsMatchIn(normalized)) return null

        val date = datePhrases.firstOrNull {
            Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(normalized)
        }
        val missed = Regex("\\bmissed\\b|\\bdidn't answer\\b|\\bdid not answer\\b").containsMatchIn(normalized)
        val contact = extractPerson(normalized, kind)
        val source = if (kind == LocalIntentKind.NOTIFICATIONS) extractSource(normalized) else null
        val action = when {
            Regex("\\b(?:how many|count|number of)\\b").containsMatchIn(normalized) -> LocalQueryAction.COUNT
            Regex("\\b(?:latest|newest|most recent)\\b").containsMatchIn(normalized) -> LocalQueryAction.LATEST
            Regex("\\b(?:search|find)\\b").containsMatchIn(normalized) -> LocalQueryAction.SEARCH
            else -> LocalQueryAction.LIST
        }

        return LocalIntent(
            kind = kind,
            datePhrase = date,
            contact = contact,
            callType = if (kind == LocalIntentKind.CALLS && missed) android.provider.CallLog.Calls.MISSED_TYPE else null,
            source = source,
            action = action
        )
    }

    private fun extractPerson(text: String, kind: LocalIntentKind): String? {
        if (kind == LocalIntentKind.NOTIFICATIONS || kind == LocalIntentKind.INBOX_SUMMARY) return null
        val patterns = listOf(
            Regex("\\bfrom\\s+([a-z][a-z0-9_' -]{1,35}?)(?=\\s+(?:today|yesterday|this|last|on|at|in)\\b|[?.!,]|$)"),
            Regex("\\b(?:did|does|has|have)\\s+([a-z][a-z'-]{1,25})\\s+(?:try to )?(?:call|ring|text|message)\\b")
        )
        return patterns.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it !in setOf("me", "i", "my", "anyone", "someone") }
        }
    }

    private fun extractSource(text: String): String? {
        val match = Regex("\\b(?:from|on|via)\\s+([a-z][a-z0-9 ._-]{1,35}?)(?=\\s+(?:today|yesterday|this|last|with|and)\\b|[?.!,]|$)")
            .find(text) ?: return null
        return match.groupValues[1].trim().takeIf { it !in setOf("me", "my phone", "my device") }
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

/** Executes only typed, whitelisted Room-backed queries and formats their local results. */
class LocalAnswerEngine(
    private val registry: ToolRegistry,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val parser: LocalQuestionParser = LocalQuestionParser()
) {
    suspend fun answer(text: String, previous: LocalIntent? = null): LocalEngineResult {
        val query = parser.parse(text, previous) ?: return LocalEngineResult(handled = false)
        return try {
            val response = when (query.kind) {
                LocalIntentKind.CALCULATION -> "The answer is ${Calculator.evaluate(query.expression!!)}."
                LocalIntentKind.CALLS -> answerCalls(query)
                LocalIntentKind.SMS -> answerSms(query)
                LocalIntentKind.NOTIFICATIONS -> answerNotifications(query)
                LocalIntentKind.INBOX_SUMMARY -> answerSummary()
            }
            LocalEngineResult(true, response, query.takeIf { it.kind != LocalIntentKind.CALCULATION })
        } catch (_: Exception) {
            LocalEngineResult(true, "I couldn't complete that local lookup. Please try asking in a different way.")
        }
    }

    private suspend fun answerCalls(query: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        query.callType?.let { args.put("type", it) }
        query.contact?.let { args.put("contact", it) }
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_calls", args)
        val rows = data.optJSONArray("items")
        val count = rows?.length() ?: 0
        val dateLabel = query.datePhrase?.let { " $it" }.orEmpty()
        val typeLabel = if (query.callType == android.provider.CallLog.Calls.MISSED_TYPE) "missed call" else "call"
        if (count == 0) return emptyLookup(data, "I couldn't find any $typeLabel records$dateLabel in PocketMind's captured call history.")
        val names = (0 until count).map { rows!!.getJSONObject(it).optString("contact", "Unknown caller") }
        val people = names.take(4).joinToString(", ")
        val suffix = if (count > 4) " and ${count - 4} more" else ""
        return "You have ${count} $typeLabel${if (count == 1) "" else "s"}$dateLabel: $people$suffix."
    }

    private suspend fun answerSms(query: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        query.contact?.let { args.put("sender", it) }
        addDateRange(args, query.datePhrase)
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

    private suspend fun answerNotifications(query: LocalIntent): String {
        val args = JSONObject().put("limit", 20)
        query.source?.let { args.put("app", it) }
        addDateRange(args, query.datePhrase)
        val data = toolData("recent_notifications", args)
        val rows = data.optJSONArray("items")
        val count = rows?.length() ?: 0
        if (count == 0) return emptyLookup(data, "I couldn't find any captured notifications.")
        val latest = rows!!.getJSONObject(0)
        return "You received $count notification${if (count == 1) "" else "s"}${query.datePhrase?.let { " $it" }.orEmpty()}. Latest: ${latest.optString("app", "App")} — ${latest.optString("title", "Notification")}."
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

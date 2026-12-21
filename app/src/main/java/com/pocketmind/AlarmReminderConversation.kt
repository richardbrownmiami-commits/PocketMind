package com.pocketmind

import java.time.Clock
import java.util.Locale

enum class ScheduledActionKind { ALARM, REMINDER }

fun taskEmojiFor(description: String): String {
    val task = description.lowercase(Locale.ROOT)
    return when {
        Regex("\\b(?:bath|shower)\\b").containsMatchIn(task) -> "🛁"
        Regex("\\b(?:medicine|medication|pill|pills|tablet|tablets)\\b").containsMatchIn(task) -> "💊"
        Regex("\\b(?:bill|payment|pay)\\b").containsMatchIn(task) -> "💳"
        Regex("\\b(?:call|phone)\\b").containsMatchIn(task) -> "📞"
        Regex("\\b(?:meeting|appointment)\\b").containsMatchIn(task) -> "📅"
        Regex("\\b(?:grocery|groceries|shopping|shop)\\b").containsMatchIn(task) -> "🛒"
        Regex("\\b(?:workout|exercise|gym|training)\\b").containsMatchIn(task) -> "🏋️"
        Regex("\\b(?:water|drink|hydrate)\\b").containsMatchIn(task) -> "💧"
        Regex("\\b(?:eat|food|breakfast|lunch|dinner|meal)\\b").containsMatchIn(task) -> "🍽️"
        Regex("\\b(?:clean|cleaning|vacuum|laundry)\\b").containsMatchIn(task) -> "🧹"
        Regex("\\b(?:study|read|book|homework)\\b").containsMatchIn(task) -> "📚"
        Regex("\\b(?:email|report|document|submit)\\b").containsMatchIn(task) -> "📝"
        Regex("\\b(?:sleep|bed|nap)\\b").containsMatchIn(task) -> "😴"
        Regex("\\b(?:wake|wakeup|alarm)\\b").containsMatchIn(task) -> "⏰"
        else -> "📌"
    }
}

data class ScheduledActionDraft(
    val kind: ScheduledActionKind,
    val task: String,
    val whenText: String,
    val notes: String = ""
)

sealed class AlarmReminderFlowResult {
    data class Reply(val message: String) : AlarmReminderFlowResult()
    data class Save(val draft: ScheduledActionDraft) : AlarmReminderFlowResult()
    data object Cancelled : AlarmReminderFlowResult()
}

/** Deterministic, offline command-and-slot flow for local alarms and reminders. */
class AlarmReminderConversation(
    private val clock: Clock = Clock.systemDefaultZone()
) {
    private enum class Phase { TASK, TIME, CONFIRM }
    private data class Pending(
        val kind: ScheduledActionKind,
        var task: String = "",
        var whenText: String = "",
        var datePhrase: String = "",
        var notes: String = "",
        var phase: Phase = Phase.TASK
    )

    private var pending: Pending? = null
    val hasPending: Boolean get() = pending != null

    private val commandPattern = Regex("(?i)^(set\\s+alarm|set\\s+alaram|set\\s+reminder|remind\\s+me)\\b")
    private val timePattern = Regex(
        "(?i)\\bin\\s+\\d{1,6}\\s+(?:minutes?|hours?)\\b|\\b(?:(?:today|tomorrow|tonight)\\s+)?(?:at\\s+)?(?:\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)|(?:[01]?\\d|2[0-3]):[0-5]\\d)\\b"
    )
    private val isoDateTimePattern = Regex("(?i)\\b\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?\\b")
    private val datePattern = Regex(
        "(?i)\\b(?:day\\s+after\\s+tomorrow|next\\s+week|next\\s+month|today|tomorrow|tonight|(?:this|next)\\s+(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|(?:on\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)|(?:january|february|march|april|may|june|july|august|september|october|november|december)\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+\\d{4})?|\\d{1,2}(?:st|nd|rd|th)?\\s+(?:of\\s+)?(?:january|february|march|april|may|june|july|august|september|october|november|december)(?:,?\\s+\\d{4})?|\\d{1,2}[/-]\\d{1,2}(?:[/-]\\d{2,4})?)\\b"
    )
    private val cancellationPattern = Regex(
        "(?i)^(?:cancel|cancel it|stop|stop this|never mind|nevermind|forget it|don't|do not|abort)$"
    )

    /** Null means ordinary chat: the normal local-chat/provider pipeline should continue. */
    fun begin(message: String): AlarmReminderFlowResult? {
        if (pending != null) return null
        val normalized = message.trim().replace(Regex("\\s+"), " ")
        val command = commandPattern.find(normalized) ?: return null
        val kind = if (command.value.lowercase(Locale.ROOT).contains("alarm") ||
            command.value.lowercase(Locale.ROOT).contains("alaram")) {
            ScheduledActionKind.ALARM
        } else ScheduledActionKind.REMINDER
        val remainder = normalized.substring(command.range.last + 1).trim()
        val slots = extractSlots(remainder)
        // A bare command with no task, date, or time is not a scheduling request.
        if (slots.task.isBlank() && slots.time.isBlank() && slots.date.isBlank()) return null
        pending = Pending(kind, slots.task, slots.time, slots.date, slots.notes)
        return advance()
    }

    fun respond(message: String): AlarmReminderFlowResult? {
        val current = pending ?: return null
        val answer = message.trim()

        // Cancellation is available at every stage, not only at final confirmation.
        if (cancellationPattern.matches(answer)) {
            pending = null
            return AlarmReminderFlowResult.Cancelled
        }

        when (current.phase) {
            Phase.TASK -> {
                val task = parseTask(answer)
                if (task.first.isBlank()) return AlarmReminderFlowResult.Reply("What should I call this ${current.kind.name.lowercase()}?")
                current.task = task.first
                if (task.second.isNotBlank()) current.notes = task.second
            }
            Phase.TIME -> {
                val dateOnly = extractDateOnly(answer)
                if (dateOnly.isNotBlank()) {
                    current.datePhrase = dateOnly
                    return AlarmReminderFlowResult.Reply(
                        "What time ${dateOnly} should I set the ${current.kind.name.lowercase()} for? Please give a future time, such as 8 AM."
                    )
                }

                val parsed = extractTime(answer)
                val candidate = when {
                    parsed.isBlank() -> ""
                    current.datePhrase.isNotBlank() && !containsExplicitDateTime(parsed) ->
                        "${current.datePhrase} ${parsed}"
                    else -> parsed
                }
                if (candidate.isBlank() || !isFuture(candidate)) {
                    return AlarmReminderFlowResult.Reply(
                        if (current.datePhrase.isNotBlank()) "What time ${current.datePhrase} should I set it for? Please give a future time, such as 8 AM."
                        else "What future date and time should I use? For example, tomorrow at 8 AM or in 30 minutes."
                    )
                }
                current.whenText = candidate
            }
            Phase.CONFIRM -> {
                if (answer.matches(Regex("(?i)^(yes|yeah|yep|confirm|save|do it|okay|ok)$"))) {
                    val draft = ScheduledActionDraft(current.kind, current.task, current.whenText, current.notes)
                    pending = null
                    return AlarmReminderFlowResult.Save(draft)
                }
                if (answer.matches(Regex("(?i)^(no|nope|cancel|stop|don't|do not)$"))) {
                    pending = null
                    return AlarmReminderFlowResult.Cancelled
                }
                return AlarmReminderFlowResult.Reply("Please reply Yes to save this ${current.kind.name.lowercase()}, or No to cancel.")
            }
        }
        return advance()
    }

    private fun advance(): AlarmReminderFlowResult.Reply {
        val current = requireNotNull(pending)
        current.phase = when {
            current.task.isBlank() -> Phase.TASK
            current.whenText.isBlank() -> Phase.TIME
            else -> Phase.CONFIRM
        }
        val action = current.kind.name.lowercase()
        val message = when (current.phase) {
            Phase.TASK -> "What should I call this $action?"
            Phase.TIME -> if (current.datePhrase.isNotBlank()) {
                "What time ${current.datePhrase} should I set the $action for?"
            } else {
                "What date and time should I set the $action for? For example, tomorrow at 8 AM or in 30 minutes."
            }
            Phase.CONFIRM -> confirmationText(current)
        }
        return AlarmReminderFlowResult.Reply(message)
    }

    private fun confirmationText(value: Pending): String = buildString {
        append("Please confirm this ${if (value.kind == ScheduledActionKind.ALARM) "Alarm" else "Reminder"}:\n")
        append("Task: ").append(taskEmojiFor(value.task)).append(" ").append(value.task).append("\n")
        append("When: ").append(value.whenText)
        if (!value.notes.isNullOrBlank()) append("\nNotes: ").append(value.notes)
        append("\nSave it? Reply Yes or No.")
    }

    private data class ExtractedSlots(val task: String, val time: String, val date: String, val notes: String)

    /** Returns task, exact time phrase, date-only phrase, and optional notes. */
    private fun extractSlots(source: String): ExtractedSlots {
        val isoMatch = isoDateTimePattern.find(source)
        val timeMatch = isoMatch ?: timePattern.find(source)
        // Find the date independently from the clock-time match. This prevents
        // phrases such as "for tomorrow at 8 AM" from being mistaken for a task.
        val dateMatch = datePattern.find(source)
        val time = timeMatch?.value?.trim().orEmpty()
        val date = dateMatch?.value?.trim().orEmpty()

        // Remove date/time expressions first, then accept a task only when the
        // remaining text is explicitly introduced by "for".
        var taskSource = source
        val timeRange = timeMatch?.range
        listOfNotNull(
            timeRange,
            dateMatch?.range?.takeUnless { dateRange ->
                timeRange != null && dateRange.first >= timeRange.first && dateRange.last <= timeRange.last
            }
        )
            .distinct()
            .sortedByDescending { it.first }
            .forEach { range ->
                if (range.last < taskSource.length) taskSource = taskSource.removeRange(range)
            }
        taskSource = taskSource
            .replace(Regex("(?i)\\bat\\s*$"), "")
            // "before tomorrow" is a date qualifier, not a task named "before".
            .replace(Regex("(?i)\\b(?:before|after)\\s*$"), "")
            .replace(Regex("[,;]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val hasTaskIntroducer = Regex("(?i)^for\\s+\\S").containsMatchIn(taskSource)
        val parsedTask = if (hasTaskIntroducer) parseTask(taskSource) else "" to ""
        val combinedTime = when {
            time.isBlank() -> ""
            date.isNotBlank() && !containsExplicitDateTime(time) -> "$date $time"
            else -> time
        }
        return ExtractedSlots(
            parsedTask.first,
            combinedTime.takeIf { isFuture(it) }.orEmpty(),
            date,
            parsedTask.second
        )
    }

    private fun parseTask(source: String): Pair<String, String> {
        var value = source.trim().trim(',', ';', '.', '!')
        while (value.startsWith("for ", true)) value = value.substring(4).trim()
        val labelledNotes = Regex("(?i)\\bnotes\\s*:\\s*").find(value)
        if (labelledNotes != null) {
            return value.substring(0, labelledNotes.range.first).trim().trimEnd(',', ';', '.', '!') to
                value.substring(labelledNotes.range.last + 1).trim()
        }
        val secondFor = Regex("(?i)\\s+for\\s+").find(value)
        if (secondFor != null) {
            return value.substring(0, secondFor.range.first).trim() to
                value.substring(secondFor.range.last + 1).trim()
        }
        return value.trim() to ""
    }

    private fun extractTime(source: String): String {
        val normalized = source.trim().replace(Regex("\\s+"), " ")
        val candidates = listOfNotNull(
            isoDateTimePattern.find(normalized)?.value,
            timePattern.find(normalized)?.value
        ).distinct()
        return candidates.firstOrNull { isFuture(it) }.orEmpty()
    }

    private fun extractDateOnly(source: String): String {
        val value = source.trim().replace(Regex("\\s+"), " ")
        val match = datePattern.matchEntire(value) ?: return ""
        val phrase = match.value
        return phrase.takeIf { isFuture(it) }.orEmpty()
    }

    private fun containsExplicitDateTime(value: String): Boolean =
        isoDateTimePattern.containsMatchIn(value) ||
            Regex("(?i)\\b(?:today|tomorrow|tonight)\\b").containsMatchIn(value)

    private fun isFuture(expression: String): Boolean = runCatching {
        LocalTimeParser.parse(expression, clock).startMillis > clock.millis()
    }.getOrDefault(false)
}

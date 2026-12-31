package com.pocketmind

import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.Locale

data class SmartScheduleActivity(
    val time: LocalTime,
    val description: String,
    val instructions: String = "",
    val notes: String = ""
)

data class ParsedSmartSchedule(
    val sourceText: String,
    val daysOfWeek: Set<Int>,
    val activities: List<SmartScheduleActivity>,
    val specialNotes: List<String>,
    val hasExplicitDays: Boolean,
    val inferredDurationDays: Int? = null
) {
    fun isValid(): Boolean = activities.isNotEmpty()
}

/**
 * Offline, category-agnostic parser activated only by the exact user command
 * "set shedule for below" at the beginning of a message.
 *
 * Weekday numbers follow java.time.DayOfWeek (Monday=1 ... Sunday=7).
 */
object SmartScheduleTextParser {
    const val ACTIVATION_COMMAND = "set shedule for below"

    private val timeRegex = Regex(
        "(?i)(?<!\\d)(\\d{1,2})(?::([0-5]\\d))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?(?!\\d)"
    )
    private val weekdayRegex = Regex(
        "(?i)\\b(monday|mon|tuesday|tue|tues|wednesday|wed|thursday|thu|thur|thurs|friday|fri|saturday|sat|sunday|sun)\\b"
    )
    private val specialHeading = Regex(
        "(?i)^\\s*(?:special\\s+(?:notes?|instructions?|planning)|important\\s+notes?|general\\s+notes?|extra\\s+(?:notes?|planning)|additional\\s+(?:notes?|planning)|notes?|preparation|prepare\\s+ahead|follow[- ]?up|instructions?|tips?|how\\s+to\\s+do(?:\\s+it)?)\\s*:?\\s*$"
    )
    private val genericHeading = Regex("(?i)^\\s*(?:schedule|plan|timetable)(?:\\s+for\\s+.*)?\\s*:?\\s*$")

    /** Returns the pasted plan only when the one supported command starts the message. */
    fun extractCommandPayload(message: String): String? {
        val trimmed = message.trim()
        if (trimmed.length <= ACTIVATION_COMMAND.length) return null
        if (!trimmed.regionMatches(0, ACTIVATION_COMMAND, 0, ACTIVATION_COMMAND.length, ignoreCase = true)) return null
        val next = trimmed[ACTIVATION_COMMAND.length]
        if (!next.isWhitespace() && next !in charArrayOf(':', '-', '—', ';')) return null
        return trimmed.substring(ACTIVATION_COMMAND.length)
            .trim()
            .trimStart('-', '—', ':', ';', ',')
            .trim()
            .takeIf { it.isNotBlank() }
    }

    fun parse(source: String): ParsedSmartSchedule {
        val days = linkedSetOf<Int>()
        // Only the pre-activity metadata block can define recurrence. Activity
        // names, instructions, and notes must never silently become weekdays.
        val metadataLines = source.lines().takeWhile { line ->
            timeRegex.findAll(line).none { parseTime(it) != null } && !specialHeading.matches(line.trim())
        }
        val scheduleHeaderText = metadataLines.joinToString("\n")
        metadataLines.filter { isWeekdayMetadataLine(it) }.forEach { line ->
            weekdayRegex.findAll(line).forEach { match ->
                weekdayNumber(match.value)?.let(days::add)
            }
        }
        if (metadataLines.any { Regex("(?i)^\\s*(?:daily|every\\s+day|each\\s+day)\\s*:?\\s*$").matches(it) }) {
            days.addAll(1..7)
        }

        val activities = mutableListOf<SmartScheduleActivity>()
        val specialNotes = mutableListOf<String>()
        var inSpecialNotes = false
        var currentDescription: StringBuilder? = null
        var currentInstructions = StringBuilder()
        var pendingTime: LocalTime? = null

        fun flushActivity() {
            val description = currentDescription?.toString()?.trim().orEmpty()
            if (description.isNotBlank()) {
                activities += SmartScheduleActivity(
                    time = pendingTime ?: return,
                    description = description,
                    instructions = currentInstructions.toString().trim()
                )
            }
            currentDescription = null
            currentInstructions = StringBuilder()
            pendingTime = null
        }

        for (rawLine in source.lines()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (specialHeading.matches(line)) {
                flushActivity()
                inSpecialNotes = true
                val inline = line.substringAfter(':', "").trim()
                if (inline.isNotBlank()) specialNotes += inline
                continue
            }
            if (genericHeading.matches(line) ||
                Regex("(?i)^\\s*(?:daily|every day|each day)\\s*:?\\s*$").matches(line)
            ) continue
            if (!inSpecialNotes && currentDescription == null && pendingTime == null &&
                (isWeekdayMetadataLine(line) ||
                    Regex("(?i)^\\s*(?:daily|every day|each day)\\s*:?\\s*$").matches(line))
            ) continue
            if (inSpecialNotes) {
                specialNotes += line.removePrefix("-").removePrefix("•").trim()
                continue
            }

            val timeMatch = timeRegex.findAll(line).firstOrNull { parseTime(it) != null }
            val parsedTime = timeMatch?.let { parseTime(it) }
            if (parsedTime != null) {
                flushActivity()
                pendingTime = parsedTime
                val afterTime = line.substring(timeMatch.range.last + 1)
                    .trim().trimStart('-', '–', '—', ':', '.', ' ')
                val activityText = afterTime.trim().trim(',', ';')
                currentDescription = StringBuilder(activityText)
                inSpecialNotes = false
                continue
            }

            if (inSpecialNotes) {
                specialNotes += line.removePrefix("-").removePrefix("•").trim()
            } else if (currentDescription != null) {
                val continuation = line.removePrefix("-").removePrefix("•").trim()
                if (currentDescription.isNullOrBlank()) {
                    currentDescription?.append(continuation)
                } else {
                    if (currentInstructions.isNotEmpty()) currentInstructions.append('\n')
                    currentInstructions.append(continuation)
                }
            } else {
                // Keep useful untimed plan context as a general note rather than
                // inventing an alarm time for it.
                specialNotes += line.removePrefix("-").removePrefix("•").trim()
            }
        }
        flushActivity()

        return ParsedSmartSchedule(
            sourceText = source,
            daysOfWeek = days,
            activities = activities.sortedBy { it.time },
            specialNotes = specialNotes.filter { it.isNotBlank() }.distinct(),
            hasExplicitDays = days.isNotEmpty(),
            inferredDurationDays = inferDurationDays(metadataLines.joinToString("\n"), days.isNotEmpty())
        )
    }



    private fun isWeekdayMetadataLine(line: String): Boolean {
        if (!weekdayRegex.containsMatchIn(line)) return false
        val remainder = line.replace(weekdayRegex, "")
            .replace(Regex("(?i)\\b(?:and|on|every|each|days?)\\b"), "")
            .replace(Regex("[,;/\\s–—-]+"), "")
        return remainder.isBlank()
    }

    /**
     * Explicit duration/date spans take priority. A plan naming weekdays but
     * no duration defaults to one week from the selected start date.
     */
    private fun inferDurationDays(source: String, hasDays: Boolean): Int? {
        val dates = Regex("\\b\\d{4}-\\d{2}-\\d{2}\\b")
            .findAll(source).mapNotNull { runCatching { LocalDate.parse(it.value) }.getOrNull() }
            .distinct().toList()
        if (dates.size >= 2) {
            val span = ChronoUnit.DAYS.between(dates.first(), dates.last()) + 1L
            if (span in 1L..3650L) return span.toInt()
        }

        val numericDays = Regex("(?i)\\b(\\d{1,3})\\s*(?:days?|d)\\b").find(source)
        if (numericDays != null) {
            val days = numericDays.groupValues[1].toIntOrNull()
            if (days != null && days in 1..3650) return days
        }
        val numericWeeks = Regex("(?i)\\b(\\d{1,2})\\s*(?:weeks?|wks?)\\b").find(source)
        if (numericWeeks != null) {
            val weeks = numericWeeks.groupValues[1].toIntOrNull()
            if (weeks != null && weeks in 1..520) return weeks * 7
        }
        val numericMonths = Regex("(?i)\\b(\\d{1,2})\\s*months?\\b").find(source)
        if (numericMonths != null) {
            val months = numericMonths.groupValues[1].toIntOrNull()
            if (months != null && months in 1..120) return months * 30
        }
        val wordMonths = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
            "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12)
        val wordMonth = Regex("(?i)\\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\s+months?\\b")
            .find(source)
        if (wordMonth != null) return (wordMonths[wordMonth.groupValues[1].lowercase(Locale.ROOT)] ?: 1) * 30
        val wordWeeks = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
            "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10)
        val wordWeek = Regex("(?i)\\b(one|two|three|four|five|six|seven|eight|nine|ten)\\s+weeks?\\b")
            .find(source)
        if (wordWeek != null) return (wordWeeks[wordWeek.groupValues[1].lowercase(Locale.ROOT)] ?: 1) * 7
        if (Regex("(?i)\\b(?:a|one)\\s+week\\b|\\bweekly\\b|\\bfor\\s+the\\s+week\\b").containsMatchIn(source)) return 7
        if (hasDays) return 7
        return null
    }

    private fun parseTime(match: MatchResult): LocalTime? = runCatching {
        require(match.groupValues[2].isNotBlank() || match.groupValues[3].isNotBlank())
        val rawHour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].ifBlank { "00" }.toInt()
        val suffix = match.groupValues[3].lowercase(Locale.ROOT).replace(".", "")
        val hour = when (suffix) {
            "am" -> if (rawHour == 12) 0 else rawHour.also { require(it in 1..11) }
            "pm" -> if (rawHour == 12) 12 else rawHour + 12.also { require(rawHour in 1..11) }
            else -> rawHour.also { require(it in 0..23) }
        }
        LocalTime.of(hour, minute)
    }.getOrNull()

    private fun weekdayNumber(value: String): Int? = when (value.lowercase(Locale.ROOT).take(3)) {
        "mon" -> 1
        "tue" -> 2
        "wed" -> 3
        "thu" -> 4
        "fri" -> 5
        "sat" -> 6
        "sun" -> 7
        else -> null
    }
}

/** Deterministic, offline schedule-heading suggestion based on repeated plan vocabulary. */
data class SmartScheduleLabelSuggestion(
    val label: String,
    val scores: Map<String, Int>,
    val isConfident: Boolean
)

object SmartScheduleLabelSuggester {
    private data class Keyword(val term: String, val weight: Int = 1)

    private val keywords = linkedMapOf(
        "Diet Schedule" to listOf(
            Keyword("breakfast", 2), Keyword("lunch", 2), Keyword("dinner", 2),
            Keyword("snack", 2), Keyword("meal", 2), Keyword("calorie", 3),
            Keyword("nutrition", 3), Keyword("diet", 3), Keyword("food", 2),
            Keyword("eating", 2), Keyword("eat", 1), Keyword("roti", 3),
            Keyword("chapati", 3), Keyword("phulka", 3), Keyword("rice", 3),
            Keyword("dal", 3), Keyword("daal", 3), Keyword("lentil", 2),
            Keyword("sabzi", 3), Keyword("vegetable", 2), Keyword("fruit", 2),
            Keyword("paneer", 3), Keyword("curd", 3), Keyword("yogurt", 3),
            Keyword("milk", 2), Keyword("oats", 2), Keyword("chilla", 3),
            Keyword("paratha", 3), Keyword("protein", 2), Keyword("carbohydrate", 2),
            Keyword("carbs", 2), Keyword("portion", 2)
        ),
        "Self Care Schedule" to listOf(
            Keyword("medicine", 3), Keyword("medication", 3), Keyword("tablet", 3),
            Keyword("pill", 3), Keyword("capsule", 3), Keyword("dosage", 3),
            Keyword("dose", 2), Keyword("prescription", 3), Keyword("supplement", 2),
            Keyword("vitamin", 2), Keyword("exercise", 3), Keyword("workout", 3),
            Keyword("gym", 2), Keyword("yoga", 2), Keyword("fitness", 3),
            Keyword("stretch", 2), Keyword("walking", 2), Keyword("walk", 1),
            Keyword("running", 2), Keyword("jogging", 2), Keyword("health", 2),
            Keyword("doctor", 2), Keyword("blood pressure", 3), Keyword("glucose", 3),
            Keyword("insulin", 3), Keyword("therapy", 2), Keyword("sleep", 2),
            Keyword("hygiene", 2), Keyword("self care", 3), Keyword("physiotherapy", 3)
        ),
        "Self Focus Schedule" to listOf(
            Keyword("motivation", 3), Keyword("motivational", 2), Keyword("focus", 3),
            Keyword("work", 2), Keyword("work task", 3), Keyword("productivity", 3),
            Keyword("planning", 3), Keyword("plan", 1), Keyword("goal", 2),
            Keyword("project", 2), Keyword("office", 2), Keyword("meeting", 2),
            Keyword("deadline", 2), Keyword("task", 2), Keyword("priority", 2),
            Keyword("concentration", 3), Keyword("deep work", 3), Keyword("study", 2),
            Keyword("revision", 2), Keyword("learning", 2), Keyword("career", 2),
            Keyword("habit", 1), Keyword("journal", 1), Keyword("organize", 2),
            Keyword("organise", 2)
        )
    )

    /** Counts weighted keyword occurrences across activities, instructions and notes. */
    fun suggest(parsed: ParsedSmartSchedule): SmartScheduleLabelSuggestion {
        val text = parsed.sourceText
        val scores = keywords.mapValues { (_, terms) ->
            terms.sumOf { keyword ->
                val pattern = Regex(
                    "(?i)(?<![\\p{L}\\p{N}])" +
                        Regex.escape(keyword.term) +
                        "(?:s|es)?(?![\\p{L}\\p{N}])"
                )
                pattern.findAll(text).count() * keyword.weight
            }
        }
        val ranked = scores.entries.sortedByDescending { it.value }
        val winner = ranked.firstOrNull()
        val runnerUp = ranked.getOrNull(1)?.value ?: 0
        val confident = winner != null && winner.value >= 3 &&
            (runnerUp == 0 || winner.value * 4 >= runnerUp * 5)
        return SmartScheduleLabelSuggestion(
            label = if (confident) winner!!.key else "New Scheduler",
            scores = scores,
            isConfident = confident
        )
    }
}

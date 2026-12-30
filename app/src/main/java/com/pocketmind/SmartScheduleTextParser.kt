package com.pocketmind

import java.time.LocalTime
import java.util.Locale

data class SmartScheduleActivity(
    val time: LocalTime,
    val description: String,
    val instructions: String = ""
)

data class ParsedSmartSchedule(
    val sourceText: String,
    val daysOfWeek: Set<Int>,
    val activities: List<SmartScheduleActivity>,
    val specialNotes: List<String>,
    val hasExplicitDays: Boolean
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
        return trimmed.substring(ACTIVATION_COMMAND.length).trim()
            .trimStart('-', '—', ':', ';', ',')
            .takeIf { it.isNotBlank() }
    }

    fun parse(source: String): ParsedSmartSchedule {
        val days = linkedSetOf<Int>()
        val scheduleHeaderText = source.lines().takeWhile { !specialHeading.matches(it.trim()) }.joinToString("\\n")
        weekdayRegex.findAll(scheduleHeaderText).forEach { match ->
            weekdayNumber(match.value)?.let(days::add)
        }
        if (Regex("(?i)\\b(?:daily|every\\s+day|each\\s+day)\\b").containsMatchIn(scheduleHeaderText)) {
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
                val activityText = afterTime
                    .replace(weekdayRegex, "")
                    .trim().trim(',', ';')
                currentDescription = StringBuilder(activityText)
                inSpecialNotes = false
                continue
            }

            // Day-only headings and date labels are metadata, not activity notes.
            if (weekdayRegex.containsMatchIn(line) &&
                line.replace(weekdayRegex, "").replace(Regex("(?i)\\b(?:and|on|every|each)\\b"), "").replace(Regex("[,;/\\s]+"), "").isBlank()
            ) continue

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
            hasExplicitDays = days.isNotEmpty()
        )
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

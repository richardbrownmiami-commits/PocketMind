package com.pocketmind.attention

data class MakeNotesCommand(
    val tasks: List<String>,
    val needsForPhrase: Boolean = false
)

/**
 * Recognizes explicit task commands beginning with "make note", "make a note", or "remind me".
 * The text after "for" is split into checklist tasks without using an AI provider.
 */
object MakeNotesParser {
    private val commandPrefix = Regex(
        "^\\s*(?:make\\s+(?:a\\s+)?notes?|remind\\s+me)\\b",
        RegexOption.IGNORE_CASE
    )
    private val forPrefix = Regex("^for\\b", RegexOption.IGNORE_CASE)
    private val separators = Regex("\\s+and\\s+|[,;\\n]+" , RegexOption.IGNORE_CASE)
    private val leadingInstruction = Regex(
        "^(?:to\\b|i\\s+need\\s+to\\b|need\\s+to\\b|please\\b)(?:\\s+|$)",
        RegexOption.IGNORE_CASE
    )

    fun parse(text: String): MakeNotesCommand? {
        val match = commandPrefix.find(text) ?: return null
        val remainder = text.substring(match.range.last + 1).trim()
        val forMatch = forPrefix.find(remainder)
        if (forMatch?.range?.first != 0) {
            return MakeNotesCommand(emptyList(), needsForPhrase = true)
        }

        val content = remainder.substring(forMatch.range.last + 1).trim()
            .trimStart(':', '-', ' ')
        val tasks = content.split(separators)
            .mapNotNull(::normalizeTask)
            .distinctBy { it.lowercase() }
            .take(MAX_TASKS)
        return MakeNotesCommand(tasks)
    }

    private fun normalizeTask(raw: String): String? {
        val cleaned = raw.trim().trim('.', '!', '?', ':', '-', ' ')
        if (cleaned.isBlank()) return null
        val withoutInstruction = cleaned.replaceFirst(leadingInstruction, "").trim()
        if (withoutInstruction.isBlank()) return null
        val title = if (withoutInstruction.startsWith("need to ", ignoreCase = true)) {
            withoutInstruction
        } else {
            "Need to $withoutInstruction"
        }
        return title.take(MAX_TITLE_LENGTH).trimEnd()
    }

    private const val MAX_TASKS = 20
    private const val MAX_TITLE_LENGTH = 180
}

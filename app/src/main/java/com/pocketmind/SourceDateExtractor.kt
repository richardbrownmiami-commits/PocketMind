package com.pocketmind

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Extracts dates explicitly published by a source; never guesses from crawl or fetch time. */
internal object SourceDateExtractor {
    data class Dates(val published: String? = null, val updated: String? = null)

    fun fromHtml(html: String): Dates {
        var published: String? = null
        var updated: String? = null

        Regex("""(?is)<meta\b[^>]*>""").findAll(html).forEach { match ->
            val tag = match.value
            val key = (attribute(tag, "property") ?: attribute(tag, "name") ?: attribute(tag, "itemprop"))
                ?.lowercase(Locale.ROOT) ?: return@forEach
            val value = normalize(attribute(tag, "content")) ?: return@forEach
            when (key) {
                "article:published_time", "datepublished", "date", "publishdate",
                "publish_date", "parsely-pub-date", "pubdate" -> if (published == null) published = value
                "article:modified_time", "og:updated_time", "datemodified", "last-modified",
                "lastmodified", "last_modified", "modified" -> if (updated == null) updated = value
            }
        }

        if (published == null || updated == null) {
            Regex("""(?is)<script\b[^>]*type=["']application/ld\+json["'][^>]*>(.*?)</script>""")
                .findAll(html).forEach { match ->
                    val json = match.groupValues[1]
                    if (published == null) published = jsonDate(json, "datePublished")
                    if (updated == null) updated = jsonDate(json, "dateModified")
                }
        }

        if (published == null) {
            for (match in Regex("""(?is)<time\b[^>]*>""").findAll(html)) {
                published = normalize(attribute(match.value, "datetime"))
                if (published != null) break
            }
        }
        return Dates(published, updated)
    }

    fun normalize(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val date = runCatching { OffsetDateTime.parse(value).toLocalDate() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(value).toLocalDate() }.getOrNull()
            ?: runCatching { Instant.parse(value).atZone(java.time.ZoneOffset.UTC).toLocalDate() }.getOrNull()
            ?: runCatching { LocalDate.parse(value) }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate() }.getOrNull()
            ?: return value.take(40)
        return date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US))
    }

    private fun jsonDate(json: String, key: String): String? {
        val pattern = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"([^\"]+)\"")
        return normalize(pattern.find(json)?.groupValues?.getOrNull(1))
    }

    private fun attribute(tag: String, name: String): String? {
        val pattern = Regex("(?is)\\b" + Regex.escape(name) + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
        val match = pattern.find(tag) ?: return null
        return (1..3).firstNotNullOfOrNull { match.groups[it]?.value }
            ?.replace("&amp;", "&")?.trim()
    }
}

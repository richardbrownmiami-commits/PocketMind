package com.pocketmind

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Local web-research pipeline: federated search, bounded page fetching, readable-text extraction,
 * query-focused passage ranking, and a short in-memory page cache. No server, key, or AI call.
 */
class SkyFetchService(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val hostAllowed: (String) -> Boolean = { PublicHostPolicy.isPublicHost(it) },
    private val resolveHost: (String) -> List<InetAddress> = { PublicHostPolicy.resolvePublic(it) },
    private val duckDuckGoEndpoint: String = "https://html.duckduckgo.com/html/",
    private val yahooEndpoint: String = "https://search.yahoo.com/rss",
    private val googleEndpoint: String = "https://www.google.com/search",
    private val braveEndpoint: String = "https://search.brave.com/search"
) {
    private data class PageCacheEntry(val savedAt: Long, val text: String)
    private val pageCache = ConcurrentHashMap<String, PageCacheEntry>()
    private val pageDates = ConcurrentHashMap<String, SourceDateExtractor.Dates>()

    suspend fun research(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200) { "Search query must be 1 to 200 characters" }

        val providerAttempts = coroutineScope {
            listOf(
                async { "DuckDuckGo" to runCatching { searchDuckDuckGo(q) } },
                async { "Yahoo" to runCatching { searchYahoo(q) } },
                async { "Google" to runCatching { searchGoogle(q) } },
                async { "Brave" to runCatching { searchBrave(q) } }
            ).map { it.await() }
        }
        val providerResults = providerAttempts.map { it.second.getOrDefault(JSONArray()) }
        val merged = mergeResults(providerResults, q)
        val providerStatus = JSONArray().apply {
            providerAttempts.forEach { (name, result) ->
                put(JSONObject().put("provider", name)
                    .put("status", if (result.isSuccess && (result.getOrNull()?.length() ?: 0) > 0) "results"
                        else if (result.isSuccess) "empty" else "failed"))
            }
        }
        if (merged.length() == 0) {
            throw IllegalStateException("SkyFetch could not retrieve results from its public search sources. Try again later.")
        }

        val pages = coroutineScope {
            (0 until minOf(merged.length(), 3)).mapNotNull { index ->
                val item = merged.optJSONObject(index) ?: return@mapNotNull null
                async {
                    val url = item.optString("url")
                    val page = fetchReadablePage(url)
                    val dates = pageDates[url]
                    val modified = dates?.updated
                    val posted = dates?.published ?: item.optString("publishedDate").takeIf { it.isNotBlank() }
                    val displayDate = modified ?: posted
                    if (!displayDate.isNullOrBlank()) {
                        item.put("sourceDate", displayDate)
                        item.put("sourceDateType", if (modified != null) "Updated" else "Posted")
                    }
                    item.optString("title") to page.ifBlank { item.optString("snippet") }
                }
            }.map { it.await() }
        }
        val answer = extractAnswer(q, pages)
        JSONObject()
            .put("provider", "skyfetch")
            .put("query", q)
            .put("count", merged.length())
            .put("answer", answer)
            .put("providerStatus", providerStatus)
            .put("results", merged)
    }

    private fun searchDuckDuckGo(query: String): JSONArray {
        val url = duckDuckGoEndpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val html = executeText(url, "text/html", 256 * 1024) ?: return JSONArray()
        val rows = JSONArray()
        val resultPattern = Regex("""(?is)<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""")
        val snippets = Regex("""(?is)<(?:a|td)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|td)>""")
            .findAll(html).map { cleanHtml(it.groupValues[1]).take(600) }.iterator()
        for (match in resultPattern.findAll(html)) {
            if (rows.length() >= 8) break
            val raw = match.groupValues[1]
            val resolved = url.resolve(raw) ?: continue
            val target = resolved.queryParameter("uddg")
                ?: resolved.queryParameter("url")
                ?: resolved.toString()
            val safe = safeHttpsUrl(target) ?: continue
            val title = cleanHtml(match.groupValues[2]).take(180)
            if (title.isBlank()) continue
            rows.put(JSONObject().put("title", title).put("url", safe.toString())
                .put("snippet", if (snippets.hasNext()) snippets.next() else ""))
        }
        return rows
    }


    private fun searchGoogle(query: String): JSONArray {
        val url = googleEndpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val html = executeText(url, "text/html", 384 * 1024) ?: return JSONArray()
        return parsePublicSearchHtml(html, url, setOf("google.com", "www.google.com", "accounts.google.com"))
    }

    private fun searchBrave(query: String): JSONArray {
        val url = braveEndpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val html = executeText(url, "text/html", 384 * 1024) ?: return JSONArray()
        return parsePublicSearchHtml(html, url, setOf("search.brave.com", "brave.com"))
    }

    /**
     * Best-effort parser for public, user-facing result pages. This is deliberately not an
     * authenticated API and does not attempt to defeat bot checks, CAPTCHAs, or access controls.
     */
    internal fun parsePublicSearchHtml(
        html: String,
        baseUrl: HttpUrl,
        blockedHosts: Set<String>
    ): JSONArray {
        val rows = JSONArray()
        val anchorPattern = Regex("""(?is)<a\b([^>]*)>(.*?)</a>""")
        for (match in anchorPattern.findAll(html)) {
            if (rows.length() >= 8) break
            val attrs = match.groupValues[1]
            val href = Regex("""(?is)\bhref\s*=\s*["']([^"']+)["']""")
                .find(attrs)?.groupValues?.get(1) ?: continue
            val resolved = baseUrl.resolve(href) ?: continue
            val target = resolved.queryParameter("q")
                ?: resolved.queryParameter("url")
                ?: resolved.queryParameter("uddg")
                ?: resolved.toString()
            val safe = safeHttpsUrl(target) ?: continue
            if (blockedHosts.any { safe.host == it || safe.host.endsWith(".$it") }) continue
            val title = cleanHtml(match.groupValues[2]).take(180)
            if (title.length < 3 || title.equals("cached", true) || title.equals("translate", true)) continue
            rows.put(JSONObject().put("title", title).put("url", safe.toString()).put("snippet", ""))
        }
        return rows
    }

    private fun searchYahoo(query: String): JSONArray {
        val url = yahooEndpoint.toHttpUrl().newBuilder().addQueryParameter("p", query).build()
        val xml = executeText(url, "application/rss+xml,application/xml,text/xml", 256 * 1024) ?: return JSONArray()
        val rows = JSONArray()
        val itemPattern = Regex("""(?is)<item\b[^>]*>(.*?)</item>""")
        for (match in itemPattern.findAll(xml)) {
            if (rows.length() >= 8) break
            val block = match.groupValues[1]
            val title = xmlTag(block, "title").take(180)
            val link = xmlTag(block, "link").trim()
            val safe = safeHttpsUrl(link) ?: continue
            val snippet = cleanHtml(xmlTag(block, "description")).take(600)
            val published = SourceDateExtractor.normalize(xmlTag(block, "pubDate"))
            val item = JSONObject().put("title", title).put("url", safe.toString()).put("snippet", snippet)
            if (published != null) item.put("publishedDate", published)
            if (title.isNotBlank()) rows.put(item)
        }
        return rows
    }

    private fun xmlTag(source: String, name: String): String {
        val raw = Regex("""(?is)<$name\b[^>]*>(.*?)</$name>""").find(source)?.groupValues?.get(1).orEmpty()
        return raw.replace("<![CDATA[", "").replace("]]>", "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").trim()
    }

    internal fun mergeResults(sources: List<JSONArray>, query: String): JSONArray {
        val candidates = mutableListOf<Pair<Int, JSONObject>>()
        val seen = mutableSetOf<String>()
        var sourceOrder = 0
        sources.forEach { source ->
            for (i in 0 until source.length()) {
                val item = source.optJSONObject(i) ?: continue
                val url = safeHttpsUrl(item.optString("url")) ?: continue
                val canonicalUrl = canonicalizeResultUrl(url)
                if (!seen.add(canonicalUrl.toString())) continue
                val mergedItem = JSONObject()
                    .put("title", decodeHtmlEntities(item.optString("title")).take(180))
                    .put("url", canonicalUrl.toString())
                    .put("snippet", decodeHtmlEntities(item.optString("snippet")).take(600))
                item.optString("publishedDate").takeIf { it.isNotBlank() }?.let { mergedItem.put("publishedDate", it) }
                candidates += sourceOrder++ to mergedItem
            }
        }
        val ranked = candidates.sortedWith(
            compareByDescending<Pair<Int, JSONObject>> { relevanceScore(query, it.second) }
                .thenBy { it.first }
        )
        return JSONArray().apply {
            ranked.take(3).forEach { put(it.second) }
        }
    }

    private fun canonicalizeResultUrl(url: HttpUrl): HttpUrl {
        val builder = url.newBuilder().fragment(null)
        url.queryParameterNames
            .filter { name ->
                val key = name.lowercase()
                key.startsWith("utm_") || key in setOf("fbclid", "gclid", "dclid", "mc_cid", "mc_eid", "ref", "ref_src")
            }
            .forEach { builder.removeAllQueryParameters(it) }
        return builder.build()
    }

    private fun relevanceScore(query: String, item: JSONObject): Int {
        val terms = Regex("[a-z0-9]{2,}", RegexOption.IGNORE_CASE).findAll(query.lowercase())
            .map { it.value }
            .filterNot { it in setOf("the", "a", "an", "is", "are", "was", "were", "who", "what", "where",
                "when", "why", "how", "for", "of", "to", "in", "on", "at", "and", "or", "with", "from",
                "about", "latest", "please") }
            .toSet()
        if (terms.isEmpty()) return 0
        val titleWords = Regex("[a-z0-9]{2,}").findAll(item.optString("title").lowercase()).map { it.value }.toList()
        val snippetWords = Regex("[a-z0-9]{2,}").findAll(item.optString("snippet").lowercase()).map { it.value }.toList()
        return terms.sumOf { term ->
            titleWords.count { it == term } * 5 + titleWords.count { it.startsWith(term) } * 2 +
                snippetWords.count { it == term } * 2 + snippetWords.count { it.startsWith(term) }
        }
    }

    private fun fetchReadablePage(rawUrl: String): String {
        val initial = safeHttpsUrl(rawUrl) ?: return ""
        val cacheKey = initial.toString()
        val now = System.currentTimeMillis()
        pageCache[cacheKey]?.takeIf { now - it.savedAt < 15L * 60L * 1000L }?.let { return it.text }

        var current = initial
        repeat(4) { redirect ->
            if (current.scheme != "https" || !hostAllowed(current.host)) return ""
            val request = Request.Builder().url(current)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9")
                .get().build()
            val safeClient = http.newBuilder().dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = resolveHost(hostname)
            }).build()
            val response = runCatching { safeClient.newCall(request).execute() }.getOrNull() ?: return ""
            response.use {
                if (it.code in 300..399) {
                    if (redirect == 3) return ""
                    val location = it.header("Location") ?: return ""
                    current = current.resolve(location) ?: return ""
                    if (current.scheme != "https" || !hostAllowed(current.host)) return ""
                    return@repeat
                }
                if (it.code !in 200..299) return ""
                val type = it.header("Content-Type").orEmpty().lowercase()
                if (!type.contains("text/html") && !type.contains("application/xhtml+xml") && !type.contains("text/plain")) return ""
                val body = it.body?.byteStream() ?: return ""
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (bytes.size() <= 220 * 1024) {
                    val count = body.read(buffer, 0, minOf(buffer.size, 220 * 1024 + 1 - bytes.size()))
                    if (count < 0) break
                    bytes.write(buffer, 0, count)
                }
                if (bytes.size() > 220 * 1024) return ""
                val rawHtml = bytes.toString(Charsets.UTF_8.name())
                if (type.contains("html")) {
                    val dates = SourceDateExtractor.fromHtml(rawHtml)
                    if (dates.published != null || dates.updated != null) pageDates[cacheKey] = dates
                }
                val text = cleanHtml(rawHtml).take(18000)
                if (text.isNotBlank()) {
                    if (pageCache.size > 40) {
                        val oldest = pageCache.entries.minByOrNull { entry -> entry.value.savedAt }?.key
                        if (oldest != null) {
                            pageCache.remove(oldest)
                            pageDates.remove(oldest)
                        }
                    }
                    pageCache[cacheKey] = PageCacheEntry(now, text)
                }
                return text
            }
        }
        return ""
    }

    private fun executeText(url: HttpUrl, accept: String, maxBytes: Int): String? {
        if (url.scheme != "https" || !hostAllowed(url.host)) return null
        val request = Request.Builder().url(url).header("User-Agent", "PocketMind/0.3 (Android)")
            .header("Accept", accept).get().build()
        val safeClient = http.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = resolveHost(hostname)
        }).build()
        return runCatching {
            safeClient.newCall(request).execute().use { response ->
                if (response.code !in 200..299) return@use null
                val stream = response.body?.byteStream() ?: return@use null
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= maxBytes) {
                    val count = stream.read(buffer, 0, minOf(buffer.size, maxBytes + 1 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                if (output.size() > maxBytes) null else output.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()
    }

    private fun safeHttpsUrl(raw: String): HttpUrl? {
        val url = runCatching { raw.trim().toHttpUrl() }.getOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return if (hostAllowed(url.host)) url else null
    }

    internal fun extractAnswer(query: String, pages: List<Pair<String, String>>): String {
        val stopWords = setOf("the", "a", "an", "is", "are", "was", "were", "who", "what", "where", "when",
            "why", "how", "for", "of", "to", "in", "on", "at", "and", "or", "with", "from", "about",
            "tell", "me", "find", "latest", "please", "does", "did", "can", "could")
        val terms = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE).findAll(query.lowercase())
            .map { it.value }.filterNot { it in stopWords }.toSet()
        if (terms.isEmpty()) return ""
        val candidates = mutableListOf<Triple<Int, Int, String>>()
        pages.forEachIndexed { pageIndex, (title, content) ->
            val titleWords = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE)
                .findAll(title.lowercase()).map { it.value }.toSet()
            val sentences = Regex("""(?<=[.!?])\s+|\n+""").split(content)
            sentences.forEach { sentence ->
                val clean = sentence.replace(Regex("""\s+"""), " ").trim()
                if (clean.length !in 45..420) return@forEach
                val words = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE)
                    .findAll(clean.lowercase()).map { it.value }.toList()
                val matchedTerms = terms.count { term -> words.any { it == term || it.startsWith(term) } }
                val sentenceScore = terms.sumOf { term ->
                    words.count { it == term } * 4 + words.count { it.startsWith(term) }
                }
                val titleBoost = terms.count { term -> titleWords.any { it == term || it.startsWith(term) } } * 2
                val score = sentenceScore + matchedTerms * 3 + titleBoost
                if (score > 0) candidates += Triple(score, -pageIndex, clean)
            }
        }
        return candidates.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }
            .thenByDescending { it.second }).map { it.third }.distinct().take(3).joinToString(" ")
    }

    internal fun cleanHtml(value: String): String = decodeHtmlEntities(
        value
            .replace(Regex("""(?is)<(script|style|noscript|svg|nav|footer|header)[^>]*>.*?</\1>"""), " ")
            .replace(Regex("""(?i)<br\s*/?>|</(p|div|li|h[1-6]|tr|article|section)>"""), "\n")
            .replace(Regex("""(?s)<[^>]+>"""), " ")
    )
        .replace(Regex("""[\t\x0B\f\r ]+"""), " ")
        .replace(Regex(""" *\n *"""), "\n").trim()

    private fun decodeHtmlEntities(value: String): String {
        val named = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
            "nbsp" to " ", "copy" to "©", "reg" to "®", "ndash" to "–", "mdash" to "—",
            "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
            "bull" to "•", "middot" to "·"
        )
        return Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[A-Za-z][A-Za-z0-9]+);""").replace(value) { match ->
            val entity = match.groupValues[1]
            when {
                entity.startsWith("#x", true) -> entity.substring(2).toIntOrNull(16)
                    ?.let { runCatching { String(Character.toChars(it)) }.getOrNull() } ?: match.value
                entity.startsWith("#") -> entity.substring(1).toIntOrNull()
                    ?.let { runCatching { String(Character.toChars(it)) }.getOrNull() } ?: match.value
                else -> named[entity] ?: match.value
            }
        }
    }
}
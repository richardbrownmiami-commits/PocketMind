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
        val merged = mergeResults(providerResults)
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
            (0 until minOf(merged.length(), 5)).mapNotNull { index ->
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
                    item.optString("title") to page
                }
            }.map { it.await() }
        }
        val readablePages = pages.filter { it.second.isNotBlank() }
        val answer = extractAnswer(q, readablePages).ifBlank { "I found search results, but the publishers did not provide readable article text to PocketMind. Open a source below to read the original page." }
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

    private fun mergeResults(sources: List<JSONArray>): JSONArray {
        val merged = JSONArray()
        val seen = mutableSetOf<String>()
        sources.forEach { source ->
            for (i in 0 until source.length()) {
                val item = source.optJSONObject(i) ?: continue
                val url = safeHttpsUrl(item.optString("url")) ?: continue
                if (!seen.add(url.toString())) continue
                if (url.encodedPath == "/") continue
                val mergedItem = JSONObject()
                    .put("title", item.optString("title").take(180))
                    .put("url", url.toString())
                    .put("publisher", url.host.removePrefix("www."))
                    .put("snippet", item.optString("snippet").take(600))
                item.optString("publishedDate").takeIf { it.isNotBlank() }?.let { mergedItem.put("publishedDate", it) }
                merged.put(mergedItem)
                if (merged.length() >= 5) return merged
            }
        }
        return merged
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
                val text = if (type.contains("html")) extractArticleText(rawHtml).take(18000) else cleanHtml(rawHtml).take(18000)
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
        pages.forEachIndexed { pageIndex, (_, content) ->
            val sentences = Regex("""(?<=[.!?])\s+|\n+""").split(content)
            sentences.forEach { sentence ->
                val clean = sentence.replace(Regex("""\s+"""), " ").trim()
                if (clean.length !in 45..420) return@forEach
                val words = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE)
                    .findAll(clean.lowercase()).map { it.value }.toList()
                val score = terms.sumOf { term ->
                    words.count { it == term } * 4 + words.count { it.startsWith(term) }
                }
                if (score > 0) candidates += Triple(score, -pageIndex, clean)
            }
        }
        return candidates.sortedWith(compareByDescending<Triple<Int, Int, String>> { it.first }
            .thenByDescending { it.second }).map { it.third }.distinct().take(3).joinToString(" ")
    }

    /** Prefer publisher-marked article content; never substitute snippets or whole-site chrome. */
    internal fun extractArticleText(html: String): String {
        val patterns = listOf(
            Regex("""(?is)<article\b[^>]*>(.*?)</article>"""),
            Regex("""(?is)<div[^>]+class="[^"]*(?:article-body|article__body|story-body|story__body|post-content|entry-content)[^"]*"[^>]*>(.*?)</div>""")
        )
        val article = patterns.flatMap { pattern -> pattern.findAll(html).map { cleanHtml(it.groupValues[1]) }.toList() }
            .filter { it.length >= 180 }.maxByOrNull { it.length }.orEmpty()
        if (article.isNotBlank()) return article
        val isArticle = Regex("""(?is)<meta\b[^>]*(?:property|name)="(?:og:type|article:published_time|datepublished)"[^>]*content="(?:article|[^"]{8,})"""").containsMatchIn(html)
        if (isArticle) {
            val main = Regex("""(?is)<main\b[^>]*>(.*?)</main>""").find(html)?.groupValues?.get(1)
                ?: Regex("""(?is)<body\b[^>]*>(.*?)</body>""").find(html)?.groupValues?.get(1)
            val cleaned = main?.let(::cleanHtml).orEmpty()
            if (cleaned.length >= 180) return cleaned
        }
        return ""
    }

    private fun cleanHtml(value: String): String = value
        .replace(Regex("""(?is)<!--.*?-->"""), " ")
        .replace(Regex("""(?is)<(script|style|noscript|svg|nav|footer|header|aside|form|button)[^>]*>.*?</\1>"""), " ")
        .replace(Regex("""(?i)<br\s*/?>|</(p|div|li|h[1-6]|tr|article|section)>"""), "\n")
        .replace(Regex("""(?s)<[^>]+>"""), " ")
        .replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "'").replace("&#39;", "'")
        .replace(Regex("""[\t\x0B\f\r ]+"""), " ")
        .replace(Regex(""" *\n *"""), "\n").trim()
}

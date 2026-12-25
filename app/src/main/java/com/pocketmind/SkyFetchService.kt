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
 * Local web-research pipeline inspired by Anyfetch: federated search, bounded page fetching,
 * readable-text extraction, query-focused passage ranking, and a short in-memory page cache.
 * It runs inside PocketMind; no SearXNG server, browser app, API key, or AI call is required.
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
    private val yahooEndpoint: String = "https://search.yahoo.com/rss"
) {
    private data class PageCacheEntry(val savedAt: Long, val text: String)
    private val pageCache = ConcurrentHashMap<String, PageCacheEntry>()

    suspend fun research(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200) { "Search query must be 1 to 200 characters" }

        val providerResults = coroutineScope {
            val ddg = async { runCatching { searchDuckDuckGo(q) }.getOrDefault(JSONArray()) }
            val yahoo = async { runCatching { searchYahoo(q) }.getOrDefault(JSONArray()) }
            listOf(ddg.await(), yahoo.await())
        }
        val merged = mergeResults(providerResults)
        if (merged.length() == 0) {
            throw IllegalStateException("SkyFetch could not retrieve results from its public search sources. Try again later.")
        }

        val pages = coroutineScope {
            (0 until minOf(merged.length(), 3)).mapNotNull { index ->
                val item = merged.optJSONObject(index) ?: return@mapNotNull null
                async {
                    val page = fetchReadablePage(item.optString("url"))
                    item.optString("snippet").takeIf { page.isBlank() }.orEmpty().let { fallback ->
                        item.optString("title") to page.ifBlank { fallback }
                    }
                }
            }.map { it.await() }
        }
        val answer = extractAnswer(q, pages)
        JSONObject()
            .put("provider", "skyfetch")
            .put("query", q)
            .put("count", merged.length())
            .put("answer", answer)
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
            val target = runCatching {
                val parsed = raw.toHttpUrl()
                parsed.queryParameter("uddg") ?: parsed.toString()
            }.getOrNull() ?: raw.takeIf { it.startsWith("https://") } ?: continue
            val safe = safeHttpsUrl(target) ?: continue
            val title = cleanHtml(match.groupValues[2]).take(180)
            if (title.isBlank()) continue
            rows.put(JSONObject().put("title", title).put("url", safe.toString())
                .put("snippet", if (snippets.hasNext()) snippets.next() else ""))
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
            if (title.isNotBlank()) rows.put(JSONObject()
                .put("title", title).put("url", safe.toString()).put("snippet", snippet))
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
                merged.put(JSONObject()
                    .put("title", item.optString("title").take(180))
                    .put("url", url.toString())
                    .put("snippet", item.optString("snippet").take(600)))
                if (merged.length() >= 5) return merged
            }
        }
        return merged
    }

    private fun fetchReadablePage(rawUrl: String): String {
        val initial = safeHttpsUrl(rawUrl) ?: return ""
        val now = System.currentTimeMillis()
        pageCache[initial.toString()]?.takeIf { now - it.savedAt < 15L * 60L * 1000L }?.let { return it.text }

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
                val text = cleanHtml(bytes.toString(Charsets.UTF_8.name())).take(18000)
                if (text.isNotBlank()) {
                    if (pageCache.size > 40) {
                        val oldest = pageCache.entries.minByOrNull { entry -> entry.value.savedAt }?.key
                        if (oldest != null) pageCache.remove(oldest)
                    }
                    pageCache[initial.toString()] = PageCacheEntry(now, text)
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

    private fun cleanHtml(value: String): String = value
        .replace(Regex("(?is)<(script|style|noscript|svg|nav|footer|header)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|tr|article|section)>"), "\n")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&#160;", " ").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("""[\t\x0B\f\r ]+"""), " ")
        .replace(Regex(""" *\n *"""), "\n").trim()
}

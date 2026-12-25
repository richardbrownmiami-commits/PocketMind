package com.pocketmind

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Inet4Address
import java.net.Inet6Address
import java.util.concurrent.TimeUnit

/** Bounded public-web access. Returned page/search text is untrusted and guarded by AgentRunner. */
class WebToolService(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build(),
    private val apiKeyProvider: () -> String? = { null },
    private val providerProvider: () -> String = { "DUCKDUCKGO" },
    private val fallbackApiKeyProvider: (String) -> String? = { apiKeyProvider() },
    private val hostAllowed: (String) -> Boolean = { host -> PublicHostPolicy.isPublicHost(host) },
    private val braveSearchEndpoint: String = "https://api.search.brave.com/res/v1/web/search",
    private val tavilySearchEndpoint: String = "https://api.tavily.com/search",
    private val duckDuckGoSearchEndpoint: String = "https://html.duckduckgo.com/html/",
    private val searxInstancesEndpoint: String = "https://searx.space/data/instances.json"
) {
    private data class BoundedResponse(val text: String, val contentType: String)
    @Volatile private var cachedSearxInstances: Pair<Long, List<String>>? = null

    suspend fun search(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200) { "Search query must be 1 to 200 characters" }
        val selected = providerProvider().uppercase()
        val order = when (selected) {
            "BRAVE" -> listOf("BRAVE", "TAVILY", "DUCKDUCKGO")
            "TAVILY" -> listOf("TAVILY", "BRAVE", "DUCKDUCKGO")
            else -> listOf("DUCKDUCKGO", "BRAVE", "TAVILY")
        }
        var lastError: Exception? = null
        for (provider in order) {
            val key = if (provider == "DUCKDUCKGO") "" else fallbackApiKeyProvider(provider)?.trim().orEmpty()
            if (provider != "DUCKDUCKGO" && key.isBlank()) continue
            try {
                val results = when (provider) {
                    "DUCKDUCKGO" -> searchDuckDuckGo(q)
                    "BRAVE" -> searchBrave(q, key)
                    else -> searchTavily(q, key)
                }
                val paidFallback = order.drop(1).any { fallbackApiKeyProvider(it)?.isNotBlank() == true }
                if (results.length() > 0 || provider == order.last() || (provider == "DUCKDUCKGO" && !paidFallback)) {
                    return@withContext JSONObject().put("provider", provider.lowercase())
                        .put("query", q).put("count", results.length()).put("results", results)
                }
            } catch (e: Exception) { lastError = e }
        }
        throw lastError ?: IllegalArgumentException("Web search is unavailable. Add a Brave or Tavily key for fallback search.")
    }


    /** Searches public SearXNG instances; tries JSON first and HTML when an instance disables JSON. */
    suspend fun searchPublicSearxng(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200) { "Search query must be 1 to 200 characters" }
        var lastError: Exception? = null
        for (base in publicSearxngInstances().take(4)) {
            try {
                val jsonResults = try { searchSearxngJson(base, q) } catch (_: Exception) { JSONArray() }
                val results = if (jsonResults.length() > 0) jsonResults else searchSearxngHtml(base, q)
                if (results.length() > 0) {
                    val answer = buildExtractiveAnswer(q, results)
                    return@withContext JSONObject().put("provider", "searxng-public")
                        .put("instance", base).put("query", q).put("count", results.length())
                        .put("answer", answer).put("results", results)
                }
            } catch (e: Exception) { lastError = e }
        }
        throw lastError ?: IllegalStateException("No public SearXNG instance returned usable search results. Try again later.")
    }

    private fun publicSearxngInstances(): List<String> {
        val now = System.currentTimeMillis()
        cachedSearxInstances?.takeIf { now - it.first < 6L * 60L * 60L * 1000L }?.let { return it.second }
        val discovered = runCatching {
            val request = Request.Builder().url(searxInstancesEndpoint).header("Accept", "application/json")
                .header("User-Agent", "PocketMind/0.3 (Android)").get().build()
            val root = JSONObject(executeBounded(request, 1024 * 1024).text)
            val instances = root.optJSONObject("instances") ?: JSONObject()
            val urls = mutableListOf<String>()
            val keys = instances.keys()
            while (keys.hasNext()) {
                val raw = keys.next().trim().trimEnd('/')
                val parsed = runCatching { raw.toHttpUrl() }.getOrNull() ?: continue
                if (parsed.scheme != "https" || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) continue
                if (hostAllowed(parsed.host)) urls += parsed.toString().trimEnd('/')
            }
            urls.distinct().take(12)
        }.getOrDefault(emptyList())
        val fallback = listOf(
            "https://metacat.online",
            "https://nyc1.sx.ggtyler.dev",
            "https://ooglester.com",
            "https://search.080609.xyz"
        )
        val selected = (discovered + fallback).distinct().filter { base ->
            runCatching { val parsed = base.toHttpUrl(); parsed.scheme == "https" && hostAllowed(parsed.host) }.getOrDefault(false)
        }
        cachedSearxInstances = now to selected
        return selected
    }


    private fun fetchReadablePage(rawUrl: String): String {
        val initial = runCatching { rawUrl.toHttpUrl() }.getOrNull() ?: return ""
        if (initial.scheme != "https" || !hostAllowed(initial.host)) return ""
        return runCatching {
            val request = Request.Builder().url(initial)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9").get().build()
            val safeClient = http.newBuilder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        PublicHostPolicy.resolvePublic(hostname)
                })
                .followRedirects(true).followSslRedirects(false).build()
            safeClient.newCall(request).execute().use { response ->
                if (response.code !in 200..299) return@use ""
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (!type.contains("text/html") && !type.contains("application/xhtml+xml") && !type.contains("text/plain")) return@use ""
                val stream = response.body?.byteStream() ?: return@use ""
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= 220 * 1024) {
                    val count = stream.read(buffer, 0, minOf(buffer.size, 220 * 1024 + 1 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                if (output.size() > 220 * 1024) return@use ""
                plainText(output.toString(Charsets.UTF_8.name())).take(18000)
            }
        }.getOrDefault("")
    }

    private fun buildExtractiveAnswer(query: String, results: JSONArray): String {
        val stop = setOf("the", "a", "an", "is", "are", "was", "were", "who", "what", "where", "when",
            "why", "how", "for", "of", "to", "in", "on", "at", "and", "or", "with", "from", "about",
            "search", "online", "web", "internet", "tell", "me", "find", "latest", "please")
        val terms = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE).findAll(query.lowercase())
            .map { it.value }.filterNot { it in stop }.toSet()
        val candidates = mutableListOf<Pair<Int, String>>()
        for (i in 0 until minOf(results.length(), 3)) {
            val item = results.optJSONObject(i) ?: continue
            val page = fetchReadablePage(item.optString("url"))
            val sourceText = page.ifBlank { item.optString("snippet") }
            val sentences = Regex("(?<=[.!?])\\\\s+|\\\\n+").split(sourceText)
            for (sentence in sentences) {
                val clean = sentence.replace(Regex("\\\\s+"), " ").trim()
                if (clean.length !in 45..420) continue
                val words = Regex("[a-z0-9]{3,}", RegexOption.IGNORE_CASE).findAll(clean.lowercase()).map { it.value }.toList()
                val score = terms.sumOf { term -> words.count { it == term } * 3 + words.count { it.startsWith(term) } } +
                    if (clean.any { it.isDigit() }) 1 else 0
                if (score > 0) candidates += score to clean
            }
        }
        val selected = candidates.sortedByDescending { it.first }.map { it.second }.distinct().take(3)
        return if (selected.isEmpty()) "" else selected.joinToString(" ")
    }

    private fun searchSearxngJson(base: String, query: String): JSONArray {
        val url = (base + "/search").toHttpUrl().newBuilder()
            .addQueryParameter("q", query).addQueryParameter("format", "json").addQueryParameter("language", "en").build()
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "PocketMind/0.3 (Android)").get().build()
        val response = executeBounded(request, 256 * 1024)
        val source = JSONObject(response.text).optJSONArray("results") ?: JSONArray()
        return normalizeSearxngResults(source)
    }

    private fun searchSearxngHtml(base: String, query: String): JSONArray {
        val url = (base + "/search").toHttpUrl().newBuilder()
            .addQueryParameter("q", query).addQueryParameter("language", "en").build()
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .header("Accept", "text/html").get().build()
        val html = executeBounded(request, 256 * 1024).text
        val rows = JSONArray()
        val articles = Regex("""(?is)<article\b[^>]*>(.*?)</article>""").findAll(html).toList()
        for (article in articles) {
            if (rows.length() >= 5) break
            val block = article.groupValues[1]
            val link = Regex("""(?is)<h[1-6][^>]*>\s*<a[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""").find(block)
                ?: Regex("""(?is)<a[^>]*href=["'](https://[^"']+)["'][^>]*>(.*?)</a>""").find(block)
                ?: continue
            val target = runCatching { link.groupValues[1].toHttpUrl() }.getOrNull() ?: continue
            if (target.scheme != "https" || !hostAllowed(target.host)) continue
            val title = plainText(link.groupValues[2]).take(180)
            if (title.isBlank()) continue
            val snippetRaw = Regex("""(?is)<(?:p|div)[^>]*class=["'][^"']*(?:content|result-content|snippet)[^"']*["'][^>]*>(.*?)</(?:p|div)>""")
                .find(block)?.groupValues?.get(1).orEmpty()
            rows.put(JSONObject().put("title", title).put("url", target.toString())
                .put("snippet", plainText(snippetRaw).take(600)))
        }
        return rows
    }

    private fun normalizeSearxngResults(source: JSONArray): JSONArray {
        val rows = JSONArray()
        val seen = mutableSetOf<String>()
        for (i in 0 until minOf(source.length(), 20)) {
            val item = source.optJSONObject(i) ?: continue
            val title = item.optString("title").trim().take(180)
            val rawUrl = item.optString("url").trim()
            val url = runCatching { rawUrl.toHttpUrl() }.getOrNull() ?: continue
            if (title.isBlank() || url.scheme != "https" || !hostAllowed(url.host) || !seen.add(url.toString())) continue
            val snippet = item.optString("content").ifBlank { item.optString("snippet") }.take(600)
            rows.put(JSONObject().put("title", title).put("url", url.toString()).put("snippet", plainText(snippet)))
            if (rows.length() >= 5) break
        }
        return rows
    }

    private fun searchBrave(query: String, key: String): JSONArray {
        val url = braveSearchEndpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).addQueryParameter("count", "5").build()
        val request = Request.Builder().url(url).header("Accept", "application/json").header("X-Subscription-Token", key).get().build()
        val source = JSONObject(executeBounded(request, 256 * 1024).text).optJSONObject("web")?.optJSONArray("results") ?: JSONArray()
        return normalizeResults(source, "description")
    }

    private fun searchTavily(query: String, key: String): JSONArray {
        val payload = JSONObject().put("api_key", key).put("query", query).put("search_depth", "basic")
            .put("max_results", 5).put("include_answer", false).toString()
        val request = Request.Builder().url(tavilySearchEndpoint).header("Accept", "application/json")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        val source = JSONObject(executeBounded(request, 256 * 1024).text).optJSONArray("results") ?: JSONArray()
        return normalizeResults(source, "content")
    }

    private fun searchDuckDuckGo(query: String): JSONArray {
        val url = duckDuckGoSearchEndpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .header("Accept", "text/html").get().build()
        val html = executeBounded(request, 256 * 1024).text
        val rows = JSONArray()
        val pattern = Regex("""(?is)<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""")
        val snippets = Regex("""(?is)<(?:a|td)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>(.*?)</(?:a|td)>""")
            .findAll(html).map { plainText(it.groupValues[1]) }.iterator()
        for (match in pattern.findAll(html).take(5)) {
            val raw = match.groupValues[1]
            val target = runCatching { raw.toHttpUrl().queryParameter("uddg") }.getOrNull() ?: raw.takeIf { it.startsWith("https://") }
            if (target.isNullOrBlank() || !target.startsWith("https://")) continue
            rows.put(JSONObject().put("title", plainText(match.groupValues[2]).take(180))
                .put("url", target.take(2048)).put("snippet", if (snippets.hasNext()) snippets.next().take(600) else ""))
        }
        return rows
    }

    private fun normalizeResults(source: JSONArray, snippetField: String): JSONArray {
        val rows = JSONArray()
        for (i in 0 until minOf(source.length(), 5)) {
            val item = source.optJSONObject(i) ?: continue
            val title = item.optString("title").take(180)
            val url = item.optString("url").take(2048)
            if (title.isNotBlank() && url.startsWith("https://")) rows.put(JSONObject()
                .put("title", title).put("url", url).put("snippet", item.optString(snippetField).take(600)))
        }
        return rows
    }

    suspend fun fetch(address: String): JSONObject = withContext(Dispatchers.IO) {
        require(address.length in 1..2048) { "URL must be 1 to 2048 characters" }
        val url = runCatching { address.trim().toHttpUrl() }.getOrNull()
            ?: throw IllegalArgumentException("Invalid URL")
        require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty()) {
            "Only public HTTPS URLs without embedded credentials are allowed"
        }
        require(hostAllowed(url.host)) { "This host is not allowed" }
        val request = Request.Builder().url(url).header("User-Agent", "PocketMind/0.3 (Android)")
            .header("Accept", "text/html,text/plain;q=0.9").get().build()
        val response = executeBounded(request, 256 * 1024)
        require(response.contentType.contains("text/html", true) ||
            response.contentType.contains("text/plain", true)) {
            "Only HTML and plain-text pages can be fetched"
        }
        val html = response.contentType.contains("text/html", ignoreCase = true)
        val title = if (html) Regex("(?is)<title[^>]*>(.*?)</title>").find(response.text)
            ?.groupValues?.get(1)?.let(::plainText).orEmpty().take(180) else ""
        val extracted = if (html) plainText(response.text) else response.text
        JSONObject().put("url", url.toString()).put("title", title)
            .put("content", extracted.take(10000)).put("truncated", extracted.length > 10000)
    }

    private fun executeBounded(request: Request, maxBytes: Int): BoundedResponse {
        // Pin validated DNS answers so OkHttp cannot resolve the hostname again to a private IP.
        val safeClient = http.newBuilder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    PublicHostPolicy.resolvePublic(hostname)
            })
            .followRedirects(false).followSslRedirects(false).build()
        safeClient.newCall(request).execute().use { response ->
            require(response.code in 200..299) { "Web request failed with HTTP ${response.code}" }
            val contentType = response.header("Content-Type").orEmpty()
            val stream = response.body?.byteStream() ?: throw IllegalArgumentException("Empty web response")
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (output.size() <= maxBytes) {
                val remaining = maxBytes + 1 - output.size()
                val count = stream.read(buffer, 0, minOf(buffer.size, remaining))
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            require(output.size() <= maxBytes) { "Web response exceeds 256 KB limit" }
            return BoundedResponse(output.toString(Charsets.UTF_8.name()), contentType)
        }
    }

    private fun plainText(value: String): String = value
        .replace(Regex("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</(p|div|li|h[1-6]|tr)>"), "\n")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
        .replace(Regex(" *\\n *"), "\n").trim()

}

internal object PublicHostPolicy {
    fun isPublicHost(host: String): Boolean = runCatching { resolvePublic(host); true }.getOrDefault(false)

    fun resolvePublic(host: String): List<InetAddress> {
        require(!host.equals("localhost", true) && !host.endsWith(".localhost", true) && !host.endsWith(".local", true))
        val addresses = InetAddress.getAllByName(host).toList()
        require(addresses.isNotEmpty() && addresses.all(::isPublicAddress)) { "Host resolves to a non-public address" }
        return addresses
    }

    fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> {
                val a = bytes[0]; val b = bytes[1]; val c = bytes[2]
                !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                    (a == 100 && b in 64..127) || (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) || (a == 192 && (b == 168 || (b == 0 && c in 0..2))) ||
                    (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) ||
                    (a == 203 && b == 0 && c == 113))
            }
            is Inet6Address -> {
                val first = bytes[0]; val second = bytes[1]
                !((first and 0xfe) == 0xfc || first == 0xff ||
                    (first == 0x20 && second == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8))
            }
            else -> false
        }
    }
}

package com.pocketmind

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** Bounded public-web access. Returned page/search text is untrusted and guarded by AgentRunner. */
class WebToolService(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build(),
    private val apiKeyProvider: () -> String? = { null },
    private val providerProvider: () -> String = { "BRAVE" },
    private val hostAllowed: (String) -> Boolean = { host -> PublicHostPolicy.isPublicHost(host) },
    private val braveSearchEndpoint: String = "https://api.search.brave.com/res/v1/web/search",
    private val tavilySearchEndpoint: String = "https://api.tavily.com/search"
) {
    private data class BoundedResponse(val text: String, val contentType: String)

    suspend fun search(query: String): JSONObject = withContext(Dispatchers.IO) {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200) { "Search query must be 1 to 200 characters" }
        val key = apiKeyProvider()?.trim().orEmpty()
        require(key.isNotEmpty() && key.length <= 512) { "Add a Brave Search or Tavily API key in Settings" }
        val provider = providerProvider().uppercase()
        val request = when (provider) {
            "BRAVE" -> {
                val url = braveSearchEndpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("q", q).addQueryParameter("count", "5").build()
                Request.Builder().url(url).header("Accept", "application/json")
                    .header("X-Subscription-Token", key).get().build()
            }
            "TAVILY" -> {
                val payload = JSONObject().put("api_key", key).put("query", q)
                    .put("search_depth", "basic").put("max_results", 5)
                    .put("include_answer", false).toString()
                Request.Builder().url(tavilySearchEndpoint).header("Accept", "application/json")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            }
            else -> throw IllegalArgumentException("Search provider must be BRAVE or TAVILY")
        }
        val body = JSONObject(executeBounded(request, 256 * 1024).text)
        val source = if (provider == "BRAVE") body.optJSONObject("web")?.optJSONArray("results")
            else body.optJSONArray("results")
        val rows = JSONArray()
        if (source != null) for (i in 0 until minOf(source.length(), 5)) {
            val item = source.optJSONObject(i) ?: continue
            val title = item.optString("title").take(180)
            val url = item.optString("url").take(2048)
            val snippet = item.optString(if (provider == "BRAVE") "description" else "content").take(600)
            if (title.isNotBlank() && url.startsWith("https://")) {
                rows.put(JSONObject().put("title", title).put("url", url).put("snippet", snippet))
            }
        }
        JSONObject().put("provider", provider.lowercase()).put("query", q)
            .put("count", rows.length()).put("results", rows)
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
        val safeClient = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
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

private object PublicHostPolicy {
fun isPublicHost(host: String): Boolean {
        if (host.equals("localhost", true) || host.endsWith(".localhost", true) ||
            host.endsWith(".local", true)) return false
        return runCatching {
            val addresses = InetAddress.getAllByName(host)
            addresses.isNotEmpty() && addresses.all { address ->
                !address.isAnyLocalAddress && !address.isLoopbackAddress &&
                    !address.isLinkLocalAddress && !address.isSiteLocalAddress &&
                    !address.isMulticastAddress
            }
        }.getOrDefault(false)
    }
}

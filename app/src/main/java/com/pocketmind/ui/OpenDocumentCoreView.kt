package com.pocketmind.ui

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import app.opendocument.core.Html
import app.opendocument.core.HtmlConfig
import app.opendocument.core.Odr
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Thin Android host for OpenDocument.core (MPL-2.0). The engine handles ODF
 * and legacy binary Office parsing/rendering; this class only copies the SAF
 * input, asks the engine for offline HTML, and serves that HTML locally.
 */
internal class OpenDocumentCoreView(context: Context) : FrameLayout(context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val token = UUID.randomUUID().toString()
    private val root = File(appContext.filesDir, "pocketmind-odr/$token")
    private var input = File(root, "source")
    private val output = File(root, "rendered")
    private var loaded: String? = null
    private var destroyed = false

    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/rendered/", WebViewAssetLoader.InternalStoragePathHandler(appContext, output))
        .build()
    private val web = WebView(context)

    init {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            loadsImagesAutomatically = true
            blockNetworkLoads = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val url = request.url
                if (url.scheme != "https" || url.host != "appassets.androidplatform.net") return denied()
                return loader.shouldInterceptRequest(url) ?: missing()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                return !(url.scheme == "https" && url.host == "appassets.androidplatform.net" &&
                    url.path?.startsWith("/rendered/") == true)
            }
        }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun load(uri: Uri, name: String, extension: String) {
        val ext = extension.lowercase()
        val identity = "$uri|$name|$ext"
        if (destroyed || loaded == identity) return
        loaded = identity
        worker.execute {
            val result = runCatching {
                require(ext.matches(Regex("[a-z0-9]{1,8}"))) { "Unsupported document extension" }
                root.deleteRecursively()
                require(root.mkdirs()) { "Cannot create document preview workspace" }
                input = File(root, "source.$ext")
                appContext.contentResolver.openInputStream(uri)?.use { source ->
                    input.outputStream().buffered().use { sink ->
                        val buffer = ByteArray(8192)
                        var size = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            size += count
                            require(size <= MAX_INPUT_BYTES) { "Document exceeds the 64 MiB preview limit" }
                            sink.write(buffer, 0, count)
                        }
                    }
                } ?: error("Cannot open the selected document")
                require(input.length() > 0L) { "The selected document is empty" }
                require(output.mkdirs()) { "Cannot create rendered document directory" }

                val renderedPages = Odr.open(input.absolutePath).use { decoded ->
                    val config = HtmlConfig().apply {
                        embedImages = true
                        embedFonts = true
                        embedShippedResources = true
                        allowExternalContent = false
                        lazyLayout = true
                        spreadsheetLimitByContent = true
                    }
                    Html.translate(decoded, config).use { service ->
                        service.bringOffline(output.absolutePath).pages().mapIndexed { index, page ->
                            val candidate = File(page.path).let { if (it.isAbsolute) it else File(output, it.path) }
                            val canonical = candidate.canonicalFile
                            require(canonical.toPath().startsWith(output.canonicalFile.toPath()) && canonical.isFile) {
                                "Renderer produced an invalid page path"
                            }
                            val filename = canonical.name
                            require(filename.matches(Regex("[A-Za-z0-9_.-]{1,128}"))) {
                                "Renderer produced an unsafe page name"
                            }
                            (page.name.ifBlank { "Page ${index + 1}" }) to filename
                        }
                    }
                }
                require(renderedPages.isNotEmpty()) { "No visual pages were produced" }
                val outputSize = output.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                require(outputSize <= MAX_OUTPUT_BYTES) { "Rendered document exceeds the preview limit" }
                writeIndex(renderedPages)
                true
            }
            main.post {
                if (destroyed) return@post
                result.fold(
                    onSuccess = { web.loadUrl("https://appassets.androidplatform.net/rendered/index.html") },
                    onFailure = { showError(it.message ?: "Unable to render this document") }
                )
            }
        }
    }

    private fun writeIndex(pages: List<Pair<String, String>>) {
        fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
        val links = if (pages.size > 1) pages.mapIndexed { index, page ->
            "<a href=\"https://appassets.androidplatform.net/rendered/${Uri.encode(page.second)}\" target=\"document\">" +
                escape(page.first.ifBlank { "Page ${index + 1}" }) + "</a>"
        }.joinToString("") else ""
        val first = Uri.encode(pages.first().second)
        val html = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; frame-src 'self'; style-src 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data: blob:">
<style>
html,body{margin:0;width:100%;height:100%;background:#eee;font:14px sans-serif}
nav{height:42px;display:flex;align-items:center;gap:12px;overflow-x:auto;padding:0 12px;background:#f7f7f7}
nav a{white-space:nowrap;color:#2456a6;text-decoration:none}
iframe{display:block;border:0;width:100%;height:calc(100% - 42px);background:white}
</style></head><body>
<nav>$links</nav>
<iframe name="document" title="Document preview" src="$first"></iframe>
</body></html>"""
        File(output, "index.html").writeText(html)
    }

    private fun showError(message: String) {
        val safe = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        web.loadDataWithBaseURL(
            null,
            "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'>" +
                "<body style='font:16px sans-serif;padding:20px;color:#8b1d1d'>" +
                "<h3>Document preview failed</h3><p>$safe</p></body>",
            "text/html", "UTF-8", null
        )
    }

    override fun onDetachedFromWindow() {
        destroyed = true
        worker.shutdownNow()
        web.stopLoading()
        web.destroy()
        root.deleteRecursively()
        super.onDetachedFromWindow()
    }

    private fun denied() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
    private fun missing() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)

    private companion object {
        const val MAX_INPUT_BYTES = 64L * 1024 * 1024
        const val MAX_OUTPUT_BYTES = 128L * 1024 * 1024
    }
}

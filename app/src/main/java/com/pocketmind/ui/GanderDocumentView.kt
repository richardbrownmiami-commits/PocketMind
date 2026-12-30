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
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Hosts Gander's MIT-licensed offline readers for legacy Office, OpenDocument,
 * EPUB and spreadsheets. The document is served only to this WebView from cache;
 * all renderer assets are bundled in the APK and all network requests are denied.
 */
internal class GanderDocumentView(context: Context) : FrameLayout(context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val token = UUID.randomUUID().toString()
    private val file = File(File(context.cacheDir, "pocketmind-gander"), "$token/document")
    private var loaded: String? = null
    private var destroyed = false

    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/gander/", GanderAssets(appContext))
        .addPathHandler("/doc/", DocumentAsset(file))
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
                if (url.scheme != "https" || url.host != "appassets.androidplatform.net") {
                    return denied()
                }
                return loader.shouldInterceptRequest(url) ?: missing()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
        }
        addView(web, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun load(uri: Uri, name: String, extension: String, page: String) {
        val ext = extension.lowercase(Locale.ROOT)
        val identity = "$uri|$name|$ext|$page"
        if (destroyed || loaded == identity) return
        loaded = identity
        worker.execute {
            val result = runCatching {
                require(ext.matches(Regex("[a-z0-9]{1,8}"))) { "Unsupported file extension" }
                file.parentFile?.mkdirs()
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    file.outputStream().buffered().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_FILE_BYTES) { "Document exceeds the 64 MiB preview limit" }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: error("Cannot open the selected document")
                require(file.length() > 0L) { "The selected document is empty" }
                if (ext in ZIP_FORMATS) validateZip(file)
                true
            }
            main.post {
                if (destroyed) return@post
                result.fold(
                    onSuccess = {
                        val safePage = when (page) {
                            "epub.html", "prose.html", "xlsx.html" -> page
                            else -> errorPage()
                        }
                        web.loadUrl(
                            "https://appassets.androidplatform.net/gander/$safePage" +
                                "?ext=$ext&name=${Uri.encode(name)}"
                        )
                    },
                    onFailure = { showError(it.message ?: "Unable to open this document") }
                )
            }
        }
    }

    private fun errorPage(): String = "prose.html"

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
        file.parentFile?.deleteRecursively()
        super.onDetachedFromWindow()
    }

    private class GanderAssets(context: Context) : WebViewAssetLoader.PathHandler {
        private val assets = context.assets

        override fun handle(path: String): WebResourceResponse? {
            if (path.isBlank() || path.startsWith("/") || path.contains('\\') ||
                path.contains('\u0000') || path.split('/').any { it.isBlank() || it == "." || it == ".." }
            ) return null
            val mime = mime(path)
            return runCatching {
                WebResourceResponse(mime.first, mime.second, assets.open("gander/$path"))
            }.getOrNull()
        }

        private fun mime(path: String): Pair<String, String?> = when (path.substringAfterLast('.', "").lowercase()) {
            "html" -> "text/html" to "UTF-8"
            "js" -> "text/javascript" to "UTF-8"
            "css" -> "text/css" to "UTF-8"
            "json" -> "application/json" to "UTF-8"
            "svg" -> "image/svg+xml" to "UTF-8"
            "png" -> "image/png" to null
            "jpg", "jpeg" -> "image/jpeg" to null
            "gif" -> "image/gif" to null
            "woff", "woff2" -> "font/woff2" to null
            else -> "application/octet-stream" to null
        }
    }

    private class DocumentAsset(private val file: File) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            if (!path.matches(Regex("file\\.[a-z0-9]{1,8}")) || !file.isFile) return null
            return runCatching {
                WebResourceResponse("application/octet-stream", null, file.inputStream().buffered())
            }.getOrNull()
        }
    }

    private fun denied() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
    private fun missing() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), null)

    private companion object {
        const val MAX_FILE_BYTES = 64L * 1024 * 1024
        const val MAX_EXPANDED_BYTES = 128L * 1024 * 1024
        const val MAX_ENTRIES = 4096
        const val MAX_ENTRY_BYTES = 32L * 1024 * 1024
        val ZIP_FORMATS = setOf("epub", "odt", "ott", "ods", "ots", "xlsb")

        fun validateZip(file: File) {
            val seen = HashSet<String>()
            var entries = 0
            var expanded = 0L
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= MAX_ENTRIES) { "Archive contains too many entries" }
                    val raw = entry.name
                    val clean = raw.removeSuffix("/")
                    require(clean.isNotBlank() && !clean.startsWith("/") && !clean.contains('\\') &&
                        !clean.contains('\u0000') && !Regex("^[A-Za-z]:").containsMatchIn(clean) &&
                        clean.split('/').none { it.isBlank() || it == "." || it == ".." } &&
                        seen.add(clean)
                    ) { "Archive contains an unsafe or duplicate path" }
                    var part = 0L
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        part += count
                        expanded += count
                        require(part <= MAX_ENTRY_BYTES && expanded <= MAX_EXPANDED_BYTES) {
                            "Archive expands beyond the preview limit"
                        }
                    }
                    zip.closeEntry()
                }
            }
            require(entries > 0) { "Invalid or unsupported document archive" }
        }
    }
}

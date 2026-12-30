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
import com.pocketmind.documents.OfficeDocumentReader
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

/**
 * Local OOXML renderer host. Only the bundled renderer, its extracted static
 * assets, and one token-scoped document are reachable from the appassets origin.
 */
internal class OfficeCanvasView(context: Context) : FrameLayout(context) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val token = java.util.UUID.randomUUID().toString()
    private val documentFile = File(File(context.cacheDir, "pocketmind-office"), "$token/document")
    private val assetHandler = RendererAssetHandler(context)
    private var loadedUri: Uri? = null
    private var loadedExtension: String? = null
    private var destroyed = false

    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", assetHandler)
        .addPathHandler("/document/", DocumentHandler(token, documentFile))
        .build()

    private val webView = WebView(context)

    init {
        webView.settings.apply {
            javaScriptEnabled = true // Required only for the bundled, offline renderer.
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
        webView.setBackgroundColor(android.graphics.Color.WHITE)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = true
        }
        addView(webView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun load(uri: Uri, extension: String) {
        if (destroyed || (loadedUri == uri && loadedExtension == extension)) return
        loadedUri = uri
        loadedExtension = extension
        io.execute {
            val result = runCatching {
                documentFile.parentFile?.mkdirs()
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: error("Cannot open the selected document")
                input.use { source ->
                    documentFile.outputStream().buffered().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= MAX_COMPRESSED_BYTES) {
                                "Document exceeds the 64 MiB preview limit"
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
                require(documentFile.length() > 0L) { "The selected document is empty" }
                // Reuse PocketMind's bounded archive/XML validator before handing
                // bytes to the renderer. This rejects oversized and malformed packages.
                documentFile.inputStream().use { OfficeDocumentReader.read(it, extension) }
                val root = RendererAssets.ensureExtracted(appContext)
                root
            }
            main.post {
                if (destroyed) return@post
                result.fold(
                    onSuccess = { root ->
                        assetHandler.rendererRoot = root
                        webView.loadUrl(
                            "https://appassets.androidplatform.net/assets/viewer.html" +
                                "?format=$extension&token=$token"
                        )
                    },
                    onFailure = { error -> showError(error.message ?: "Unable to render this document") }
                )
            }
        }
    }

    private fun showError(message: String) {
        val safe = message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        webView.loadDataWithBaseURL(
            null,
            "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'>" +
                "<body style='font:16px sans-serif;padding:20px;color:#8b1d1d'>" +
                "<h3>Document preview failed</h3><p>$safe</p></body>",
            "text/html", "UTF-8", null
        )
    }

    override fun onDetachedFromWindow() {
        destroyed = true
        io.shutdownNow()
        webView.stopLoading()
        webView.destroy()
        documentFile.parentFile?.deleteRecursively()
        super.onDetachedFromWindow()
    }

    private class RendererAssetHandler(context: Context) : WebViewAssetLoader.PathHandler {
        private val assets = context.assets
        @Volatile var rendererRoot: File? = null

        override fun handle(path: String): WebResourceResponse? {
            if (path == "viewer.html") {
                return runCatching {
                    WebResourceResponse("text/html", "UTF-8", assets.open("viewer.html"))
                }.getOrNull()
            }
            if (!path.startsWith("ooxml/")) return null
            val root = rendererRoot ?: return null
            val file = File(root, path.removePrefix("ooxml/"))
            if (!file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()) || !file.isFile) return null
            return runCatching {
                WebResourceResponse(mimeFor(path), null, file.inputStream().buffered())
            }.getOrNull()
        }

        private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
            "mjs", "js" -> "text/javascript"
            "wasm" -> "application/wasm"
            "css" -> "text/css"
            "json" -> "application/json"
            "html" -> "text/html"
            else -> "application/octet-stream"
        }
    }

    private class DocumentHandler(
        private val token: String,
        private val file: File
    ) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            if (path != "$token/file" || !file.isFile) return null
            return runCatching {
                WebResourceResponse("application/octet-stream", null, file.inputStream().buffered())
            }.getOrNull()
        }
    }

    private object RendererAssets {
        private const val VERSION = "0.80.2"
        private const val MAX_EXPANDED_BYTES = 32L * 1024 * 1024

        fun ensureExtracted(context: Context): File {
            val root = File(File(context.filesDir, "pocketmind-office"), VERSION)
            if (File(root, ".ready").isFile) return root
            val temporary = File(root.parentFile, "$VERSION.tmp")
            temporary.deleteRecursively()
            root.deleteRecursively()
            temporary.mkdirs()
            var expanded = 0L
            context.assets.open("ooxml-version.txt").bufferedReader().use {
                require(it.readText().trim() == VERSION) { "Renderer version mismatch" }
            }
            context.assets.open("ooxml.zip").use { raw ->
                ZipInputStream(raw.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val target = File(temporary, entry.name)
                        require(target.canonicalFile.toPath().startsWith(temporary.canonicalFile.toPath())) {
                            "Blocked unsafe renderer asset path"
                        }
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            target.outputStream().buffered().use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    expanded += count
                                    require(expanded <= MAX_EXPANDED_BYTES) { "Renderer asset archive exceeds its size limit" }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                    }
                }
            }
            require(temporary.renameTo(root)) { "Could not install local renderer assets" }
            File(root, ".ready").writeText(VERSION)
            root.parentFile?.listFiles()?.filter { it.isDirectory && it != root }?.forEach { it.deleteRecursively() }
            return root
        }
    }

    private companion object {
        const val MAX_COMPRESSED_BYTES = 64L * 1024 * 1024
    }
}

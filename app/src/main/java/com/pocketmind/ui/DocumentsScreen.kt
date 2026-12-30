package com.pocketmind.ui

import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketmind.documents.DocumentKind
import com.pocketmind.documents.OfficeDocumentReader
import com.pocketmind.documents.OfficeHtmlRenderer
import com.pocketmind.documents.RtfDocumentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_TEXT_PREVIEW_BYTES = 512 * 1024

/**
 * PocketMind's offline document entry point.
 *
 * Files are selected through Android's Storage Access Framework. PocketMind receives
 * access only to the file the user chooses; no storage permission is requested.
 */
@Composable
fun DocumentsScreen() {
    val context = LocalContext.current
    var selectedUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            selectedUri = uri
        }
    }

    val documentName by produceState(initialValue = "", selectedUri) {
        value = selectedUri?.let { uri ->
            withContext(Dispatchers.IO) { queryDocumentName(context.contentResolver, uri) }
        }.orEmpty()
    }
    val mimeType = remember(selectedUri) {
        selectedUri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
    }
    val kind = remember(documentName, mimeType) {
        DocumentKind.detect(documentName, mimeType)
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            "Open files stored on your device. Selected files are read locally.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = { picker.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (selectedUri == null) "Choose a document" else "Choose another document")
        }

        if (selectedUri == null) {
            Card(
                modifier = Modifier.fillMaxWidth().weight(1f),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Your documents", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Choose a PDF, text, Markdown, CSV, JSON, XML, RTF, DOCX, XLSX, PPTX, EPUB or OpenDocument file to read offline.",
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        documentName.ifBlank { selectedUri?.lastPathSegment ?: "Selected document" },
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        mimeType ?: kind.name.lowercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            when (kind) {
                DocumentKind.PDF -> PdfDocumentPreview(selectedUri!!, Modifier.weight(1f))
                DocumentKind.TEXT -> TextDocumentPreview(selectedUri!!, Modifier.weight(1f))
                DocumentKind.RTF -> RtfDocumentPreview(selectedUri!!, Modifier.weight(1f))
                DocumentKind.EPUB -> GanderDocumentPreview(
                    selectedUri!!, documentName, "epub", "epub.html", Modifier.weight(1f)
                )
                DocumentKind.WORD, DocumentKind.SPREADSHEET, DocumentKind.PRESENTATION -> {
                    val extension = documentName.substringAfterLast('.', "").lowercase()
                    when {
                        extension in setOf("docx", "docm", "dotx", "xlsx", "xlsm", "xltx", "pptx", "pptm", "ppsx", "potx") ->
                            OfficeCanvasPreview(selectedUri!!, extension, Modifier.weight(1f))
                        extension == "xlsb" ->
                            GanderDocumentPreview(selectedUri!!, documentName, extension, "xlsx.html", Modifier.weight(1f))
                        extension in setOf("doc", "dot", "xls", "xlt", "ppt", "pps", "pot", "odt", "ott", "fodt", "ods", "ots", "fods", "odp", "otp", "fodp") ->
                            OpenDocumentCorePreview(selectedUri!!, documentName, extension, Modifier.weight(1f))
                        else -> StructuredDocumentPreview(selectedUri!!, documentName, Modifier.weight(1f))
                    }
                }
                DocumentKind.UNSUPPORTED -> UnsupportedDocumentPreview(documentName.substringAfterLast('.', "unknown").uppercase())
            }
        }
    }
}




@Composable
private fun OfficeCanvasPreview(uri: Uri, extension: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context -> OfficeCanvasView(context).apply { load(uri, extension) } },
            update = { view -> view.load(uri, extension) }
        )
    }
}

@Composable
private fun OpenDocumentCorePreview(
    uri: Uri,
    name: String,
    extension: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context -> OpenDocumentCoreView(context).apply { load(uri, name, extension) } },
            update = { view -> view.load(uri, name, extension) }
        )
    }
}

@Composable
private fun GanderDocumentPreview(
    uri: Uri,
    name: String,
    extension: String,
    page: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context -> GanderDocumentView(context).apply { load(uri, name, extension, page) } },
            update = { view -> view.load(uri, name, extension, page) }
        )
    }
}

@Composable
private fun RtfDocumentPreview(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val content by produceState<String?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { RtfDocumentReader.read(context.contentResolver, uri) }
                .getOrElse { error -> "Unable to preview this RTF document: " + (error.message ?: "invalid file") }
        }
    }
    Card(modifier = modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        when (val text = content) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> SelectionContainer {
                Text(text, modifier = Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
                    fontFamily = FontFamily.SansSerif, fontSize = 15.sp, lineHeight = 22.sp)
            }
        }
    }
}

@Composable
private fun StructuredDocumentPreview(uri: Uri, name: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val extension = name.substringAfterLast('.', "").lowercase()
    val content by produceState<String?>(initialValue = null, uri, extension) {
        value = withContext(Dispatchers.IO) {
            runCatching { OfficeDocumentReader.read(context.contentResolver, uri, extension) }
                .getOrElse { error -> "Unable to preview this document: " + (error.message ?: "invalid or unsupported file") }
        }
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        when (val text = content) {
            null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            else -> AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        settings.javaScriptEnabled = false
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.loadsImagesAutomatically = false
                        settings.blockNetworkLoads = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: android.webkit.WebResourceRequest
                            ): Boolean = true
                        }
                    }
                },
                update = { webView ->
                    webView.loadDataWithBaseURL(null, OfficeHtmlRenderer.render(text, extension),
                        "text/html", "UTF-8", null)
                }
            )
        }
    }
}

@Composable
private fun UnsupportedDocumentPreview(format: String) {
    Card(
        modifier = Modifier.fillMaxSize(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(20.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Preview not available yet", style = MaterialTheme.typography.titleMedium)
            Text(
                "PocketMind does not include a visual offline reader for .$format yet.",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private data class PdfInfo(val pageCount: Int?)
private sealed interface PdfPageState {
    data object Loading : PdfPageState
    data object Failed : PdfPageState
    data class Ready(val bitmap: Bitmap) : PdfPageState
}

@Composable
private fun PdfDocumentPreview(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var pageIndex by remember(uri) { mutableIntStateOf(0) }
    val info by produceState<PdfInfo?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            PdfInfo(readPdfPageCount(context.contentResolver, uri))
        }
    }

    val pdfInfo = info
    val pageCount = pdfInfo?.pageCount

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val targetWidth = with(LocalDensity.current) { maxWidth.toPx().toInt() }
            .coerceIn(320, 2048)
        val pageState by produceState<PdfPageState>(
            initialValue = PdfPageState.Loading,
            uri,
            pageIndex,
            targetWidth,
            pageCount
        ) {
            value = when {
                pdfInfo == null -> PdfPageState.Loading
                pageCount == null || pageIndex !in 0 until pageCount ->
                    PdfPageState.Failed
                else -> withContext(Dispatchers.IO) {
                    renderPdfPage(context.contentResolver, uri, pageIndex, targetWidth)
                        ?.let { PdfPageState.Ready(it) }
                        ?: PdfPageState.Failed
                }
            }
        }
        DisposableEffect(pageState) {
            val bitmap = (pageState as? PdfPageState.Ready)?.bitmap
            onDispose { bitmap?.recycle() }
        }

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (pageCount != null && pageCount > 0)
                        "Page ${pageIndex + 1} of ${pageCount}"
                    else "PDF preview",
                    style = MaterialTheme.typography.labelLarge
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        enabled = pageIndex > 0,
                        onClick = { pageIndex-- }
                    ) { Text("Previous") }
                    TextButton(
                        enabled = info?.pageCount?.let { pageIndex < it - 1 } == true,
                        onClick = { pageIndex++ }
                    ) { Text("Next") }
                }
            }
            when {
                pdfInfo == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                pageCount == null -> PreviewMessage(
                    "This PDF could not be opened. It may be damaged, encrypted or unavailable."
                )
                pageCount == 0 -> PreviewMessage("This PDF contains no pages.")
                pageState == PdfPageState.Loading -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) { CircularProgressIndicator() }
                pageState == PdfPageState.Failed -> PreviewMessage("This PDF page could not be rendered.")
                pageState is PdfPageState.Ready -> {
                    val bitmap = (pageState as PdfPageState.Ready).bitmap
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "PDF page ${pageIndex + 1}",
                        modifier = Modifier.fillMaxSize().padding(bottom = 4.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewMessage(message: String) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp)
    ) {
        Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.Center) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private data class TextPreview(val text: String?, val truncated: Boolean)

@Composable
private fun TextDocumentPreview(uri: Uri, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preview by produceState<TextPreview?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            readTextPreview(context.contentResolver, uri)
        }
    }
    val currentPreview = preview
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        when {
            currentPreview == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            currentPreview.text == null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                Text("This text file could not be read.")
            }
            else -> Column(Modifier.fillMaxSize().padding(12.dp)) {
                if (currentPreview.truncated) {
                    Text(
                        "Showing the first 512 KB.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SelectionContainer {
                    Text(
                        currentPreview.text,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            }
        }
    }
}

private fun queryDocumentName(resolver: ContentResolver, uri: Uri): String {
    val fromProvider = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull()
    return fromProvider?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Selected document"
}

private fun readPdfPageCount(resolver: ContentResolver, uri: Uri): Int? = runCatching {
    val descriptor = resolver.openFileDescriptor(uri, "r") ?: return null
    descriptor.use { pfd ->
        PdfRenderer(pfd).use { renderer -> renderer.pageCount }
    }
}.getOrNull()

private fun renderPdfPage(
    resolver: ContentResolver,
    uri: Uri,
    pageIndex: Int,
    requestedWidth: Int
): Bitmap? = runCatching {
    val descriptor = resolver.openFileDescriptor(uri, "r") ?: return null
    descriptor.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
            if (pageIndex !in 0 until renderer.pageCount) return null
            renderer.openPage(pageIndex).use { page ->
                val width = requestedWidth.coerceIn(320, 2048)
                val height = (width.toLong() * page.height / page.width)
                    .coerceIn(1L, 4096L).toInt()
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } catch (error: Throwable) {
                    bitmap.recycle()
                    throw error
                }
            }
        }
    }
}.getOrNull()

private fun readTextPreview(resolver: ContentResolver, uri: Uri): TextPreview {
    return runCatching {
        val input = resolver.openInputStream(uri) ?: return TextPreview(null, false)
        input.use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (total <= MAX_TEXT_PREVIEW_BYTES) {
                val count = stream.read(
                    buffer,
                    0,
                    minOf(buffer.size, MAX_TEXT_PREVIEW_BYTES + 1 - total)
                )
                if (count < 0) break
                output.write(buffer, 0, count)
                total += count
            }
            val bytes = output.toByteArray()
            val visibleBytes = bytes.copyOf(minOf(bytes.size, MAX_TEXT_PREVIEW_BYTES))
            TextPreview(
                text = String(visibleBytes, Charsets.UTF_8),
                truncated = bytes.size > MAX_TEXT_PREVIEW_BYTES
            )
        }
    }.getOrElse { TextPreview(null, false) }
}

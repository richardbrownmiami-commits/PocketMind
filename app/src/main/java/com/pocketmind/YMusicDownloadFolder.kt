package com.pocketmind

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract

/** SAF-backed access to the user-selected, shared YMusic download folder. */
object YMusicDownloadFolder {
    private const val PREFS = "ymusic_downloads"
    private const val KEY_TREE_URI = "tree_uri"

    fun save(context: Context, uri: Uri) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TREE_URI, uri.toString()).apply()
    }

    fun uri(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null)?.let(Uri::parse)

    data class Track(val uri: Uri, val name: String, val title: String, val artist: String)

    /** Finds audio/video files directly inside the selected folder. */
    fun search(context: Context, query: String): List<Track> {
        val tree = uri(context) ?: return emptyList()
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
            ?: return emptyList()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val terms = query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        if (terms.isEmpty()) return emptyList()
        val matches = mutableListOf<Track>()
        context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val mime = cursor.getString(mimeCol).orEmpty()
                if (!mime.startsWith("audio/") && !mime.startsWith("video/")) continue
                val name = cursor.getString(nameCol) ?: continue
                val id = cursor.getString(idCol) ?: continue
                val fileUri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                var title = name.substringBeforeLast('.', name)
                var artist = ""
                runCatching {
                    MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(context, fileUri)
                        title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                            ?.takeIf(String::isNotBlank) ?: title
                        artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
                    }
                }
                val searchable = "$name $title $artist".lowercase()
                if (terms.all { it in searchable }) matches += Track(fileUri, name, title, artist)
            }
        }
        return matches
    }
}

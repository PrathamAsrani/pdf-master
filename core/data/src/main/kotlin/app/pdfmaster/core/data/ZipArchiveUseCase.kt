package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Something the user added to the archive: one file, or a folder with everything in it. */
data class ZipSource(
    val label: String,
    val isFolder: Boolean,
    val items: List<ZipItem>,
) {
    val fileCount: Int get() = items.count { !it.isDirectory }
    val totalBytes: Long get() = items.sumOf { it.size }
}

data class ZipResult(val entries: Int, val bytesIn: Long, val bytesOut: Long)

/**
 * Create ZIP, the Android half: reading what the pickers handed over and
 * streaming the archive into the place the user chose. Files are read through
 * the one-time grants the system pickers give — no storage permission — and
 * the archive is written straight to its destination, so zipping a 4 GB video
 * does not first need 4 GB free in the app's own storage.
 */
class ZipArchiveUseCase(private val context: Context) {

    /** Picked files, each with its name and size. Unreadable ones are left out. */
    suspend fun describeFiles(uris: List<Uri>): List<ZipSource> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri ->
            val (name, size) = nameAndSize(uri) ?: return@mapNotNull null
            ZipSource(name, isFolder = false, items = listOf(ZipItem(name, size, source = uri.toString())))
        }
    }

    /** A picked folder, walked to the bottom: every file, and every empty folder, under its own name. */
    suspend fun describeFolder(tree: Uri): ZipSource? = withContext(Dispatchers.IO) {
        runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val rootName = displayName(DocumentsContract.buildDocumentUriUsingTree(tree, rootId)) ?: "Folder"
            val items = mutableListOf<ZipItem>()
            walk(tree, rootId, rootName, items, depth = 0)
            ZipSource(rootName, isFolder = true, items = items)
        }.getOrNull()
    }

    private suspend fun walk(tree: Uri, parentId: String, path: String, out: MutableList<ZipItem>, depth: Int) {
        if (depth > MAX_DEPTH || !currentCoroutineContext().isActive) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        var any = false
        context.contentResolver.query(children, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                any = true
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walk(tree, id, "$path/$name", out, depth + 1)
                } else {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    out += ZipItem("$path/$name", if (c.isNull(3)) 0 else c.getLong(3), source = uri.toString())
                }
            }
        }
        // An empty folder is kept, so unzipping gives back the same tree.
        if (!any) out += ZipItem(path, isDirectory = true)
    }

    /**
     * Writes [sources] as one archive into [destination]. A failure or a
     * cancel deletes the half-written file rather than leaving a broken ZIP
     * with a real-looking name where the user saved it.
     */
    suspend fun create(
        sources: List<ZipSource>,
        destination: Uri,
        compression: ZipCompression,
        onProgress: (Long, Long) -> Unit,
    ): Result<ZipResult> = withContext(Dispatchers.IO) {
        val items = ZipWriter.plan(sources.flatMap { it.items })
        val total = items.sumOf { it.size }
        val scope = currentCoroutineContext()
        runCatching {
            val out = context.contentResolver.openOutputStream(destination, "wt") ?: error("That place could not be written to.")
            val entries = out.use { stream ->
                ZipWriter.write(
                    out = stream,
                    items = items,
                    compression = compression,
                    open = { item -> runCatching { context.contentResolver.openInputStream(Uri.parse(item.source)) }.getOrNull() },
                    onProgress = { done -> onProgress(done, total) },
                    isCancelled = { !scope.isActive },
                )
            }
            ZipResult(entries, total, nameAndSize(destination)?.second ?: 0)
        }.onFailure {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, destination) }
        }
    }

    private fun nameAndSize(uri: Uri): Pair<String, Long>? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getString(0) ?: uri.lastPathSegment ?: "file"
            val size = if (c.isNull(1)) 0L else c.getLong(1)
            name to size
        }
    }.getOrNull()

    private fun displayName(uri: Uri): String? = nameAndSize(uri)?.first

    private companion object {
        /** Deeper than any real folder tree; a loop of links stops here. */
        const val MAX_DEPTH = 40
    }
}

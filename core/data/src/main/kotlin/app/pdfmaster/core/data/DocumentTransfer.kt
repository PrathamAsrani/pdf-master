package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Hands a document's bytes to somewhere outside the app: a location the user
 * picked in the system "Save as" dialog, or another app through the share
 * sheet. Both work for files the app made and for files opened from elsewhere.
 *
 * The destination is always one the user chose; the app never writes into
 * shared storage on its own and needs no storage permission to do this.
 */
class DocumentTransfer(
    private val context: Context,
    private val documents: DocumentSource,
    private val storage: FileStorage,
) {

    /** Copies [document] to [destination]. False if either end could not be opened. */
    suspend fun saveAs(document: PdfFile, destination: Uri): Boolean =
        copy(destination) { documents.openInputStream(document) }

    /** Copies a file in app storage — an unlocked copy, say — to [destination]. */
    suspend fun saveAs(file: File, destination: Uri): Boolean =
        copy(destination) { file.inputStream() }

    /** A content URI another app can read, or null if the document's bytes are gone. */
    suspend fun shareUri(document: PdfFile): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val path = document.path
            if (path != null) {
                storage.shareUri(File(path))
            } else {
                documents.openInputStream(document)?.let { storage.shareUri(document.name, it) }
            }
        }.getOrNull()
    }

    /**
     * Writes each of [files] into a folder the user picked with the system's
     * folder chooser. That chooser grants access to exactly that folder, so
     * saving a batch of pictures needs no storage permission either. Returns
     * how many were written; the provider renames any that clash with a file
     * already there rather than replacing it.
     */
    suspend fun saveToFolder(files: List<File>, folder: Uri, mimeType: String): Int = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val parent = runCatching {
            DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        }.getOrNull() ?: return@withContext 0
        files.count { file ->
            runCatching {
                val target = DocumentsContract.createDocument(resolver, parent, mimeType, file.name)
                    ?: return@runCatching false
                resolver.openOutputStream(target, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                    ?: return@runCatching false
                true
            }.getOrDefault(false)
        }
    }

    /** Copies one file in app storage to [destination], as [saveAs] does for a document. */
    suspend fun saveFile(file: File, destination: Uri): Boolean = copy(destination) { file.inputStream() }

    /** Content URIs another app can read, for sharing several files at once. */
    suspend fun shareUris(files: List<File>): List<Uri> = withContext(Dispatchers.IO) {
        files.mapNotNull { runCatching { storage.shareUri(it) }.getOrNull() }
    }

    private suspend fun copy(destination: Uri, source: () -> InputStream?): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            // "wt" truncates: saving over an existing, longer file must not leave its tail behind.
            val output = context.contentResolver.openOutputStream(destination, "wt") ?: return@runCatching false
            val input = source() ?: return@runCatching false.also { output.close() }
            input.use { from -> output.use { to -> from.copyTo(to) } }
            true
        }.getOrDefault(false)
    }
}

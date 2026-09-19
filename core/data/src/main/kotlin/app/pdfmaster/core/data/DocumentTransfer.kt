package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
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

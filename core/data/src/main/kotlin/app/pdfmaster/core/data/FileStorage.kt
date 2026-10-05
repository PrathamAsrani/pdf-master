package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Every byte this app holds lives under its own private directory. Picked images
 * are copied in once; the original in the user's gallery is never modified and
 * never read again.
 */
class FileStorage(private val context: Context) {

    /** Camera captures and copies of picked images, i.e. work in progress. */
    val pagesDir: File get() = File(context.filesDir, "pages").apply { mkdirs() }

    /** Finished PDFs. */
    val documentsDir: File get() = File(context.filesDir, "documents").apply { mkdirs() }

    /** Short-lived copies handed to another app through the share sheet. */
    val shareDir: File get() = File(context.cacheDir, "share").apply { mkdirs() }

    /**
     * Decrypted copies of password-protected PDFs, kept only while the reader
     * has one open. Private to the app, and cleared on the next launch if the
     * reader never got to delete its copy.
     */
    val unlockedDir: File get() = File(context.cacheDir, "unlocked").apply { mkdirs() }

    /**
     * Rendered first pages for the file list. A cache, not data: deleting the
     * folder costs a re-render and nothing else.
     */
    val thumbnailsDir: File get() = File(context.cacheDir, "thumbnails").apply { mkdirs() }

    /**
     * PDF to JPG's working folder: a readable copy of the source and the
     * pictures written from it, until they are saved or shared. A cache,
     * cleared when the screen closes and again on the next launch.
     */
    val imageExportDir: File get() = File(context.cacheDir, "pdf-images").apply { mkdirs() }

    /** Pictures placed into a document, kept for as long as the document is. */
    val imagesDir: File get() = File(context.filesDir, "images").apply { mkdirs() }

    fun newImageFile(extension: String = "img"): File =
        File(imagesDir, "image_${System.currentTimeMillis()}_${(0..9999).random()}.$extension")

    fun newPageFile(extension: String = "jpg"): File =
        File(pagesDir, "page_${System.currentTimeMillis()}_${(0..9999).random()}.$extension")

    /**
     * Copies a picked image into app storage. The content URI is read exactly
     * once, here, with the one-shot permission the picker granted.
     */
    fun importImage(uri: Uri): File? {
        val target = newPageFile()
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            target
        }.getOrNull()
    }

    /** A default document name: Scan-2026-08-15.pdf, de-duplicated if it exists. */
    fun suggestedDocumentName(): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var candidate = "Scan-$date"
        var index = 2
        while (File(documentsDir, "$candidate.pdf").exists()) {
            candidate = "Scan-$date-$index"
            index++
        }
        return candidate
    }

    fun documentFile(fileName: String): File = File(documentsDir, fileName)

    /**
     * A file in the documents directory called [base].[extension], with a number
     * appended if that name is taken. Converting the same file twice should
     * produce a second document, not silently replace the first.
     */
    fun uniqueFile(base: String, extension: String): File {
        val safe = base.replace(Regex("[/\\\\:*?\"<>|]"), "-").take(80).trim().ifBlank { "Converted" }
        var candidate = File(documentsDir, "$safe.$extension")
        var index = 2
        while (candidate.exists()) {
            candidate = File(documentsDir, "$safe-$index.$extension")
            index++
        }
        return candidate
    }

    /** The name the picker shows for a document the user chose from elsewhere. */
    fun displayNameFor(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    /** A content URI another app can read, valid only for the share it was made for. */
    fun shareUri(file: File): Uri {
        val copy = File(shareDir, file.name)
        if (file.parentFile != shareDir) {
            file.copyTo(copy, overwrite = true)
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
    }

    /** A share URI for bytes that are not a file here yet, such as a document opened from elsewhere. */
    fun shareUri(fileName: String, input: java.io.InputStream): Uri {
        val copy = File(shareDir, fileName.replace(Regex("[/\\\\]"), "-"))
        input.use { source -> copy.outputStream().use { source.copyTo(it) } }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
    }

    fun clearShareCache() {
        runCatching { shareDir.listFiles()?.forEach { it.delete() } }
    }

    fun clearUnlockedCache() {
        runCatching { unlockedDir.listFiles()?.forEach { it.delete() } }
    }

    fun clearImageExportCache() {
        runCatching { imageExportDir.listFiles()?.forEach { it.deleteRecursively() } }
    }

    fun deletePageFiles(paths: Collection<String>) {
        paths.forEach { path ->
            val file = File(path)
            if (file.parentFile == pagesDir) runCatching { file.delete() }
        }
    }
}

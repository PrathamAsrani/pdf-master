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

    /** A content URI another app can read, valid only for the share it was made for. */
    fun shareUri(file: File): Uri {
        val copy = File(shareDir, file.name)
        if (file.parentFile != shareDir) {
            file.copyTo(copy, overwrite = true)
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
    }

    fun clearShareCache() {
        runCatching { shareDir.listFiles()?.forEach { it.delete() } }
    }

    fun deletePageFiles(paths: Collection<String>) {
        paths.forEach { path ->
            val file = File(path)
            if (file.parentFile == pagesDir) runCatching { file.delete() }
        }
    }
}

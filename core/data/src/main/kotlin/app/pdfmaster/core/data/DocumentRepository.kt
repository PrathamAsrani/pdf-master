package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfPageRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Reads a document's bytes wherever it lives. The caller closes the stream. */
fun interface DocumentSource {
    fun openInputStream(document: PdfFile): InputStream?
}

/** What opening a PDF for reading came to. */
sealed interface PdfOpenResult {
    class Opened(val renderer: PdfPageRenderer) : PdfOpenResult
    data object NeedsPassword : PdfOpenResult
    data object Failed : PdfOpenResult
}

/**
 * The library of PDFs on this device, held as a small JSON index beside the
 * files themselves. There is no database because there is no query beyond
 * "list them, newest first" and "filter by name" — and no server, ever.
 */
class DocumentRepository(
    private val context: Context,
    private val storage: FileStorage,
) : DocumentSource {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val indexFile: File get() = File(context.filesDir, "library.json")
    private val writeLock = Mutex()

    private val _documents = MutableStateFlow<List<PdfFile>>(emptyList())
    val documents: StateFlow<List<PdfFile>> = _documents.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        val loaded = runCatching {
            if (!indexFile.exists()) emptyList()
            else json.decodeFromString<List<PdfFile>>(indexFile.readText())
        }.getOrDefault(emptyList())

        // Drop entries whose file the user removed from outside the app.
        val alive = loaded.filter { doc ->
            doc.externalUri != null || doc.path?.let { File(it).exists() } == true
        }
        _documents.value = alive.sortedByDescending { maxOf(it.createdAt, it.lastOpenedAt) }
        if (alive.size != loaded.size) persist()
    }

    suspend fun add(document: PdfFile) = mutate { current ->
        listOf(document) + current.filterNot { it.id == document.id }
    }

    suspend fun rename(id: String, newName: String) = mutate { current ->
        current.map { doc ->
            if (doc.id != id) doc else {
                val trimmed = newName.trim().removeSuffix(".pdf").ifBlank { doc.name.removeSuffix(".pdf") }
                val target = "$trimmed.pdf"
                val movedPath = doc.path?.let { oldPath ->
                    val old = File(oldPath)
                    val new = File(old.parentFile, target)
                    if (old.exists() && old.renameTo(new)) new.absolutePath else oldPath
                }
                doc.copy(name = target, path = movedPath)
            }
        }
    }

    suspend fun delete(id: String) = mutate { current ->
        current.firstOrNull { it.id == id }?.path?.let { runCatching { File(it).delete() } }
        current.filterNot { it.id == id }
    }

    /** A protected file's page count is only known once it has been unlocked. */
    suspend fun recordPageCount(id: String, pageCount: Int) = mutate { current ->
        current.map { doc -> if (doc.id == id) doc.copy(pageCount = pageCount) else doc }
    }

    suspend fun recordOpened(id: String, page: Int) = mutate { current ->
        current.map { doc ->
            if (doc.id == id) {
                doc.copy(lastReadPage = page.coerceAtLeast(0), lastOpenedAt = System.currentTimeMillis())
            } else {
                doc
            }
        }
    }

    /**
     * Registers a document the user opened from elsewhere on the device so the
     * reader can restore its page. Only the URI and the reading position are
     * kept — the file itself stays where it is.
     */
    suspend fun registerExternal(uri: Uri, name: String, pageCount: Int): PdfFile {
        val existing = _documents.value.firstOrNull { it.externalUri == uri.toString() }
        if (existing != null) return existing
        val document = PdfFile(
            id = UUID.randomUUID().toString(),
            name = name,
            externalUri = uri.toString(),
            pageCount = pageCount,
            createdAt = System.currentTimeMillis(),
            lastOpenedAt = System.currentTimeMillis(),
        )
        add(document)
        return document
    }

    /**
     * Takes a PDF the user picked from elsewhere on the device: reads its page
     * count, keeps the long-lived read permission the picker granted, and files
     * a pointer to it. The document is not copied — it stays where the user put it.
     * A password-protected file is filed too, with its page count unknown until
     * the reader unlocks it.
     */
    suspend fun importExternal(uri: Uri): PdfFile? = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }

        val name = displayName(uri) ?: "Document.pdf"
        when (val opened = open { context.contentResolver.openFileDescriptor(uri, "r") }) {
            is PdfOpenResult.Opened -> opened.renderer.use { it.pageCount }
                .takeIf { it > 0 }
                ?.let { registerExternal(uri, name, it) }
            PdfOpenResult.NeedsPassword -> registerExternal(uri, name, pageCount = 0)
            PdfOpenResult.Failed -> null
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

    fun byId(id: String): PdfFile? = _documents.value.firstOrNull { it.id == id }

    /** Opens a renderer for a document. The caller closes the renderer it is given. */
    suspend fun openRenderer(document: PdfFile): PdfOpenResult = withContext(Dispatchers.IO) {
        open {
            when {
                document.path != null ->
                    ParcelFileDescriptor.open(File(document.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
                document.externalUri != null ->
                    context.contentResolver.openFileDescriptor(Uri.parse(document.externalUri), "r")
                else -> null
            }
        }
    }

    /** Opens a renderer for a file in app storage, such as an unlocked copy. */
    suspend fun openRenderer(file: File): PdfOpenResult = withContext(Dispatchers.IO) {
        open { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
    }

    /**
     * The platform renderer refuses an encrypted file with a SecurityException;
     * that, and only that, means a password is needed.
     */
    private fun open(descriptor: () -> ParcelFileDescriptor?): PdfOpenResult {
        val opened = runCatching(descriptor).getOrNull() ?: return PdfOpenResult.Failed
        return try {
            PdfOpenResult.Opened(PdfPageRenderer(opened))
        } catch (_: SecurityException) {
            runCatching { opened.close() }
            PdfOpenResult.NeedsPassword
        } catch (_: Exception) {
            runCatching { opened.close() }
            PdfOpenResult.Failed
        }
    }

    override fun openInputStream(document: PdfFile): InputStream? = runCatching {
        when {
            document.path != null -> File(document.path!!).inputStream()
            document.externalUri != null -> context.contentResolver.openInputStream(Uri.parse(document.externalUri))
            else -> null
        }
    }.getOrNull()

    private suspend fun mutate(block: (List<PdfFile>) -> List<PdfFile>) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            _documents.value = block(_documents.value)
                .sortedByDescending { maxOf(it.createdAt, it.lastOpenedAt) }
            persist()
        }
    }

    private fun persist() {
        runCatching { indexFile.writeText(json.encodeToString(_documents.value)) }
    }
}

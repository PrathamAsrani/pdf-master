package app.pdfmaster.core.data

import android.content.Context
import app.pdfmaster.core.ai.DocumentInsight
import app.pdfmaster.core.ai.OnDeviceAnalyzer
import app.pdfmaster.core.ai.PageAnalyzer
import app.pdfmaster.core.ai.PageContent
import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Reads an open document once, on this device, and keeps the result.
 *
 * The pass is expensive — OCR on a phone is roughly a second a page — so it runs
 * exactly once per document and the outcome is cached beside the library index.
 * Reopening a document it has already read costs a file read.
 *
 * Cached output lives in the app's private storage and is deleted with the app,
 * like everything else here. It never leaves the device; there is nothing in
 * this class that could send it anywhere.
 */
class DocumentInsightRepository(
    private val context: Context,
    private val documents: DocumentRepository,
    private val analyzerFactory: (Context) -> PageAnalyzer = { OnDeviceAnalyzer(it) },
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val lock = Mutex()

    private val directory: File get() = File(context.filesDir, "insights").apply { mkdirs() }

    private fun fileFor(documentId: String) = File(directory, "$documentId.json")

    /** The stored reading of this document, if it has already been read. */
    suspend fun cached(documentId: String): DocumentInsight? = withContext(Dispatchers.IO) {
        val file = fileFor(documentId)
        if (!file.exists()) return@withContext null
        runCatching { json.decodeFromString<DocumentInsight>(file.readText()) }.getOrNull()
    }

    /**
     * Reads the document, page by page, reporting progress as it goes.
     *
     * Cancelling the caller's scope — closing the reader mid-pass — stops the
     * work at the next page boundary rather than running on in the background.
     */
    suspend fun analyze(
        document: PdfFile,
        onProgress: (analyzed: Int, total: Int) -> Unit = { _, _ -> },
    ): DocumentInsight = lock.withLock {
        cached(document.id)?.let { return@withLock it }

        val renderer = documents.openRenderer(document)
            ?: return@withLock DocumentInsight.empty(document.id)

        val analyzer = analyzerFactory(context)
        try {
            val total = withContext(Dispatchers.IO) { renderer.pageCount }
            val toRead = total.coerceAtMost(MAX_PAGES)
            val pages = mutableListOf<PageContent>()

            for (index in 0 until toRead) {
                coroutineContext.ensureActive()
                val bitmap = withContext(Dispatchers.IO) {
                    renderer.renderPage(index, ANALYSIS_WIDTH_PX)
                }
                if (bitmap != null) {
                    pages += analyzer.analyze(index, bitmap)
                    bitmap.recycle()
                }
                onProgress(index + 1, toRead)
            }

            DocumentInsight(
                documentId = document.id,
                pages = pages,
                analyzedAt = System.currentTimeMillis(),
                totalPages = total,
            ).also { save(it) }
        } finally {
            runCatching { analyzer.close() }
            runCatching { renderer.close() }
        }
    }

    private suspend fun save(insight: DocumentInsight) = withContext(Dispatchers.IO) {
        runCatching { fileFor(insight.documentId).writeText(json.encodeToString(insight)) }
        Unit
    }

    /** Called when a document is deleted, so its reading does not outlive it. */
    suspend fun forget(documentId: String) = withContext(Dispatchers.IO) {
        runCatching { fileFor(documentId).delete() }
        Unit
    }

    private companion object {
        /**
         * Wide enough for OCR to resolve body text on a phone photo, small
         * enough that a page bitmap stays well under the heap budget.
         */
        const val ANALYSIS_WIDTH_PX = 1600

        /**
         * A hard stop. Someone opening a 400-page scan should not wait through
         * all of it; the panel says so when a document is only partly read.
         */
        const val MAX_PAGES = 40
    }
}

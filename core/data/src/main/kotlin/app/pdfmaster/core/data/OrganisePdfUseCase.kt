package app.pdfmaster.core.data

import android.content.Context
import android.net.Uri
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.ScanPage
import app.pdfmaster.core.pdf.BuildResult
import app.pdfmaster.core.pdf.PdfBuilder
import java.io.File
import android.graphics.Bitmap
import app.pdfmaster.core.pdf.PdfPageRenderer
import app.pdfmaster.core.pdf.PdfOrganiser
import app.pdfmaster.core.pdf.SourcePage
import app.pdfmaster.core.pdf.SplitPlans
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** One document taken into a merge, and what it turned out to hold. */
data class MergeSource(
    val uri: String,
    val name: String,
    val pageCount: Int,
)

/** A page in the merge, pointing back at the document it came from. */
data class MergePage(
    val source: Int,
    val pageIndex: Int,
    /** Stable across reordering, so a list can key on it. */
    val id: String = UUID.randomUUID().toString(),
)

/** How the user wants a document cut up. */
sealed interface SplitPlan {
    /** One document per range, page numbers inclusive and one-based. */
    data class Ranges(val ranges: List<IntRange>) : SplitPlan

    /** One document per page. */
    data object EveryPage : SplitPlan

    /** One document holding exactly these one-based page numbers. */
    data class Chosen(val pageNumbers: Set<Int>) : SplitPlan

    /**
     * A fixed number of documents, with every page put in one of them.
     * [fileOfPage] is indexed by zero-based page and holds a zero-based file.
     */
    data class IntoFiles(val fileCount: Int, val fileOfPage: List<Int>) : SplitPlan
}

/**
 * Merging documents and splitting one up.
 *
 * The page work is [PdfOrganiser]'s; what lives here is everything Android:
 * reading the files the picker handed over, turning a picked photograph into a
 * page, and putting the results in the library. Both directions write new
 * documents and never touch the originals — someone who merges two contracts
 * still has the two contracts.
 */
class OrganisePdfUseCase(
    private val context: Context,
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val builder: PdfBuilder = PdfBuilder(),
) {
    private val organiser = PdfOrganiser()

    /**
     * Reads what the picker handed back, far enough to say how many pages each
     * document has. A file that cannot be read is left out rather than failing
     * the whole selection — one unreadable download should not cost the other
     * nine.
     */
    suspend fun inspect(uris: List<Uri>): List<MergeSource> = withContext(Dispatchers.IO) {
        uris.mapNotNull { uri ->
            val bytes = read(uri) ?: return@mapNotNull null
            val pages = organiser.pageCount(bytes)
            if (pages == 0) return@mapNotNull null
            MergeSource(uri = uri.toString(), name = displayName(uri), pageCount = pages)
        }
    }

    /**
     * One page of a source document, rendered small for the page grid.
     *
     * Goes through the platform renderer on a copy of the file, and answers
     * null rather than throwing for anything it cannot draw — a locked
     * document, a file the picker's permission has since lapsed on.
     */
    suspend fun pagePreview(source: MergeSource, pageIndex: Int, widthPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(source.uri)
                context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                    PdfPageRenderer(descriptor).use { it.renderPage(pageIndex, widthPx) }
                }
            }.getOrNull()
        }

    /** Combines [pages] into one new document in the library. */
    suspend fun merge(
        sources: List<MergeSource>,
        pages: List<MergePage>,
        name: String,
    ): Result<PdfFile> = withContext(Dispatchers.IO) {
        runCatching {
            require(pages.isNotEmpty()) { "Choose at least one page to keep." }
            val bytes = sources.map { source ->
                read(Uri.parse(source.uri)) ?: error("${source.name} could not be read.")
            }
            val merged = organiser.merge(
                sources = bytes,
                pages = pages.map { SourcePage(source = it.source, pageIndex = it.pageIndex) },
            )
            save(merged, name, pages.size)
        }
    }

    /**
     * Cuts [document] up and puts every part in the library.
     *
     * Parts are named after the original with the pages they hold, so a folder
     * of them is still readable a week later: "Report 1-4", "Report 5-8".
     */
    suspend fun split(document: PdfFile, plan: SplitPlan): Result<List<PdfFile>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val source = documents.openInputStream(document)?.use { it.readBytes() }
                    ?: error("That document could not be read.")
                val pageCount = organiser.pageCount(source)
                require(pageCount > 1) { "This document has only one page." }

                val groups = when (plan) {
                    // The UI counts pages from one; everything below counts from zero.
                    is SplitPlan.Ranges ->
                        SplitPlans.ranges(pageCount, plan.ranges.map { (it.first - 1)..(it.last - 1) })
                    SplitPlan.EveryPage -> SplitPlans.everyPage(pageCount)
                    is SplitPlan.Chosen -> SplitPlans.chosen(pageCount, plan.pageNumbers.map { it - 1 })
                    is SplitPlan.IntoFiles -> {
                        require(SplitPlans.fileCountFits(pageCount, plan.fileCount)) {
                            "A $pageCount-page document can make between 1 and $pageCount files."
                        }
                        require(
                            SplitPlans.everyFileUsed(pageCount, plan.fileCount) {
                                plan.fileOfPage.getOrElse(it) { 0 }
                            }
                        ) { "Every file needs at least one page." }
                        SplitPlans.intoFiles(pageCount, plan.fileCount) {
                            plan.fileOfPage.getOrElse(it) { 0 }
                        }
                    }
                }
                require(groups.isNotEmpty()) { "That would not produce any pages." }

                val base = document.name.removeSuffix(".pdf")
                organiser.split(source, groups).map { part ->
                    save(part.bytes, "$base ${label(part.pageNumbers)}", part.pageNumbers.size)
                }
            }
        }

    /** "3" for one page, "1-4" for a run, "1,4,9" for a handful. */
    private fun label(pageNumbers: List<Int>): String = when {
        pageNumbers.size == 1 -> "p${pageNumbers.first()}"
        pageNumbers == (pageNumbers.first()..pageNumbers.last()).toList() ->
            "p${pageNumbers.first()}-${pageNumbers.last()}"
        pageNumbers.size <= 4 -> "p" + pageNumbers.joinToString(",")
        else -> "p${pageNumbers.first()}+${pageNumbers.size - 1}"
    }

    /**
     * Turns picked photographs into a one-page-each PDF that can join a merge.
     *
     * Built by the same [PdfBuilder] the scanner uses, so a picture added
     * during a merge becomes a page exactly as a scanned one does. The file
     * goes to the cache and is *not* put in the library: it is scaffolding for
     * this merge, and the merged document is the thing worth keeping.
     */
    suspend fun pdfFromImages(uris: List<Uri>, options: ExportOptions): MergeSource? =
        withContext(Dispatchers.IO) {
            val pages = uris.mapIndexedNotNull { index, uri ->
                runCatching {
                    val file = storage.newPageFile()
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    } ?: return@runCatching null
                    ScanPage(id = index.toLong(), imagePath = file.absolutePath)
                }.getOrNull()
            }
            if (pages.isEmpty()) return@withContext null

            val target = File(storage.shareDir, "merge_${System.currentTimeMillis()}.pdf")
            when (val result = builder.build(pages, options, target)) {
                is BuildResult.Success -> MergeSource(
                    uri = Uri.fromFile(result.file).toString(),
                    name = if (pages.size == 1) "Picture" else "${pages.size} pictures",
                    pageCount = result.pageCount,
                )
                is BuildResult.Failure -> null
            }
        }

    private suspend fun save(bytes: ByteArray, baseName: String, pageCount: Int): PdfFile {
        val target = storage.uniqueFile(baseName, "pdf")
        target.writeBytes(bytes)
        val saved = PdfFile(
            id = UUID.randomUUID().toString(),
            name = target.name,
            path = target.absolutePath,
            pageCount = pageCount,
            sizeBytes = target.length(),
            createdAt = System.currentTimeMillis(),
            lastOpenedAt = System.currentTimeMillis(),
        )
        documents.add(saved)
        return saved
    }

    private fun read(uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull()

    private fun displayName(uri: Uri): String = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "Document"
}

package app.pdfmaster.core.data

import app.pdfmaster.core.model.ExportOptions
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.ScanPage
import app.pdfmaster.core.pdf.BuildResult
import app.pdfmaster.core.pdf.PdfBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Builds the PDF, files it in the library, and releases the page images.
 * The whole operation happens on this device with no network involved, which is
 * why it can be offered with no account and no upload.
 */
class ExportPdfUseCase(
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val builder: PdfBuilder = PdfBuilder(),
) {
    suspend operator fun invoke(
        pages: List<ScanPage>,
        options: ExportOptions,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result<PdfFile> = withContext(Dispatchers.IO) {
        val target = storage.documentFile(options.safeFileName)

        when (val result = builder.build(pages, options, target, onProgress)) {
            is BuildResult.Failure -> Result.failure(IllegalStateException(result.message))
            is BuildResult.Success -> {
                val document = PdfFile(
                    id = UUID.randomUUID().toString(),
                    name = options.safeFileName,
                    path = result.file.absolutePath,
                    pageCount = result.pageCount,
                    sizeBytes = result.sizeBytes,
                    createdAt = System.currentTimeMillis(),
                    lastOpenedAt = System.currentTimeMillis(),
                )
                documents.add(document)
                storage.deletePageFiles(pages.map { it.imagePath })
                Result.success(document)
            }
        }
    }
}

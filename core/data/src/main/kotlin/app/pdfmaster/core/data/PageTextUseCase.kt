package app.pdfmaster.core.data

import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PageTextRun
import app.pdfmaster.core.pdf.PdfPageText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The text already on a page, with the geometry needed to change it.
 *
 * This is what lets the editor treat someone else's PDF as editable: tap a
 * line, and the app knows what it says, where it sits, how big it is and what
 * colour it is — enough to take it off the page and put new words in its place.
 */
class PageTextUseCase(
    private val documents: DocumentSource,
    private val reader: PdfPageText = PdfPageText(),
) {
    suspend fun runs(document: PdfFile, pageIndex: Int): List<PageTextRun> = withContext(Dispatchers.IO) {
        val bytes = runCatching { documents.openInputStream(document)?.use { it.readBytes() } }.getOrNull()
            ?: return@withContext emptyList()
        reader.runs(bytes, pageIndex)
    }
}

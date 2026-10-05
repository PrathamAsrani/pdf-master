package app.pdfmaster.core.data

import android.content.Context
import app.pdfmaster.core.model.Workbook
import app.pdfmaster.core.office.OfficeFormatException
import app.pdfmaster.core.office.SpreadsheetReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A spreadsheet opened for reading. */
data class OpenedSpreadsheet(val name: String, val sizeBytes: Long, val workbook: Workbook)

/**
 * Opens an .xlsx, .csv or .tsv for the sheet viewer. The parsing is
 * [SpreadsheetReader]'s — the same [app.pdfmaster.core.office.XlsxReader] the
 * converter uses, so what the viewer shows is what a conversion would carry.
 */
class SpreadsheetDocuments(
    private val context: Context,
    private val storage: FileStorage,
    private val reader: SpreadsheetReader = SpreadsheetReader(),
) {
    suspend fun open(source: String): Result<OpenedSpreadsheet> = withContext(Dispatchers.IO) {
        runCatching {
            val (bytes, name) = readSource(context, storage, source, MAX_INPUT_BYTES)
            val workbook = reader.read(bytes, name)
            if (workbook.sheets.isEmpty()) error("That workbook has no sheets to show.")
            OpenedSpreadsheet(name = name ?: "Spreadsheet", sizeBytes = bytes.size.toLong(), workbook = workbook)
        }.recoverCatching { error ->
            throw when (error) {
                is OfficeFormatException -> error
                is OutOfMemoryError -> IllegalStateException("That spreadsheet is too large to open.")
                else -> error
            }
        }
    }

    /** Whether a picked file is a spreadsheet this viewer reads — by its bytes, not its name. */
    suspend fun isSpreadsheet(source: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val uri = android.net.Uri.parse(source)
            val head = ByteArray(app.pdfmaster.core.model.DocumentFormat.SNIFF_BYTES)
            val read = context.contentResolver.openInputStream(uri)?.use { it.read(head) } ?: return@runCatching false
            val kind = SpreadsheetReader.detect(head.copyOf(read.coerceAtLeast(0)), storage.displayNameFor(uri))
            kind == SpreadsheetReader.Kind.XLSX || kind == SpreadsheetReader.Kind.DELIMITED || kind == SpreadsheetReader.Kind.LEGACY_XLS
        }.getOrDefault(false)
    }

    private companion object {
        const val MAX_INPUT_BYTES = 100L * 1024 * 1024
    }
}

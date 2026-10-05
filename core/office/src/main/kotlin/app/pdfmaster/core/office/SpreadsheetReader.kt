package app.pdfmaster.core.office

import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.Workbook

/**
 * Any spreadsheet into a [Workbook] for the viewer: .xlsx (Excel, and Google
 * Sheets' download), .csv and .tsv. Which one is decided by the bytes, with
 * the name consulted only for text files, where the bytes cannot say whether
 * a tab or a comma was meant.
 */
class SpreadsheetReader {

    enum class Kind { XLSX, DELIMITED, LEGACY_XLS, NOT_A_SHEET }

    fun read(bytes: ByteArray, fileName: String?): Workbook = when (detect(bytes, fileName)) {
        Kind.XLSX -> XlsxReader().read(bytes.inputStream())
        Kind.DELIMITED -> CsvReader().read(bytes, fileName)
        Kind.LEGACY_XLS -> throw OfficeFormatException(
            "This is an Excel 97–2003 .xls file. Open it in Excel or Google Sheets and save it as .xlsx to read it here.",
        )
        Kind.NOT_A_SHEET -> throw OfficeFormatException("That is not a spreadsheet or a CSV file.")
    }

    companion object {
        fun detect(bytes: ByteArray, fileName: String?): Kind {
            val head = bytes.copyOf(minOf(bytes.size, DocumentFormat.SNIFF_BYTES))
            if (head.size >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
                return if (DocumentFormat.sniff(head, fileName) == DocumentFormat.XLSX) Kind.XLSX else Kind.NOT_A_SHEET
            }
            if (head.size >= 4 && (head[0].toInt() and 0xFF) == 0xD0 && (head[1].toInt() and 0xFF) == 0xCF) {
                // An OLE2 container: a .xls, or a .doc — only the name can say which cheaply.
                val ext = fileName?.substringAfterLast('.', "")?.lowercase()
                return if (ext == "xls" || ext == "xlt") Kind.LEGACY_XLS else Kind.NOT_A_SHEET
            }
            if (head.size >= 4 && String(head, 0, 4, Charsets.ISO_8859_1) == "%PDF") return Kind.NOT_A_SHEET
            return if (looksLikeText(head)) Kind.DELIMITED else Kind.NOT_A_SHEET
        }

        /**
         * Text has no NUL bytes — except UTF-16, which is half NULs and says so
         * with a byte-order mark. An empty file is text: an empty sheet.
         */
        private fun looksLikeText(head: ByteArray): Boolean {
            if (head.size >= 2) {
                val b0 = head[0].toInt() and 0xFF
                val b1 = head[1].toInt() and 0xFF
                if ((b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)) return true
            }
            return head.none { it == 0.toByte() }
        }
    }
}

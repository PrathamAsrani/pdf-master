package app.pdfmaster.core.model

import kotlinx.serialization.Serializable

/** Page geometry in PostScript points (72 per inch), which is what PdfDocument wants. */
@Serializable
enum class PageSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    LETTER("Letter", 612, 792),

    /** Each page keeps the aspect ratio of its own image. */
    ORIGINAL("Original", 0, 0);

    val isOriginal: Boolean get() = this == ORIGINAL
}

/**
 * Quality trades file size against detail. [maxEdgePx] caps the long edge of the
 * bitmap that gets drawn into the page, [jpegQuality] the compression of the
 * image inside the PDF.
 */
@Serializable
enum class Quality(val label: String, val maxEdgePx: Int, val jpegQuality: Int) {
    SMALL("Small", 1400, 65),
    BALANCED("Balanced", 2200, 80),
    HIGH("High", 3200, 92),
}

@Serializable
data class ExportOptions(
    val fileName: String,
    val pageSize: PageSize = PageSize.A4,
    val quality: Quality = Quality.BALANCED,
) {
    /** The name with exactly one .pdf suffix, safe to use as a filename. */
    val safeFileName: String
        get() {
            val base = fileName.trim()
                .removeSuffix(".pdf")
                .removeSuffix(".PDF")
                .replace(Regex("[/\\\\:*?\"<>|]"), "-")
                .ifBlank { "Document" }
            return "$base.pdf"
        }
}

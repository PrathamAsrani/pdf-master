package app.pdfmaster.core.model

/**
 * The two image tools: pictures into a PDF, and a PDF out into pictures.
 *
 * The option sets are the ones the field has settled on — iLovePDF, img2pdf
 * and Stirling-PDF all offer the same three page choices, the same two or
 * three margins and an orientation that can follow the picture — so someone
 * arriving from any of them finds what they expect.
 */

/** The sheet each picture is placed on. */
enum class ImagePageSize {
    /** The page takes the picture's own shape. No bars, no crop. */
    FIT,
    A4,
    LETTER,
}

/**
 * Which way a fixed sheet stands. [AUTO] turns each page to match its own
 * picture, so a landscape photo is not shrunk into a portrait letterbox. It
 * means nothing for [ImagePageSize.FIT], whose page already has the picture's
 * shape.
 */
enum class ImageOrientation { AUTO, PORTRAIT, LANDSCAPE }

/** White space between the picture and the edge of the sheet, in points (72 per inch). */
enum class ImageMargin(val points: Int) {
    NONE(0),

    /** A quarter of an inch, about 6 mm. */
    SMALL(18),

    /** Half an inch, about 13 mm — room for a hole punch or a binder. */
    BIG(36),
}

data class ImagesToPdfOptions(
    val pageSize: ImagePageSize = ImagePageSize.FIT,
    val orientation: ImageOrientation = ImageOrientation.AUTO,
    val margin: ImageMargin = ImageMargin.NONE,
    /** One PDF per picture instead of one PDF holding them all. */
    val oneFilePerImage: Boolean = false,
)

/** What PDF to JPG takes out of the document. */
enum class PdfImageMode {
    /** Every chosen page drawn as a picture, text and all. */
    PAGES,

    /** The pictures the document carries, as they were put in. */
    EXTRACT,
}

/** How finely a page is drawn. 150 dpi reads well on a screen; 300 is print. */
enum class ImageResolution(val dpi: Int) {
    NORMAL(150),
    HIGH(300),
}

/**
 * The pages someone typed: "1-3, 5, 8-10".
 *
 * Parsed here rather than in a screen so the rules are tested once. A mistake
 * is reported, never quietly repaired — someone who typed 14 for a 12-page
 * document has misread something, and silently dropping it hands them fewer
 * pictures than they think they asked for.
 */
object PageSelection {

    sealed interface Result {
        /** Zero-based page indices, in document order, each once. */
        data class Valid(val pages: List<Int>) : Result
        data class Invalid(val problem: Problem) : Result
    }

    sealed interface Problem {
        data object Empty : Problem

        /** Something that is not a page number or a range: "abc", "3-", "1--4". */
        data class NotANumber(val text: String) : Problem

        /** Pages are counted from one. */
        data object Zero : Problem
        data class PastTheEnd(val page: Int, val pageCount: Int) : Problem

        /** "9-4": probably meant 4-9, but that is theirs to say. */
        data class Backwards(val from: Int, val to: Int) : Problem
    }

    fun parse(text: String, pageCount: Int): Result {
        val parts = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return Result.Invalid(Problem.Empty)

        val chosen = sortedSetOf<Int>()
        for (part in parts) {
            // A hyphen, an en dash or an em dash: phone keyboards offer all three.
            val bounds = part.split('-', '–', '—').map { it.trim() }
            val numbers = when (bounds.size) {
                1 -> listOf(bounds[0])
                2 -> bounds
                else -> return Result.Invalid(Problem.NotANumber(part))
            }.map { it.toIntOrNull() ?: return Result.Invalid(Problem.NotANumber(part)) }

            val from = numbers.first()
            val to = numbers.last()
            if (from == 0 || to == 0) return Result.Invalid(Problem.Zero)
            if (from < 0 || to < 0) return Result.Invalid(Problem.NotANumber(part))
            if (from > to) return Result.Invalid(Problem.Backwards(from, to))
            if (to > pageCount) return Result.Invalid(Problem.PastTheEnd(to, pageCount))
            for (page in from..to) chosen += page - 1
        }
        return Result.Valid(chosen.toList())
    }
}

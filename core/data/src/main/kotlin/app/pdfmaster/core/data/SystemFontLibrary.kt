package app.pdfmaster.core.data

import app.pdfmaster.core.pdf.PdfFontFaces
import java.io.File

/**
 * Finds the four faces a converted document is set in.
 *
 * They come off the device. Android ships Noto Serif in all four styles and
 * Droid Sans in two, both under licences that allow redistribution — which
 * matters, because embedding a face in a PDF *is* redistributing it, and the
 * fonts a Word document actually names (Calibri, Times New Roman) are licensed
 * for neither. Reading what is already on the phone also keeps the APK the size
 * it is and keeps the promise that nothing is ever downloaded.
 *
 * A document set in Times therefore comes out set in Noto Serif. That is a
 * visible difference and the honest one available offline; the alternative is
 * shipping a face we have no right to ship.
 */
class SystemFontLibrary(private val bundledFallback: () -> ByteArray?) {

    private var cached: PdfFontFaces? = null

    /** Null when the device has no usable face at all, which should not happen. */
    fun faces(): PdfFontFaces? {
        cached?.let { return it }

        val regular = firstExisting(SERIF_REGULAR) ?: firstExisting(SANS_REGULAR) ?: bundledFallback()
            ?: return null
        val serif = firstExisting(SERIF_REGULAR) != null

        val faces = PdfFontFaces(
            regular = regular,
            bold = if (serif) firstExisting(SERIF_BOLD) else firstExisting(SANS_BOLD),
            italic = if (serif) firstExisting(SERIF_ITALIC) else null,
            boldItalic = if (serif) firstExisting(SERIF_BOLD_ITALIC) else null,
        )
        cached = faces
        return faces
    }

    private fun firstExisting(names: List<String>): ByteArray? {
        for (name in names) {
            val file = File(FONT_DIRECTORY, name)
            if (file.isFile && file.length() in 1..MAX_FONT_BYTES) {
                runCatching { file.readBytes() }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    private companion object {
        const val FONT_DIRECTORY = "/system/fonts"
        const val MAX_FONT_BYTES = 32L * 1024 * 1024

        // Several names for each face: the set varies by Android version, and a
        // variable font (Roboto-VF) cannot be embedded as a static one.
        val SERIF_REGULAR = listOf("NotoSerif-Regular.ttf", "Tinos-Regular.ttf", "DroidSerif-Regular.ttf")
        val SERIF_BOLD = listOf("NotoSerif-Bold.ttf", "Tinos-Bold.ttf", "DroidSerif-Bold.ttf")
        val SERIF_ITALIC = listOf("NotoSerif-Italic.ttf", "Tinos-Italic.ttf", "DroidSerif-Italic.ttf")
        val SERIF_BOLD_ITALIC =
            listOf("NotoSerif-BoldItalic.ttf", "Tinos-BoldItalic.ttf", "DroidSerif-BoldItalic.ttf")
        val SANS_REGULAR = listOf("DroidSans.ttf", "Roboto-Regular.ttf", "NotoSans-Regular.ttf")
        val SANS_BOLD = listOf("DroidSans-Bold.ttf", "Roboto-Bold.ttf", "NotoSans-Bold.ttf")
    }
}

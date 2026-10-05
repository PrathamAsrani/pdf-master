package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import java.io.File
import java.io.FileOutputStream
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * PDF to JPG, both ways the field offers it (iLovePDF calls them "page to JPG"
 * and "extract images"; poppler has `pdftoppm` and `pdfimages` for the same two).
 *
 * - **Pages:** each page drawn by the platform renderer at a chosen dpi, on
 *   white, and encoded once. What someone sees in a reader is what they get,
 *   text included.
 * - **Pictures:** the images the file carries, via [PdfImageExtractor]. A JPEG
 *   in the file is written out as those exact bytes; only raw pixels, masked
 *   pictures and CMYK ones are encoded here.
 */
class PdfImageExporter {

    data class PageReport(val files: List<File>, val downscaled: Int)

    data class PictureReport(
        val files: List<File>,
        /** Written as the file's own JPEG bytes, untouched. */
        val keptOriginal: Int,
        /** Listed but not readable — a format or size this app cannot decode. */
        val skipped: Int,
    )

    /**
     * Draws [pages] (zero-based) at [dpi] into [outDir]. A page that would be
     * larger than [MAX_PAGE_PIXELS] at that dpi — a poster, an engineering
     * sheet — is drawn as large as fits instead, and counted in
     * [PageReport.downscaled] so the screen can say so.
     */
    fun renderPages(
        renderer: PdfPageRenderer,
        pages: List<Int>,
        dpi: Int,
        outDir: File,
        baseName: String,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): PageReport {
        outDir.mkdirs()
        val digits = renderer.pageCount.toString().length.coerceAtLeast(2)
        var downscaled = 0
        val files = pages.mapIndexed { done, index ->
            val (widthPt, heightPt) = renderer.sizePt(index)
            val size = renderSize(widthPt, heightPt, dpi)
            if (size.downscaled) downscaled++
            val bitmap = renderer.renderPage(index, size.width)
                ?: error("Page ${index + 1} could not be drawn.")
            val file = File(outDir, "$baseName-page-${(index + 1).toString().padStart(digits, '0')}.jpg")
            writeJpeg(bitmap, file)
            bitmap.recycle()
            onProgress(done + 1, pages.size)
            file
        }
        return PageReport(files, downscaled)
    }

    /** Writes every readable picture in [images] into [outDir], numbered in reading order. */
    fun extractPictures(
        extractor: PdfImageExtractor,
        images: List<PdfImageExtractor.ImageRef>,
        outDir: File,
        baseName: String,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): PictureReport {
        outDir.mkdirs()
        val digits = images.size.toString().length.coerceAtLeast(2)
        val files = mutableListOf<File>()
        var kept = 0
        var skipped = 0
        images.forEachIndexed { done, ref ->
            val file = File(outDir, "$baseName-image-${(files.size + 1).toString().padStart(digits, '0')}.jpg")
            when (val image = extractor.read(ref)) {
                null -> skipped++
                is PdfImageExtractor.ExtractedImage.Jpeg -> {
                    if (!image.needsRedraw) {
                        file.writeBytes(image.bytes)
                        files += file
                        kept++
                    } else if (redrawJpeg(image, file)) {
                        files += file
                    } else {
                        skipped++
                    }
                }
                is PdfImageExtractor.ExtractedImage.Pixels -> {
                    val bitmap = Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888)
                    writeJpeg(bitmap, file)
                    bitmap.recycle()
                    files += file
                }
            }
            onProgress(done + 1, images.size)
        }
        return PictureReport(files, kept, skipped)
    }

    /**
     * A JPEG that cannot stand alone: decoded (the platform decoder reads CMYK
     * and honours Adobe's inversion marker), its mask applied over white, and
     * encoded as an ordinary RGB JPEG.
     */
    private fun redrawJpeg(image: PdfImageExtractor.ExtractedImage.Jpeg, file: File): Boolean {
        val decoded = BitmapFactory.decodeByteArray(
            image.bytes, 0, image.bytes.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 },
        ) ?: return false
        val mask = image.mask
        val out = if (mask == null) {
            decoded
        } else {
            val w = decoded.width
            val h = decoded.height
            val pixels = IntArray(w * h)
            decoded.getPixels(pixels, 0, w, 0, 0, w, h)
            for (i in pixels.indices) {
                val alpha = PdfImageExtractor.alphaAt(mask, i % w, i / w, w, h)
                pixels[i] = PdfImageExtractor.onWhite(pixels[i], alpha)
            }
            decoded.recycle()
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
        writeJpeg(out, file)
        out.recycle()
        return true
    }

    private fun writeJpeg(bitmap: Bitmap, file: File) {
        val opaque = if (bitmap.hasAlpha()) {
            Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(bitmap, 0f, 0f, null)
                }
            }
        } else {
            bitmap
        }
        FileOutputStream(file).use { opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        if (opaque !== bitmap) opaque.recycle()
    }

    companion object {
        const val JPEG_QUALITY = 90

        /** 25 megapixels: A4 at 600 dpi fits, and it is 100 MB of bitmap already. */
        const val MAX_PAGE_PIXELS = 25_000_000L

        internal data class RenderSize(val width: Int, val height: Int, val downscaled: Boolean)

        /** Pixel size of a [widthPt] × [heightPt] page at [dpi], held under [MAX_PAGE_PIXELS]. */
        internal fun renderSize(widthPt: Float, heightPt: Float, dpi: Int): RenderSize {
            val w = (widthPt.coerceAtLeast(1f) * dpi / 72f).toDouble()
            val h = (heightPt.coerceAtLeast(1f) * dpi / 72f).toDouble()
            if (w * h <= MAX_PAGE_PIXELS) {
                return RenderSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1), false)
            }
            val scale = sqrt(MAX_PAGE_PIXELS / (w * h))
            return RenderSize(
                floor(w * scale).toInt().coerceAtLeast(1),
                floor(h * scale).toInt().coerceAtLeast(1),
                true,
            )
        }

        /** A document name made safe to start a file name with: no extension, no separators. */
        fun baseName(documentName: String): String = documentName
            .replace(Regex("(?i)\\.pdf$"), "")
            .replace(Regex("[/\\\\:*?\"<>|\\u0000-\\u001f]"), "-")
            .trim()
            .take(60)
            .ifBlank { "Document" }
            .let { if (it.startsWith(".")) "Document$it" else it }
    }
}

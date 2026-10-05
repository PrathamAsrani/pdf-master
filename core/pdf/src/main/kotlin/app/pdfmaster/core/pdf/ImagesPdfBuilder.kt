package app.pdfmaster.core.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import app.pdfmaster.core.model.ImagesToPdfOptions
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * JPG to PDF: each picture on a page of its own, laid out by [ImagePageLayout].
 *
 * A JPEG that a PDF reader can draw as-is goes in as its own bytes — see
 * [JpegInfo.embeddable] — turned upright by the page transform rather than by
 * touching a pixel. That is the difference between a 3 MB photo making a 3 MB
 * page and a 30 MB one, or a blurrier one. Everything else (PNG, WebP, HEIC,
 * CMYK or mirrored JPEGs) is decoded once, turned upright, laid on white and
 * encoded at [REENCODE_QUALITY].
 *
 * Distinct from [PdfBuilder], which renders *scan* pages — cropped, warped,
 * downsized to a quality preset. This path has no crop, so it has no reason to
 * redraw anything it does not have to.
 */
class ImagesPdfBuilder {

    /** One picture, and the quarter turns the user added on top of its own EXIF orientation. */
    data class Input(val path: String, val quarterTurns: Int = 0)

    sealed interface Result {
        /** [keptOriginal] pages carry the picture's own bytes, unrecompressed. */
        data class Success(val file: File, val pageCount: Int, val keptOriginal: Int) : Result

        /** [failedIndex] is the zero-based input that could not be read, when one is to blame. */
        data class Failure(val message: String, val failedIndex: Int? = null) : Result
    }

    fun build(
        inputs: List<Input>,
        options: ImagesToPdfOptions,
        outputFile: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Result {
        if (inputs.isEmpty()) return Result.Failure("There are no pictures to convert.")
        outputFile.parentFile?.mkdirs()
        var current = 0
        var kept = 0
        return try {
            FileOutputStream(outputFile).use { stream ->
                val writer = JpegPdfWriter(stream, inputs.size)
                writer.writeHeader()
                inputs.forEachIndexed { index, input ->
                    current = index
                    if (writePage(writer, input, options)) kept++
                    onProgress(index + 1, inputs.size)
                }
                writer.finish()
            }
            Result.Success(outputFile, inputs.size, kept)
        } catch (t: Throwable) {
            // Half a PDF is worse than none: it has a name and opens as an error.
            runCatching { outputFile.delete() }
            if (t is UnreadableImage) {
                Result.Failure(t.message.orEmpty(), current)
            } else {
                Result.Failure(t.message ?: "The PDF could not be written.")
            }
        }
    }

    /** True when the picture went in as its original bytes. */
    private fun writePage(writer: JpegPdfWriter, input: Input, options: ImagesToPdfOptions): Boolean {
        val bytes = runCatching { File(input.path).readBytes() }.getOrNull()
            ?: throw UnreadableImage()
        val info = JpegInfo.read(bytes)

        if (info != null && info.embeddable) {
            val turns = Math.floorMod(info.quarterTurns + input.quarterTurns, 4)
            val sideways = turns % 2 == 1
            val shownW = if (sideways) info.height else info.width
            val shownH = if (sideways) info.width else info.height
            val geometry = ImagePageLayout.layout(shownW, shownH, options)
            writer.writePage(
                widthPt = geometry.widthPt,
                heightPt = geometry.heightPt,
                jpeg = bytes,
                jpegWidth = info.width,
                jpegHeight = info.height,
                imageRect = geometry.imageRect,
                color = if (info.components == 1) JpegColor.GRAY else JpegColor.RGB,
                quarterTurns = turns,
            )
            return true
        }

        val bitmap = decodeUpright(bytes, input.path, input.quarterTurns) ?: throw UnreadableImage()
        val jpeg = ByteArrayOutputStream(bytes.size.coerceAtLeast(64 * 1024)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, REENCODE_QUALITY, out)
            out.toByteArray()
        }
        val geometry = ImagePageLayout.layout(bitmap.width, bitmap.height, options)
        writer.writePage(
            widthPt = geometry.widthPt,
            heightPt = geometry.heightPt,
            jpeg = jpeg,
            jpegWidth = bitmap.width,
            jpegHeight = bitmap.height,
            imageRect = geometry.imageRect,
        )
        bitmap.recycle()
        return false
    }

    /**
     * Decodes at no more than [MAX_REENCODE_EDGE] on the long side — a 50 MP
     * photo decoded whole is 200 MB — applies every EXIF orientation including
     * the mirrored ones, adds the user's turns, and lays any transparency on
     * white, because JPEG has no alpha and transparent pixels encode as black.
     */
    private fun decodeUpright(bytes: ByteArray, path: String, userTurns: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_REENCODE_EDGE) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return null

        val matrix = exifMatrix(path)
        matrix.postRotate(Math.floorMod(userTurns, 4) * 90f)
        val longest = max(decoded.width, decoded.height)
        if (longest > MAX_REENCODE_EDGE) {
            val scale = MAX_REENCODE_EDGE.toFloat() / longest
            matrix.postScale(scale, scale)
        }

        val transformed = if (matrix.isIdentity) {
            decoded
        } else {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                .also { if (it !== decoded) decoded.recycle() }
        }
        if (!transformed.hasAlpha()) return transformed

        val opaque = Bitmap.createBitmap(transformed.width, transformed.height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(transformed, 0f, 0f, null)
        }
        transformed.recycle()
        return opaque
    }

    private fun exifMatrix(path: String): Matrix {
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(-90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            }
        }
    }

    private class UnreadableImage : RuntimeException("A picture could not be read.")

    companion object {
        /** High enough that a redrawn page is hard to tell from the original. */
        const val REENCODE_QUALITY = 90

        /** 4096 px on the long side: sharper than a 300 dpi A4 print, a quarter the memory of 8K. */
        const val MAX_REENCODE_EDGE = 4096

        /** Width and height the way the picture will stand, for a thumbnail or a validation message. */
        fun shownSize(path: String): Pair<Int, Int>? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sideways = runCatching {
                when (ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                    5, 6, 7, 8 -> true
                    else -> false
                }
            }.getOrDefault(false)
            return if (sideways) bounds.outHeight to bounds.outWidth else bounds.outWidth to bounds.outHeight
        }
    }
}

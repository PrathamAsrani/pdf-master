package app.pdfmaster.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import app.pdfmaster.core.model.ImageEdit
import app.pdfmaster.core.model.PageEdit
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfEditor
import app.pdfmaster.core.pdf.PdfImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Writes an edited copy of a document and files it in the library.
 *
 * The original is never overwritten. Someone who annotates a contract still has
 * the contract, and the edits were applied to the file as it came, not to a
 * file that has already been through this once.
 *
 * Faces for added text come from the device, the same way the Word converter
 * gets them — nothing is downloaded and nothing is bundled that we have no
 * right to embed.
 */
class ApplyPdfEditsUseCase(
    private val context: Context,
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val fonts: SystemFontLibrary,
) {
    suspend operator fun invoke(document: PdfFile, edits: List<PageEdit>): Result<PdfFile> =
        withContext(Dispatchers.IO) {
            runCatching {
                val source = documents.openInputStream(document)?.use { it.readBytes() }
                    ?: error("That document could not be read.")

                val editor = PdfEditor(fonts.faces() ?: error("This device has no usable font."))
                val edited = editor.apply(source, edits) { imageFor(it) }

                val base = document.name.removeSuffix(".pdf") + EDITED_SUFFIX
                val target = storage.uniqueFile(base, "pdf")
                target.writeBytes(edited)

                val saved = PdfFile(
                    id = UUID.randomUUID().toString(),
                    name = target.name,
                    path = target.absolutePath,
                    pageCount = document.pageCount,
                    sizeBytes = target.length(),
                    createdAt = System.currentTimeMillis(),
                    lastOpenedAt = System.currentTimeMillis(),
                )
                documents.add(saved)
                saved
            }
        }

    /**
     * An added picture, ready for the page.
     *
     * Whatever the person picked — PNG, WebP, HEIC, a screenshot — is decoded
     * and re-encoded as JPEG, because the page writer embeds JPEG and a PNG's
     * bytes labelled as one produce a page no reader can draw. It is also
     * downsampled: a 12-megapixel photo stamped into the corner of a page is
     * ten megabytes of file for something the size of a postage stamp.
     *
     * Transparency is carried separately, as a soft mask. A signature or a
     * logo is mostly transparent, and flattening it would stamp a white card
     * onto whatever it was placed over.
     */
    private fun imageFor(edit: ImageEdit): PdfImage? = runCatching {
        val bitmap = decode(edit.imagePath) ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        val picture = PdfImage(
            jpeg = out.toByteArray(),
            widthPx = bitmap.width,
            heightPx = bitmap.height,
            alpha = alphaOf(bitmap),
        )
        bitmap.recycle()
        picture
    }.getOrNull()

    /** The transparency channel, or null when the picture is solid throughout. */
    private fun alphaOf(bitmap: Bitmap): ByteArray? {
        if (!bitmap.hasAlpha()) return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        val alpha = ByteArray(pixels.size)
        var transparent = false
        for (index in pixels.indices) {
            val value = (pixels[index] ushr 24) and 0xFF
            if (value != 0xFF) transparent = true
            alpha[index] = value.toByte()
        }
        // A PNG can claim alpha and use none of it; a mask would then be a
        // megabyte of 0xFF for nothing.
        return if (transparent) alpha else null
    }

    /** The picture's size in pixels, so it can be placed without being squashed. */
    suspend fun imageSize(path: String): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImage(path)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else bounds.outWidth to bounds.outHeight
    }

    /**
     * Copies a picked picture into this app's own storage.
     *
     * The picker's permission lasts as long as the process does, and an edit
     * session can outlive that — the app is backgrounded, the system reclaims
     * it, and a save an hour later finds nothing to read. A copy taken at the
     * moment of choosing is a copy that will still be there.
     */
    suspend fun keepImage(path: String): String = withContext(Dispatchers.IO) {
        if (!path.startsWith("content:")) return@withContext path
        runCatching {
            val target = storage.newImageFile()
            openImage(path)?.use { source -> target.outputStream().use { source.copyTo(it) } }
                ?: return@withContext path
            target.absolutePath
        }.getOrDefault(path)
    }

    /**
     * The picture as the editor should show it. Same decode as the embedded
     * copy, so the preview cannot disagree with the page.
     */
    suspend fun preview(path: String): Bitmap? = withContext(Dispatchers.IO) { decode(path) }

    private fun decode(path: String): Bitmap? {
        // Measure first, so a large photo is sampled down as it is read rather
        // than after it has already cost the heap.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openImage(path)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openImage(path)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        return upright(decoded, path)
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > MAX_IMAGE_EDGE_PX) sample *= 2
        return sample
    }

    /** A photo taken sideways carries its rotation in EXIF rather than its pixels. */
    private fun upright(bitmap: Bitmap, path: String): Bitmap {
        val degrees = runCatching {
            openImage(path)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (degrees == 0f) return bitmap

        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }

    private fun openImage(path: String): InputStream? = runCatching {
        if (path.startsWith("content:")) {
            context.contentResolver.openInputStream(Uri.parse(path))
        } else {
            File(path).takeIf { it.exists() }?.inputStream()
        }
    }.getOrNull()

    private companion object {
        const val EDITED_SUFFIX = " (edited)"
        const val JPEG_QUALITY = 85

        /** Plenty for a full page at print resolution, and a tenth of the bytes. */
        const val MAX_IMAGE_EDGE_PX = 2400
    }
}

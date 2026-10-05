package app.pdfmaster.core.pdf

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.Locale

/**
 * Writes a PDF whose pages are single JPEG images, and nothing else.
 *
 * This exists because of file size. `android.graphics.pdf.PdfDocument` takes a
 * [android.graphics.Bitmap] — decoded pixels — and Skia has no encoded bytes left
 * to reuse, so it stores each page Flate-compressed: lossless, and roughly ten
 * times the size of the JPEG the photo arrived as. Compressing the bitmap before
 * handing it over does not help, because the result is decoded straight back to
 * pixels; it costs quality and saves nothing. The only way to get the photo's own
 * compression into the file is to put the JPEG bytes in the file, which means
 * writing the PDF ourselves. No third-party library — just the format.
 *
 * What it can express is deliberately tiny: a page box, and one image placed on
 * it by a transform. There is no font in the document and no text operator in any
 * content stream, so the "page numbers never reach the PDF" guarantee holds by
 * construction here as it did before, and holds for the same reason: there is no
 * way to say it. See [PageSurface].
 *
 * Pure `java.io`, no Android types, so `JpegPdfWriterTest` can read back what it
 * produces on the JVM.
 *
 * Object layout: 1 catalog, 2 page tree, then three per page — the page, its
 * content stream, and its image.
 */
internal class JpegPdfWriter(output: OutputStream, private val pageCount: Int) {

    private val out = CountingOutputStream(BufferedOutputStream(output))

    /** Byte offset of each object, indexed by object number - 1. */
    private val offsets = LongArray(objectCount)

    private var pagesWritten = 0

    private val objectCount: Int get() = FIRST_PAGE_OBJECT - 1 + pageCount * OBJECTS_PER_PAGE

    /** Header, catalog and page tree — everything that is known before page one. */
    fun writeHeader() {
        // The binary comment tells anything sniffing the file that it is not text,
        // which stops a transport somewhere converting the line endings.
        out.write(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x34, 0x0A))
        out.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))

        writeObject(CATALOG_OBJECT, "<< /Type /Catalog /Pages $PAGES_OBJECT 0 R >>")

        val kids = (0 until pageCount).joinToString(" ") { "${pageObject(it)} 0 R" }
        writeObject(PAGES_OBJECT, "<< /Type /Pages /Count $pageCount /Kids [$kids] >>")
    }

    /**
     * One page: the sheet, then the JPEG placed on it.
     *
     * [imageRect] is in the top-left-origin space the rest of the app thinks in;
     * PDF counts up from the bottom of the sheet, so it is flipped here, once, at
     * the boundary — rather than leaving every caller to remember.
     */
    fun writePage(
        widthPt: Int,
        heightPt: Int,
        jpeg: ByteArray,
        jpegWidth: Int,
        jpegHeight: Int,
        imageRect: PointRect,
        color: JpegColor = JpegColor.RGB,
        quarterTurns: Int = 0,
    ) {
        require(pagesWritten < pageCount) { "More pages written than declared." }
        val index = pagesWritten
        val page = pageObject(index)
        val contents = page + 1
        val image = page + 2

        writeObject(
            page,
            "<< /Type /Page /Parent $PAGES_OBJECT 0 R " +
                "/MediaBox [0 0 $widthPt $heightPt] " +
                "/Resources << /XObject << /$IMAGE_NAME $image 0 R >> >> " +
                "/Contents $contents 0 R >>",
        )

        // q/Q brackets the one transform: map the unit image square onto the
        // rectangle, turned if asked, and draw it. No text operator exists here.
        val matrix = placement(imageRect, heightPt, quarterTurns).joinToString(" ") { num(it) }
        val stream = buildString {
            append("q\n")
            append("$matrix cm\n")
            append("/$IMAGE_NAME Do\n")
            append("Q\n")
        }.toByteArray(Charsets.ISO_8859_1)
        writeStreamObject(contents, "<< /Length ${stream.size} >>", stream)

        writeStreamObject(
            image,
            "<< /Type /XObject /Subtype /Image " +
                "/Width $jpegWidth /Height $jpegHeight " +
                "/ColorSpace ${color.pdfName} /BitsPerComponent 8 " +
                "/Filter /DCTDecode /Length ${jpeg.size} >>",
            jpeg,
        )

        pagesWritten++
    }

    /**
     * The `cm` matrix that draws the image's unit square into [rect], turned
     * [quarterTurns] times clockwise. [rect] is the box the picture fills *as
     * seen*, already the right way round.
     *
     * An image's unit square has its first sample row at the top: u runs along
     * the image's width, v up its height. Turning is a matter of which edge of
     * the box each of those lands on — no pixel is touched, which is what lets
     * a sideways phone photo go in as its original bytes.
     */
    private fun placement(rect: PointRect, pageHeight: Int, quarterTurns: Int): FloatArray {
        val x = rect.left
        val y = pageHeight - rect.bottom
        val w = rect.width
        val h = rect.height
        return when (Math.floorMod(quarterTurns, 4)) {
            1 -> floatArrayOf(0f, -h, w, 0f, x, y + h)
            2 -> floatArrayOf(-w, 0f, 0f, -h, x + w, y + h)
            3 -> floatArrayOf(0f, h, -w, 0f, x + w, y)
            else -> floatArrayOf(w, 0f, 0f, h, x, y)
        }
    }

    /** Cross-reference table and trailer. Nothing may be written after this. */
    fun finish() {
        check(pagesWritten == pageCount) { "Declared $pageCount pages, wrote $pagesWritten." }
        val xrefOffset = out.count

        write("xref\n")
        write("0 ${objectCount + 1}\n")
        // Every entry is exactly 20 bytes; a reader seeks by multiplying.
        write("0000000000 65535 f \n")
        for (i in 0 until objectCount) {
            write(String.format(Locale.US, "%010d 00000 n \n", offsets[i]))
        }

        write("trailer\n")
        write("<< /Size ${objectCount + 1} /Root $CATALOG_OBJECT 0 R >>\n")
        write("startxref\n")
        write("$xrefOffset\n")
        write("%%EOF\n")
        out.flush()
    }

    private fun writeObject(number: Int, body: String) {
        offsets[number - 1] = out.count
        write("$number 0 obj\n$body\nendobj\n")
    }

    private fun writeStreamObject(number: Int, dictionary: String, bytes: ByteArray) {
        offsets[number - 1] = out.count
        write("$number 0 obj\n$dictionary\nstream\n")
        out.write(bytes)
        write("\nendstream\nendobj\n")
    }

    private fun write(text: String) = out.write(text.toByteArray(Charsets.ISO_8859_1))

    private fun pageObject(index: Int) = FIRST_PAGE_OBJECT + index * OBJECTS_PER_PAGE

    /**
     * PDF reals: a plain decimal, never an exponent and never a locale's comma.
     * Four places is far below a printer's resolution at these sizes.
     */
    private fun num(value: Float): String {
        if (!value.isFinite()) return "0"
        return String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }
    }

    private companion object {
        const val CATALOG_OBJECT = 1
        const val PAGES_OBJECT = 2
        const val FIRST_PAGE_OBJECT = 3
        const val OBJECTS_PER_PAGE = 3
        const val IMAGE_NAME = "Im0"
    }
}

/** Tracks the byte offset the xref table needs, which `OutputStream` will not tell us. */
private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
    var count: Long = 0
        private set

    override fun write(b: Int) {
        delegate.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        delegate.write(b, off, len)
        count += len
    }

    override fun flush() = delegate.flush()

    override fun close() = delegate.close()
}

/** The colour spaces a JPEG embedded unchanged can be in. See [JpegInfo.embeddable]. */
internal enum class JpegColor(val pdfName: String) {
    GRAY("/DeviceGray"),
    RGB("/DeviceRGB"),
}

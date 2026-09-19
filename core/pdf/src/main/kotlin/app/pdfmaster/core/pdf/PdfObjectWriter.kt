package app.pdfmaster.core.pdf

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.Deflater

/**
 * A general PDF object writer: allocate a number, write the object whenever its
 * body is known, and let the cross-reference table sort the order out at the end.
 *
 * [JpegPdfWriter] deliberately cannot express anything but an image on a page,
 * which is what makes the scan exporter's "no page numbers in the file"
 * guarantee structural. That property is worth keeping exactly as it is, so the
 * converter — which must draw text, and therefore must be able to — is given its
 * own writer rather than a text method bolted onto that one. Two writers, two
 * capabilities, and the scan path keeps a surface with no way to say a word.
 */
internal class PdfObjectWriter(output: OutputStream) {

    private val out = CountingStream(BufferedOutputStream(output))
    private val offsets = ArrayList<Long>()
    private var finished = false

    init {
        out.write(byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D, 0x31, 0x2E, 0x34, 0x0A))
        out.write(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))
    }

    /** Reserves an object number that can be referenced before it is written. */
    fun allocate(): Int {
        offsets.add(-1L)
        return offsets.size
    }

    fun writeObject(number: Int, body: String) {
        record(number)
        write("$number 0 obj\n$body\nendobj\n")
    }

    /**
     * A stream object. [compress] deflates the payload and adds the filter,
     * which is worth it for text and font programs and pointless for a JPEG that
     * is already compressed.
     */
    fun writeStream(number: Int, dictionaryBody: String, bytes: ByteArray, compress: Boolean = false) {
        record(number)
        val payload = if (compress) deflate(bytes) else bytes
        val filter = if (compress) " /Filter /FlateDecode" else ""
        val dictionary = if (dictionaryBody.isBlank()) {
            "<< /Length ${payload.size}$filter >>"
        } else {
            "<< $dictionaryBody /Length ${payload.size}$filter >>"
        }
        write("$number 0 obj\n$dictionary\nstream\n")
        out.write(payload)
        write("\nendstream\nendobj\n")
    }

    /** [trailerEntries] is extra trailer content, such as `/Info 3 0 R /ID [<…> <…>]`. */
    fun finish(catalog: Int, trailerEntries: String = "") {
        check(!finished) { "This PDF has already been finished." }
        check(offsets.none { it < 0 }) {
            "Object ${offsets.indexOfFirst { it < 0 } + 1} was allocated but never written."
        }
        finished = true

        val xrefOffset = out.count
        write("xref\n0 ${offsets.size + 1}\n")
        write("0000000000 65535 f \n")
        offsets.forEach { write(String.format(Locale.US, "%010d 00000 n \n", it)) }
        val extra = if (trailerEntries.isBlank()) "" else " $trailerEntries"
        write("trailer\n<< /Size ${offsets.size + 1} /Root $catalog 0 R$extra >>\n")
        write("startxref\n$xrefOffset\n%%EOF\n")
        out.flush()
    }

    private fun record(number: Int) {
        require(number in 1..offsets.size) { "Object $number was never allocated." }
        require(offsets[number - 1] < 0) { "Object $number was written twice." }
        offsets[number - 1] = out.count
    }

    private fun write(text: String) = out.write(text.toByteArray(Charsets.ISO_8859_1))

    private class CountingStream(private val delegate: OutputStream) : OutputStream() {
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
}

/** Deflate, the one compression every PDF reader has had since 1.2. */
internal fun deflate(bytes: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_COMPRESSION)
    try {
        deflater.setInput(bytes)
        deflater.finish()
        val buffer = ByteArray(16 * 1024)
        val out = java.io.ByteArrayOutputStream(bytes.size / 2 + 64)
        while (!deflater.finished()) {
            val produced = deflater.deflate(buffer)
            if (produced <= 0) break
            out.write(buffer, 0, produced)
        }
        return out.toByteArray()
    } finally {
        deflater.end()
    }
}

/** A PDF real: plain decimal, no exponent, no locale comma. */
internal fun pdfNumber(value: Float): String {
    if (!value.isFinite()) return "0"
    return String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

/** A PDF name, with the characters that would end it escaped. */
internal fun pdfName(value: String): String = buildString {
    for (character in value) {
        if (character.isLetterOrDigit() || character == '-' || character == '+') append(character)
        else append('#').append(String.format(Locale.US, "%02X", character.code and 0xFF))
    }
}

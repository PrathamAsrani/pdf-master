package app.pdfmaster.core.pdf

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.Deflater
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * Real JPEGs and hand-built PDFs for the image tools' tests.
 *
 * The JPEGs come from the JDK's own encoder, so they are files any decoder
 * reads — not byte patterns shaped like a header. The PDFs are written object
 * by object so each test says exactly what a document contains.
 */
internal object TestImages {

    /** A [width]×[height] JPEG, left half red and right half blue. */
    fun jpeg(width: Int, height: Int, gray: Boolean = false, progressive: Boolean = false): ByteArray {
        val type = if (gray) BufferedImage.TYPE_BYTE_GRAY else BufferedImage.TYPE_INT_RGB
        val image = BufferedImage(width, height, type)
        for (y in 0 until height) for (x in 0 until width) {
            image.setRGB(x, y, if (x < width / 2) 0xFF0000 else 0x0000FF)
        }
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val param = writer.defaultWriteParam
            if (progressive) param.progressiveMode = ImageWriteParam.MODE_DEFAULT
            writer.write(null, IIOImage(image, null, null), param)
        }
        writer.dispose()
        return out.toByteArray()
    }

    /**
     * [jpeg] with an APP1 Exif block carrying [orientation] spliced in after
     * SOI, the way a phone camera writes it. [bigEndian] picks "MM" over "II".
     */
    fun withExifOrientation(jpeg: ByteArray, orientation: Int, bigEndian: Boolean = false): ByteArray {
        fun u16(v: Int) = if (bigEndian) byteArrayOf((v shr 8).toByte(), v.toByte()) else byteArrayOf(v.toByte(), (v shr 8).toByte())
        fun u32(v: Int) = if (bigEndian) {
            byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        } else {
            byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        }
        val tiff = ByteArrayOutputStream().apply {
            write(if (bigEndian) "MM".toByteArray() else "II".toByteArray())
            write(u16(42))
            write(u32(8))
            write(u16(2)) // two entries: an unrelated one first, then orientation
            write(u16(0x010F)); write(u16(2)); write(u32(4)); write("Cam\u0000".toByteArray())
            write(u16(0x0112)); write(u16(3)); write(u32(1)); write(u16(orientation)); write(u16(0))
            write(u32(0))
        }.toByteArray()
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val length = payload.size + 2
        val segment = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
        return jpeg.copyOfRange(0, 2) + segment + jpeg.copyOfRange(2, jpeg.size)
    }

    fun deflate(bytes: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        return out.toByteArray()
    }

    /** A PDF assembled from numbered objects. Object 1 must be the catalog. */
    class Pdf {
        private val objects = sortedMapOf<Int, ByteArray>()

        fun obj(number: Int, body: String) = apply {
            objects[number] = body.toByteArray(Charsets.ISO_8859_1)
        }

        fun stream(number: Int, dictionary: String, data: ByteArray) = apply {
            val head = "<< $dictionary /Length ${data.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1)
            objects[number] = head + data + "\nendstream".toByteArray(Charsets.ISO_8859_1)
        }

        fun bytes(): ByteArray {
            val out = ByteArrayOutputStream()
            out.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
            val offsets = mutableMapOf<Int, Int>()
            for ((number, body) in objects) {
                offsets[number] = out.size()
                out.write("$number 0 obj\n".toByteArray())
                out.write(body)
                out.write("\nendobj\n".toByteArray())
            }
            val xref = out.size()
            val size = (objects.keys.maxOrNull() ?: 0) + 1
            out.write("xref\n0 $size\n0000000000 65535 f \n".toByteArray())
            for (n in 1 until size) {
                val offset = offsets[n]
                out.write(
                    (if (offset == null) "0000000000 65535 f \n" else String.format(Locale.US, "%010d 00000 n \n", offset))
                        .toByteArray(),
                )
            }
            out.write("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
            return out.toByteArray()
        }
    }
}

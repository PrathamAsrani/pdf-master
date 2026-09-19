package app.pdfmaster.core.pdf

import java.io.ByteArrayOutputStream
import java.util.Locale

/** What trying a password on a PDF came to. */
sealed interface PdfUnlockResult {
    /** [bytes] is the same document with its encryption removed. */
    class Unlocked(val bytes: ByteArray) : PdfUnlockResult
    data object WrongPassword : PdfUnlockResult
    data object NotProtected : PdfUnlockResult

    /** Certificate security or a damaged encryption dictionary — nothing a password can open. */
    data object Unsupported : PdfUnlockResult
}

/**
 * Opens a password-protected PDF and writes it back out without the password.
 *
 * The platform renderer cannot open an encrypted file before Android 15, and
 * none of them can remove the encryption, so this does both jobs the same way:
 * every object is read and decrypted, then written into a fresh file whose
 * trailer names no /Encrypt. Objects that only existed to hold other objects
 * (object streams, cross-reference streams) are not carried over — their
 * contents are written loose and the new file gets a plain xref table.
 *
 * Nothing here draws or changes a page: filters, fonts and images are copied
 * byte for byte, only decrypted.
 */
class PdfUnlocker {

    fun unlock(pdf: ByteArray, password: String): PdfUnlockResult {
        val graph = try {
            PdfObjectGraph.parse(pdf, password)
        } catch (_: PdfWrongPasswordException) {
            return PdfUnlockResult.WrongPassword
        } catch (_: PdfUnsupportedEncryptionException) {
            return PdfUnlockResult.Unsupported
        }
        if (!graph.encrypted) return PdfUnlockResult.NotProtected
        return runCatching { PdfUnlockResult.Unlocked(rewrite(graph)) }
            .getOrElse { PdfUnlockResult.Unsupported }
    }

    private fun rewrite(graph: PdfObjectGraph): ByteArray {
        val trailer = graph.trailer()
        val root = trailer["Root"] as? PdfReference ?: error("No catalog")
        val skipped = setOfNotNull((trailer["Encrypt"] as? PdfReference)?.number)

        val out = ByteArrayOutputStream()
        val writer = PdfObjectWriter(out)
        // Object numbers are kept as they are, so every reference in the file
        // stays valid; a number with nothing behind it becomes a null object.
        val highest = graph.objectNumbers.maxOrNull() ?: error("Empty file")
        repeat(highest) { writer.allocate() }

        for (number in 1..highest) {
            val value = if (number in skipped) null else graph.object_(number)
            when {
                value is PdfStreamObject && name(value.dictionary["Type"]) in CONTAINERS ->
                    writer.writeObject(number, "null")
                value is PdfStreamObject -> writer.writeStream(
                    number,
                    serialize(PdfDictionary(value.dictionary.entries - "Length")).removeSurrounding("<<", ">>"),
                    value.raw,
                )
                value != null -> writer.writeObject(number, serialize(value))
                else -> writer.writeObject(number, "null")
            }
        }

        val extra = buildString {
            trailer["Info"]?.let { append("/Info ").append(serialize(it)).append(' ') }
            trailer["ID"]?.let { append("/ID ").append(serialize(it)) }
        }
        writer.finish(root.number, extra)
        return out.toByteArray()
    }

    private fun name(value: PdfObject?) = (value as? PdfNameObject)?.name

    private companion object {
        /** Streams that exist only to hold other objects, rebuilt as loose objects and a plain xref. */
        val CONTAINERS = setOf("ObjStm", "XRef")
    }
}

/**
 * One object as PDF syntax. Strings are written as hex so their bytes survive
 * whatever they contain, and names escape anything outside printable ASCII.
 */
internal fun serialize(value: PdfObject): String = when (value) {
    is PdfNumber -> if (value.value % 1.0 == 0.0 && kotlin.math.abs(value.value) < 1e15) {
        value.value.toLong().toString()
    } else {
        String.format(Locale.US, "%.6f", value.value).trimEnd('0').trimEnd('.')
    }
    is PdfNameObject -> "/" + value.name.map { character ->
        if (character.code in 0x21..0x7E && character !in "()<>[]{}/%#") character.toString()
        else String.format(Locale.US, "#%02X", character.code and 0xFF)
    }.joinToString("")
    is PdfStringObject -> value.bytes.joinToString("", "<", ">") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
    is PdfBoolean -> value.value.toString()
    PdfNull -> "null"
    is PdfArrayObject -> value.items.joinToString(" ", "[", "]") { serialize(it) }
    is PdfReference -> "${value.number} 0 R"
    is PdfDictionary -> value.entries.entries.joinToString(" ", "<<", ">>") { (key, item) ->
        serialize(PdfNameObject(key)) + " " + serialize(item)
    }
    // A stream is only ever referenced, never inlined; the writer handles its body.
    is PdfStreamObject -> serialize(value.dictionary)
}

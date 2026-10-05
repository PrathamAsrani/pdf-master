package app.pdfmaster.core.pdf

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

sealed interface PdfProtectResult {
    class Protected(val bytes: ByteArray) : PdfProtectResult

    /** It already needs a password to open; unlock it first. */
    data object AlreadyProtected : PdfProtectResult

    /** Damaged, or uses certificate security. */
    data object Failed : PdfProtectResult
}

/**
 * Puts a password on a PDF: AES-256, the PDF 2.0 standard security handler
 * (V5, R6) that Adobe Acrobat, Chrome, macOS Preview and every current reader
 * open — and the strongest the format defines. No library and no network:
 * `javax.crypto` and the same Algorithm 2.B hash [PdfStandardSecurity] uses to
 * open such files, so what this writes, this app can read back.
 *
 * Every object is copied as it is with its strings and streams encrypted —
 * pages are not redrawn, so text stays text and images keep their quality.
 * The owner password is random and every permission is granted: this protects
 * who can open the file, not what they can do once it is open, because
 * permission flags are honour-system and pretending otherwise would mislead.
 */
class PdfProtector(private val random: SecureRandom = SecureRandom()) {

    fun protect(pdf: ByteArray, password: String): PdfProtectResult {
        require(password.isNotEmpty()) { "A password is needed." }
        val graph = try {
            // The empty password opens files that are locked only against
            // printing or copying; those are re-protected properly.
            PdfObjectGraph.parse(pdf, "")
        } catch (_: PdfWrongPasswordException) {
            return PdfProtectResult.AlreadyProtected
        } catch (_: PdfUnsupportedEncryptionException) {
            return PdfProtectResult.Failed
        }
        return runCatching { PdfProtectResult.Protected(write(graph, password)) }
            .getOrElse { PdfProtectResult.Failed }
    }

    private fun write(graph: PdfObjectGraph, password: String): ByteArray {
        val fileKey = bytes(32)
        val keys = Keys.derive(password.utf8(), bytes(32).toString(Charsets.ISO_8859_1).utf8(), fileKey, random)
        val rewriter = PdfFileRewriter(graph)
        val encryptNumber = rewriter.addObject(keys.dictionary())
        val id = bytes(16)
        rewriter.encryption = object : ObjectEncryption {
            override val dictionaryNumber = encryptNumber
            override val id = id
            override fun stream(bytes: ByteArray) = aesCbc(fileKey, bytes)
            override fun string(bytes: ByteArray) = aesCbc(fileKey, bytes)
        }
        return ByteArrayOutputStream().also { rewriter.write(it) }.toByteArray()
    }

    /** AES-256-CBC with a fresh random IV in front, PKCS#5 padded — the AESV3 crypt filter. */
    private fun aesCbc(key: ByteArray, data: ByteArray): ByteArray {
        val iv = bytes(16)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return iv + cipher.doFinal(data)
    }

    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)

    /** The /U, /UE, /O, /OE and /Perms values of ISO 32000-2 §7.6.4.4 (Algorithms 8–10). */
    internal class Keys(
        val u: ByteArray,
        val ue: ByteArray,
        val o: ByteArray,
        val oe: ByteArray,
        val perms: ByteArray,
    ) {
        fun dictionary(): String =
            "<< /Filter /Standard /V 5 /R 6 /Length 256 /P $PERMISSIONS " +
                "/CF << /StdCF << /Type /CryptFilter /CFM /AESV3 /AuthEvent /DocOpen /Length 32 >> >> " +
                "/StmF /StdCF /StrF /StdCF /EncryptMetadata true " +
                "/U ${hex(u)} /UE ${hex(ue)} /O ${hex(o)} /OE ${hex(oe)} /Perms ${hex(perms)} >>"

        companion object {
            /** Every permission: print, copy, edit, annotate, fill, assemble, high-quality print. */
            const val PERMISSIONS = -4

            fun derive(user: ByteArray, owner: ByteArray, fileKey: ByteArray, random: SecureRandom): Keys {
                fun salt() = ByteArray(8).also(random::nextBytes)
                // Algorithm 8: the user entries.
                val uValidation = salt()
                val uKey = salt()
                val u = PdfStandardSecurity.hash2B(user, uValidation, ByteArray(0), 6) + uValidation + uKey
                val ue = wrap(PdfStandardSecurity.hash2B(user, uKey, ByteArray(0), 6), fileKey)
                // Algorithm 9: the owner entries, salted with the whole /U.
                val oValidation = salt()
                val oKey = salt()
                val o = PdfStandardSecurity.hash2B(owner, oValidation, u, 6) + oValidation + oKey
                val oe = wrap(PdfStandardSecurity.hash2B(owner, oKey, u, 6), fileKey)
                // Algorithm 10: the permissions, sealed with the file key.
                val block = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(PERMISSIONS).putInt(-1)
                    .put('T'.code.toByte()).put('a'.code.toByte()).put('d'.code.toByte()).put('b'.code.toByte())
                    .put(ByteArray(4).also(random::nextBytes)).array()
                val ecb = Cipher.getInstance("AES/ECB/NoPadding")
                ecb.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fileKey, "AES"))
                return Keys(u, ue, o, oe, ecb.doFinal(block))
            }

            /** AES-256-CBC, zero IV, no padding: how /UE and /OE carry the file key. */
            private fun wrap(intermediate: ByteArray, fileKey: ByteArray): ByteArray {
                val cipher = Cipher.getInstance("AES/CBC/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(intermediate, "AES"), IvParameterSpec(ByteArray(16)))
                return cipher.doFinal(fileKey)
            }

            private fun hex(b: ByteArray) = b.joinToString("", "<", ">") { "%02X".format(it.toInt() and 0xFF) }
        }
    }

    private companion object {
        /** UTF-8, cut to 127 bytes, as R6 requires (SASLprep is a no-op for ordinary passwords). */
        fun String.utf8(): ByteArray = toByteArray(Charsets.UTF_8).let { it.copyOf(minOf(it.size, 127)) }
    }
}

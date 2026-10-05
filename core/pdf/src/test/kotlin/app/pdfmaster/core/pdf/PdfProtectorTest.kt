package app.pdfmaster.core.pdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Putting a password on a PDF, checked by opening the result again. */
class PdfProtectorTest {

    private fun fixture(name: String) = requireNotNull(javaClass.getResourceAsStream("/protected/$name.pdf")).use { it.readBytes() }
    private val plain = fixture("plain")
    private fun protect(pdf: ByteArray, password: String) = (PdfProtector().protect(pdf, password) as PdfProtectResult.Protected).bytes
    private fun text(pdf: ByteArray) = PdfTextExtractor().extract(pdf).pages.joinToString(" ") { page -> page.blocks.joinToString(" ") { it.toString() } }

    @Test
    fun `the protected file is AES-256 and opens with its password`() {
        val locked = protect(plain, "s3cret pass")
        val raw = String(locked, Charsets.ISO_8859_1)
        assertTrue(raw.contains("/V 5 /R 6"))
        assertTrue(raw.contains("/CFM /AESV3"))
        val opened = PdfUnlocker().unlock(locked, "s3cret pass")
        assertTrue(opened is PdfUnlockResult.Unlocked)
        assertTrue(text((opened as PdfUnlockResult.Unlocked).bytes).contains("Quarterly report page one"))
    }

    @Test
    fun `a wrong or empty password opens nothing`() {
        val locked = protect(plain, "right")
        assertSame(PdfUnlockResult.WrongPassword, PdfUnlocker().unlock(locked, "wrong"))
        assertSame(PdfUnlockResult.WrongPassword, PdfUnlocker().unlock(locked, ""))
        assertSame(PdfUnlockResult.WrongPassword, PdfUnlocker().unlock(locked, "Right"))
    }

    @Test
    fun `no word of the document is readable in the protected bytes`() {
        val locked = String(protect(plain, "pw"), Charsets.ISO_8859_1)
        assertFalse(locked.contains("Quarterly"))
        assertFalse(locked.contains("confidential"))
        // Text extraction without the password finds nothing.
        assertFalse(runCatching { text(protect(plain, "pw")) }.getOrDefault("").contains("Quarterly"))
    }

    @Test
    fun `every page survives, unchanged after unlocking`() {
        val opened = (PdfUnlocker().unlock(protect(plain, "pw"), "pw") as PdfUnlockResult.Unlocked).bytes
        assertEquals(PdfObjectGraph.parse(plain).pages().size, PdfObjectGraph.parse(opened).pages().size)
        assertEquals(text(plain), text(opened))
    }

    @Test
    fun `images keep their exact bytes through protect and unlock`() {
        val jpeg = TestImages.jpeg(40, 30)
        val pdf = TestImages.Pdf().apply {
            obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
            obj(2, "<< /Type /Pages /Count 1 /Kids [3 0 R] >>")
            obj(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << /XObject << /Im0 4 0 R >> >> >>")
            stream(4, "/Type /XObject /Subtype /Image /Width 40 /Height 30 /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", jpeg)
        }.bytes()
        val opened = (PdfUnlocker().unlock(protect(pdf, "pw"), "pw") as PdfUnlockResult.Unlocked).bytes
        val extractor = (PdfImageExtractor.open(opened) as PdfImageExtractor.OpenResult.Opened).extractor
        assertArrayEquals(jpeg, (extractor.read(extractor.images().single()) as PdfImageExtractor.ExtractedImage.Jpeg).bytes)
    }

    @Test
    fun `unicode passwords work`() {
        val locked = protect(plain, "पासवर्ड-१२३ é")
        assertTrue(PdfUnlocker().unlock(locked, "पासवर्ड-१२३ é") is PdfUnlockResult.Unlocked)
        assertSame(PdfUnlockResult.WrongPassword, PdfUnlocker().unlock(locked, "पासवर्ड-१२३ e"))
    }

    @Test
    fun `two protections of the same file differ - salts and IVs are random`() {
        assertFalse(protect(plain, "pw").contentEquals(protect(plain, "pw")))
    }

    @Test
    fun `a file that already needs a password is refused`() {
        assertSame(PdfProtectResult.AlreadyProtected, PdfProtector().protect(fixture("aes-128"), "new"))
        assertSame(PdfProtectResult.AlreadyProtected, PdfProtector().protect(protect(plain, "a"), "b"))
    }

    @Test
    fun `a file locked only against printing is re-protected with the new password`() {
        val locked = protect(fixture("owner-only-aes-128"), "fresh")
        val opened = PdfUnlocker().unlock(locked, "fresh")
        assertTrue(opened is PdfUnlockResult.Unlocked)
        assertTrue(text((opened as PdfUnlockResult.Unlocked).bytes).contains("Quarterly report page one"))
    }

    @Test
    fun `garbage is a failure, not a crash`() {
        assertSame(PdfProtectResult.Failed, PdfProtector().protect("not a pdf".toByteArray(), "pw"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an empty password is not allowed`() {
        PdfProtector().protect(plain, "")
    }
}

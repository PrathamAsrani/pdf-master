package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures in resources/protected were written from one two-page document
 * (plain.pdf), once per encryption method, with the user password
 * "open sesame" and the owner password "owner-pass" — by pypdf, and the objstm
 * ones by qpdf, which packs objects into encrypted object streams behind a
 * cross-reference stream (objstm-aes-128 also leaves its metadata in the
 * clear). owner-only has an empty user password: it opens without asking, but
 * is still encrypted.
 */
class PdfUnlockerTest {

    private val unlocker = PdfUnlocker()

    private fun fixture(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/protected/$name.pdf")) { "Missing fixture $name" }
            .use { it.readBytes() }

    private fun unlocked(name: String, password: String): ByteArray {
        val result = unlocker.unlock(fixture(name), password)
        assertTrue("$name with \"$password\" gave $result", result is PdfUnlockResult.Unlocked)
        return (result as PdfUnlockResult.Unlocked).bytes
    }

    private fun ByteArray.text() = String(this, Charsets.ISO_8859_1)

    /** What each page's content stream draws, filters undone. */
    private fun pageContents(pdf: ByteArray): List<String> {
        val graph = PdfObjectGraph.parse(pdf)
        return graph.pages().map { page ->
            val stream = graph.resolve(page["Contents"]) as PdfStreamObject
            graph.decoded(stream).text()
        }
    }

    private val everyMethod = listOf(
        "rc4-40", "rc4-128", "aes-128", "aes-256-r5", "aes-256", "objstm-aes-128", "objstm-aes-256",
    )

    @Test
    fun `the user password unlocks every encryption method`() {
        for (method in everyMethod) {
            val pages = pageContents(unlocked(method, "open sesame"))
            assertEquals(method, 2, pages.size)
            assertTrue("$method page 1: ${pages[0]}", pages[0].contains("(Quarterly report page one) Tj"))
            assertTrue("$method page 2: ${pages[1]}", pages[1].contains("(Second page is confidential) Tj"))
        }
    }

    @Test
    fun `the owner password unlocks every encryption method`() {
        for (method in everyMethod) {
            val pages = pageContents(unlocked(method, "owner-pass"))
            assertTrue(method, pages[1].contains("(Second page is confidential) Tj"))
        }
    }

    @Test
    fun `a wrong password opens nothing`() {
        for (method in everyMethod) {
            assertSame(method, PdfUnlockResult.WrongPassword, unlocker.unlock(fixture(method), "open sesame "))
            assertSame(method, PdfUnlockResult.WrongPassword, unlocker.unlock(fixture(method), ""))
        }
    }

    @Test
    fun `an unencrypted file is reported as not protected`() {
        assertSame(PdfUnlockResult.NotProtected, unlocker.unlock(fixture("plain"), "anything"))
    }

    @Test
    fun `the unlocked file names no encryption and needs no password`() {
        for (method in everyMethod) {
            val bytes = unlocked(method, "open sesame")
            val graph = PdfObjectGraph.parse(bytes)
            assertNull(method, graph.trailer()["Encrypt"])
            assertFalse(method, bytes.text().contains("/Encrypt"))
            // Opening it with no password at all goes through the same path a
            // plain file does.
            assertSame(method, PdfUnlockResult.NotProtected, unlocker.unlock(bytes, ""))
        }
    }

    @Test
    fun `strings are decrypted too, not only page content`() {
        for (method in everyMethod) {
            val graph = PdfObjectGraph.parse(unlocked(method, "open sesame"))
            val info = graph.dictionary(graph.trailer()["Info"])
            val title = (graph.resolve(info?.get("Title")) as? PdfStringObject)?.bytes?.toString(Charsets.ISO_8859_1)
            assertEquals(method, "Quarterly report", title)
        }
    }

    @Test
    fun `an owner-only file opens with its empty user password and with the owner password`() {
        assertTrue(pageContents(unlocked("owner-only-aes-128", ""))[0].contains("(Quarterly report page one) Tj"))
        assertTrue(pageContents(unlocked("owner-only-aes-128", "owner-pass"))[0].contains("(Quarterly report page one) Tj"))
    }

    @Test
    fun `the xref of the unlocked file points at the objects it names`() {
        val bytes = unlocked("aes-256", "open sesame")
        val text = bytes.text()
        val start = text.substringAfterLast("startxref\n").substringBefore('\n').trim().toInt()
        assertTrue(text.startsWith("xref", start))
        val rows = text.substring(start).lineSequence().drop(3).takeWhile { it.endsWith(" n ") }.toList()
        rows.forEachIndexed { index, row ->
            val offset = row.substring(0, 10).toInt()
            assertTrue("object ${index + 1} at $offset", text.startsWith("${index + 1} 0 obj", offset))
        }
    }

    @Test
    fun `RC4 is its own inverse and matches a published test vector`() {
        // "Key" / "Plaintext" from the RC4 article's test vectors.
        val cipher = rc4("Key".toByteArray(), "Plaintext".toByteArray())
        assertEquals("BBF316E8D940AF0AD3", cipher.joinToString("") { String.format("%02X", it) })
        assertEquals("Plaintext", String(rc4("Key".toByteArray(), cipher)))
    }
}

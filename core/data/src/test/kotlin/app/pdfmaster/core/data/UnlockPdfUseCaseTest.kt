package app.pdfmaster.core.data

import app.pdfmaster.core.model.PdfFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * protected-aes-256.pdf is a two-page AES-256 file with the user password
 * "open sesame" (a copy of the :core:pdf fixture of the same name).
 */
class UnlockPdfUseCaseTest {

    @get:Rule val folder = TemporaryFolder()

    private val document = PdfFile(id = "doc-1", name = "Report.pdf", externalUri = "content://picked/report")
    private val protectedBytes = requireNotNull(javaClass.getResourceAsStream("/protected-aes-256.pdf")).use { it.readBytes() }

    private fun useCase(source: DocumentSource = DocumentSource { protectedBytes.inputStream() }) =
        UnlockPdfUseCase(source, unlockedDir = { folder.root })

    @Test
    fun `the right password leaves a decrypted copy in the unlocked folder`() = runBlocking {
        val outcome = useCase().unlock(document, "open sesame")

        assertTrue(outcome is UnlockOutcome.Unlocked)
        val file = (outcome as UnlockOutcome.Unlocked).file
        assertEquals(folder.root, file.parentFile)
        val text = String(file.readBytes(), Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-"))
        assertFalse(text.contains("/Encrypt"))
    }

    @Test
    fun `a wrong password writes nothing`() = runBlocking {
        assertSame(UnlockOutcome.WrongPassword, useCase().unlock(document, "nope"))
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    @Test
    fun `a document whose bytes are gone fails rather than asking again`() = runBlocking {
        assertSame(UnlockOutcome.Failed, useCase(DocumentSource { null }).unlock(document, "open sesame"))
    }

    @Test
    fun `a file that turns out not to be protected is a failure, not an unlock`() = runBlocking {
        val plain = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n"
        val outcome = useCase(DocumentSource { plain.byteInputStream() }).unlock(document, "open sesame")
        assertSame(UnlockOutcome.Failed, outcome)
    }
}

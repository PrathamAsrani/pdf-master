package app.pdfmaster.core.data

import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfUnlockResult
import app.pdfmaster.core.pdf.PdfUnlocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a password did for a protected document. */
sealed interface UnlockOutcome {
    /** [file] is a decrypted copy in app-private cache. The caller deletes it when done. */
    class Unlocked(val file: File) : UnlockOutcome
    data object WrongPassword : UnlockOutcome

    /** Certificate protection, or a file too damaged to decrypt. */
    data object Unsupported : UnlockOutcome
    data object Failed : UnlockOutcome
}

/**
 * Opens a password-protected PDF with the password the user typed and writes a
 * decrypted copy the platform renderer can read. The same copy is what "Remove
 * password" saves, so reading and removing are one operation, not two.
 *
 * The password is used once, here, and never stored.
 */
class UnlockPdfUseCase(
    private val documents: DocumentSource,
    /** Where decrypted copies go: app-private cache, see [FileStorage.unlockedDir]. */
    private val unlockedDir: () -> File,
    private val unlocker: PdfUnlocker = PdfUnlocker(),
) {
    suspend fun unlock(document: PdfFile, password: String): UnlockOutcome = withContext(Dispatchers.IO) {
        val bytes = runCatching { documents.openInputStream(document)?.use { it.readBytes() } }.getOrNull()
            ?: return@withContext UnlockOutcome.Failed

        when (val result = unlocker.unlock(bytes, password)) {
            is PdfUnlockResult.Unlocked -> runCatching {
                File(unlockedDir(), "${document.id}.pdf").apply { writeBytes(result.bytes) }
            }.fold(onSuccess = { UnlockOutcome.Unlocked(it) }, onFailure = { UnlockOutcome.Failed })
            PdfUnlockResult.WrongPassword -> UnlockOutcome.WrongPassword
            PdfUnlockResult.Unsupported -> UnlockOutcome.Unsupported
            // The renderer said it needed a password and the file says it has
            // none: nothing a password can fix.
            PdfUnlockResult.NotProtected -> UnlockOutcome.Failed
        }
    }
}

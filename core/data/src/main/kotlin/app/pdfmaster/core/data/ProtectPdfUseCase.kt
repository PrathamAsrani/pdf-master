package app.pdfmaster.core.data

import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.pdf.PdfProtectResult
import app.pdfmaster.core.pdf.PdfProtector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Why a PDF could not be protected. */
enum class ProtectProblem { ALREADY_PROTECTED, UNREADABLE }

class ProtectPdfException(val problem: ProtectProblem) : Exception(problem.name)

/**
 * Puts a password on a document and files the protected copy in the library
 * beside it. The original is left as it was — someone who protects a file to
 * send it still has their own copy to open without typing anything.
 */
class ProtectPdfUseCase(
    private val storage: FileStorage,
    private val documents: DocumentRepository,
    private val protector: PdfProtector = PdfProtector(),
) {
    suspend fun protect(document: PdfFile, password: String): Result<PdfFile> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = documents.openInputStream(document)?.use { it.readBytes() }
                ?: throw ProtectPdfException(ProtectProblem.UNREADABLE)
            val locked = when (val result = protector.protect(bytes, password)) {
                is PdfProtectResult.Protected -> result.bytes
                PdfProtectResult.AlreadyProtected -> throw ProtectPdfException(ProtectProblem.ALREADY_PROTECTED)
                PdfProtectResult.Failed -> throw ProtectPdfException(ProtectProblem.UNREADABLE)
            }
            val target = storage.uniqueFile("${document.name.removeSuffix(".pdf")} (protected)", "pdf")
            target.writeBytes(locked)
            PdfFile(
                id = UUID.randomUUID().toString(),
                name = target.name,
                path = target.absolutePath,
                pageCount = document.pageCount,
                sizeBytes = target.length(),
                createdAt = System.currentTimeMillis(),
                lastOpenedAt = System.currentTimeMillis(),
            ).also { documents.add(it) }
        }
    }

    companion object {
        /** Long enough to resist guessing on a phone keyboard, short enough to type. */
        const val MIN_PASSWORD = 4
    }
}

package app.pdfmaster

import android.app.Application
import app.pdfmaster.core.billing.AccountRepository
import app.pdfmaster.core.billing.AnonymousAccountRepository
import app.pdfmaster.core.billing.EntitlementRepository
import app.pdfmaster.core.billing.FreeForeverEntitlements
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.ai.LlmAnswerer
import app.pdfmaster.core.data.DocumentInsightRepository
import app.pdfmaster.core.data.DocumentRepository
import app.pdfmaster.core.data.ExportPdfUseCase
import app.pdfmaster.core.data.FileStorage
import app.pdfmaster.core.data.SettingsRepository
import app.pdfmaster.core.data.ThumbnailLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The object graph, built once at startup. Nothing in it opens a socket,
 * registers a background job, or reports anything anywhere.
 */
class PdfMasterApp : Application(), AppContainer {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val storage: FileStorage by lazy { FileStorage(this) }
    override val documents: DocumentRepository by lazy { DocumentRepository(this, storage) }
    override val settings: SettingsRepository by lazy { SettingsRepository(this) }
    override val thumbnails: ThumbnailLoader by lazy { ThumbnailLoader() }
    override val exportPdf: ExportPdfUseCase by lazy { ExportPdfUseCase(storage, documents) }
    override val insights: DocumentInsightRepository by lazy {
        DocumentInsightRepository(this, documents)
    }
    override val llm: LlmAnswerer by lazy { LlmAnswerer(this) }

    // Free for everyone, nobody signed in. Swap these two lines — and nothing
    // else — when the lifetime unlock ships. See "Going paid" in CLAUDE.md.
    override val entitlements: EntitlementRepository by lazy { FreeForeverEntitlements() }
    override val account: AccountRepository by lazy { AnonymousAccountRepository() }

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            documents.load()
            // Anything handed to another app through the share sheet is a copy;
            // clear the leftovers from the last session.
            storage.clearShareCache()
        }
    }
}

package app.pdfmaster.core.data

import app.pdfmaster.core.billing.AccountRepository
import app.pdfmaster.core.billing.EntitlementRepository

/**
 * The whole object graph, in one interface.
 *
 * Manual DI on purpose: the app has a handful of long-lived objects and no
 * scoping problem, so a framework would add build time and indirection for
 * nothing. Feature modules receive this at their navigation entry point and
 * construct their own ViewModels from it — swap in Hilt the day this outgrows
 * one file, and no screen has to change.
 */
interface AppContainer {
    val storage: FileStorage
    val documents: DocumentRepository
    val settings: SettingsRepository
    val thumbnails: ThumbnailLoader
    val exportPdf: ExportPdfUseCase

    /** On-device reading of an open document, for the ask-this-PDF panel. */
    val insights: DocumentInsightRepository

    /** The generator, consulted only after the exact answers decline. */
    val llm: app.pdfmaster.core.ai.LlmAnswerer

    /**
     * The monetisation seam. Both are free/anonymous implementations today and
     * are here so the paid tier is an addition later rather than surgery on
     * every screen — see "Going paid" in CLAUDE.md.
     */
    val entitlements: EntitlementRepository
    val account: AccountRepository
}

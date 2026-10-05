package app.pdfmaster.core.data

import app.pdfmaster.core.billing.AccountRepository
import app.pdfmaster.core.billing.EntitlementRepository
import app.pdfmaster.core.billing.PurchaseCoordinator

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

    /** First pages of saved documents, for the file list. */
    val documentThumbnails: DocumentThumbnails
    val exportPdf: ExportPdfUseCase
    val convertDocument: ConvertDocumentUseCase
    val wordDocuments: WordDocumentReader

    /** Excel, Google Sheets downloads, CSV and TSV, for the sheet viewer. */
    val spreadsheets: SpreadsheetDocuments
    val transfer: DocumentTransfer
    val unlockPdf: UnlockPdfUseCase
    val applyPdfEdits: ApplyPdfEditsUseCase
    val pageText: PageTextUseCase

    /** Merging documents together and splitting one up. */
    val organisePdf: OrganisePdfUseCase

    /** JPG to PDF and PDF to JPG. */
    val imagesToPdf: ImagesToPdfUseCase
    val protectPdf: ProtectPdfUseCase

    /** Create ZIP: any files and folders into one archive. */
    val zipArchive: ZipArchiveUseCase
    val pdfToImages: PdfToImagesUseCase

    /**
     * The monetisation seam. Both are free/anonymous implementations today and
     * are here so the paid tier is an addition later rather than surgery on
     * every screen — see "Going paid" in CLAUDE.md.
     */
    val entitlements: EntitlementRepository
    val account: AccountRepository

    /**
     * Buying, kept apart from entitlement: this is the only thing that needs a
     * store, a price and an Activity. Free today, so it sells nothing.
     */
    val purchases: PurchaseCoordinator
}

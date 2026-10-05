package app.pdfmaster

import android.app.Application
import app.pdfmaster.core.billing.AccountRepository
import app.pdfmaster.core.billing.AnonymousAccountRepository
import app.pdfmaster.core.billing.EntitlementRepository
import app.pdfmaster.core.billing.FreeForeverEntitlements
import app.pdfmaster.core.billing.NoPurchasesAvailable
import app.pdfmaster.core.billing.PlayBillingPurchases
import app.pdfmaster.core.billing.PurchaseCoordinator
import app.pdfmaster.core.billing.WalletEntitlements
import app.pdfmaster.core.billing.WalletStore
import app.pdfmaster.core.data.SecureWalletStore
import app.pdfmaster.core.data.AppContainer
import app.pdfmaster.core.data.ApplyPdfEditsUseCase
import app.pdfmaster.core.data.ConvertDocumentUseCase
import app.pdfmaster.core.data.DocumentRepository
import app.pdfmaster.core.data.OrganisePdfUseCase
import app.pdfmaster.core.data.ImagesToPdfUseCase
import app.pdfmaster.core.data.PdfToImagesUseCase
import app.pdfmaster.core.data.ProtectPdfUseCase
import app.pdfmaster.core.data.ZipArchiveUseCase
import app.pdfmaster.core.data.PageTextUseCase
import app.pdfmaster.core.data.DocumentTransfer
import app.pdfmaster.core.data.ExportPdfUseCase
import app.pdfmaster.core.data.FileStorage
import app.pdfmaster.core.data.SettingsRepository
import app.pdfmaster.core.data.SystemFontLibrary
import app.pdfmaster.core.data.DocumentThumbnails
import app.pdfmaster.core.data.ThumbnailLoader
import app.pdfmaster.core.data.UnlockPdfUseCase
import app.pdfmaster.core.data.WordDocumentReader
import app.pdfmaster.core.data.SpreadsheetDocuments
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
    override val documentThumbnails: DocumentThumbnails by lazy { DocumentThumbnails(storage, documents) }
    override val exportPdf: ExportPdfUseCase by lazy { ExportPdfUseCase(storage, documents) }

    /**
     * Faces for converted documents are read from /system/fonts. The app's own
     * bundled Barlow is the last resort — it is a display face and wrong for
     * body copy, but a document set in it beats a conversion that fails.
     */
    private val fontLibrary: SystemFontLibrary by lazy {
        SystemFontLibrary {
            runCatching { resources.openRawResource(app.pdfmaster.core.design.R.font.barlow_regular).use { it.readBytes() } }
                .getOrNull()
        }
    }

    override val convertDocument: ConvertDocumentUseCase by lazy {
        ConvertDocumentUseCase(this, storage, documents, fontLibrary)
    }
    override val wordDocuments: WordDocumentReader by lazy { WordDocumentReader(this, storage) }
    override val spreadsheets: SpreadsheetDocuments by lazy { SpreadsheetDocuments(this, storage) }
    override val transfer: DocumentTransfer by lazy { DocumentTransfer(this, documents, storage) }
    override val unlockPdf: UnlockPdfUseCase by lazy { UnlockPdfUseCase(documents, unlockedDir = { storage.unlockedDir }) }
    override val applyPdfEdits: ApplyPdfEditsUseCase by lazy {
        ApplyPdfEditsUseCase(this, storage, documents, fontLibrary)
    }
    override val pageText: PageTextUseCase by lazy { PageTextUseCase(documents) }
    override val organisePdf: OrganisePdfUseCase by lazy {
        OrganisePdfUseCase(this, storage, documents)
    }
    override val imagesToPdf: ImagesToPdfUseCase by lazy { ImagesToPdfUseCase(this, storage, documents) }
    override val pdfToImages: PdfToImagesUseCase by lazy { PdfToImagesUseCase(this, storage) }
    override val protectPdf: ProtectPdfUseCase by lazy { ProtectPdfUseCase(storage, documents) }
    override val zipArchive: ZipArchiveUseCase by lazy { ZipArchiveUseCase(this) }

    /**
     * Pay-as-you-go through Google Play. The wallet is a signed local cache of
     * what Play already knows; nobody is signed in to anything of ours.
     *
     * [PLAY_PUBLIC_KEY] is the app's licensing key from Play Console →
     * Monetise with Play → Licensing. Every receipt is signature-checked against it.
     */
    private val walletStore: WalletStore by lazy { SecureWalletStore(this, applicationScope) }

    override val entitlements: EntitlementRepository by lazy {
        if (billingActive) WalletEntitlements(walletStore, applicationScope) else FreeForeverEntitlements()
    }
    override val account: AccountRepository by lazy { AnonymousAccountRepository() }
    override val purchases: PurchaseCoordinator by lazy {
        if (billingActive) {
            PlayBillingPurchases(this, applicationScope, walletStore, PLAY_PUBLIC_KEY)
        } else {
            NoPurchasesAvailable()
        }
    }

    /**
     * Billing is live in release builds and off in debug ones, because a debug
     * build is not installed from Play and so can buy nothing — leaving the
     * paywall on would make the editor untestable. Set [PAYWALL_IN_DEBUG] to
     * true to exercise the sheet on a device.
     */
    private val billingActive: Boolean get() = !BuildConfig.DEBUG || PAYWALL_IN_DEBUG

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            documents.load()
            // Anything handed to another app through the share sheet is a copy;
            // clear the leftovers from the last session.
            storage.clearShareCache()
            // Decrypted copies of protected PDFs live only while the reader has
            // one open; anything left over is from a session that was killed.
            storage.clearUnlockedCache()
            // PDF to JPG's working copies and unsaved pictures.
            storage.clearImageExportCache()
            // Banks anything bought while the app was closed, and anything a
            // UPI payment settled after the sheet was dismissed.
            (purchases as? PlayBillingPurchases)?.refresh()
        }
    }
}

/**
 * The licensing public key from Play Console → Monetize with Play →
 * Monetization setup → Licensing. Public by design: it only verifies that a
 * receipt was signed by Google. See "Going paid" in CLAUDE.md.
 */
private val PLAY_PUBLIC_KEY: String? =
    "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA1gw+jQXry2m4IPb3ELAVAx0MoWfXOGoJRpuWupX7DfeS1fW7ESR6FERYvkRqd9HD8otEK4Y9ATSH0SkUnVh367Z0ODW6hB/q6eJA/RRcv46LPZyeGycbQyFkbshZZrz3xdRWwNAChvp/EVn09WisC6z47shfojBdJEXcVOswrwouuV4J8YYoU+c+P4/EenuYiXPjUMtVMBEI5X790y4aqj5NL3nlZlgk3WVNHV4KwkUuPbmoy0ls4uoo4Ab9pEBaW9w5HNEC++dVYa460KdsIIZ9sL/Zirra+fRRvC7NrhS9OpGS4XrF2+yeyuTL6edgSfACdWQMzYTyMXQd/bGcYwIDAQAB"

/** Turn on to see the paywall in a debug build. Purchases will not complete. */
private const val PAYWALL_IN_DEBUG = false

package app.pdfmaster.core.billing

import kotlinx.serialization.Serializable

/**
 * What has been paid for, under the pay-as-you-go model.
 *
 * The app is free to install and free to use. A premium feature is free to
 * *work* — someone edits a document, sees the result at full quality, and pays
 * only when they want to keep it. That ordering is the whole product decision:
 * nobody pays for something they have not already seen working.
 *
 * Two things are therefore tracked:
 *
 * - [credits]: saves bought and not yet spent. Play calls this a consumable,
 *   and consuming it is what lets the same product be bought again tomorrow.
 * - [paidDocumentIds]: documents already paid for. Re-saving one is free
 *   forever. Somebody who pays to keep a file and then loses it to a wiped
 *   phone has not bought a download, they have bought that document.
 */
@Serializable
data class Wallet(
    val credits: Int = 0,
    val paidDocumentIds: Set<String> = emptySet(),
    /**
     * Purchase tokens already turned into credits. A token is Google's receipt
     * and is granted exactly once, so replaying an old one — by restoring a
     * copied file, or by handing the same token back twice — grants nothing.
     */
    val redeemedTokens: Set<String> = emptySet(),
    /** When a store last confirmed this. Zero while nothing has ever been bought. */
    val checkedAt: Long = 0L,
) {
    /** True when [documentId] can be saved without paying again. */
    fun coversSave(documentId: String): Boolean = documentId in paidDocumentIds || credits > 0

    /**
     * Spends what the save costs: nothing if the document was already paid
     * for, otherwise one credit, which then covers that document for good.
     */
    fun spendOn(documentId: String): Wallet = when {
        documentId in paidDocumentIds -> this
        credits > 0 -> copy(credits = credits - 1, paidDocumentIds = paidDocumentIds + documentId)
        else -> this
    }

    /**
     * Records a purchase Google has confirmed. A token seen before changes
     * nothing, which is what makes a restored or copied wallet worthless.
     */
    fun redeem(token: String, credits: Int = 1, now: Long = System.currentTimeMillis()): Wallet =
        if (token in redeemedTokens) {
            this
        } else {
            copy(
                credits = this.credits + credits.coerceAtLeast(0),
                redeemedTokens = redeemedTokens + token,
                checkedAt = now,
            )
        }

    fun grant(credits: Int, now: Long = System.currentTimeMillis()): Wallet =
        copy(credits = this.credits + credits.coerceAtLeast(0), checkedAt = now)

    companion object {
        val EMPTY = Wallet()
    }
}

/**
 * What a feature costs, and which product in the store sells it.
 *
 * The amount here is only a fallback for the sheet before the store has
 * answered — the price actually shown comes from the store, already in the
 * viewer's own currency with their own tax in it. That is why there is no
 * exchange-rate table in this app and no reason to ask anyone where they are:
 * a person in Ohio is quoted dollars by Google, from the same ₹9 product.
 */
data class Price(
    val productId: String,
    val fallbackDisplay: String,
)

/**
 * Which features are sold, and as what.
 *
 * Adding a paid feature is an entry here plus a product in Play Console; no
 * screen learns a price, and no screen learns a payment provider.
 */
object PricingCatalog {
    private val prices = mapOf(
        Feature.EDIT_PDF to Price(productId = "export_edited_document", fallbackDisplay = "₹9"),
    )

    fun of(feature: Feature): Price? = prices[feature]

    /** Features with a price are the paid ones; everything else is free. */
    fun isSold(feature: Feature): Boolean = feature in prices
}

/**
 * Buying. Separate from [EntitlementRepository] on purpose: that answers "may
 * they?", this answers "let them buy it", and only the second one needs an
 * Activity, a store connection and a price.
 *
 * Feature screens call this and never a billing library, so the day Play
 * Billing or an alternative provider arrives, it is one new implementation and
 * one line in `PdfMasterApp`.
 */
interface PurchaseCoordinator {
    /** The store's own localised price, or null before the store has answered. */
    suspend fun displayPrice(feature: Feature): String?

    /**
     * Starts the purchase and suspends until it is settled. [host] is the
     * Activity the store's sheet needs; [documentId] is what the purchase will
     * cover once it succeeds.
     */
    suspend fun purchase(host: Any, feature: Feature, documentId: String): PurchaseResult
}

sealed interface PurchaseResult {
    /** Paid, and the wallet already knows. */
    data object Purchased : PurchaseResult

    /** Sent, but the money has not landed yet — UPI does this routinely. */
    data object Pending : PurchaseResult
    data object Cancelled : PurchaseResult
    data class Failed(val message: String) : PurchaseResult

    /** Nothing to pay: this install already covers it. */
    data object AlreadyOwned : PurchaseResult
}

/**
 * Today's implementation: every feature is free, so there is nothing to buy.
 *
 * It exists so the paywall, the wallet and the screens can all be written and
 * tested now, and the free app keeps behaving exactly as it always has —
 * [FreeForeverEntitlements] grants everything, so no sheet is ever raised.
 */
class NoPurchasesAvailable : PurchaseCoordinator {
    override suspend fun displayPrice(feature: Feature): String? = null
    override suspend fun purchase(host: Any, feature: Feature, documentId: String): PurchaseResult =
        PurchaseResult.AlreadyOwned
}

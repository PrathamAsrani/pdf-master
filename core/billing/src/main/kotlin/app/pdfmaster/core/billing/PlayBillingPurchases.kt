package app.pdfmaster.core.billing

import android.app.Activity
import android.content.Context
import android.util.Base64
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import kotlin.coroutines.resume

/**
 * Buying through Google Play.
 *
 * Products are **consumables**: each purchase is consumed as soon as it is
 * banked, which is what lets the same ₹9 product be bought again for the next
 * document. That is what makes this pay-as-you-go rather than an unlock.
 *
 * Three things this class refuses to get wrong:
 *
 * - **Pending purchases.** A UPI payment arrives `PENDING` and becomes
 *   `PURCHASED` minutes later. Nothing is granted on pending — the money has
 *   not moved — and [refresh] picks it up when it does.
 * - **Purchases that completed while the app was dead.** Every start queries
 *   Play for what this account owns and banks anything unredeemed, so nobody
 *   pays and gets nothing.
 * - **Receipts that Google did not sign.** With [publicKeyBase64] set, the
 *   signature on every purchase is checked against the app's own key before a
 *   credit is granted, so a faked store cannot mint credits.
 *
 * The store is asked for the price, never told one: what the sheet shows is
 * `ProductDetails.formattedPrice`, already in the viewer's currency.
 */
class PlayBillingPurchases(
    context: Context,
    private val scope: CoroutineScope,
    private val store: WalletStore,
    /**
     * The app's licensing public key, from Play Console → Monetise → Licensing.
     * Null disables verification, which is only acceptable in a debug build.
     */
    private val publicKeyBase64: String? = null,
) : PurchaseCoordinator {

    private val application = context.applicationContext
    private val connecting = Mutex()
    private var pending: CompletableDeferred<PurchaseResult>? = null

    private val listener = PurchasesUpdatedListener { result, purchases ->
        scope.launch { onPurchasesUpdated(result, purchases.orEmpty()) }
    }

    private val client = BillingClient.newBuilder(application)
        .setListener(listener)
        .enablePendingPurchases(
            // One-time products only: this app sells no subscriptions.
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    /** Banks anything Play already knows about. Safe to call at any time. */
    suspend fun refresh() {
        if (!connect()) return
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val purchases = suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(params) { _, list -> continuation.resume(list) }
        }
        purchases.forEach { bank(it) }
    }

    override suspend fun displayPrice(feature: Feature): String? {
        val price = PricingCatalog.of(feature) ?: return null
        return productDetails(price.productId)?.oneTimePurchaseOfferDetails?.formattedPrice
    }

    override suspend fun purchase(host: Any, feature: Feature, documentId: String): PurchaseResult {
        if (store.current().coversSave(documentId)) return PurchaseResult.AlreadyOwned

        val activity = host as? Activity ?: return PurchaseResult.Failed(NO_HOST)
        val price = PricingCatalog.of(feature) ?: return PurchaseResult.AlreadyOwned
        if (!connect()) return PurchaseResult.Failed(NO_STORE)

        val details = productDetails(price.productId) ?: return PurchaseResult.Failed(NO_PRODUCT)
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(details)
                        .build()
                )
            )
            .build()

        val settled = CompletableDeferred<PurchaseResult>()
        pending = settled
        val launch = client.launchBillingFlow(activity, params)
        if (launch.responseCode != BillingClient.BillingResponseCode.OK) {
            pending = null
            return PurchaseResult.Failed(launch.debugMessage.ifBlank { NO_STORE })
        }
        return settled.await()
    }

    private suspend fun onPurchasesUpdated(result: BillingResult, purchases: List<Purchase>) {
        val outcome = when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                var banked = false
                var waiting = false
                for (purchase in purchases) {
                    when (purchase.purchaseState) {
                        Purchase.PurchaseState.PURCHASED -> banked = bank(purchase) || banked
                        // The sheet is closed but the money has not moved yet.
                        Purchase.PurchaseState.PENDING -> waiting = true
                        else -> Unit
                    }
                }
                when {
                    banked -> PurchaseResult.Purchased
                    waiting -> PurchaseResult.Pending
                    else -> PurchaseResult.Failed(NOT_BANKED)
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> PurchaseResult.Cancelled
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> PurchaseResult.AlreadyOwned
            else -> PurchaseResult.Failed(result.debugMessage.ifBlank { NO_STORE })
        }
        pending?.complete(outcome)
        pending = null
    }

    /**
     * Turns a confirmed purchase into a credit, once. Returns false when there
     * was nothing to bank — an unsigned receipt, or a token already redeemed.
     */
    private suspend fun bank(purchase: Purchase): Boolean {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return false
        if (!isSignedByGoogle(purchase)) return false
        if (purchase.purchaseToken in store.current().redeemedTokens) {
            // Already ours; consume it again in case that step was interrupted.
            consume(purchase)
            return false
        }

        store.update { it.redeem(purchase.purchaseToken, credits = purchase.quantity.coerceAtLeast(1)) }
        // Consuming is what makes the product buyable again for the next document.
        consume(purchase)
        return true
    }

    private suspend fun consume(purchase: Purchase) {
        val params = ConsumeParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build()
        suspendCancellableCoroutine { continuation ->
            client.consumeAsync(params) { _, _ -> continuation.resume(Unit) }
        }
    }

    /**
     * Checks Play's RSA signature over the receipt. Without the key this
     * returns true — a debug build with no key configured still works, and a
     * release build without one is a mistake worth making loudly in review.
     */
    private fun isSignedByGoogle(purchase: Purchase): Boolean {
        val key = publicKey ?: return true
        return runCatching {
            Signature.getInstance("SHA1withRSA").apply {
                initVerify(key)
                update(purchase.originalJson.toByteArray(Charsets.UTF_8))
            }.verify(Base64.decode(purchase.signature, Base64.DEFAULT))
        }.getOrDefault(false)
    }

    private val publicKey: PublicKey? by lazy {
        publicKeyBase64?.let { encoded ->
            runCatching {
                KeyFactory.getInstance("RSA")
                    .generatePublic(X509EncodedKeySpec(Base64.decode(encoded, Base64.DEFAULT)))
            }.getOrNull()
        }
    }

    private suspend fun productDetails(productId: String): ProductDetails? {
        if (!connect()) return null
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(productId)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        return suspendCancellableCoroutine { continuation ->
            // Billing 8 hands back a result object rather than a bare list:
            // it also reports the products Play could not fetch.
            client.queryProductDetailsAsync(params) { _, result ->
                continuation.resume(result.productDetailsList.firstOrNull { it.productId == productId })
            }
        }
    }

    private suspend fun connect(): Boolean = connecting.withLock {
        if (client.isReady) return@withLock true
        suspendCancellableCoroutine { continuation ->
            client.startConnection(object : BillingClientStateListener {
                private var resumed = false
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (resumed) return
                    resumed = true
                    continuation.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() {
                    if (resumed) return
                    resumed = true
                    continuation.resume(false)
                }
            })
        }
    }

    private companion object {
        const val NO_HOST = "The payment sheet needs an open screen."
        const val NO_STORE = "Google Play is not available on this device."
        const val NO_PRODUCT = "This purchase is not available yet."
        const val NOT_BANKED = "That payment could not be confirmed."
    }
}

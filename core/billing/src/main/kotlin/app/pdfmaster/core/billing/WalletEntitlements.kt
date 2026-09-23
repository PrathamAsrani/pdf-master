package app.pdfmaster.core.billing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the wallet says this install may do.
 *
 * Pay-as-you-go asks a question per document rather than per feature — "is
 * this one paid for?" — so [covers] is the one that matters and [has] answers
 * the blunter version for screens that only need to know whether a feature is
 * sold at all.
 *
 * Nothing here is the source of truth. The wallet is a cache of what Google
 * already knows; [PlayBillingPurchases.refresh] rebuilds it from Play's own
 * record of this account's purchases.
 */
class WalletEntitlements(
    private val store: WalletStore,
    scope: CoroutineScope,
) : EntitlementRepository {

    private val _entitlements = MutableStateFlow(Entitlements.NONE)
    override val entitlements: StateFlow<Entitlements> = _entitlements.asStateFlow()

    init {
        scope.launch {
            store.wallet.collect { wallet ->
                // A credit in hand is an entitlement to one more save.
                _entitlements.value = Entitlements(
                    lifetimeUnlock = wallet.credits > 0,
                    checkedAt = wallet.checkedAt,
                )
            }
        }
    }

    override suspend fun refresh() = Unit

    override fun has(feature: Feature): Boolean =
        !PricingCatalog.isSold(feature) || store.current().credits > 0

    override fun covers(feature: Feature, documentId: String): Boolean =
        !PricingCatalog.isSold(feature) || store.current().coversSave(documentId)

    override suspend fun spend(feature: Feature, documentId: String) {
        if (!PricingCatalog.isSold(feature)) return
        store.update { it.spendOn(documentId) }
    }
}

package app.pdfmaster.core.billing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/**
 * What this install is allowed to do.
 *
 * [checkedAt] is when the server last confirmed it. A paying user on a plane
 * must not lose what they bought, so the app trusts a cached entitlement for a
 * long grace period and fails open — see [isUsable].
 */
@Serializable
data class Entitlements(
    val lifetimeUnlock: Boolean = false,
    val checkedAt: Long = 0L,
) {
    fun has(feature: Feature): Boolean = lifetimeUnlock

    /**
     * A cached grant stays good for [GRACE_PERIOD_MILLIS] without a refresh.
     * Long by design: a failed network call must never look like a revoked
     * purchase to someone who paid.
     */
    fun isUsable(now: Long = System.currentTimeMillis()): Boolean =
        lifetimeUnlock && (checkedAt <= 0L || now - checkedAt < GRACE_PERIOD_MILLIS)

    companion object {
        const val GRACE_PERIOD_MILLIS: Long = 30L * 24 * 60 * 60 * 1000 // 30 days

        val NONE = Entitlements()
    }
}

/**
 * The single seam between "what the user may do" and "how it was paid for".
 *
 * Feature screens depend on this and nothing else — no Play Billing client, no
 * Razorpay or Cashfree SDK, no HTTP. Swapping in a real provider later means
 * writing one new implementation and changing one line in `PdfMasterApp`;
 * not one screen changes.
 */
interface EntitlementRepository {
    val entitlements: StateFlow<Entitlements>

    /** Re-check with whatever backs this implementation. A no-op while free. */
    suspend fun refresh()

    fun has(feature: Feature): Boolean = entitlements.value.has(feature)

    /**
     * Whether [documentId] may be saved without paying again. Pay-as-you-go
     * asks per document; a feature sold outright answers the same for all.
     */
    fun covers(feature: Feature, documentId: String): Boolean = has(feature)

    /** Spends what the save cost, once it has actually been written. */
    suspend fun spend(feature: Feature, documentId: String) = Unit
}

/**
 * Today's implementation: everything the app can do, it does for free.
 *
 * The app collects nothing, talks to no network and asks for no account, so
 * there is nothing to check and nothing to call. This class exists so the seam
 * is already in place — when the paid tier arrives it is an addition, not
 * surgery on every screen.
 */
class FreeForeverEntitlements : EntitlementRepository {
    private val _entitlements = MutableStateFlow(Entitlements(lifetimeUnlock = true))
    override val entitlements: StateFlow<Entitlements> = _entitlements.asStateFlow()
    override suspend fun refresh() = Unit
}

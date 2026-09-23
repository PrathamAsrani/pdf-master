package app.pdfmaster.core.billing

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the wallet is kept between sessions.
 *
 * Implementations must treat their own storage as hostile: a file on a device
 * is a file the device's owner can edit. See `SecureWalletStore` in
 * `:core:data` for how that is handled, and [PlayBillingPurchases] for why the
 * stored copy is only ever a cache of what Google already knows.
 */
interface WalletStore {
    val wallet: Flow<Wallet>

    /** The value right now, for the synchronous questions a screen asks. */
    fun current(): Wallet

    suspend fun update(block: (Wallet) -> Wallet)
}

/** For tests, and for a build with no persistence at all. */
class InMemoryWalletStore(initial: Wallet = Wallet.EMPTY) : WalletStore {
    private val state = MutableStateFlow(initial)
    override val wallet: Flow<Wallet> = state.asStateFlow()
    override fun current(): Wallet = state.value
    override suspend fun update(block: (Wallet) -> Wallet) {
        state.value = block(state.value)
    }
}

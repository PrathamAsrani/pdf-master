package app.pdfmaster.core.billing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

/** How the person proved who they are. Both are planned; neither exists yet. */
@Serializable
enum class SignInMethod {
    /** Sign in with Google — no OTP cost, and the account survives a new phone number. */
    GOOGLE,

    /** Phone + OTP. The familiar route in India, and what a UPI receipt is tied to. */
    PHONE,
}

/**
 * A signed-in person.
 *
 * [id] is issued by our own backend and is the key an entitlement hangs off.
 * It is deliberately **not** derived from device hardware: `ANDROID_ID` changes
 * on factory reset, IMEI and serial are unavailable to apps since Android 10,
 * and the advertising ID is resettable and may not be used for entitlement.
 * A purchase follows the person, not the handset.
 */
@Serializable
data class Account(
    val id: String,
    val method: SignInMethod,
    /** E.164, e.g. +919145495032. Present for [SignInMethod.PHONE]. */
    val phoneE164: String? = null,
    /** Present for [SignInMethod.GOOGLE]. */
    val email: String? = null,
    val displayName: String? = null,
)

sealed interface SignInState {
    /** The only state that exists today, and the state every free user stays in. */
    data object SignedOut : SignInState

    data class SignedIn(val account: Account) : SignInState
}

/**
 * Who is using the app, if anyone.
 *
 * Sign-in will only ever be required to *buy* or to *restore* a purchase.
 * Everything shipped free must keep working signed out, offline, forever — that
 * promise is on the first screen of the app and on the store listing.
 */
interface AccountRepository {
    val state: StateFlow<SignInState>

    val account: Account?
        get() = (state.value as? SignInState.SignedIn)?.account

    suspend fun signOut()
}

/**
 * Today's implementation: nobody signs in, because there is nothing to sign in
 * to. No account, no phone number, no email, no identifiers — which is what the
 * Data safety declaration and the privacy policy currently say.
 */
class AnonymousAccountRepository : AccountRepository {
    private val _state = MutableStateFlow<SignInState>(SignInState.SignedOut)
    override val state: StateFlow<SignInState> = _state.asStateFlow()
    override suspend fun signOut() = Unit
}

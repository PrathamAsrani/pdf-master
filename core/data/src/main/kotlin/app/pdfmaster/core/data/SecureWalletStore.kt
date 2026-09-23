package app.pdfmaster.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.pdfmaster.core.billing.Wallet
import app.pdfmaster.core.billing.WalletStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac

private val Context.walletStore: DataStore<Preferences> by preferencesDataStore(name = "wallet")

/** Signs and checks the wallet. Separated so the rules can be tested off-device. */
interface WalletSigner {
    fun sign(payload: String): String
    fun verify(payload: String, signature: String): Boolean
}

/**
 * The wallet on disk, signed with a key held in the Android Keystore.
 *
 * What this stops: someone editing the file — through a backup, a rooted
 * device or a file manager — to give themselves credits. The signing key is
 * generated inside the Keystore, is not exportable, and is bound to this app's
 * signature, so an edited wallet fails its check and a wallet copied to
 * another device or a repackaged APK is worthless.
 *
 * What it does not stop, and no client-side measure can: someone who fully
 * controls their own device. That is why the wallet is only ever a **cache**.
 * Google's record of the purchase is the real thing, `redeemedTokens` makes a
 * receipt spendable exactly once, and a tampered file simply resets to empty
 * and is rebuilt from Play at the next connection. The only way to make
 * entitlement genuinely unforgeable is to keep it on a server, which is a
 * later step and is written up in "Going paid".
 */
class SecureWalletStore(
    private val context: Context,
    scope: CoroutineScope,
    private val signer: WalletSigner = KeystoreWalletSigner(),
) : WalletStore {

    private val json = Json { ignoreUnknownKeys = true }
    private val cached = MutableStateFlow(Wallet.EMPTY)

    private object Keys {
        val wallet = stringPreferencesKey("wallet_json")
        val signature = stringPreferencesKey("wallet_signature")
    }

    override val wallet: Flow<Wallet> = context.walletStore.data.map { prefs -> read(prefs) }

    init {
        scope.launch { wallet.collect { cached.value = it } }
    }

    override fun current(): Wallet = cached.value

    override suspend fun update(block: (Wallet) -> Wallet) {
        context.walletStore.edit { prefs ->
            val updated = block(read(prefs))
            val payload = json.encodeToString(updated)
            prefs[Keys.wallet] = payload
            prefs[Keys.signature] = signer.sign(payload)
        }
        cached.value = context.walletStore.data.first().let { read(it) }
    }

    /** An unreadable or unsigned wallet is treated as empty, never as credit. */
    private fun read(prefs: Preferences): Wallet {
        val payload = prefs[Keys.wallet] ?: return Wallet.EMPTY
        val signature = prefs[Keys.signature] ?: return Wallet.EMPTY
        if (!signer.verify(payload, signature)) return Wallet.EMPTY
        return runCatching { json.decodeFromString<Wallet>(payload) }.getOrDefault(Wallet.EMPTY)
    }
}

/**
 * HMAC-SHA256 with a key the Keystore generates and will not hand back. The
 * key never leaves secure hardware where the device has it, so the signature
 * cannot be recomputed for an edited wallet by anything but this app.
 */
class KeystoreWalletSigner(private val alias: String = "pdfmaster.wallet") : WalletSigner {

    override fun sign(payload: String): String = runCatching {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key())
        android.util.Base64.encodeToString(
            mac.doFinal(payload.toByteArray(Charsets.UTF_8)),
            android.util.Base64.NO_WRAP,
        )
    }.getOrDefault("")

    override fun verify(payload: String, signature: String): Boolean {
        val expected = sign(payload)
        if (expected.isEmpty() || signature.isEmpty()) return false
        // Constant-time: a byte-by-byte comparison that stops early leaks how
        // much of a forged signature was right.
        return java.security.MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            signature.toByteArray(Charsets.UTF_8),
        )
    }

    private fun key(): javax.crypto.SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

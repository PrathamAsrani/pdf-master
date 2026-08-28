package app.pdfmaster.core.billing

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementTest {

    @Test
    fun `while the app is free every feature is available`() = runTest {
        val repository = FreeForeverEntitlements()
        repository.refresh()
        Feature.entries.forEach { feature ->
            assertTrue("$feature should be free today", repository.has(feature))
        }
    }

    @Test
    fun `without an unlock nothing gated is available`() {
        val none = Entitlements.NONE
        Feature.entries.forEach { feature ->
            assertFalse(none.has(feature))
        }
    }

    @Test
    fun `a cached unlock survives a long offline stretch`() {
        val now = 1_000_000_000_000L
        val bought = Entitlements(lifetimeUnlock = true, checkedAt = now - 29L * 24 * 60 * 60 * 1000)
        assertTrue("a paying user offline for 29 days keeps their features", bought.isUsable(now))
    }

    @Test
    fun `a stale cache stops being trusted once the grace period passes`() {
        val now = 1_000_000_000_000L
        val stale = Entitlements(lifetimeUnlock = true, checkedAt = now - 31L * 24 * 60 * 60 * 1000)
        assertFalse(stale.isUsable(now))
    }

    @Test
    fun `nobody is signed in while the app is free`() = runTest {
        val accounts = AnonymousAccountRepository()
        assertEquals(SignInState.SignedOut, accounts.state.value)
        assertEquals(null, accounts.account)
    }
}

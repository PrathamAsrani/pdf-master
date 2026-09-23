package app.pdfmaster.core.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wallet decides who gets charged, so its arithmetic is pinned here: a
 * credit is spent once, a document paid for stays paid, and nothing is ever
 * charged twice for the same file.
 */
class WalletTest {

    @Test
    fun `an empty wallet covers nothing`() {
        assertFalse(Wallet.EMPTY.coversSave("doc-1"))
    }

    @Test
    fun `a credit covers one save and is then spent`() {
        val wallet = Wallet.EMPTY.grant(1)
        assertTrue(wallet.coversSave("doc-1"))

        val after = wallet.spendOn("doc-1")
        assertEquals(0, after.credits)
        assertTrue("the document stays paid for", after.coversSave("doc-1"))
        assertFalse("another document is not covered", after.coversSave("doc-2"))
    }

    @Test
    fun `saving the same document again is free and costs no credit`() {
        val wallet = Wallet.EMPTY.grant(2).spendOn("doc-1")
        assertEquals(1, wallet.credits)

        val again = wallet.spendOn("doc-1")
        assertEquals("a re-save must not spend a credit", 1, again.credits)
        assertTrue(again.coversSave("doc-1"))
    }

    @Test
    fun `spending with nothing in the wallet changes nothing`() {
        val empty = Wallet.EMPTY.spendOn("doc-1")
        assertEquals(Wallet.EMPTY, empty.copy(checkedAt = 0L))
        assertFalse(empty.coversSave("doc-1"))
    }

    @Test
    fun `credits add up and a grant records when the store answered`() {
        val wallet = Wallet.EMPTY.grant(1, now = 1_000L).grant(2, now = 2_000L)
        assertEquals(3, wallet.credits)
        assertEquals(2_000L, wallet.checkedAt)
    }

    @Test
    fun `a purchase token is worth one credit, however often it is presented`() {
        val once = Wallet.EMPTY.redeem("token-abc")
        assertEquals(1, once.credits)

        val again = once.redeem("token-abc").redeem("token-abc")
        assertEquals("replaying a receipt must grant nothing", 1, again.credits)

        val other = again.redeem("token-xyz")
        assertEquals(2, other.credits)
    }

    @Test
    fun `a restored wallet cannot re-spend receipts it has already used`() {
        // What a copied or rolled-back wallet file looks like: the credit is
        // gone, but the tokens that bought it are still on record.
        val spent = Wallet.EMPTY.redeem("token-abc").spendOn("doc-1")
        assertEquals(0, spent.credits)

        val replayed = spent.redeem("token-abc")
        assertEquals(0, replayed.credits)
    }

    @Test
    fun `only features with a price are sold`() {
        assertTrue(PricingCatalog.isSold(Feature.EDIT_PDF))
        assertEquals("export_edited_document", PricingCatalog.of(Feature.EDIT_PDF)?.productId)
        // Everything promised free stays absent from the catalogue.
        assertFalse(PricingCatalog.isSold(Feature.BATCH_EXPORT))
    }
}

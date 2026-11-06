package app.pdfmaster.feature.ask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentContextTest {

    @Test
    fun shortDocumentGoesWholeWithPageMarkers() {
        val text = DocumentContext.build(listOf("Parties and terms.", "The debentures are secured."), "security?")
        assertTrue(text.contains("[Page 1]"))
        assertTrue(text.contains("[Page 2]\nThe debentures are secured."))
    }

    @Test
    fun longDocumentKeepsTheSecurityClauseWhenAskedAboutSecurity() {
        val filler = "Lorem ipsum dolor sit amet. ".repeat(60)
        val pages = List(40) { filler }.toMutableList()
        pages[27] = "The investment is backed by a first-ranking pledge over the shares, held by the trustee."
        // "security" never appears in the clause; the synonym list has to find it.
        val text = DocumentContext.build(pages, "Is any security given against the investment?", budget = 5_000)
        assertTrue(text.contains("[Page 28]"))
        assertTrue(text.contains("pledge over the shares"))
        assertTrue(text.contains("[Page 1]"))
    }

    @Test
    fun budgetIsRespected() {
        val pages = List(100) { "word ".repeat(400) }
        val text = DocumentContext.build(pages, "word", budget = 6_000)
        assertFalse(text.length > 6_000 + 100 * 12)
    }
}

package app.pdfmaster.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two things retrieval alone could not do: compute, and know that "Trusave
 * Fintech Pvt Ltd" is a company even though the page never says "company".
 */
class ArithmeticAndEntitiesTest {

    private val resume = DocumentQa(
        DocumentInsight(
            "doc",
            listOf(
                PageContent(
                    pageIndex = 0,
                    text = "Pratham Ashok Asrani. prathamasrani.cs@gmail.com | +91 9145495032. " +
                        "Software Engineer — Bachatt (Trusave Fintech Pvt Ltd) Aug 2025 – Present. " +
                        "Auto-flagged users with reward amount over ₹999 for manual approval.",
                ),
            ),
        ),
    )

    // ---- arithmetic ---------------------------------------------------------

    @Test
    fun `the example from the brief is answered exactly`() {
        val answer = resume.answer("what is 2+2?")
        assertTrue("expected a computed answer, got $answer", answer is Answer.Computed)
        assertEquals("2+2 = 4", (answer as Answer.Computed).text)
    }

    @Test
    fun `operator precedence and brackets are respected`() {
        assertEquals("2+3*4 = 14", Arithmetic.evaluate("what is 2 + 3 * 4"))
        assertEquals("(2+3)*4 = 20", Arithmetic.evaluate("(2+3)*4"))
        assertEquals("10/4 = 2.5", Arithmetic.evaluate("10 / 4"))
    }

    @Test
    fun `words for operators work too`() {
        assertEquals("7*6 = 42", Arithmetic.evaluate("what is 7 times 6"))
        assertEquals("9-4 = 5", Arithmetic.evaluate("9 minus 4"))
    }

    @Test
    fun `nonsense arithmetic is not answered rather than answered wrongly`() {
        listOf("what is on page 3", "invoice 4471", "hello", "2", "+ +").forEach { input ->
            assertNull("\"$input\" should not be treated as arithmetic", Arithmetic.evaluate(input))
        }
    }

    @Test
    fun `division by zero does not produce an answer`() {
        assertNull(Arithmetic.evaluate("5 / 0"))
    }

    @Test
    fun `a question that merely contains a number still goes to the document`() {
        val answer = resume.answer("what happened in 2025")
        assertTrue("expected document handling, got $answer", answer !is Answer.Computed)
    }

    // ---- entities -----------------------------------------------------------

    @Test
    fun `which company is answered even though the page never says company`() {
        val answer = resume.answer("which company is mentioned")
        assertTrue("expected an answer, got $answer", answer is Answer.Found)
        assertTrue((answer as Answer.Found).body, answer.body.contains("Trusave Fintech Pvt Ltd"))
    }

    @Test
    fun `the email and phone number are found by category`() {
        val email = resume.answer("what is the email") as Answer.Found
        assertTrue(email.body, email.body.contains("prathamasrani.cs@gmail.com"))

        val phone = resume.answer("what is the phone number") as Answer.Found
        assertTrue(phone.body, phone.body.contains("9145495032"))
    }

    @Test
    fun `entity answers carry a page citation like every other answer`() {
        val answer = resume.answer("which company is mentioned") as Answer.Found
        assertEquals(0, answer.citations.single().pageIndex)
    }

    @Test
    fun `asking for a category the document has none of is still refused`() {
        val plain = DocumentQa(
            DocumentInsight("doc", listOf(PageContent(0, "A note about the weather today."))),
        )
        assertTrue(
            "no company on the page, so no company answer",
            plain.answer("which company is mentioned") is Answer.NotInDocument,
        )
    }

    @Test
    fun `an ordinary phrase is not mistaken for a company`() {
        val found = Entities.extract(
            listOf(PageContent(0, "AI-Native Software Engineer | RAG & LLM Systems | Backend")),
        )
        assertTrue(
            "\"LLM Systems\" is a job title, not a firm: $found",
            found.none { it.kind == Entities.Kind.ORGANISATION },
        )
    }

    @Test
    fun `entities are lifted verbatim, never assembled`() {
        val found = Entities.extract(
            listOf(PageContent(0, "Employed at Trusave Fintech Pvt Ltd since 2025.")),
        )
        assertTrue(
            found.any { it.kind == Entities.Kind.ORGANISATION && it.value == "Trusave Fintech Pvt Ltd" },
        )
    }
}

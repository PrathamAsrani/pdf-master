package app.pdfmaster.feature.reader

import app.pdfmaster.core.ai.Answer
import app.pdfmaster.core.ai.Citation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the reader actually sees. The engine's refusal is worthless if the panel
 * dresses it up as an answer, so the wording is pinned here.
 */
class AnswerPhrasingTest {

    @Test
    fun `a refusal is marked as one and states the boundary`() {
        val reply = AnswerPhrasing.toReply(
            Answer.NotInDocument("This 1-page document shows horse, animal."),
        )

        assertTrue("a refusal must be flagged so it is styled as one", reply.refused)
        assertTrue(reply.text, reply.text.contains("isn't in this document"))
        assertTrue(
            "the refusal must say where answers come from: ${reply.text}",
            reply.text.contains("only answer from what's on these pages"),
        )
    }

    @Test
    fun `a refusal still tells the reader what the document holds`() {
        val reply = AnswerPhrasing.toReply(
            Answer.NotInDocument("This 1-page document shows horse, animal."),
        )
        assertTrue(reply.text, reply.text.contains("horse"))
    }

    @Test
    fun `a found answer is passed through verbatim, with its citation`() {
        val body = "The total payable amount is 18,900 rupees."
        val reply = AnswerPhrasing.toReply(
            Answer.Found(body, listOf(Citation(2, body))),
        )

        assertEquals(body, reply.text)
        assertFalse(reply.refused)
        assertEquals(2, reply.citations.single().pageIndex)
    }

    @Test
    fun `an answer never gains words the engine did not produce`() {
        val body = "Payment terms are thirty days."
        val reply = AnswerPhrasing.toReply(Answer.Found(body, emptyList()))
        assertEquals("the panel must not decorate a quote", body, reply.text)
    }

    @Test
    fun `every non-answer is flagged as a refusal so none can read as fact`() {
        listOf(
            Answer.NothingReadable,
            Answer.NotReady,
            Answer.NoQuestion,
            Answer.NotInDocument("summary"),
        ).forEach { answer ->
            assertTrue("$answer should be flagged", AnswerPhrasing.toReply(answer).refused)
        }
    }

    @Test
    fun `an overview reads as an answer, because it is built from the document`() {
        val reply = AnswerPhrasing.toReply(Answer.Overview("This 2-page document mentions invoice."))
        assertFalse(reply.refused)
        assertEquals("This 2-page document mentions invoice.", reply.text)
    }

    @Test
    fun `a computed answer says plainly that it is not from the document`() {
        val reply = AnswerPhrasing.toReply(Answer.Computed("2+2 = 4"))

        assertFalse("arithmetic is an answer, not a refusal", reply.refused)
        assertTrue(reply.text, reply.text.contains("2+2 = 4"))
        assertTrue(
            "provenance must be stated: ${reply.text}",
            reply.text.contains("isn't from this document"),
        )
    }

    @Test
    fun `generated text is labelled as the model's, never as a quote`() {
        val reply = AnswerPhrasing.toReply(
            Answer.Generated("Bachatt is a fintech company.", listOf(Citation(0, "Bachatt"))),
        )

        assertTrue("must be marked as generated", reply.generated)
        assertFalse("it is an answer, not a refusal", reply.refused)
        assertTrue(
            "provenance must be stated: ${reply.text}",
            reply.text.contains("not quoted from this document"),
        )
        assertTrue("and its fallibility: ${reply.text}", reply.text.contains("can be wrong"))
    }

    @Test
    fun `a quote is never marked as generated`() {
        val reply = AnswerPhrasing.toReply(Answer.Found("A line from the page.", emptyList()))
        assertFalse(reply.generated)
    }

    @Test
    fun `an unreadable document says so instead of implying the question was bad`() {
        val reply = AnswerPhrasing.toReply(Answer.NothingReadable)
        assertTrue(reply.text, reply.text.contains("couldn't read anything"))
    }
}

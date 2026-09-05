package app.pdfmaster.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A small model answering from a page of proper nouns can fall into a loop, and
 * a loop is the one failure a reader cannot mistake for anything but broken
 * software. These are the shapes it took on a real document.
 */
class RepetitionGuardTest {

    @Test
    fun `the loop seen on a real CV is cut back to the answer before it`() {
        val looped = "The PDF appears to detail the background of a software engineering team " +
            "led by Pratham Ashok Asrani. The inclusion of AI-native Software Engineer, " +
            "LinkedIn, " + "LinkedIn, ".repeat(38) + "and LinkedIn all points to a team."

        val cut = ReplyText.stopAtRepetition(looped)

        assertTrue(cut, cut.startsWith("The PDF appears to detail"))
        assertFalse("the run must be gone: $cut", cut.contains("LinkedIn, LinkedIn"))
        assertTrue("it must keep what was said first", cut.length > 60)
    }

    @Test
    fun `a repeated phrase is caught, not just a repeated word`() {
        val looped = "The document lists the tools used. " + "It is a resume. ".repeat(6)
        val cut = ReplyText.stopAtRepetition(looped)
        assertEquals("The document lists the tools used.", cut)
    }

    @Test
    fun `ordinary prose is left exactly as it was`() {
        listOf(
            "The capital of Australia is Canberra.",
            "Kafka is used to publish normalized data. The ETL pipeline reads CAMS reports.",
            "He worked with Java, Spring Boot, Kafka, Redis, Docker and GitHub.",
            "It is very, very good.",
        ).forEach { text ->
            assertEquals("must not touch ordinary prose", text, ReplyText.stopAtRepetition(text))
        }
    }

    @Test
    fun `a list that merely reuses a word is not a loop`() {
        // "Java" recurs, but never as a run — this is a real answer.
        val text = "Java is used for the backend. Spring Boot builds on Java, and Java " +
            "services publish to Kafka."
        assertEquals(text, ReplyText.stopAtRepetition(text))
    }

    @Test
    fun `a reply that is nothing but a loop survives as nothing`() {
        val cut = ReplyText.stopAtRepetition("LinkedIn LinkedIn LinkedIn LinkedIn LinkedIn LinkedIn")
        assertEquals("", cut)
    }

    @Test
    fun `short replies are never cut`() {
        assertEquals("Canberra.", ReplyText.stopAtRepetition("Canberra."))
        assertEquals("", ReplyText.stopAtRepetition(""))
    }

    @Test
    fun `reasoning blocks still come off, and an unclosed one yields nothing`() {
        assertEquals(
            "Hamlet was written by William Shakespeare.",
            ReplyText.stopAtTurnEnd("<think>\nLet me recall.\n</think>\n\nHamlet was written by William Shakespeare."),
        )
        assertEquals("", ReplyText.stopAtTurnEnd("<think>\nStill thinking and the budget ran out"))
    }
}

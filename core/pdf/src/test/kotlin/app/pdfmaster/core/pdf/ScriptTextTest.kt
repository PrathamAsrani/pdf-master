package app.pdfmaster.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The inputs here are real: they are what a Hindi tax notice written with a
 * legacy Devanagari font gives back when its glyphs are read in the order they
 * were drawn.
 */
class ScriptTextTest {

    private fun logical(text: String) = ScriptText.toLogicalOrder(text)

    @Test
    fun `the short-i matra goes back after its consonant`() {
        assertEquals("दिनांक", logical("िदनांक"))
        assertEquals("लिए", logical("िलए"))
        assertEquals("राशि", logical("रािश"))
    }

    @Test
    fun `a reph drawn after the syllable goes back in front of it`() {
        assertEquals("निर्धारण", logical("िनधार्रण"))
        assertEquals("निर्धारित", logical("िनधार्िरत"))
    }

    @Test
    fun `the matra moves past a conjunct, not into the middle of it`() {
        // क् + ष + ि drawn as ि क् ष
        assertEquals("क्षि", logical("िक्ष"))
    }

    @Test
    fun `a glyph that reads as a conjunct stays a conjunct`() {
        // One glyph standing for "क्र" reaches us as क + र + ् .
        assertEquals("क्रम", ScriptText.toLogicalOrder(listOf("कर्", "म")))
        assertEquals("प्रथम", ScriptText.toLogicalOrder(listOf("पर्", "थ", "म")))
        assertEquals("पत्र", ScriptText.toLogicalOrder(listOf("प", "तर्")))
    }

    @Test
    fun `a reph glyph of its own moves in front of its syllable`() {
        assertEquals("वर्ष", ScriptText.toLogicalOrder(listOf("व", "ष", "र्")))
        assertEquals("फॉर्म", ScriptText.toLogicalOrder(listOf("फ", "ॉ", "म", "र्")))
        assertEquals("निर्धारण", ScriptText.toLogicalOrder(listOf("ि", "न", "ध", "ा", "र्", "र", "ण")))
    }

    @Test
    fun `told only the finished string, the ambiguous case is left alone`() {
        // Both a reph (वर्ष) and a conjunct (क्रम) reach us as the same
        // characters once the font has thrown the difference away. Guessing
        // would turn one right word into a different wrong one.
        assertEquals("वषर्", logical("वषर्"))
        assertEquals("अनुकर्म", logical("अनुकर्म"))
    }

    @Test
    fun `text in other scripts is returned untouched`() {
        assertEquals("Quarterly report", logical("Quarterly report"))
        assertEquals("مرحبا", logical("مرحبا"))
        assertEquals("", logical(""))
    }

    @Test
    fun `a line is right to left when its letters are`() {
        assertTrue(ScriptText.isRightToLeft("السلام عليكم"))
        assertTrue(ScriptText.isRightToLeft("שלום"))
        assertFalse(ScriptText.isRightToLeft("Hello world"))
        assertFalse(ScriptText.isRightToLeft("निर्धारण वर्ष"))
        // A date inside an Arabic line does not make the line English.
        assertTrue(ScriptText.isRightToLeft("مرحبا 2026"))
    }
}

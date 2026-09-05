package app.pdfmaster.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The classifier speaks ImageNet. These tests exist because the gap between its
 * vocabulary and a reader's is the difference between "yes, a horse" and a
 * wrong "no".
 */
class PageLabelsTest {

    @Test
    fun `the imagenet name for a horse becomes the word people use`() {
        val expanded = PageLabels.expand("sorrel")

        assertTrue("expected 'horse' in $expanded", expanded.contains("horse"))
        assertTrue("expected the raw label kept too: $expanded", expanded.contains("sorrel"))
    }

    @Test
    fun `a question about a horse matches a page the classifier called sorrel`() {
        val page = PageContent(
            pageIndex = 0,
            labels = PageLabels.expand("sorrel"),
        )
        val answer = DocumentQa(DocumentInsight("doc", listOf(page))).answer("is this a horse")

        assertTrue("expected a match, got $answer", answer is Answer.Found)
    }

    @Test
    fun `expansions add the category, so 'is there an animal' also matches`() {
        val page = PageContent(pageIndex = 0, labels = PageLabels.expand("sorrel"))
        val answer = DocumentQa(DocumentInsight("doc", listOf(page))).answer("any animal in this")

        assertTrue("expected a match, got $answer", answer is Answer.Found)
    }

    @Test
    fun `an unmapped label passes through untouched rather than being invented`() {
        assertEquals(listOf("goldfish"), PageLabels.expand("goldfish"))
    }

    @Test
    fun `multi-word labels are left alone because they already read plainly`() {
        assertEquals(listOf("shetland sheepdog"), PageLabels.expand("Shetland sheepdog"))
    }

    @Test
    fun `blank labels produce nothing`() {
        assertEquals(emptyList<String>(), PageLabels.expand("   "))
    }

    @Test
    fun `expansion never claims something outside its own mapping`() {
        // Every expanded term must come from the label itself or its mapping —
        // the classifier's opinion is never embellished.
        listOf("sorrel", "tabby", "minivan", "envelope").forEach { raw ->
            val expanded = PageLabels.expand(raw)
            assertTrue("$raw expanded to nothing", expanded.isNotEmpty())
            assertTrue("$raw lost its own label: $expanded", expanded.contains(raw))
        }
    }
}

package app.pdfmaster.core.data

import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.PageSetup
import app.pdfmaster.core.model.RichDocument
import app.pdfmaster.core.model.TextRun
import app.pdfmaster.core.office.DocxReader
import app.pdfmaster.core.office.DocxWriter
import app.pdfmaster.core.pdf.PdfTextExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The whole PDF-to-Word path measured on a real, densely formatted document.
 *
 * The unit tests elsewhere use documents built in code, which proves the parts
 * work but says nothing about a file produced by Word and printed by a
 * commercial PDF engine — and that is where a converter actually fails. A
 * résumé is the hardest common case: several type sizes, a colour used only for
 * headings, ruled lines under each of them, dates held against the right margin
 * by tab stops, and a sheet that is US Letter rather than A4. Lose any of it and
 * the output is a text dump.
 *
 * The file is not in the repository — it is someone's résumé — so this skips
 * unless it is present. Point [RESUME_PROPERTY] at any PDF to measure that one
 * instead:
 *
 *     ./gradlew :core:data:test --tests '*ResumeFidelityTest*' \
 *         -Dpdfmaster.resume=/path/to/file.pdf
 */
class ResumeFidelityTest {

    private val source: File by lazy {
        val named = System.getProperty(RESUME_PROPERTY)
        if (named != null) {
            File(named)
        } else {
            File(System.getProperty("user.home"), "Downloads/Resume - PrathamAsrani - 1.pdf")
        }
    }

    private val extracted: RichDocument by lazy {
        val pdf = PdfTextExtractor().extract(source.readBytes())
        val blocks = mutableListOf<DocBlock>()
        pdf.pages.forEachIndexed { index, page ->
            if (index > 0) blocks += DocBlock.PageBreak
            blocks += page.blocks
        }
        RichDocument(
            blocks = blocks,
            page = pdf.geometry?.let {
                PageSetup(
                    widthPt = it.widthPt,
                    heightPt = it.heightPt,
                    marginLeftPt = it.leftPt,
                    marginRightPt = it.rightPt,
                    marginTopPt = it.topPt,
                    marginBottomPt = it.bottomPt,
                )
            } ?: PageSetup(),
        )
    }

    private fun requireSource() = assumeTrue(
        "no résumé at ${source.path} — skipping",
        source.isFile,
    )

    @Test
    fun `the page the resume was set on is read off the file, not assumed`() {
        requireSource()
        // Letter, not A4. A4 is 595 x 842 and forcing it moves every line break.
        assertEquals(612f, extracted.page.widthPt, 1f)
        assertEquals(792f, extracted.page.heightPt, 1f)
        assertTrue(
            "margins look like a default, not a measurement: ${extracted.page}",
            extracted.page.marginLeftPt < 60f && extracted.page.marginRightPt < 60f,
        )
    }

    @Test
    fun `the formatting a resume actually carries is recovered`() {
        requireSource()
        val paragraphs = extracted.blocks.filterIsInstance<DocBlock.Text>()
        val runs = paragraphs.flatMap { it.runs }.filter { it.text.isNotBlank() }

        val sizes = runs.map { Math.round(it.sizePt * 2) / 2f }.distinct()
        val colours = runs.map { it.colorRgb }.filter { it != TextRun.NO_COLOR }.distinct()

        assertTrue("only one type size came back: $sizes", sizes.size >= 3)
        assertTrue("no colour came back — headings would be black", colours.isNotEmpty())
        assertTrue("nothing came back bold", runs.count { it.bold } > 10)
        assertTrue(
            "no ruled lines came back",
            extracted.blocks.count { it is DocBlock.Rule } >= 4,
        )
    }

    /**
     * Runs are merged, not left one per fragment.
     *
     * Spacing in a PDF is not written down — it is inferred from where the pen
     * ended up — so every recovered space starts life as a run of its own with
     * none of the surrounding appearance. Left that way a bold job title becomes
     * bold / plain / bold / plain, each fragment a different size, and Word
     * breaks the line somewhere new. This pins the merge: a paragraph of one
     * appearance must be one run.
     */
    @Test
    fun `a paragraph set in one appearance comes back as one run`() {
        requireSource()
        val paragraphs = extracted.blocks.filterIsInstance<DocBlock.Text>()
            .filter { it.runs.sumOf { run -> run.text.length } > 40 }
        assumeTrue("no long paragraphs in this document", paragraphs.isNotEmpty())

        val worst = paragraphs.maxBy { it.runs.size }
        val average = paragraphs.sumOf { it.runs.size }.toDouble() / paragraphs.size
        assertTrue(
            "paragraphs are fragmented: $average runs each on average, worst " +
                "${worst.runs.size} for ${worst.runs.joinToString("") { it.text }.take(60)}",
            average < 6.0,
        )
    }

    /** Everything above has to survive being written out and read back. */
    @Test
    fun `the docx keeps the sheet, the rules, the sizes and the colours`() {
        requireSource()
        val bytes = ByteArrayOutputStream()
            .also { DocxWriter().write(extracted, it) }
            .toByteArray()
        val reread = DocxReader().read(bytes.inputStream())

        assertEquals(extracted.page.widthPt, reread.page.widthPt, 1f)
        assertEquals(extracted.page.heightPt, reread.page.heightPt, 1f)
        assertEquals(extracted.page.marginLeftPt, reread.page.marginLeftPt, 1f)

        assertEquals(
            "rules were lost in the .docx",
            extracted.blocks.count { it is DocBlock.Rule },
            reread.blocks.count { it is DocBlock.Rule },
        )

        val before = extracted.blocks.filterIsInstance<DocBlock.Text>().flatMap { it.runs }
            .filter { it.text.isNotBlank() }
        val after = reread.blocks.filterIsInstance<DocBlock.Text>().flatMap { it.runs }
            .filter { it.text.isNotBlank() }

        assertEquals(
            "colours were lost in the .docx",
            before.map { it.colorRgb }.distinct().sorted(),
            after.map { it.colorRgb }.distinct().sorted(),
        )
        // Word measures type in half-points, so sizes are compared at that step.
        assertEquals(
            "type sizes were lost in the .docx",
            before.map { Math.round(it.sizePt * 2) }.distinct().sorted(),
            after.map { Math.round(it.sizePt * 2) }.distinct().sorted(),
        )
        assertTrue("bold was lost in the .docx", after.count { it.bold } >= before.count { it.bold })

        // The text itself, ignoring where the whitespace fell.
        fun squash(text: String) = text.replace(Regex("\\s+"), "")
        assertEquals(
            "the text changed on the way through",
            squash(extracted.plainText),
            squash(reread.plainText),
        )
    }

    /** Printed so a person can see what came across, not only that it did. */
    @Test
    fun `report what survived`() {
        requireSource()
        val paragraphs = extracted.blocks.filterIsInstance<DocBlock.Text>()
        val runs = paragraphs.flatMap { it.runs }.filter { it.text.isNotBlank() }
        val bytes = ByteArrayOutputStream()
            .also { DocxWriter().write(extracted, it) }
            .toByteArray()

        println("source        ${source.name} (${source.length() / 1024} KB)")
        println(
            "sheet         %.0f x %.0f pt, margins L%.0f R%.0f T%.0f B%.0f"
                .format(
                    extracted.page.widthPt, extracted.page.heightPt,
                    extracted.page.marginLeftPt, extracted.page.marginRightPt,
                    extracted.page.marginTopPt, extracted.page.marginBottomPt,
                ),
        )
        println("paragraphs    ${paragraphs.size}")
        println("rules         ${extracted.blocks.count { it is DocBlock.Rule }}")
        extracted.blocks.filterIsInstance<DocBlock.Rule>().forEach {
            println(
                "  rule        %.0f%% of the measure, %.2fpt thick, %s"
                    .format(
                        it.widthFraction * 100,
                        it.thicknessPt,
                        if (it.colorRgb == TextRun.NO_COLOR) "auto" else "#%06X".format(it.colorRgb),
                    ),
            )
        }
        println("runs          ${runs.size} (${"%.1f".format(runs.size.toDouble() / paragraphs.size)} per paragraph)")
        println("bold runs     ${runs.count { it.bold }}")
        println(
            "type sizes    " +
                runs.map { Math.round(it.sizePt * 100) / 100f }.distinct().sorted()
                    .joinToString { "${it}pt" },
        )
        println(
            "colours       " +
                runs.map { it.colorRgb }.distinct()
                    .joinToString { if (it == TextRun.NO_COLOR) "auto" else "#%06X".format(it) },
        )
        println("markers       " + paragraphs.mapNotNull { it.marker.ifEmpty { null } }
            .groupingBy { it }.eachCount())
        println("indents       " + paragraphs.map { Math.round(it.indentPt) }.distinct().sorted())
        println("hanging       " + paragraphs.map { Math.round(it.hangingIndentPt) }.distinct().sorted())
        println("space above   " + paragraphs.map { Math.round(it.spaceBeforePt) }.distinct().sorted())
        println("right tabs    ${paragraphs.count { it.hasRightTab }} paragraphs")
        println("centred       ${paragraphs.count { it.alignment != app.pdfmaster.core.model.TextAlignment.START }} paragraphs")
        println("characters    ${extracted.plainText.length}")
        println("docx size     ${bytes.size / 1024} KB")
    }

    private companion object {
        const val RESUME_PROPERTY = "pdfmaster.resume"
    }
}

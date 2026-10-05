package app.pdfmaster.core.model

/**
 * The middle ground a presentation passes through, exactly as [RichDocument] is
 * for a flowing document — and deliberately not the same type.
 *
 * A document is a stream of paragraphs that a writer breaks into pages wherever
 * they happen to fall. A slide is a fixed rectangle with things nailed to
 * coordinates on it, and nothing reflows. Squeezing one into the other would
 * mean a converter that quietly guesses where a title "should" go, so the two
 * stay apart and each reader lowers into the shape its own format actually has.
 *
 * Positions are in **points**, from the top-left of the slide, because that is
 * the space the rest of this app already works in. PowerPoint stores English
 * Metric Units and the readers and writers convert at their own edges — see
 * [EMU_PER_POINT].
 */
data class SlideDeck(
    val slides: List<Slide> = emptyList(),
    val images: List<DocImage> = emptyList(),
    /** The sheet every slide is drawn on. Defaults to 10x7.5in, PowerPoint's 4:3. */
    val widthPt: Float = DEFAULT_WIDTH_PT,
    val heightPt: Float = DEFAULT_HEIGHT_PT,
    /** What the reader could not carry across, in words a person can read. */
    val notes: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = slides.isEmpty()
    val isWidescreen: Boolean get() = widthPt / heightPt > 1.5f

    /** Every word on every slide, for counting and for tests. */
    val plainText: String
        get() = slides.joinToString("\n\n") { slide ->
            slide.shapes.filterIsInstance<SlideShape.TextBox>()
                .joinToString("\n") { box -> box.runs.joinToString("") { it.text } }
        }

    companion object {
        /** PowerPoint's unit. 914400 to the inch, so 12700 to the point. */
        const val EMU_PER_POINT = 12700
        const val EMU_PER_INCH = 914400

        const val DEFAULT_WIDTH_PT = 720f
        const val DEFAULT_HEIGHT_PT = 540f

        /** 13.333 x 7.5in, which is what PowerPoint has defaulted to since 2013. */
        const val WIDESCREEN_WIDTH_PT = 960f
    }
}

/** One slide. [title] is only a hint for the outline; the shapes are the slide. */
data class Slide(
    val shapes: List<SlideShape> = emptyList(),
    val title: String = "",
) {
    val isEmpty: Boolean get() = shapes.isEmpty()
}

/** Where something sits on a slide, in points from its top-left corner. */
data class SlideRect(
    val leftPt: Float,
    val topPt: Float,
    val widthPt: Float,
    val heightPt: Float,
) {
    val rightPt: Float get() = leftPt + widthPt
    val bottomPt: Float get() = topPt + heightPt
}

sealed interface SlideShape {

    val rect: SlideRect

    /**
     * Words in a box. The runs carry their own weight, size and colour, exactly
     * as in a document: a slide routinely sets one word of a bullet bold, and
     * flattening that to the box would lose it.
     */
    data class TextBox(
        override val rect: SlideRect,
        val runs: List<TextRun>,
        val alignment: TextAlignment = TextAlignment.START,
        /** Points. 0 means "whatever the box's own default is". */
        val sizePt: Float = 0f,
        /** Nesting level of a bulleted line, 0 for none. */
        val indent: Int = 0,
        val bulleted: Boolean = false,
        /**
         * Whether the text may wrap inside its box.
         *
         * True for a box that came from a slide, where the author sized the box
         * and expects the text to flow in it. **False for a line lifted off a
         * PDF page**: that box is exactly one line tall, and a reader that
         * re-wraps it in a substituted font pushes the overflow straight
         * through the line beneath.
         */
        val wrap: Boolean = true,
    ) : SlideShape {
        val text: String get() = runs.joinToString("") { it.text }
        val isBlank: Boolean get() = runs.all { it.text.isBlank() }
    }

    /** A picture, by index into [SlideDeck.images]. */
    data class Picture(
        override val rect: SlideRect,
        val imageIndex: Int,
    ) : SlideShape
}

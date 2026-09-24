package app.pdfmaster.feature.word

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.model.DocBlock
import app.pdfmaster.core.model.DocumentFormat
import app.pdfmaster.core.model.ParagraphStyle
import app.pdfmaster.core.model.TextAlignment
import app.pdfmaster.core.model.TextRun

/**
 * Reading a Word document inside the app.
 *
 * The document is drawn from the same [app.pdfmaster.core.model.RichDocument]
 * the converter uses, so this screen shows what the file actually holds — its
 * sheet, its margins, its type sizes, its colours and its rules — rather than an
 * approximation of it. Nothing is opened in another app and nothing is uploaded
 * to be rendered; a document that had to leave the device to be read would
 * contradict the rest of this app.
 *
 * Type is set in the device's own sans face rather than an Industry token. The
 * tokens are the app's voice and this is the document's: a résumé set in Calibri
 * has no business arriving in Barlow Condensed, and the faces it does name
 * cannot be bundled. Everything around the document — header, labels, notes —
 * stays on tokens.
 */
@Composable
internal fun WordScreen(
    state: WordUiState,
    onLayoutChange: (WordLayout) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenChrome(state = state, onLayoutChange = onLayoutChange, onBack = onBack)

        when {
            state.isLoading -> Loading()
            state.error != null -> Failed(message = state.error, onRetry = onRetry, onBack = onBack)
            else -> Document(state = state)
        }
    }
}

@Composable
private fun ScreenChrome(
    state: WordUiState,
    onLayoutChange: (WordLayout) -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors
    // Ordinary theme colours, not `accent900`. That token inverts between
    // themes — it is the deep steel in the light theme and the palest tint in
    // the dark one — so a screen painted with it came out dark in light mode
    // and light in dark mode, exactly backwards, and the document's own navy
    // headings vanished into the ground in light mode.
    Column(modifier = Modifier.background(colors.bg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(
                    horizontal = IndustryTheme.space.screen,
                    vertical = IndustryTheme.space.s2,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
        ) {
            GhostButton(
                text = stringResource(R.string.word_back),
                onClick = onBack,
                color = colors.accent,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.name.ifBlank { stringResource(R.string.word_untitled) },
                    style = IndustryTheme.type.row,
                    color = colors.text,
                    maxLines = 1,
                )
                Text(
                    text = state.subtitle(),
                    style = IndustryTheme.type.caption,
                    color = colors.neutral700,
                    maxLines = 1,
                )
            }
        }

        if (!state.isLoading && state.error == null) {
            // SegmentedControl labels a plain value, so the strings are resolved
            // here rather than inside the lambda.
            val pageLabel = stringResource(R.string.word_layout_page)
            val reflowLabel = stringResource(R.string.word_layout_reflow)
            Box(
                modifier = Modifier.padding(
                    start = IndustryTheme.space.screen,
                    end = IndustryTheme.space.screen,
                    bottom = IndustryTheme.space.s3,
                ),
            ) {
                SegmentedControl(
                    options = listOf(WordLayout.PAGE, WordLayout.REFLOW),
                    selected = state.layout,
                    onSelect = onLayoutChange,
                    label = { layout ->
                        when (layout) {
                            WordLayout.PAGE -> pageLabel
                            WordLayout.REFLOW -> reflowLabel
                        }
                    },
                )
            }
        }
        Hairline(color = colors.accent800)
    }
}

@Composable
private fun WordUiState.subtitle(): String {
    val formatLabel = when (format) {
        DocumentFormat.DOCX -> stringResource(R.string.word_format_docx)
        DocumentFormat.DOC -> stringResource(R.string.word_format_doc)
        else -> stringResource(R.string.word_format_word)
    }
    if (isLoading) return stringResource(R.string.word_opening)
    return stringResource(
        R.string.word_subtitle,
        formatLabel,
        sheets.size,
        paragraphCount,
        formatSize(sizeBytes),
    )
}

@Composable
private fun Loading() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        BlueprintSpinner()
    }
}

@Composable
private fun Failed(message: String, onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(IndustryTheme.space.screen),
        verticalArrangement = Arrangement.Center,
    ) {
        Blueprint(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(IndustryTheme.space.s6)) {
                Text(
                    text = stringResource(R.string.word_failed),
                    style = IndustryTheme.type.title,
                    color = IndustryTheme.colors.bg,
                )
                Spacer(Modifier.height(IndustryTheme.space.s2))
                Text(
                    text = message,
                    style = IndustryTheme.type.body,
                    color = IndustryTheme.colors.accent300,
                )
            }
        }
        Spacer(Modifier.height(IndustryTheme.space.s4))
        PrimaryButton(text = stringResource(R.string.word_retry), onClick = onRetry)
        Spacer(Modifier.height(IndustryTheme.space.s3))
        GhostButton(
            text = stringResource(R.string.word_back),
            onClick = onBack,
            color = IndustryTheme.colors.accent300,
        )
    }
}

// ---- the document -----------------------------------------------------------

@Composable
private fun Document(state: WordUiState) {
    val colors = IndustryTheme.colors
    val gutter = IndustryTheme.space.s4

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val onPaper = state.layout == WordLayout.PAGE
        val sheetWidth = if (onPaper) maxWidth - gutter * 2 else maxWidth
        val measure: Dp
        val scale: Float

        if (onPaper) {
            // Points to dp, so the sheet is the shape the author set and every
            // margin, indent and rule lands where it does on the page.
            scale = sheetWidth.value / state.page.widthPt.coerceAtLeast(1f)
            measure = (state.page.contentWidthPt * scale).dp
        } else {
            // Scaled so the body text is readable, keeping every size ratio.
            scale = READABLE_BODY_DP / state.bodySizePt.coerceAtLeast(1f)
            measure = maxWidth - IndustryTheme.space.screen * 2
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = gutter,
                bottom = IndustryTheme.space.s8,
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.notes.isNotEmpty()) {
                item {
                    Notes(
                        notes = state.notes,
                        modifier = Modifier.padding(
                            horizontal = IndustryTheme.space.screen,
                            vertical = IndustryTheme.space.s2,
                        ),
                    )
                }
            }

            items(state.sheets) { sheet ->
                Column(
                    modifier = Modifier
                        .padding(bottom = gutter)
                        .then(if (onPaper) Modifier.width(sheetWidth) else Modifier.fillMaxWidth())
                        .then(
                            if (onPaper) {
                                Modifier
                                    .background(PAPER)
                                    .heightIn(min = (state.page.heightPt * scale).dp)
                                    .padding(
                                        start = (state.page.marginLeftPt * scale).dp,
                                        end = (state.page.marginRightPt * scale).dp,
                                        top = (state.page.marginTopPt * scale).dp,
                                        bottom = (state.page.marginBottomPt * scale).dp,
                                    )
                            } else {
                                Modifier.padding(horizontal = IndustryTheme.space.screen)
                            },
                        ),
                ) {
                    for (block in sheet.blocks) {
                        BlockView(
                            block = block,
                            state = state,
                            scale = scale,
                            measure = measure,
                            onPaper = onPaper,
                        )
                    }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.word_end),
                    style = IndustryTheme.type.caption,
                    color = colors.accent500,
                    modifier = Modifier.padding(IndustryTheme.space.s4),
                )
            }
        }
    }
}

@Composable
private fun Notes(notes: List<String>, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        // accent400 and accent300 were picked for a deep field. On the theme's
        // own ground they are a pale tint on pale grey — a warning nobody reads.
        SectionLabel(
            text = stringResource(R.string.word_notes),
            color = IndustryTheme.colors.accent700,
        )
        Spacer(Modifier.height(IndustryTheme.space.s1))
        notes.forEach { note ->
            Text(
                text = note,
                style = IndustryTheme.type.caption,
                color = IndustryTheme.colors.neutral700,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun BlockView(
    block: DocBlock,
    state: WordUiState,
    scale: Float,
    measure: Dp,
    onPaper: Boolean,
) {
    when (block) {
        is DocBlock.Text -> ParagraphView(block, state, scale, measure, onPaper)

        is DocBlock.Rule -> {
            val thickness = (block.thicknessPt * scale).dp.coerceAtLeast(1.dp)
            Spacer(Modifier.height((RULE_SPACING_PT * scale).dp))
            Box(
                modifier = Modifier
                    .width(measure * block.widthFraction.coerceIn(0.1f, 1f))
                    .height(thickness)
                    .background(block.colorRgb.asInk(defaultInk(onPaper), ground(onPaper))),
            )
            Spacer(Modifier.height((RULE_SPACING_PT * 2 * scale).dp))
        }

        is DocBlock.Picture -> {
            val bitmap = state.bitmaps.getOrNull(block.imageIndex)
            Spacer(Modifier.height(IndustryTheme.space.s2))
            if (bitmap == null) {
                // The picture is in the file but this device could not decode
                // it. Saying so beats a blank space the user cannot explain.
                Text(
                    text = stringResource(R.string.word_image_unreadable),
                    style = IndustryTheme.type.caption,
                    color = if (onPaper) PAPER_MUTED else IndustryTheme.colors.neutral700,
                )
            } else {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.word_image),
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(IndustryTheme.space.s2))
        }

        is DocBlock.Table -> TableView(block, state, scale, measure, onPaper)

        DocBlock.PageBreak -> Unit // sheets are already split on these
    }
}

@Composable
private fun ParagraphView(
    block: DocBlock.Text,
    state: WordUiState,
    scale: Float,
    measure: Dp,
    onPaper: Boolean,
) {
    val ink = defaultInk(onPaper)
    val ground = ground(onPaper)
    val bodySize = state.bodySizePt
    val styleSize = bodySize * block.style.sizeRatio()

    // An indent measured in points is right on the sheet and far too wide once
    // the text has been reflowed to a phone, so it is capped there.
    val rawIndent = (block.indentPt * scale).dp
    val indentDp = if (onPaper) rawIndent else rawIndent.coerceAtMost(measure * MAX_REFLOW_INDENT_FRACTION)
    // The marker hangs to the left of the text, so the paragraph's own box starts
    // there and the text is inset by the hanging indent.
    val hangingDp = (block.hangingIndentPt * scale).dp
        .coerceAtMost(indentDp)
        .let { if (onPaper) it else it.coerceAtMost(MAX_REFLOW_HANGING) }
    val spaceBefore = (block.spaceBeforePt * scale).dp
    val spaceAfter = (block.spaceAfterPt * scale).dp

    if (block.isBlank) {
        Spacer(Modifier.height((styleSize * BLANK_LINE_RATIO * scale).dp + spaceBefore + spaceAfter))
        return
    }

    // A measured gap is the document's own rhythm and replaces the style's
    // default entirely; falling back to the default only when nothing was
    // measured is what keeps the two from being added together.
    val gapAbove = if (block.spaceBeforePt > 0f) {
        spaceBefore
    } else {
        (block.style.spaceBeforePt() * scale).dp
    }
    Spacer(Modifier.height(gapAbove))

    val marker = block.markerText()
    // Line height follows the largest run on the line, or a 16pt name sitting in
    // a paragraph of 10pt text gets its ascenders clipped.
    val tallest = block.runs
        .filter { it.text.isNotBlank() }
        .maxOfOrNull { it.sizeOr(styleSize) }
        ?.coerceAtLeast(styleSize) ?: styleSize
    val lineHeight = (tallest * LINE_SPACING * scale).asSp()

    Row(modifier = Modifier.fillMaxWidth().padding(start = indentDp - hangingDp)) {
        if (marker != null) {
            Text(
                text = marker,
                style = documentStyle(styleSize, scale, ink, lineHeight),
                maxLines = 1,
                modifier = Modifier.width(
                    hangingDp.coerceAtLeast((LIST_MARKER_WIDTH_PT * scale).dp),
                ),
            )
        } else if (hangingDp > 0.dp) {
            Spacer(Modifier.width(hangingDp))
        }

        // A right tab stop is laid out as a right tab stop: the text after it is
        // pushed to the far edge of the measure and stays there when the line
        // reflows. Padding it with spaces is what makes a résumé's dates drift.
        val split = if (block.hasRightTab) block.runs.splitAtTab() else null
        if (split != null) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = split.first.annotated(styleSize, scale, ink, ground, block.style.isHeading),
                    style = documentStyle(styleSize, scale, ink, lineHeight),
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(IndustryTheme.space.s2))
                Text(
                    text = split.second.annotated(styleSize, scale, ink, ground, block.style.isHeading),
                    style = documentStyle(styleSize, scale, ink, lineHeight),
                    textAlign = TextAlign.End,
                )
            }
        } else {
            Text(
                text = block.runs.annotated(styleSize, scale, ink, ground, block.style.isHeading),
                style = documentStyle(styleSize, scale, ink, lineHeight),
                textAlign = when (block.alignment) {
                    TextAlignment.CENTER -> TextAlign.Center
                    TextAlignment.END -> TextAlign.End
                    TextAlignment.START -> TextAlign.Start
                },
                modifier = Modifier.weight(1f),
            )
        }
    }

    val gapBelow = if (block.spaceAfterPt > 0f || block.spaceBeforePt > 0f) {
        spaceAfter
    } else {
        (block.style.spaceAfterPt() * scale).dp
    }
    Spacer(Modifier.height(gapBelow))
}

@Composable
private fun TableView(
    block: DocBlock.Table,
    state: WordUiState,
    scale: Float,
    measure: Dp,
    onPaper: Boolean,
) {
    val ink = defaultInk(onPaper)
    val ground = ground(onPaper)
    val border = if (onPaper) PAPER_RULE else IndustryTheme.colors.accent700
    Column(
        modifier = Modifier
            .width(measure)
            .padding(vertical = IndustryTheme.space.s2),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(border))
        for (row in block.rows) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (column in 0 until block.columnCount) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(IndustryTheme.space.s2),
                    ) {
                        Text(
                            text = row.getOrNull(column).orEmpty()
                                .annotated(state.bodySizePt, scale, ink, ground),
                            style = documentStyle(state.bodySizePt, scale, ink),
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(border))
        }
    }
}

// ---- turning runs into styled text ------------------------------------------

/**
 * The document's own runs as one styled string, each keeping its appearance.
 *
 * Size is set per run, not per paragraph. A résumé puts a job title in bold on
 * the same line as its dates in regular, and a name at 16pt above headings at
 * 11pt and body at 10pt; flatten any of that to the paragraph and the document
 * arrives looking like a text file — which is exactly the complaint this screen
 * exists to make visible.
 */
@Composable
private fun List<TextRun>.annotated(
    styleSizePt: Float,
    scale: Float,
    ink: Color,
    ground: Color,
    /** True for a heading, whose weight comes from its style, not its runs. */
    boldByDefault: Boolean = false,
): AnnotatedString =
    buildAnnotatedString {
        for (run in this@annotated) {
            if (run.text.isEmpty()) continue
            withStyle(
                SpanStyle(
                    color = run.colorRgb.asInk(ink, ground),
                    fontSize = (run.sizeOr(styleSizePt) * scale).asSp(),
                    fontWeight = if (run.bold || boldByDefault) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = if (run.underline) TextDecoration.Underline else null,
                ),
            ) {
                // A tab inside a paragraph with no tab stop is horizontal space,
                // and Compose draws it as nothing at all.
                append(run.text.replace("\t", "    "))
            }
        }
    }

/** The runs either side of the first tab, for a right tab stop. */
private fun List<TextRun>.splitAtTab(): Pair<List<TextRun>, List<TextRun>>? {
    val index = indexOfFirst { it.text.contains('\t') }
    if (index < 0) return null
    val run = this[index]
    val before = run.text.substringBefore('\t')
    val after = run.text.substringAfter('\t')
    val left = take(index) + listOfNotNull(run.copy(text = before).takeIf { before.isNotEmpty() })
    val right = listOfNotNull(run.copy(text = after).takeIf { after.isNotEmpty() }) + drop(index + 1)
    if (left.isEmpty() || right.isEmpty()) return null
    return left to right
}

/**
 * The type the document is set in, sized in dp-derived sp.
 *
 * A page preview has to scale with the sheet, not with the reader's font-size
 * setting, or the layout it is there to show stops matching the file.
 */
@Composable
private fun documentStyle(
    size: Float,
    scale: Float,
    color: Color,
    lineHeight: TextUnit = TextUnit.Unspecified,
): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    color = color,
    fontSize = (size * scale).asSp(),
    lineHeight = if (lineHeight == TextUnit.Unspecified) {
        (size * LINE_SPACING * scale).asSp()
    } else {
        lineHeight
    },
)

/** dp to sp, so the document is drawn at the size the sheet says. */
@Composable
private fun Float.asSp(): TextUnit = with(LocalDensity.current) { this@asSp.dp.toSp() }

/**
 * The colour the document asked for, made legible on the ground it is drawn on.
 *
 * A Word file states its colours against white paper. Reflowed onto a dark
 * screen those colours are still obeyed, and a navy heading on a navy ground is
 * invisible — the document looks like it lost its headings when in fact it drew
 * them perfectly. So a stated colour is kept when it can be read and lifted to
 * the far side of the ground when it cannot, which keeps a coloured heading
 * coloured instead of flattening the whole document to one ink.
 */
private fun Int.asInk(default: Color, ground: Color): Color {
    if (this == TextRun.NO_COLOR) return default
    return Color(0xFF000000L.toInt() or this).readableOn(ground, default)
}

private fun Color.readableOn(ground: Color, fallback: Color): Color {
    if (contrastWith(ground) >= MIN_CONTRAST) return this

    // Keep the hue and the fact that it is coloured; move only its lightness.
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    val lifted = Color(
        android.graphics.Color.HSVToColor(
            floatArrayOf(
                hsv[0],
                hsv[1].coerceAtMost(MAX_LIFTED_SATURATION),
                if (ground.isDark()) LIFTED_ON_DARK else LIFTED_ON_LIGHT,
            )
        )
    )
    // A colour with almost no hue cannot be lifted into anything but grey, and
    // a grey heading on a grey ground is no better than where we started.
    return if (lifted.contrastWith(ground) >= MIN_CONTRAST) lifted else fallback
}

/** WCAG relative-luminance contrast, 1.0 (identical) to 21.0 (black on white). */
private fun Color.contrastWith(other: Color): Float {
    val a = luminance() + 0.05f
    val b = other.luminance() + 0.05f
    return if (a > b) a / b else b / a
}

private fun Color.isDark(): Boolean = luminance() < 0.5f

@Composable
private fun defaultInk(onPaper: Boolean): Color =
    if (onPaper) PAPER_INK else IndustryTheme.colors.text

/** The ground a block is drawn on, which decides whether its ink can be read. */
@Composable
private fun ground(onPaper: Boolean): Color =
    if (onPaper) PAPER else IndustryTheme.colors.bg

/** Headings that carry no explicit size still have to look like headings. */
private fun ParagraphStyle.sizeRatio(): Float = when (this) {
    ParagraphStyle.TITLE -> 1.9f
    ParagraphStyle.HEADING_1 -> 1.45f
    ParagraphStyle.HEADING_2 -> 1.25f
    ParagraphStyle.HEADING_3 -> 1.1f
    else -> 1f
}

private fun ParagraphStyle.spaceBeforePt(): Float = when {
    this == ParagraphStyle.TITLE -> 0f
    isHeading -> 6f
    else -> 0f
}

private fun ParagraphStyle.spaceAfterPt(): Float = when {
    isHeading -> 3f
    isList -> 2f
    else -> 5f
}

/**
 * The marker to draw in front of this paragraph, or null for none.
 *
 * The document's own marker is used when it recorded one. Where it did not — a
 * structural list out of a .docx, where Word draws the marker itself — one is
 * supplied. Never both: a bullet drawn in front of a bullet is the giveaway that
 * a viewer is guessing.
 */
private fun DocBlock.Text.markerText(): String? = when {
    marker.isNotEmpty() -> marker
    style == ParagraphStyle.BULLET -> "•"
    style == ParagraphStyle.NUMBERED -> "${if (number > 0) number else 1}."
    else -> null
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** Paper is white in both themes, because paper is white. */
private val PAPER = Color(0xFFFFFFFF)
private val PAPER_INK = Color(0xFF16181C)
private val PAPER_MUTED = Color(0xFF6B7280)
private val PAPER_RULE = Color(0xFFA9B4C4)

private const val LINE_SPACING = 1.28f
private const val BLANK_LINE_RATIO = 0.7f
private const val RULE_SPACING_PT = 2.5f
private const val LIST_MARKER_WIDTH_PT = 12f
private const val MAX_REFLOW_INDENT_FRACTION = 0.2f
private val MAX_REFLOW_HANGING = 18.dp

/** What a document's body text should measure on a phone, in dp. */
private const val READABLE_BODY_DP = 15f

/** Below this, text and its ground are too close to tell apart. */
private const val MIN_CONTRAST = 3.0f
private const val MAX_LIFTED_SATURATION = 0.55f
private const val LIFTED_ON_DARK = 0.92f
private const val LIFTED_ON_LIGHT = 0.42f

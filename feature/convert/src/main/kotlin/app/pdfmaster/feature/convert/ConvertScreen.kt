package app.pdfmaster.feature.convert

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintProgress
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.model.DocumentFormat

/**
 * 22 Convert.
 *
 * One screen for both directions, because the user does not pick a direction —
 * the file does. They choose a document, the app says what it is and what it
 * will become, and converts it. Offering "Word to PDF" and "PDF to Word" as two
 * separate entry points would only create a way to choose the wrong one.
 */
@Composable
internal fun ConvertScreen(
    state: ConvertUiState,
    onBack: () -> Unit,
    onChooseFile: () -> Unit,
    onConvert: () -> Unit,
    onChooseTarget: (DocumentFormat) -> Unit,
    onOpenResult: () -> Unit,
    onShareResult: () -> Unit,
    onStartOver: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IndustryTheme.colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = stringResource(R.string.convert_title),
            subtitle = stringResource(R.string.convert_subtitle),
            leading = {
                GhostButton(text = stringResource(R.string.convert_back), onClick = onBack)
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = IndustryTheme.space.screen),
        ) {
            Spacer(Modifier.height(IndustryTheme.space.s6))

            when (state.stage) {
                ConvertStage.CHOOSING -> ChooseBody()
                ConvertStage.READY -> ReadyBody(state)
                ConvertStage.WORKING -> WorkingBody(state)
                ConvertStage.DONE -> DoneBody(state)
                ConvertStage.FAILED -> FailedBody(state)
            }

            Spacer(Modifier.height(IndustryTheme.space.s6))
        }

        Hairline()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(IndustryTheme.space.screen),
            verticalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
        ) {
            when (state.stage) {
                ConvertStage.CHOOSING -> PrimaryButton(
                    text = stringResource(R.string.convert_choose),
                    onClick = onChooseFile,
                )

                ConvertStage.READY -> {
                    // A PDF can become a Word file or a deck, so the target is
                    // asked for rather than assumed. Everything else has one
                    // destination and is not made to choose.
                    if (state.needsChoice) {
                        val labels = state.targetOptions.associateWith { it.label() }
                        SectionLabel(text = stringResource(R.string.convert_choose_target))
                        SegmentedControl(
                            options = state.targetOptions,
                            selected = state.targetFormat ?: state.targetOptions.first(),
                            onSelect = onChooseTarget,
                            label = { labels[it].orEmpty() },
                        )
                    }
                    PrimaryButton(
                        text = stringResource(
                            R.string.convert_action,
                            (state.targetFormat ?: state.targetOptions.firstOrNull()).label(),
                        ),
                        onClick = onConvert,
                    )
                    SecondaryButton(
                        text = stringResource(R.string.convert_choose_another),
                        onClick = onChooseFile,
                    )
                }

                ConvertStage.WORKING -> PrimaryButton(
                    text = stringResource(R.string.convert_working_action),
                    onClick = {},
                    enabled = false,
                )

                // A PDF and a Word file can both be read here, so both lead
                // with Open. A deck cannot — this app has no slide viewer — so
                // it leads with Share instead of offering a button that would
                // do nothing at all.
                ConvertStage.DONE -> {
                    val readable = state.result?.format == DocumentFormat.PDF ||
                        state.result?.format?.isWord == true ||
                        state.result?.format == DocumentFormat.XLSX
                    if (readable) {
                        PrimaryButton(
                            text = stringResource(R.string.convert_open),
                            onClick = onOpenResult,
                        )
                    } else {
                        PrimaryButton(
                            text = stringResource(R.string.convert_share),
                            onClick = onShareResult,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3)) {
                        if (readable) {
                            Box(Modifier.weight(1f)) {
                                SecondaryButton(
                                    text = stringResource(R.string.convert_share),
                                    onClick = onShareResult,
                                )
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            SecondaryButton(
                                text = stringResource(R.string.convert_another),
                                onClick = onStartOver,
                            )
                        }
                    }
                }

                ConvertStage.FAILED -> PrimaryButton(
                    text = stringResource(R.string.convert_try_again),
                    onClick = onStartOver,
                )
            }
        }
    }
}

@Composable
private fun ChooseBody() {
    Blueprint(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(IndustryTheme.space.s6)) {
            Text(
                text = stringResource(R.string.convert_intro_title),
                style = IndustryTheme.type.title,
                color = IndustryTheme.colors.text,
            )
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Text(
                text = stringResource(R.string.convert_intro_body),
                style = IndustryTheme.type.body,
                color = IndustryTheme.colors.accent700,
            )
        }
    }

    Spacer(Modifier.height(IndustryTheme.space.s6))
    SectionLabel(text = stringResource(R.string.convert_what_it_does))
    Spacer(Modifier.height(IndustryTheme.space.s3))

    ConversionRow(
        from = stringResource(R.string.convert_word),
        to = stringResource(R.string.convert_pdf),
        detail = stringResource(R.string.convert_word_detail),
    )
    Spacer(Modifier.height(IndustryTheme.space.s3))
    ConversionRow(
        from = stringResource(R.string.convert_pdf),
        to = stringResource(R.string.convert_word),
        detail = stringResource(R.string.convert_pdf_detail),
    )

    Spacer(Modifier.height(IndustryTheme.space.s6))
    Text(
        text = stringResource(R.string.convert_offline_note),
        style = IndustryTheme.type.caption,
        color = IndustryTheme.colors.neutral700,
    )
}

@Composable
private fun ConversionRow(from: String, to: String, detail: String) {
    Blueprint(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(IndustryTheme.space.s4)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = from.uppercase(),
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.accent,
                )
                Text(
                    text = "  →  ",
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.neutral700,
                )
                Text(
                    text = to.uppercase(),
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.accent,
                )
            }
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Text(
                text = detail,
                style = IndustryTheme.type.body,
                color = IndustryTheme.colors.accent700,
            )
        }
    }
}

@Composable
private fun ReadyBody(state: ConvertUiState) {
    SectionLabel(text = stringResource(R.string.convert_chosen))
    Spacer(Modifier.height(IndustryTheme.space.s3))

    Blueprint(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(IndustryTheme.space.s4)) {
            Text(
                text = state.sourceName ?: stringResource(R.string.convert_unnamed),
                style = IndustryTheme.type.row,
                color = IndustryTheme.colors.text,
            )
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = state.sourceFormat.label().uppercase(),
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.neutral700,
                )
                Text(
                    text = "  →  ",
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.neutral700,
                )
                Text(
                    text = (state.targetFormat ?: state.targetOptions.firstOrNull())
                        .label().uppercase(),
                    style = IndustryTheme.type.label,
                    color = IndustryTheme.colors.accent,
                )
            }
        }
    }

    Spacer(Modifier.height(IndustryTheme.space.s4))
    Text(
        text = when {
            state.targetFormat == DocumentFormat.XLSX -> stringResource(R.string.convert_expect_xlsx)
            state.sourceFormat == DocumentFormat.XLSX -> stringResource(R.string.convert_expect_pdf_from_sheet)
            state.targetFormat == DocumentFormat.PPTX -> stringResource(R.string.convert_expect_pptx)
            state.sourceFormat == DocumentFormat.PPTX -> stringResource(R.string.convert_expect_pdf_from_deck)
            state.sourceFormat == DocumentFormat.PDF -> stringResource(R.string.convert_expect_docx)
            else -> stringResource(R.string.convert_expect_pdf)
        },
        style = IndustryTheme.type.body,
        color = IndustryTheme.colors.accent700,
    )
}

@Composable
private fun WorkingBody(state: ConvertUiState) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = IndustryTheme.space.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state.total > 0) {
            BlueprintProgress(progress = state.progress)
        } else {
            BlueprintSpinner()
        }
        Spacer(Modifier.height(IndustryTheme.space.s4))
        Text(
            text = stringResource(R.string.convert_working),
            style = IndustryTheme.type.row,
            color = IndustryTheme.colors.text,
        )
        if (state.total > 0) {
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Text(
                text = stringResource(R.string.convert_pages, state.completed, state.total),
                style = IndustryTheme.type.caption,
                color = IndustryTheme.colors.neutral700,
            )
        }
    }
}

@Composable
private fun DoneBody(state: ConvertUiState) {
    val result = state.result ?: return

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Blueprint(modifier = Modifier.width(150.dp).height(196.dp)) {}
        Spacer(Modifier.height(IndustryTheme.space.s4))
        Text(
            text = result.file.name,
            style = IndustryTheme.type.title,
            color = IndustryTheme.colors.text,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(IndustryTheme.space.s2))
        Text(
            text = stringResource(
                R.string.convert_done_detail,
                result.pageCount,
                formatSize(result.sizeBytes),
            ),
            style = IndustryTheme.type.caption,
            color = IndustryTheme.colors.neutral700,
        )
    }

    if (result.notes.isNotEmpty()) {
        Spacer(Modifier.height(IndustryTheme.space.s6))
        SectionLabel(text = stringResource(R.string.convert_notes))
        Spacer(Modifier.height(IndustryTheme.space.s2))
        result.notes.forEach { note ->
            Row(modifier = Modifier.padding(vertical = IndustryTheme.space.s1)) {
                Box(
                    Modifier
                        .padding(top = 7.dp, end = IndustryTheme.space.s3)
                        .size(4.dp)
                        .background(IndustryTheme.colors.neutral700),
                )
                Text(
                    text = note,
                    style = IndustryTheme.type.caption,
                    color = IndustryTheme.colors.accent700,
                )
            }
        }
    }
}

@Composable
private fun FailedBody(state: ConvertUiState) {
    Blueprint(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(IndustryTheme.space.s6)) {
            Text(
                text = stringResource(R.string.convert_failed),
                style = IndustryTheme.type.title,
                color = IndustryTheme.colors.text,
            )
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Text(
                text = state.error ?: stringResource(R.string.convert_failed_generic),
                style = IndustryTheme.type.body,
                color = IndustryTheme.colors.accent700,
            )
        }
    }
}

@Composable
private fun DocumentFormat?.label(): String = when (this) {
    DocumentFormat.PDF -> stringResource(R.string.convert_pdf)
    DocumentFormat.DOCX -> stringResource(R.string.convert_word)
    DocumentFormat.DOC -> stringResource(R.string.convert_word_legacy)
    DocumentFormat.PPTX -> stringResource(R.string.convert_powerpoint)
    DocumentFormat.XLSX -> stringResource(R.string.convert_excel)
    null -> stringResource(R.string.convert_unknown)
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

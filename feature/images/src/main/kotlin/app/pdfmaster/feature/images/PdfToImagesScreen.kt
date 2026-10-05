package app.pdfmaster.feature.images

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.model.ImageResolution
import app.pdfmaster.core.model.PageSelection
import app.pdfmaster.core.model.PdfImageMode
import java.io.File

/**
 * PDF to JPG. Choose a PDF, say whether you want its pages or the pictures
 * inside it, and get a set of JPGs to save or share.
 *
 * The two modes are one segmented control rather than two tools, because the
 * question people actually have — "I want the pictures out of this PDF" — has
 * two right answers depending on the file, and this screen can tell them how
 * many pictures are inside before they choose.
 */
@Composable
internal fun PdfToImagesScreen(
    state: PdfToImagesUiState,
    onBack: () -> Unit,
    onChoose: () -> Unit,
    onPassword: (String) -> Unit,
    onMode: (PdfImageMode) -> Unit,
    onAllPages: (Boolean) -> Unit,
    onPagesText: (String) -> Unit,
    onResolution: (ImageResolution) -> Unit,
    onRun: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onStartOver: () -> Unit,
    thumbnail: suspend (File) -> Bitmap?,
) {
    // The password lives here only while it is typed, and is cleared once sent.
    var password by rememberSaveable { mutableStateOf("") }

    ToolFrame(
        title = stringResource(R.string.to_jpg_title),
        subtitle = stringResource(R.string.to_jpg_subtitle),
        onBack = onBack,
        footer = {
            when (state.stage) {
                ToJpgStage.CHOOSING -> PrimaryButton(text = stringResource(R.string.to_jpg_choose), onClick = onChoose)
                ToJpgStage.OPENING -> PrimaryButton(text = stringResource(R.string.to_jpg_opening), onClick = {}, enabled = false)
                ToJpgStage.PASSWORD -> {
                    PrimaryButton(
                        text = stringResource(R.string.to_jpg_password_open),
                        onClick = { onPassword(password); password = "" },
                        enabled = password.isNotEmpty(),
                    )
                    SecondaryButton(text = stringResource(R.string.another_file), onClick = onChoose)
                }
                ToJpgStage.READY -> {
                    val count = state.outputCount
                    PrimaryButton(
                        text = when (state.mode) {
                            // "Save 0 pages" on a disabled button reads as a bug; the
                            // hint under the field already says what is missing.
                            PdfImageMode.PAGES -> if (count == 0) {
                                stringResource(R.string.to_jpg_action_pages_none)
                            } else {
                                pluralStringResource(R.plurals.to_jpg_action_pages, count, count)
                            }
                            PdfImageMode.EXTRACT -> pluralStringResource(R.plurals.to_jpg_action_extract, count, count)
                        },
                        onClick = onRun,
                        enabled = state.canRun,
                    )
                    SecondaryButton(text = stringResource(R.string.another_file), onClick = onChoose)
                }
                ToJpgStage.WORKING -> PrimaryButton(text = stringResource(R.string.to_jpg_working), onClick = {}, enabled = false)
                ToJpgStage.DONE -> {
                    val files = state.result?.files.orEmpty()
                    PrimaryButton(
                        text = stringResource(if (files.size == 1) R.string.save_copy else R.string.save_to_folder),
                        onClick = onSave,
                    )
                    ButtonRow(
                        { SecondaryButton(text = stringResource(R.string.share), onClick = onShare) },
                        { SecondaryButton(text = stringResource(R.string.to_jpg_again), onClick = onStartOver) },
                    )
                }
                ToJpgStage.FAILED -> PrimaryButton(text = stringResource(R.string.try_again), onClick = onStartOver)
            }
        },
    ) {
        when (state.stage) {
            ToJpgStage.CHOOSING -> InfoCard(
                title = stringResource(R.string.to_jpg_intro_title),
                body = stringResource(R.string.to_jpg_intro_body),
            )
            ToJpgStage.OPENING -> Row(Modifier.fillMaxWidth().padding(vertical = IndustryTheme.space.s8), horizontalArrangement = Arrangement.Center) {
                BlueprintSpinner()
            }
            ToJpgStage.PASSWORD -> PasswordBody(state, password, onChange = { password = it }, onSubmit = {
                if (password.isNotEmpty()) {
                    onPassword(password)
                    password = ""
                }
            })
            ToJpgStage.READY -> ReadyBody(state, onMode, onAllPages, onPagesText, onResolution)
            ToJpgStage.WORKING -> WorkingBody(stringResource(R.string.to_jpg_working), state.completed, state.total, state.progress)
            ToJpgStage.DONE -> DoneBody(state, thumbnail)
            ToJpgStage.FAILED -> Notice(
                stringResource(
                    when (state.problem) {
                        OpenProblem.NOT_PDF -> R.string.to_jpg_not_pdf
                        OpenProblem.UNSUPPORTED -> R.string.to_jpg_unsupported
                        OpenProblem.FAILED, null -> R.string.to_jpg_failed
                    },
                ),
            )
        }
    }
}

@Composable
private fun PasswordBody(state: PdfToImagesUiState, password: String, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val space = IndustryTheme.space
    InfoCard(title = stringResource(R.string.to_jpg_password_title), body = stringResource(R.string.to_jpg_password_body))
    Spacer(Modifier.height(space.s6))
    BlueprintTextField(
        value = password,
        onValueChange = onChange,
        placeholder = stringResource(R.string.to_jpg_password_hint),
        password = true,
        showPasswordLabel = stringResource(R.string.to_jpg_show_password),
        hidePasswordLabel = stringResource(R.string.to_jpg_hide_password),
        imeAction = ImeAction.Go,
        onImeAction = onSubmit,
    )
    if (state.wrongPassword) {
        Spacer(Modifier.height(space.s2))
        Text(stringResource(R.string.to_jpg_password_wrong), style = IndustryTheme.type.caption, color = IndustryTheme.colors.accent700)
    }
}

@Composable
private fun ReadyBody(
    state: PdfToImagesUiState,
    onMode: (PdfImageMode) -> Unit,
    onAllPages: (Boolean) -> Unit,
    onPagesText: (String) -> Unit,
    onResolution: (ImageResolution) -> Unit,
) {
    val space = IndustryTheme.space
    state.error?.let {
        Notice(it)
        Spacer(Modifier.height(space.s4))
    }
    InfoCard(
        title = state.sourceName.orEmpty(),
        body = stringResource(
            R.string.to_jpg_source,
            state.pageCount,
            pluralStringResource(R.plurals.to_jpg_pictures_inside, state.readableImages, state.readableImages),
        ),
    )
    Spacer(Modifier.height(space.s6))

    OptionGroup(
        label = stringResource(R.string.to_jpg_mode),
        options = PdfImageMode.entries,
        selected = state.mode,
        onSelect = onMode,
        optionLabel = {
            stringResource(if (it == PdfImageMode.PAGES) R.string.to_jpg_mode_pages else R.string.to_jpg_mode_extract)
        },
        help = stringResource(if (state.mode == PdfImageMode.PAGES) R.string.to_jpg_pages_help else R.string.to_jpg_extract_help),
    )

    when (state.mode) {
        PdfImageMode.PAGES -> {
            OptionGroup(
                label = stringResource(R.string.to_jpg_which_pages),
                options = listOf(true, false),
                selected = state.allPages,
                onSelect = onAllPages,
                optionLabel = { stringResource(if (it) R.string.to_jpg_pages_all else R.string.to_jpg_pages_some) },
            )
            if (!state.allPages) {
                BlueprintTextField(
                    value = state.pagesText,
                    onValueChange = onPagesText,
                    placeholder = stringResource(R.string.to_jpg_pages_hint),
                )
                Spacer(Modifier.height(space.s2))
                val problem = (state.selection as? PageSelection.Result.Invalid)?.problem
                Text(
                    text = if (problem != null) problemText(problem) else stringResource(R.string.to_jpg_pages_hint),
                    style = IndustryTheme.type.caption,
                    color = if (problem != null) IndustryTheme.colors.accent700 else IndustryTheme.colors.neutral700,
                )
                Spacer(Modifier.height(space.s6))
            }
            OptionGroup(
                label = stringResource(R.string.to_jpg_quality),
                options = ImageResolution.entries,
                selected = state.resolution,
                onSelect = onResolution,
                optionLabel = {
                    stringResource(if (it == ImageResolution.NORMAL) R.string.to_jpg_quality_normal else R.string.to_jpg_quality_high)
                },
                help = stringResource(R.string.to_jpg_quality_help),
            )
        }
        PdfImageMode.EXTRACT -> {
            if (state.readableImages == 0) {
                Notice(stringResource(R.string.to_jpg_no_pictures))
            } else if (state.unreadableImages > 0) {
                Notice(pluralStringResource(R.plurals.to_jpg_unreadable, state.unreadableImages, state.unreadableImages))
            }
        }
    }
}

@Composable
private fun problemText(problem: PageSelection.Problem): String = when (problem) {
    PageSelection.Problem.Empty -> stringResource(R.string.pages_empty)
    is PageSelection.Problem.NotANumber -> stringResource(R.string.pages_not_number, problem.text)
    PageSelection.Problem.Zero -> stringResource(R.string.pages_zero)
    is PageSelection.Problem.PastTheEnd -> stringResource(R.string.pages_past_end, problem.page, problem.pageCount)
    is PageSelection.Problem.Backwards -> stringResource(R.string.pages_backwards, problem.from, problem.to)
}

/** What was made, as a grid of the first few, and anything that was left out. */
@Composable
private fun DoneBody(state: PdfToImagesUiState, thumbnail: suspend (File) -> Bitmap?) {
    val result = state.result ?: return
    val space = IndustryTheme.space
    val files = result.files
    InfoCard(
        title = pluralStringResource(R.plurals.to_jpg_done, files.size, files.size),
        body = stringResource(R.string.to_jpg_done_body),
    ) {
        val notes = buildList {
            if (state.mode == PdfImageMode.EXTRACT && result.keptOriginal > 0) {
                add(stringResource(R.string.to_jpg_kept, result.keptOriginal, files.size))
            }
            if (result.skipped > 0) add(pluralStringResource(R.plurals.to_jpg_skipped, result.skipped, result.skipped))
            if (result.downscaled > 0) add(pluralStringResource(R.plurals.to_jpg_downscaled, result.downscaled, result.downscaled))
        }
        notes.forEach {
            Spacer(Modifier.height(space.s3))
            Text(it, style = IndustryTheme.type.bodySmall, color = IndustryTheme.colors.neutral700)
        }
    }
    Spacer(Modifier.height(space.s6))

    // A preview, not a gallery: enough to see the right thing was made.
    val shown = files.take(PREVIEW_COUNT)
    shown.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(space.s3), verticalAlignment = Alignment.Top) {
            row.forEach { file ->
                Column(Modifier.weight(1f)) {
                    Thumbnail(
                        key = file.absolutePath,
                        load = { thumbnail(file) },
                        modifier = Modifier.fillMaxWidth().aspectRatio(0.75f),
                        contentScale = ContentScale.Fit,
                    )
                    Text(
                        file.name.substringAfterLast('-').removeSuffix(".jpg"),
                        style = IndustryTheme.type.caption,
                        color = IndustryTheme.colors.neutral700,
                    )
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
        Spacer(Modifier.height(space.s3))
    }
    if (files.size > shown.size) {
        Text("+${files.size - shown.size}", style = IndustryTheme.type.caption, color = IndustryTheme.colors.neutral700)
    }
}

private const val PREVIEW_COUNT = 9

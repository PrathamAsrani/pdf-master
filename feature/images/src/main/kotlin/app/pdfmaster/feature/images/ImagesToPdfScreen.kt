package app.pdfmaster.feature.images

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.PickedImage
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IconFrameButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.model.ImageMargin
import app.pdfmaster.core.model.ImageOrientation
import app.pdfmaster.core.model.ImagePageSize

/**
 * JPG to PDF. Pick pictures, put them in order, choose the page, convert.
 *
 * The options are the three every converter offers — page size, orientation,
 * margin — plus one PDF or one each. Orientation is hidden for "Fit picture",
 * where the page already has the picture's shape and the choice would do
 * nothing: a control that changes nothing teaches people the others might not
 * either.
 */
@Composable
internal fun ImagesToPdfScreen(
    state: ImagesToPdfUiState,
    onBack: () -> Unit,
    onChoose: () -> Unit,
    onBrowse: () -> Unit,
    onRotate: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
    onPageSize: (ImagePageSize) -> Unit,
    onOrientation: (ImageOrientation) -> Unit,
    onMargin: (ImageMargin) -> Unit,
    onOneFilePerImage: (Boolean) -> Unit,
    onName: (String) -> Unit,
    onConvert: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onStartOver: () -> Unit,
    thumbnail: suspend (PickedImage) -> Bitmap?,
) {
    ToolFrame(
        title = stringResource(R.string.to_pdf_title),
        subtitle = stringResource(R.string.to_pdf_subtitle),
        onBack = onBack,
        footer = {
            when (state.stage) {
                ToPdfStage.PICKING -> if (state.images.isEmpty()) {
                    PrimaryButton(text = stringResource(R.string.to_pdf_choose), onClick = onChoose, enabled = !state.importing)
                    SecondaryButton(text = stringResource(R.string.to_pdf_browse), onClick = onBrowse, enabled = !state.importing)
                } else {
                    PrimaryButton(
                        text = pluralStringResource(R.plurals.to_pdf_action, state.images.size, state.images.size),
                        onClick = onConvert,
                        enabled = state.canConvert,
                    )
                    ButtonRow(
                        { SecondaryButton(text = stringResource(R.string.to_pdf_add_more), onClick = onChoose, enabled = !state.importing) },
                        { SecondaryButton(text = stringResource(R.string.to_pdf_browse), onClick = onBrowse, enabled = !state.importing) },
                    )
                }
                ToPdfStage.WORKING -> PrimaryButton(text = stringResource(R.string.to_pdf_working), onClick = {}, enabled = false)
                ToPdfStage.DONE -> {
                    if (state.saved.size == 1) {
                        PrimaryButton(text = stringResource(R.string.to_pdf_open), onClick = onOpen)
                    }
                    ButtonRow(
                        { SecondaryButton(text = stringResource(R.string.share), onClick = onShare) },
                        {
                            SecondaryButton(
                                text = stringResource(if (state.saved.size == 1) R.string.save_copy else R.string.save_to_folder),
                                onClick = onSave,
                            )
                        },
                    )
                    SecondaryButton(text = stringResource(R.string.to_pdf_again), onClick = onStartOver)
                }
            }
        },
    ) {
        when (state.stage) {
            ToPdfStage.PICKING -> PickingBody(state, onRotate, onMove, onRemove, onPageSize, onOrientation, onMargin, onOneFilePerImage, onName, thumbnail)
            ToPdfStage.WORKING -> WorkingBody(stringResource(R.string.to_pdf_working), state.completed, state.total, state.progress)
            ToPdfStage.DONE -> DoneBody(state)
        }
    }
}

@Composable
private fun PickingBody(
    state: ImagesToPdfUiState,
    onRotate: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
    onPageSize: (ImagePageSize) -> Unit,
    onOrientation: (ImageOrientation) -> Unit,
    onMargin: (ImageMargin) -> Unit,
    onOneFilePerImage: (Boolean) -> Unit,
    onName: (String) -> Unit,
    thumbnail: suspend (PickedImage) -> Bitmap?,
) {
    val space = IndustryTheme.space
    Notices(state)

    if (state.images.isEmpty()) {
        InfoCard(title = stringResource(R.string.to_pdf_intro_title), body = stringResource(R.string.to_pdf_intro_body))
        if (state.importing) Importing()
        return
    }

    SectionLabel(text = pluralStringResource(R.plurals.to_pdf_count, state.images.size, state.images.size))
    Spacer(Modifier.height(space.s2))
    Hairline()
    state.images.forEachIndexed { index, image ->
        ImageRow(
            image = image,
            first = index == 0,
            last = index == state.images.lastIndex,
            onRotate = { onRotate(image.id) },
            onUp = { onMove(image.id, -1) },
            onDown = { onMove(image.id, 1) },
            onRemove = { onRemove(image.id) },
            thumbnail = thumbnail,
        )
    }
    if (state.importing) Importing()
    Spacer(Modifier.height(space.s8))

    val options = state.options
    OptionGroup(
        label = stringResource(R.string.to_pdf_page_size),
        options = ImagePageSize.entries,
        selected = options.pageSize,
        onSelect = onPageSize,
        optionLabel = {
            when (it) {
                ImagePageSize.FIT -> stringResource(R.string.to_pdf_size_fit)
                ImagePageSize.A4 -> stringResource(R.string.to_pdf_size_a4)
                ImagePageSize.LETTER -> stringResource(R.string.to_pdf_size_letter)
            }
        },
        help = if (options.pageSize == ImagePageSize.FIT) stringResource(R.string.to_pdf_fit_help) else null,
    )
    if (options.pageSize != ImagePageSize.FIT) {
        OptionGroup(
            label = stringResource(R.string.to_pdf_orientation),
            options = ImageOrientation.entries,
            selected = options.orientation,
            onSelect = onOrientation,
            optionLabel = {
                when (it) {
                    ImageOrientation.AUTO -> stringResource(R.string.to_pdf_orientation_auto)
                    ImageOrientation.PORTRAIT -> stringResource(R.string.to_pdf_orientation_portrait)
                    ImageOrientation.LANDSCAPE -> stringResource(R.string.to_pdf_orientation_landscape)
                }
            },
            help = if (options.orientation == ImageOrientation.AUTO) stringResource(R.string.to_pdf_auto_help) else null,
        )
    }
    OptionGroup(
        label = stringResource(R.string.to_pdf_margin),
        options = ImageMargin.entries,
        selected = options.margin,
        onSelect = onMargin,
        optionLabel = {
            when (it) {
                ImageMargin.NONE -> stringResource(R.string.to_pdf_margin_none)
                ImageMargin.SMALL -> stringResource(R.string.to_pdf_margin_small)
                ImageMargin.BIG -> stringResource(R.string.to_pdf_margin_big)
            }
        },
    )
    OptionGroup(
        label = stringResource(R.string.to_pdf_output),
        options = listOf(false, true),
        selected = options.oneFilePerImage,
        onSelect = onOneFilePerImage,
        optionLabel = { stringResource(if (it) R.string.to_pdf_output_each else R.string.to_pdf_output_one) },
        help = if (options.oneFilePerImage) stringResource(R.string.to_pdf_each_help) else null,
    )
    if (!options.oneFilePerImage) {
        SectionLabel(text = stringResource(R.string.to_pdf_name))
        Spacer(Modifier.height(space.s2))
        BlueprintTextField(value = state.name, onValueChange = onName, placeholder = stringResource(R.string.to_pdf_name))
        if (state.name.isBlank()) {
            Spacer(Modifier.height(space.s2))
            Text(
                text = stringResource(R.string.to_pdf_name_needed),
                style = IndustryTheme.type.caption,
                color = IndustryTheme.colors.accent700,
            )
        }
    }
}

@Composable
private fun Notices(state: ImagesToPdfUiState) {
    val space = IndustryTheme.space
    state.error?.let {
        Notice(it)
        Spacer(Modifier.height(space.s4))
    }
    if (state.rejected.isNotEmpty()) {
        Notice(
            pluralStringResource(
                R.plurals.to_pdf_rejected,
                state.rejected.size,
                state.rejected.size,
                state.rejected.take(3).joinToString(", ") + if (state.rejected.size > 3) "…" else "",
            ),
        )
        Spacer(Modifier.height(space.s4))
    }
    if (state.overLimit) {
        Notice(stringResource(R.string.to_pdf_limit, ImagesToPdfViewModel.MAX_IMAGES))
        Spacer(Modifier.height(space.s4))
    }
}

@Composable
private fun Importing() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = IndustryTheme.space.s6),
        horizontalArrangement = Arrangement.Center,
    ) {
        BlueprintSpinner(size = 28.dp)
    }
}

/**
 * One picture: its thumbnail turned as the user turned it, its name and size,
 * and four controls. Moving is by a step at a time — at 44dp per target that
 * is the one reorder gesture that cannot be mistaken for a scroll, and the
 * one that works with a screen reader.
 */
@Composable
private fun ImageRow(
    image: PickedImage,
    first: Boolean,
    last: Boolean,
    onRotate: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
    thumbnail: suspend (PickedImage) -> Bitmap?,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    val sideways = image.quarterTurns % 2 == 1
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = space.s3),
            horizontalArrangement = Arrangement.spacedBy(space.s4),
        ) {
            Thumbnail(
                key = image.path,
                load = { thumbnail(image) },
                modifier = Modifier
                    .size(72.dp)
                    .rotate(image.quarterTurns * 90f),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = image.name,
                    style = IndustryTheme.type.row,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.to_pdf_size,
                        if (sideways) image.height else image.width,
                        if (sideways) image.width else image.height,
                    ),
                    style = IndustryTheme.type.caption,
                    color = colors.neutral700,
                )
                Spacer(Modifier.height(space.s2))
                // Under the name rather than beside it: four 44dp targets next
                // to a thumbnail leave a 360dp phone no room for the name.
                Row(horizontalArrangement = Arrangement.spacedBy(space.s2)) {
                    IconFrameButton(PmIcons.RotateCw, stringResource(R.string.to_pdf_rotate, image.name), onRotate)
                    IconFrameButton(
                        icon = PmIcons.ChevronLeft,
                        contentDescription = stringResource(R.string.to_pdf_move_up, image.name),
                        onClick = onUp,
                        enabled = !first,
                        tint = if (first) colors.neutral300 else colors.text,
                        modifier = Modifier.rotate(90f),
                    )
                    IconFrameButton(
                        icon = PmIcons.ChevronRight,
                        contentDescription = stringResource(R.string.to_pdf_move_down, image.name),
                        onClick = onDown,
                        enabled = !last,
                        tint = if (last) colors.neutral300 else colors.text,
                        modifier = Modifier.rotate(90f),
                    )
                    IconFrameButton(PmIcons.X, stringResource(R.string.to_pdf_remove, image.name), onRemove)
                }
            }
        }
        Hairline()
    }
}

@Composable
private fun DoneBody(state: ImagesToPdfUiState) {
    val total = state.saved.sumOf { it.pageCount }
    val body = if (state.saved.size == 1) {
        val document = state.saved.first()
        stringResource(R.string.to_pdf_done_one, document.name, document.pageCount, readableSize(document.sizeBytes))
    } else {
        pluralStringResource(R.plurals.to_pdf_done_many, state.saved.size, state.saved.size)
    }
    InfoCard(title = stringResource(R.string.to_pdf_done_title), body = body) {
        Spacer(Modifier.height(IndustryTheme.space.s4))
        Text(
            text = if (state.keptOriginal >= total) {
                stringResource(R.string.to_pdf_kept_all)
            } else {
                stringResource(R.string.to_pdf_kept, state.keptOriginal, total)
            },
            style = IndustryTheme.type.bodySmall,
            color = IndustryTheme.colors.neutral700,
        )
    }
    if (state.saved.size > 1) {
        Spacer(Modifier.height(IndustryTheme.space.s6))
        Hairline()
        state.saved.forEach { document ->
            Column(Modifier.padding(vertical = IndustryTheme.space.s3)) {
                Text(document.name, style = IndustryTheme.type.row, color = IndustryTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(readableSize(document.sizeBytes), style = IndustryTheme.type.caption, color = IndustryTheme.colors.neutral700)
            }
            Hairline()
        }
    }
}

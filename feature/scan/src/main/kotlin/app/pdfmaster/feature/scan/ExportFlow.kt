package app.pdfmaster.feature.scan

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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.formatSize
import app.pdfmaster.core.design.BlueprintProgress
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.design.stripes
import app.pdfmaster.core.model.PageSize
import app.pdfmaster.core.model.PdfFile
import app.pdfmaster.core.model.Quality

/** 17 Export options. */
@Composable
internal fun ExportOptionsScreen(
    state: ScanUiState,
    onFileName: (String) -> Unit,
    onPageSize: (PageSize) -> Unit,
    onQuality: (Quality) -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = stringResource(R.string.export_title),
            leading = {
                GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = space.screen, vertical = space.s6),
        ) {
            SectionLabel(text = stringResource(R.string.export_file_name))
            Spacer(Modifier.height(space.s2))
            BlueprintTextField(
                value = state.fileName,
                onValueChange = onFileName,
                placeholder = "Scan",
            )

            Spacer(Modifier.height(space.s8))
            SectionLabel(text = stringResource(R.string.export_page_size))
            Spacer(Modifier.height(space.s2))
            SegmentedControl(
                options = PageSize.entries.toList(),
                selected = state.pageSize,
                onSelect = onPageSize,
                label = { it.label },
            )

            Spacer(Modifier.height(space.s8))
            SectionLabel(text = stringResource(R.string.export_quality))
            Spacer(Modifier.height(space.s2))
            SegmentedControl(
                options = Quality.entries.toList(),
                selected = state.quality,
                onSelect = onQuality,
                label = { it.label },
            )

            Spacer(Modifier.height(space.s8))
            Text(
                text = stringResource(R.string.arrange_note),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )

            if (state.error != null) {
                Spacer(Modifier.height(space.s4))
                Text(
                    text = stringResource(R.string.export_failed, state.error),
                    style = IndustryTheme.type.bodySmall,
                    color = colors.accent700,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            PrimaryButton(
                text = stringResource(R.string.export_action),
                onClick = onExport,
                enabled = state.pages.isNotEmpty() && !state.building,
            )
        }
    }
}

/**
 * 18 Building PDF. Real progress: the ring fills as each page is written, so a
 * forty-page export shows work rather than a guess.
 */
@Composable
internal fun BuildingScreen(totalPages: Int, builtPages: Int) {
    val colors = IndustryTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (builtPages == 0) {
            BlueprintSpinner()
        } else {
            BlueprintProgress(progress = builtPages.toFloat() / totalPages.coerceAtLeast(1))
        }
        Spacer(Modifier.height(IndustryTheme.space.s6))
        Text(
            text = stringResource(R.string.building_title).uppercase(),
            style = IndustryTheme.type.screenTitle,
            color = colors.text,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.building_sub, totalPages),
            style = IndustryTheme.type.caption,
            color = colors.neutral700,
        )
    }
}

/** 19 Done. */
@Composable
internal fun DoneScreen(
    document: PdfFile,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = space.screen),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .width(124.dp)
                    .height(162.dp)
                    .stripes(colors.accent200)
                    .blueprint(colors.divider, cornerColor = colors.ink(0.55f)),
            )
            Spacer(Modifier.height(space.s6))
            Text(
                text = document.name.removeSuffix(".pdf").uppercase(),
                style = IndustryTheme.type.title,
                color = colors.text,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.done_meta,
                    document.pageCount,
                    formatSize(document.sizeBytes),
                ),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s4))
            Text(
                text = stringResource(R.string.done_no_numbers).uppercase(),
                style = IndustryTheme.type.label,
                color = colors.accent700,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            PrimaryButton(text = stringResource(R.string.done_open), onClick = onOpen)
            Spacer(Modifier.height(space.s3))
            Row(horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                Box(Modifier.weight(1f)) {
                    SecondaryButton(text = stringResource(R.string.done_share), onClick = onShare)
                }
                Box(Modifier.weight(1f)) {
                    SecondaryButton(text = stringResource(R.string.done_done), onClick = onDone)
                }
            }
        }
    }
}

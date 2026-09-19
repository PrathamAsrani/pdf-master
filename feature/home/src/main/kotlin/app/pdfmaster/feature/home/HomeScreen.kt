package app.pdfmaster.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.formatSize
import app.pdfmaster.core.data.relativeTime
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PdfMasterLockup
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.StatusSquare
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.design.stripes
import app.pdfmaster.core.model.PdfFile

/**
 * 02 Home, and 03 Home · empty when there is nothing in the library yet.
 * One primary action, one list. The status word says OFFLINE because the app is
 * always offline — it is a statement of fact, not a connection indicator.
 */
@Composable
internal fun HomeScreen(
    state: HomeUiState,
    onCreatePdf: () -> Unit,
    onConvert: () -> Unit,
    onOpenDocument: (PdfFile) -> Unit,
    onFileActions: (PdfFile) -> Unit,
    onOpenExternal: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = space.screen, vertical = space.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PdfMasterLockup(markSize = 30.dp)
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(space.touch)
                        .clickable(onClick = onSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    PmIcon(PmIcons.Search, contentDescription = stringResource(R.string.home_search))
                }
                Box(
                    modifier = Modifier
                        .size(space.touch)
                        .clickable(onClick = onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    PmIcon(PmIcons.Settings, contentDescription = stringResource(R.string.home_settings))
                }
                Spacer(Modifier.width(space.s2))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.home_status_offline).uppercase(),
                        style = IndustryTheme.type.label,
                        color = colors.accent700,
                    )
                    Spacer(Modifier.width(6.dp))
                    StatusSquare()
                }
            }
            Hairline()
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = space.screen,
                end = space.screen,
                top = space.s6,
                bottom = space.s8,
            ),
        ) {
            item {
                ImagesToPdfCard(onClick = onCreatePdf)
                Spacer(Modifier.height(space.s4))
                OpenFileRow(onClick = onOpenExternal)
                Spacer(Modifier.height(space.s3))
                ConvertRow(onClick = onConvert)
                Spacer(Modifier.height(space.s8))
                SectionLabel(text = stringResource(R.string.home_recent_files))
                Spacer(Modifier.height(space.s3))
                Hairline()
            }

            if (state.isEmpty) {
                item {
                    Text(
                        text = stringResource(R.string.home_empty),
                        style = IndustryTheme.type.bodySmall,
                        color = colors.neutral700,
                        modifier = Modifier.padding(vertical = space.s6),
                    )
                }
            } else {
                items(state.visibleDocuments, key = { it.id }) { document ->
                    FileRow(
                        document = document,
                        onClick = { onOpenDocument(document) },
                        onLongClick = { onFileActions(document) },
                    )
                }
            }
        }
    }
}

/** The one solid-ish object on the home screen: the primary route into the app. */
@Composable
private fun ImagesToPdfCard(onClick: () -> Unit) {
    val colors = IndustryTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .blueprint(colors.divider, cornerColor = colors.ink(0.55f))
            .clickable(onClick = onClick)
            .padding(22.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            PageGlyph(filled = false)
            PageGlyph(filled = false)
            PageGlyph(filled = true)
        }
        Spacer(Modifier.height(IndustryTheme.space.s6))
        Text(
            text = stringResource(R.string.home_card_title).uppercase(),
            style = IndustryTheme.type.title,
            color = colors.text,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.home_card_sub),
            style = IndustryTheme.type.bodySmall,
            color = colors.neutral700,
        )
    }
}

@Composable
private fun PageGlyph(filled: Boolean) {
    val colors = IndustryTheme.colors
    Box(
        modifier = Modifier
            .width(22.dp)
            .height(29.dp)
            .then(
                if (filled) {
                    Modifier.background(colors.accent)
                } else {
                    Modifier.blueprint(colors.ink(0.45f), corners = false)
                }
            ),
    )
}

/**
 * Reading a PDF is half the app, so the route to a file that already exists on
 * the device sits on the home screen rather than behind a menu.
 */


@Composable
private fun ConvertRow(onClick: () -> Unit) {
    val colors = IndustryTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .blueprint(colors.divider, corners = false)
            .clickable(onClick = onClick)
            .padding(horizontal = IndustryTheme.space.s4, vertical = IndustryTheme.space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
    ) {
        PmIcon(PmIcons.FileText, tint = colors.accent700, size = 18.dp)
        Text(
            text = stringResource(R.string.home_convert).uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = colors.text,
        )
        Spacer(Modifier.weight(1f))
        PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
    }
}

@Composable
private fun OpenFileRow(onClick: () -> Unit) {
    val colors = IndustryTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .blueprint(colors.divider, corners = false)
            .clickable(onClick = onClick)
            .padding(horizontal = IndustryTheme.space.s4, vertical = IndustryTheme.space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
    ) {
        PmIcon(PmIcons.FileText, tint = colors.accent700, size = 18.dp)
        Text(
            text = stringResource(R.string.home_open_a_file).uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = colors.text,
        )
        Spacer(Modifier.weight(1f))
        PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
    }
}

@Composable
private fun FileRow(
    document: PdfFile,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = IndustryTheme.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(vertical = IndustryTheme.space.s3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
        ) {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(44.dp)
                    .stripes(colors.accent200)
                    .blueprint(colors.divider, corners = false),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = document.name.removeSuffix(".pdf"),
                    style = IndustryTheme.type.row,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val meta = stringResource(
                    R.string.home_pages_meta,
                    document.pageCount,
                    relativeTime(maxOf(document.createdAt, document.lastOpenedAt)),
                )
                Text(
                    text = if (document.sizeBytes > 0) "$meta · ${formatSize(document.sizeBytes)}" else meta,
                    style = IndustryTheme.type.caption,
                    color = colors.neutral700,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.home_open).uppercase(),
                style = IndustryTheme.type.labelLarge,
                color = colors.accent700,
            )
        }
        Hairline()
    }
}

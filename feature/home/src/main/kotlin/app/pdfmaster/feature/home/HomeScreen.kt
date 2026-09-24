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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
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
    onOpenDocument: (PdfFile) -> Unit,
    onFileActions: (PdfFile) -> Unit,
    onSearch: () -> Unit,
    thumbnail: suspend (PdfFile, Int) -> android.graphics.Bitmap?,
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
                top = space.s4,
                bottom = space.s8,
            ),
        ) {
            item {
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
                        thumbnail = thumbnail,
                    )
                }
            }
        }
    }
}

@Composable
private fun FileRow(
    document: PdfFile,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    thumbnail: suspend (PdfFile, Int) -> android.graphics.Bitmap?,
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
            PagePreview(document = document, thumbnail = thumbnail)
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
                    pluralStringResource(R.plurals.page_count, document.pageCount, document.pageCount),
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
            PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
        }
        Hairline()
    }
}

/**
 * The document's own first page.
 *
 * Rendered off the main thread and cached, so scrolling never waits on one.
 * Until it arrives — and for good, on a file that cannot be rendered, such as
 * one still locked behind a password — the striped blueprint mark stands in its
 * place. The picture fades in rather than appearing, because a list of rows
 * popping one at a time as the renders land is the most obvious way to look
 * cheap.
 */
@Composable
private fun PagePreview(
    document: PdfFile,
    thumbnail: suspend (PdfFile, Int) -> android.graphics.Bitmap?,
) {
    val colors = IndustryTheme.colors
    val density = LocalDensity.current
    val widthPx = with(density) { PREVIEW_WIDTH.roundToPx() }

    val page by produceState<android.graphics.Bitmap?>(initialValue = null, document.id, widthPx) {
        value = runCatching { thumbnail(document, widthPx) }.getOrNull()
    }
    val fade by animateFloatAsState(
        targetValue = if (page != null) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "thumbnailFade",
    )

    Box(
        modifier = Modifier
            .width(PREVIEW_WIDTH)
            .height(PREVIEW_HEIGHT)
            .background(colors.bg)
            .stripes(colors.accent200),
    ) {
        page?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize().alpha(fade),
            )
        }
        // The hairline sits above the picture, so every row has the same edge
        // whether its page rendered or not.
        Box(modifier = Modifier.fillMaxSize().blueprint(colors.divider, corners = false))
    }
}

private val PREVIEW_WIDTH = 38.dp
private val PREVIEW_HEIGHT = 50.dp

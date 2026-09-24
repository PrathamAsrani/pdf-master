package app.pdfmaster.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.relativeTime
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.stripes
import app.pdfmaster.core.model.PdfFile

/**
 * 04 Search. Filters the local list by name. There is no history, no suggestion
 * service and nothing to sync — the whole index is the files on this device.
 */
@Composable
internal fun SearchScreen(
    query: String,
    results: List<PdfFile>,
    onQueryChange: (String) -> Unit,
    onOpenDocument: (PdfFile) -> Unit,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = space.screen, vertical = space.s2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
            Spacer(Modifier.weight(1f))
        }

        Column(modifier = Modifier.padding(horizontal = space.screen)) {
            BlueprintTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = stringResource(R.string.search_placeholder),
                height = 40.dp,
                leading = { PmIcon(PmIcons.Search, tint = colors.neutral600, size = 16.dp) },
            )
            Spacer(Modifier.height(space.s2))
            Text(
                text = stringResource(R.string.search_local_note),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s4))
            Hairline()
        }

        if (results.isEmpty()) {
            Text(
                text = stringResource(R.string.search_no_results),
                style = IndustryTheme.type.bodySmall,
                color = colors.neutral700,
                modifier = Modifier.padding(horizontal = space.screen, vertical = space.s6),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = space.screen),
            ) {
                items(results, key = { it.id }) { document ->
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenDocument(document) }
                                .padding(vertical = space.s3),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(space.s4),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(28.dp)
                                    .height(36.dp)
                                    .stripes(colors.accent200),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = document.name.removeSuffix(".pdf"),
                                    style = IndustryTheme.type.row,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.home_pages_meta,
                                        pluralStringResource(R.plurals.page_count, document.pageCount, document.pageCount),
                                        relativeTime(maxOf(document.createdAt, document.lastOpenedAt)),
                                    ),
                                    style = IndustryTheme.type.caption,
                                    color = colors.neutral700,
                                )
                            }
                        }
                        Hairline()
                    }
                }
            }
        }
    }
}

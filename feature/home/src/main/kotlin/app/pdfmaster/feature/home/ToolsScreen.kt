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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.blueprint

/**
 * Everything the app can make, in one place.
 *
 * These three used to sit above the file list on the home screen, where they
 * pushed the documents — the thing most people opened the app for — below the
 * fold. Given a tab of their own, each one can say what it does in a sentence
 * instead of a word.
 */
@Composable
internal fun ToolsScreen(
    onCreatePdf: () -> Unit,
    onOpenExternal: () -> Unit,
    onConvert: () -> Unit,
    onMerge: () -> Unit,
    onSplit: () -> Unit,
    onImagesToPdf: () -> Unit,
    onPdfToImages: () -> Unit,
    onProtect: () -> Unit,
    onZip: () -> Unit,
    onOrganise: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            ScreenHeader(title = stringResource(R.string.tools_title))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = space.screen, vertical = space.s6),
        ) {
            ToolCard(
                icon = PmIcons.Camera,
                title = stringResource(R.string.home_card_title),
                body = stringResource(R.string.tools_images_body),
                onClick = onCreatePdf,
                primary = true,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.FileText,
                title = stringResource(R.string.home_open_a_file),
                body = stringResource(R.string.tools_open_body),
                onClick = onOpenExternal,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Grid,
                title = stringResource(R.string.tools_merge),
                body = stringResource(R.string.tools_merge_body),
                onClick = onMerge,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Files,
                title = stringResource(R.string.tools_organise),
                body = stringResource(R.string.tools_organise_body),
                onClick = onOrganise,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Crop,
                title = stringResource(R.string.tools_split),
                body = stringResource(R.string.tools_split_body),
                onClick = onSplit,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Image,
                title = stringResource(R.string.tools_jpg_to_pdf),
                body = stringResource(R.string.tools_jpg_to_pdf_body),
                onClick = onImagesToPdf,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Download,
                title = stringResource(R.string.tools_pdf_to_jpg),
                body = stringResource(R.string.tools_pdf_to_jpg_body),
                onClick = onPdfToImages,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Lock,
                title = stringResource(R.string.tools_protect),
                body = stringResource(R.string.tools_protect_body),
                onClick = onProtect,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.Files,
                title = stringResource(R.string.tools_zip),
                body = stringResource(R.string.tools_zip_body),
                onClick = onZip,
            )
            Spacer(Modifier.height(space.s4))
            ToolCard(
                icon = PmIcons.RotateCw,
                title = stringResource(R.string.home_convert),
                body = stringResource(R.string.tools_convert_body),
                onClick = onConvert,
            )
            Spacer(Modifier.height(space.s8))
            Text(
                text = stringResource(R.string.tools_footnote),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
        }
    }
}

/**
 * One tool. The first is marked with the three-page glyph the app has always
 * used for its primary route; the rest carry their own icon. Still a blueprint
 * object with a hairline border — the solid button stays reserved for the one
 * action that commits something.
 */
@Composable
private fun ToolCard(
    icon: ImageVector,
    title: String,
    body: String,
    onClick: () -> Unit,
    primary: Boolean = false,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .blueprint(colors.divider, corners = primary, cornerColor = colors.ink(0.55f))
            .clickable(onClick = onClick)
            .padding(space.s6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(space.s4),
    ) {
        if (primary) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                PageGlyph(filled = false)
                PageGlyph(filled = false)
                PageGlyph(filled = true)
            }
        } else {
            PmIcon(icon, tint = colors.accent700, size = 22.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = IndustryTheme.type.labelLarge,
                color = colors.text,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = body,
                style = IndustryTheme.type.bodySmall,
                color = colors.neutral700,
            )
        }
        PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
    }
}

@Composable
private fun PageGlyph(filled: Boolean) {
    val colors = IndustryTheme.colors
    Box(
        modifier = Modifier
            .width(15.dp)
            .height(20.dp)
            .then(
                if (filled) Modifier.background(colors.accent)
                else Modifier.blueprint(colors.ink(0.45f), corners = false)
            ),
    )
}

package app.pdfmaster.feature.archive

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.data.ZipCompression
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintProgress
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IconFrameButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SecondaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl

/** Create ZIP: add files and folders, choose how hard to compress, save. */
@Composable
internal fun ArchiveScreen(
    state: ArchiveUiState,
    onBack: () -> Unit,
    onAddFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onRemove: (Int) -> Unit,
    onCompression: (ZipCompression) -> Unit,
    onName: (String) -> Unit,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    onShare: () -> Unit,
    onStartOver: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        ScreenHeader(
            title = stringResource(R.string.zip_title),
            subtitle = stringResource(R.string.zip_subtitle),
            leading = { GhostButton(text = stringResource(R.string.back), onClick = onBack) },
        )
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = space.screen)) {
            Spacer(Modifier.height(space.s6))
            when (state.stage) {
                ZipStage.PICKING -> Picking(state, onRemove, onCompression, onName)
                ZipStage.WORKING -> Column(Modifier.fillMaxWidth().padding(vertical = space.s8), horizontalAlignment = Alignment.CenterHorizontally) {
                    BlueprintProgress(progress = state.progress)
                    Spacer(Modifier.height(space.s6))
                    Text(stringResource(R.string.zip_working), style = IndustryTheme.type.title, color = colors.text)
                    Spacer(Modifier.height(space.s2))
                    Text(stringResource(R.string.zip_progress, size(state.done), size(state.total)), style = IndustryTheme.type.caption, color = colors.neutral700)
                }
                ZipStage.DONE -> state.result?.let { r ->
                    Blueprint(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(space.s6)) {
                            Text(stringResource(R.string.zip_done_title), style = IndustryTheme.type.title, color = colors.text)
                            Spacer(Modifier.height(space.s2))
                            Text(state.fileName, style = IndustryTheme.type.body, color = colors.accent700)
                            Text(stringResource(R.string.zip_done_body, r.entries, size(r.bytesIn), size(r.bytesOut)), style = IndustryTheme.type.bodySmall, color = colors.neutral700)
                        }
                    }
                }
            }
            Spacer(Modifier.height(space.s6))
        }
        Hairline()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(space.screen), verticalArrangement = Arrangement.spacedBy(space.s3)) {
            when (state.stage) {
                ZipStage.PICKING -> {
                    if (state.sources.isNotEmpty()) PrimaryButton(text = stringResource(R.string.zip_create), onClick = onCreate, enabled = state.canCreate)
                    Row(horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                        Box(Modifier.weight(1f)) { SecondaryButton(text = stringResource(R.string.zip_add_files), onClick = onAddFiles) }
                        Box(Modifier.weight(1f)) { SecondaryButton(text = stringResource(R.string.zip_add_folder), onClick = onAddFolder, enabled = !state.readingFolder) }
                    }
                }
                ZipStage.WORKING -> SecondaryButton(text = stringResource(R.string.zip_cancel), onClick = onCancel)
                ZipStage.DONE -> {
                    PrimaryButton(text = stringResource(R.string.zip_share), onClick = onShare)
                    SecondaryButton(text = stringResource(R.string.zip_again), onClick = onStartOver)
                }
            }
        }
    }
}

@Composable
private fun Picking(state: ArchiveUiState, onRemove: (Int) -> Unit, onCompression: (ZipCompression) -> Unit, onName: (String) -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    when {
        state.cancelled -> Note(stringResource(R.string.zip_cancelled))
        state.message == "folder" -> Note(stringResource(R.string.zip_folder_empty))
        state.message != null -> Note(stringResource(R.string.zip_failed, state.message))
    }
    if (state.sources.isEmpty()) {
        Blueprint(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(space.s6)) {
                Text(stringResource(R.string.zip_intro_title), style = IndustryTheme.type.title, color = colors.text)
                Spacer(Modifier.height(space.s2))
                Text(stringResource(R.string.zip_intro_body), style = IndustryTheme.type.body, color = colors.accent700)
            }
        }
    } else {
        SectionLabel(stringResource(R.string.zip_items, state.fileCount, size(state.totalBytes)))
        Spacer(Modifier.height(space.s2))
        Hairline()
        state.sources.forEachIndexed { index, source ->
            Row(Modifier.fillMaxWidth().padding(vertical = space.s2), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                PmIcon(if (source.isFolder) PmIcons.Files else PmIcons.FileText, tint = colors.accent700, size = 22.dp)
                Column(Modifier.weight(1f)) {
                    Text(source.label, style = IndustryTheme.type.row, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (source.isFolder) stringResource(R.string.zip_folder_line, source.fileCount, size(source.totalBytes)) else size(source.totalBytes),
                        style = IndustryTheme.type.caption, color = colors.neutral700,
                    )
                }
                IconFrameButton(PmIcons.X, stringResource(R.string.zip_remove, source.label), { onRemove(index) })
            }
            Hairline()
        }
    }
    if (state.readingFolder) {
        Row(Modifier.fillMaxWidth().padding(space.s4), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            BlueprintSpinner(size = 24.dp)
            Spacer(Modifier.height(space.s2))
            Text("  " + stringResource(R.string.zip_reading_folder), style = IndustryTheme.type.caption, color = colors.neutral700)
        }
    }
    if (state.sources.isNotEmpty()) {
        Spacer(Modifier.height(space.s6))
        SectionLabel(stringResource(R.string.zip_compression))
        Spacer(Modifier.height(space.s2))
        val labels = mapOf(
            ZipCompression.FAST to stringResource(R.string.zip_fast),
            ZipCompression.NORMAL to stringResource(R.string.zip_normal),
            ZipCompression.BEST to stringResource(R.string.zip_best),
        )
        SegmentedControl(ZipCompression.entries, state.compression, onCompression, { labels.getValue(it) })
        Spacer(Modifier.height(space.s2))
        Text(stringResource(R.string.zip_compression_help), style = IndustryTheme.type.caption, color = colors.neutral700)
        Spacer(Modifier.height(space.s6))
        SectionLabel(stringResource(R.string.zip_name))
        Spacer(Modifier.height(space.s2))
        BlueprintTextField(value = state.name, onValueChange = onName)
        if (state.name.isBlank()) Text(stringResource(R.string.zip_name_needed), style = IndustryTheme.type.caption, color = colors.accent700)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = IndustryTheme.type.bodySmall, color = IndustryTheme.colors.text, modifier = Modifier.padding(bottom = IndustryTheme.space.s4))
}

/** "1.2 GB", "4.2 MB", "380 KB". */
internal fun size(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.getDefault(), "%.2f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1L shl 20).toDouble())
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

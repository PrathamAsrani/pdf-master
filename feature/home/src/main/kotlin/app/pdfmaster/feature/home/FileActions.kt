package app.pdfmaster.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pdfmaster.core.data.formatSize
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.model.PdfFile

/** 08 File actions — the sheet a long-press on a file row raises. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FileActionsSheet(
    document: PdfFile,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onSaveAs: () -> Unit,
    onSplit: () -> Unit,
    onOrganise: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = colors.bg,
        contentColor = colors.text,
        dragHandle = { GrabHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            Text(
                text = document.name.removeSuffix(".pdf"),
                style = IndustryTheme.type.title,
                color = colors.text,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(
                    R.string.actions_meta,
                    pluralStringResource(R.plurals.page_count, document.pageCount, document.pageCount),
                    formatSize(document.sizeBytes),
                ),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s4))
            Hairline()
            ActionRow(stringResource(R.string.actions_rename), PmIcons.Pencil, onRename)
            ActionRow(stringResource(R.string.actions_share), PmIcons.Share, onShare)
            ActionRow(stringResource(R.string.actions_save_as), PmIcons.Download, onSaveAs)
            // Splitting belongs to a document that already exists, so it is
            // offered here rather than on the Tools tab, where there would be
            // nothing yet to split.
            ActionRow(stringResource(R.string.actions_organise), PmIcons.Files, onOrganise)
            ActionRow(stringResource(R.string.actions_split), PmIcons.Grid, onSplit)
            ActionRow(stringResource(R.string.actions_delete), PmIcons.Trash, onDelete)
        }
    }
}

@Composable
private fun GrabHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(3.dp)
                .background(IndustryTheme.colors.ink(0.28f)),
        )
    }
}

@Composable
private fun ActionRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = IndustryTheme.space.s4),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
        ) {
            PmIcon(icon, tint = IndustryTheme.colors.accent700, size = 18.dp)
            Text(
                text = label.uppercase(),
                style = IndustryTheme.type.labelLarge,
                color = IndustryTheme.colors.text,
            )
        }
        Hairline()
    }
}

/** Rename, raised from 08. */
@Composable
internal fun RenameDialog(
    document: PdfFile,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(document.name.removeSuffix(".pdf")) }
    BlueprintDialog(
        title = stringResource(R.string.rename_title),
        onDismiss = onDismiss,
        body = {
            BlueprintTextField(
                value = name,
                onValueChange = { name = it },
                onImeAction = { onConfirm(name) },
            )
        },
        confirmLabel = stringResource(R.string.rename_save),
        onConfirm = { onConfirm(name) },
    )
}

/** 09 Delete confirm. */
@Composable
internal fun DeleteDialog(
    document: PdfFile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    BlueprintDialog(
        title = stringResource(R.string.delete_title),
        onDismiss = onDismiss,
        body = {
            Text(
                text = stringResource(R.string.delete_body, document.name.removeSuffix(".pdf")),
                style = IndustryTheme.type.bodySmall,
                color = IndustryTheme.colors.neutral700,
            )
        },
        confirmLabel = stringResource(R.string.actions_delete),
        onConfirm = onConfirm,
    )
}

/** Says why a file could not be opened, in the words the use case used. */
@Composable
internal fun MessageDialog(message: String, onDismiss: () -> Unit) {
    BlueprintDialog(
        title = stringResource(R.string.open_failed_title),
        onDismiss = onDismiss,
        body = {
            Text(
                text = message,
                style = IndustryTheme.type.bodySmall,
                color = IndustryTheme.colors.neutral700,
            )
        },
        confirmLabel = stringResource(R.string.open_failed_dismiss),
        onConfirm = onDismiss,
    )
}

/** The dialog shell: square, hairline, one solid confirm. */
@Composable
internal fun BlueprintDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    body: @Composable () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bg)
                .blueprint(colors.divider, cornerColor = colors.ink(0.55f))
                .padding(space.s6),
        ) {
            SectionLabel(text = title, color = colors.accent700)
            Spacer(Modifier.height(space.s3))
            body()
            Spacer(Modifier.height(space.s6))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(
                    text = stringResource(R.string.cancel),
                    onClick = onDismiss,
                    color = colors.neutral700,
                )
                Spacer(Modifier.width(space.s6))
                Box(modifier = Modifier.width(120.dp)) {
                    PrimaryButton(text = confirmLabel, onClick = onConfirm, height = 44.dp)
                }
            }
        }
    }
}

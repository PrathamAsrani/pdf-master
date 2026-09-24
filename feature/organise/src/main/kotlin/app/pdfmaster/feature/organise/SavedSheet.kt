package app.pdfmaster.feature.organise

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.model.PdfFile

/**
 * What was just written, and what can be done with it.
 *
 * Shown for a merge and for a split alike. A split can produce twenty files at
 * once, and sending someone back to the library to find them among everything
 * else — then repeat the same three taps twenty times — is the difference
 * between a feature that works and one that is worth using. Every document is
 * listed here, in the order it was made, with the three things anyone wants
 * next: send it, put it somewhere, or give it a better name.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedSheet(
    documents: List<PdfFile>,
    onShare: (PdfFile) -> Unit,
    onSaveAs: (PdfFile) -> Unit,
    onRename: (PdfFile) -> Unit,
    onOpen: (PdfFile) -> Unit,
    onDone: () -> Unit,
) {
    val space = IndustryTheme.space
    val colors = IndustryTheme.colors

    ModalBottomSheet(
        onDismissRequest = onDone,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bg,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionLabel(
                text = if (documents.size == 1) {
                    stringResource(R.string.saved_one)
                } else {
                    stringResource(R.string.saved_many, documents.size)
                },
            )
            Spacer(Modifier.height(space.s3))
            Hairline()

            documents.forEach { document ->
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(document) }
                            .padding(vertical = space.s3),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = document.name.removeSuffix(".pdf"),
                                style = IndustryTheme.type.row,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = pluralStringResource(
                                    R.plurals.page_count,
                                    document.pageCount,
                                    document.pageCount,
                                ),
                                style = IndustryTheme.type.caption,
                                color = colors.neutral700,
                            )
                        }
                        PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
                    }
                    Row(
                        modifier = Modifier.padding(bottom = space.s3),
                        horizontalArrangement = Arrangement.spacedBy(space.s2),
                    ) {
                        GhostButton(
                            text = stringResource(R.string.saved_share),
                            onClick = { onShare(document) },
                            leading = PmIcons.Share,
                        )
                        GhostButton(
                            text = stringResource(R.string.saved_save_as),
                            onClick = { onSaveAs(document) },
                            leading = PmIcons.Download,
                        )
                        GhostButton(
                            text = stringResource(R.string.saved_rename),
                            onClick = { onRename(document) },
                            leading = PmIcons.Pencil,
                        )
                    }
                    Hairline()
                }
            }

            Spacer(Modifier.height(space.s6))
            PrimaryButton(text = stringResource(R.string.saved_done), onClick = onDone)
            Spacer(Modifier.height(space.s6))
        }
    }
}

/**
 * Asks for a name. Used before a merge is written and to rename anything after.
 *
 * The field starts with the whole name selected behind the cursor at the end,
 * so the first keystroke continues it rather than landing at position zero —
 * see `BlueprintTextField` on why that matters.
 */
@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    val space = IndustryTheme.space

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IndustryTheme.colors.bg)
                .padding(space.s6),
        ) {
            SectionLabel(text = title)
            Spacer(Modifier.height(space.s3))
            BlueprintTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.name_placeholder),
                onImeAction = { if (name.isNotBlank()) onConfirm(name.trim()) },
            )
            Spacer(Modifier.height(space.s4))
            Row(horizontalArrangement = Arrangement.spacedBy(space.s2)) {
                Spacer(Modifier.weight(1f))
                GhostButton(text = stringResource(R.string.name_cancel), onClick = onDismiss)
                GhostButton(
                    text = confirmLabel,
                    onClick = { if (name.isNotBlank()) onConfirm(name.trim()) },
                )
            }
        }
    }
}

package app.pdfmaster.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.blueprint
import kotlinx.coroutines.delay

/** What the reader's menu can do with the open document. */
internal enum class ReaderMenuAction { ASK, EDIT, ORGANISE, SHARE, SAVE_AS, PROTECT, REMOVE_PASSWORD }

/**
 * The reader's secondary actions, behind the three dots in its top bar.
 * "Remove password" appears only when the document was opened with one.
 */
@Composable
internal fun ReaderMenu(unlocked: Boolean, canAsk: Boolean, onAction: (ReaderMenuAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(IndustryTheme.space.touch)
                .clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            PmIcon(
                PmIcons.MoreVertical,
                contentDescription = stringResource(R.string.reader_more),
                tint = DarkField.interactive,
            )
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RectangleShape,
            containerColor = DarkField.panel,
            modifier = Modifier.blueprint(DarkField.line, corners = false),
        ) {
            fun choose(action: ReaderMenuAction) {
                open = false
                onAction(action)
            }
            if (canAsk) {
                MenuRow(stringResource(R.string.reader_ask), PmIcons.Search) { choose(ReaderMenuAction.ASK) }
            }
            MenuRow(stringResource(R.string.reader_edit), PmIcons.Pencil) { choose(ReaderMenuAction.EDIT) }
            // Organizing copies pages out of the file, so a locked one is unlocked first.
            if (!unlocked) {
                MenuRow(stringResource(R.string.reader_organise), PmIcons.Files) { choose(ReaderMenuAction.ORGANISE) }
            }
            MenuRow(stringResource(R.string.reader_share), PmIcons.Share) { choose(ReaderMenuAction.SHARE) }
            MenuRow(stringResource(R.string.reader_save_as), PmIcons.Download) { choose(ReaderMenuAction.SAVE_AS) }
            // Protecting needs an unprotected file; one opened with a password offers removing it instead.
            if (!unlocked) {
                MenuRow(stringResource(R.string.reader_protect), PmIcons.Lock) { choose(ReaderMenuAction.PROTECT) }
            }
            if (unlocked) {
                MenuRow(stringResource(R.string.reader_remove_password), PmIcons.Unlock) {
                    choose(ReaderMenuAction.REMOVE_PASSWORD)
                }
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(text = label.uppercase(), style = IndustryTheme.type.labelLarge, color = DarkField.onField)
        },
        leadingIcon = { PmIcon(icon, tint = DarkField.interactive, size = 18.dp) },
        onClick = onClick,
    )
}

/** A one-line result over the page; it clears itself. */
@Composable
internal fun NoticeBar(notice: ReaderNotice, onShown: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(notice) {
        delay(2_500)
        onShown()
    }
    val text = when (notice) {
        ReaderNotice.SAVED -> stringResource(R.string.reader_saved)
        ReaderNotice.SAVE_FAILED -> stringResource(R.string.reader_save_failed)
        ReaderNotice.SHARE_FAILED -> stringResource(R.string.reader_share_failed)
    }
    Text(
        text = text,
        style = IndustryTheme.type.bodySmall,
        color = DarkField.onField,
        modifier = modifier
            .padding(horizontal = IndustryTheme.space.screen)
            .background(DarkField.panel)
            .blueprint(DarkField.line, corners = false)
            .padding(horizontal = IndustryTheme.space.s4, vertical = IndustryTheme.space.s3),
    )
}

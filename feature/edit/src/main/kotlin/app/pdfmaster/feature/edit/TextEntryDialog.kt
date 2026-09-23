package app.pdfmaster.feature.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.blueprint

/** Types the text that will be drawn where the page was tapped. */
@Composable
internal fun TextEntryDialog(
    target: TextTarget,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // Cursor at the end of what is already there, ready to be changed.
    var text by remember(initial) {
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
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
            SectionLabel(
                text = stringResource(
                    when (target) {
                        is TextTarget.New -> R.string.edit_text_title
                        is TextTarget.Added -> R.string.edit_text_edit_title
                        is TextTarget.Existing -> R.string.edit_text_replace_title
                    }
                ),
                color = colors.accent700,
            )
            Spacer(Modifier.height(space.s3))
            BlueprintTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = stringResource(R.string.edit_text_hint),
                onImeAction = { onConfirm(text.text) },
            )
            Spacer(Modifier.height(space.s6))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(stringResource(R.string.edit_cancel), onDismiss, color = colors.neutral700)
                Spacer(Modifier.width(space.s6))
                Box(Modifier.width(120.dp)) {
                    PrimaryButton(
                        text = stringResource(
                            when (target) {
                                is TextTarget.New -> R.string.edit_text_add
                                is TextTarget.Added -> R.string.edit_text_save
                                is TextTarget.Existing -> R.string.edit_text_replace
                            }
                        ),
                        onClick = { onConfirm(text.text) },
                        enabled = text.text.isNotBlank(),
                        height = 44.dp,
                    )
                }
            }
        }
    }
}

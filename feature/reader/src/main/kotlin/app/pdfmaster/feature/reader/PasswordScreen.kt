package app.pdfmaster.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton

/**
 * Shown in place of the pages when the document is password-protected. The
 * password goes to the unlock use case and nowhere else; it is not kept.
 */
@Composable
internal fun PasswordScreen(
    prompt: PasswordPrompt,
    documentName: String,
    onSubmit: (String) -> Unit,
    onBack: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    val submit = { if (password.isNotEmpty() && !prompt.checking) onSubmit(password) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkField.field)
            .statusBarsPadding()
            .imePadding()
            .padding(IndustryTheme.space.screen),
    ) {
        GhostButton(
            text = stringResource(R.string.reader_back),
            onClick = onBack,
            color = DarkField.interactive,
            leading = PmIcons.ArrowLeft,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.reader_password_title).uppercase(),
            style = IndustryTheme.type.screenTitle,
            color = DarkField.onField,
        )
        Spacer(Modifier.height(IndustryTheme.space.s2))
        Text(
            text = documentName.removeSuffix(".pdf"),
            style = IndustryTheme.type.bodySmall,
            color = DarkField.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(IndustryTheme.space.s6))
        BlueprintTextField(
            value = password,
            onValueChange = { password = it },
            placeholder = stringResource(R.string.reader_password_hint),
            password = true,
            showPasswordLabel = stringResource(R.string.reader_password_show),
            hidePasswordLabel = stringResource(R.string.reader_password_hide),
            onImeAction = submit,
        )
        Spacer(Modifier.height(IndustryTheme.space.s3))
        val message = when {
            prompt.unsupported -> stringResource(R.string.reader_password_unsupported)
            prompt.wrongPassword -> stringResource(R.string.reader_password_wrong)
            else -> stringResource(R.string.reader_password_note)
        }
        Text(
            text = message,
            style = IndustryTheme.type.bodySmall,
            color = if (prompt.wrongPassword || prompt.unsupported) DarkField.onField else DarkField.muted,
        )
        Spacer(Modifier.height(IndustryTheme.space.s6))
        Row(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            Box(modifier = Modifier.width(160.dp)) {
                PrimaryButton(
                    text = stringResource(if (prompt.checking) R.string.reader_password_checking else R.string.reader_unlock),
                    onClick = submit,
                    enabled = password.isNotEmpty() && !prompt.checking,
                    height = 44.dp,
                )
            }
        }
        Spacer(Modifier.weight(1.4f))
    }
}

package app.pdfmaster.feature.organise

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import app.pdfmaster.core.data.ProtectProblem
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel

/**
 * Protect PDF. A password typed twice — once is how a typo locks someone out
 * of their own file — and a plain warning that there is no recovery, because
 * there is none: that is what makes the protection real.
 */
@Composable
internal fun ProtectScreen(
    state: ProtectUiState,
    onPassword: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onProtect: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        ScreenHeader(
            title = stringResource(R.string.protect_title),
            subtitle = state.document?.name,
            leading = { GhostButton(text = stringResource(R.string.back), onClick = onBack) },
        )
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = space.screen),
        ) {
            Spacer(Modifier.height(space.s6))
            Blueprint(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(space.s6)) {
                    Text(stringResource(R.string.protect_intro_title), style = IndustryTheme.type.title, color = colors.text)
                    Spacer(Modifier.height(space.s2))
                    Text(stringResource(R.string.protect_intro_body), style = IndustryTheme.type.body, color = colors.accent700)
                }
            }
            Spacer(Modifier.height(space.s6))
            SectionLabel(stringResource(R.string.protect_password))
            Spacer(Modifier.height(space.s2))
            BlueprintTextField(
                value = state.password,
                onValueChange = onPassword,
                password = true,
                imeAction = ImeAction.Next,
                showPasswordLabel = stringResource(R.string.protect_show),
                hidePasswordLabel = stringResource(R.string.protect_hide),
            )
            Spacer(Modifier.height(space.s4))
            SectionLabel(stringResource(R.string.protect_confirm))
            Spacer(Modifier.height(space.s2))
            BlueprintTextField(
                value = state.confirm,
                onValueChange = onConfirm,
                password = true,
                imeAction = ImeAction.Done,
                onImeAction = onProtect,
                showPasswordLabel = stringResource(R.string.protect_show),
                hidePasswordLabel = stringResource(R.string.protect_hide),
            )
            Spacer(Modifier.height(space.s2))
            // Only say what is wrong once there is something to judge.
            val hint = when {
                state.problem == ProtectProblem.ALREADY_PROTECTED -> stringResource(R.string.protect_already)
                state.problem == ProtectProblem.UNREADABLE -> stringResource(R.string.protect_failed)
                state.password.isNotEmpty() && state.passwordProblem == PasswordProblem.TOO_SHORT ->
                    stringResource(R.string.protect_too_short, app.pdfmaster.core.data.ProtectPdfUseCase.MIN_PASSWORD)
                state.confirm.isNotEmpty() && state.passwordProblem == PasswordProblem.MISMATCH -> stringResource(R.string.protect_mismatch)
                else -> null
            }
            if (hint != null) Text(hint, style = IndustryTheme.type.caption, color = colors.accent700)
            Spacer(Modifier.height(space.s6))
            Text(stringResource(R.string.protect_warning), style = IndustryTheme.type.bodySmall, color = colors.neutral700)
            Spacer(Modifier.height(space.s6))
        }
        Hairline()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(space.screen)) {
            PrimaryButton(
                text = stringResource(if (state.busy) R.string.protect_working else R.string.protect_action),
                onClick = onProtect,
                enabled = state.canProtect,
            )
        }
    }
}

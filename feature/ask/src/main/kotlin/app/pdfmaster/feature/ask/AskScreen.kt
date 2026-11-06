package app.pdfmaster.feature.ask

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.BlueprintTextField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel

/** Ask the open document a question, by voice or by typing. */
@Composable
internal fun AskScreen(
    state: AskUiState,
    onBack: () -> Unit,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onSpeak: () -> Unit,
    onExample: (String) -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    val scroll = rememberScrollState()
    LaunchedEffect(state.turns.size, state.turns.lastOrNull()?.answer) { scroll.animateScrollTo(scroll.maxValue) }

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding().imePadding()) {
        ScreenHeader(
            title = stringResource(R.string.ask_title),
            subtitle = state.documentName,
            leading = { GhostButton(text = stringResource(R.string.ask_back), onClick = onBack) },
        )
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = space.screen)) {
            Spacer(Modifier.height(space.s4))
            Text(stringResource(R.string.ask_privacy), style = IndustryTheme.type.caption, color = colors.neutral700)
            Spacer(Modifier.height(space.s4))
            if (state.turns.isEmpty() && state.phase != AskPhase.LOADING) {
                Blueprint(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(space.s6)) {
                        Text(stringResource(R.string.ask_intro_title), style = IndustryTheme.type.title, color = colors.text)
                        Spacer(Modifier.height(space.s2))
                        Text(stringResource(R.string.ask_intro_body), style = IndustryTheme.type.body, color = colors.accent700)
                    }
                }
                if (state.ready) {
                    Spacer(Modifier.height(space.s6))
                    SectionLabel(stringResource(R.string.ask_examples))
                    Spacer(Modifier.height(space.s2))
                    Hairline()
                    listOf(
                        R.string.ask_example_security, R.string.ask_example_returns,
                        R.string.ask_example_exit, R.string.ask_example_risk,
                    ).forEach { id ->
                        val question = stringResource(id)
                        Text(
                            question,
                            style = IndustryTheme.type.row,
                            color = colors.accent700,
                            modifier = Modifier.fillMaxWidth().clickable { onExample(question) }.padding(vertical = space.s3),
                        )
                        Hairline()
                    }
                }
            }
            state.turns.forEach { turn ->
                SectionLabel(stringResource(R.string.ask_you))
                Spacer(Modifier.height(space.s1))
                Text(turn.question, style = IndustryTheme.type.body, color = colors.text)
                Spacer(Modifier.height(space.s4))
                if (turn.answer != null) {
                    Blueprint(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(space.s4)) {
                            SectionLabel(stringResource(R.string.ask_answer))
                            Spacer(Modifier.height(space.s2))
                            Text(turn.answer, style = IndustryTheme.type.body, color = colors.accent700)
                        }
                    }
                    Spacer(Modifier.height(space.s6))
                }
            }
            when (state.phase) {
                AskPhase.LOADING, AskPhase.THINKING -> Working(
                    stringResource(if (state.phase == AskPhase.LOADING) R.string.ask_loading else R.string.ask_thinking),
                )
                AskPhase.LISTENING -> Text(stringResource(R.string.ask_listening), style = IndustryTheme.type.body, color = colors.text)
                else -> Unit
            }
            state.problem?.let { problem ->
                Spacer(Modifier.height(space.s4))
                Text(problemText(problem, state.detail), style = IndustryTheme.type.bodySmall, color = colors.text)
            }
            Spacer(Modifier.height(space.s6))
        }
        Hairline()
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(space.screen),
            verticalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            val voiceEnabled = when (state.phase) {
                AskPhase.LISTENING, AskPhase.SPEAKING -> true
                else -> state.ready
            }
            PrimaryButton(
                text = stringResource(
                    when (state.phase) {
                        AskPhase.LISTENING -> R.string.ask_stop_and_ask
                        AskPhase.SPEAKING -> R.string.ask_stop_voice
                        else -> R.string.ask_speak
                    },
                ),
                onClick = onSpeak,
                enabled = voiceEnabled,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(space.s3)) {
                Box(Modifier.weight(1f)) {
                    BlueprintTextField(
                        value = state.draft,
                        onValueChange = onDraft,
                        placeholder = stringResource(R.string.ask_type_hint),
                        imeAction = ImeAction.Send,
                        onImeAction = onSend,
                    )
                }
                GhostButton(text = stringResource(R.string.ask_send), onClick = onSend, enabled = state.canAsk)
            }
        }
    }
}

@Composable
private fun Working(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3)) {
        BlueprintSpinner(size = 20.dp)
        Text(label, style = IndustryTheme.type.caption, color = IndustryTheme.colors.neutral700)
    }
}

@Composable
private fun problemText(problem: AskProblem, detail: String?): String = when (problem) {
    AskProblem.NO_KEY -> stringResource(R.string.ask_problem_no_key)
    AskProblem.NO_TEXT -> stringResource(R.string.ask_problem_no_text)
    AskProblem.UNREADABLE -> stringResource(R.string.ask_problem_unreadable)
    AskProblem.OFFLINE -> stringResource(R.string.ask_problem_offline)
    AskProblem.KEY_REJECTED -> stringResource(R.string.ask_problem_key)
    AskProblem.BUSY -> stringResource(R.string.ask_problem_busy)
    AskProblem.NOT_HEARD -> stringResource(R.string.ask_problem_not_heard)
    AskProblem.MIC_DENIED -> stringResource(R.string.ask_mic_denied)
    AskProblem.FAILED -> stringResource(R.string.ask_problem_failed, detail.orEmpty())
}

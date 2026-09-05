package app.pdfmaster.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.BlueprintSpinner
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.blueprint

/**
 * The circular ask button, sitting above the reader's bottom bar.
 *
 * Round on request. Everything else in this app is square by rule — see the
 * design notes — so this and the camera shutter are the exceptions rather than
 * a drift in the system.
 */
@Composable
internal fun AskButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(56.dp)
            .background(DarkField.interactive, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        PmIcon(
            PmIcons.MessageSquare,
            contentDescription = stringResource(R.string.ask_open),
            tint = DarkField.field,
        )
    }
}

/**
 * The panel itself: what has been asked, what the document answered, and one
 * field to ask again.
 *
 * The scope line is permanent and deliberate. A reader should never have to
 * discover by trial that this only knows the open document — it says so before
 * the first question, and every refusal repeats it.
 */
@Composable
internal fun AskPanel(
    state: AskUiState,
    onAsk: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(state.turns.size) {
        if (state.turns.isNotEmpty()) listState.animateScrollToItem(state.turns.lastIndex)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkField.fieldDeep.copy(alpha = 0.97f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Swallow taps that land on the panel but miss a control —
                // without this they reach the scrim behind and close the panel
                // just as someone reaches for the text field.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .statusBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = IndustryTheme.space.screen,
                        vertical = IndustryTheme.space.s3,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ask_title).uppercase(),
                    style = IndustryTheme.type.screenTitle,
                    color = DarkField.onField,
                    modifier = Modifier.weight(1f),
                )
                GhostButton(
                    text = stringResource(R.string.reader_close),
                    onClick = onDismiss,
                    color = DarkField.interactive,
                )
            }

            AskStatus(state)

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = IndustryTheme.space.screen,
                    vertical = IndustryTheme.space.s3,
                ),
                verticalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
            ) {
                if (state.turns.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.ask_empty),
                            style = IndustryTheme.type.body,
                            color = DarkField.interactive,
                        )
                    }
                }
                items(state.turns) { turn -> TurnRow(turn) }
            }

            AskInput(
                draft = draft,
                enabled = state.ready,
                onDraftChange = { draft = it },
                onSend = {
                    if (draft.isNotBlank()) {
                        onAsk(draft)
                        draft = ""
                    }
                },
            )
        }
    }
}

@Composable
private fun AskStatus(state: AskUiState) {
    val message = when {
        state.thinking -> stringResource(R.string.ask_thinking)
        state.analyzing && state.totalPages > 0 ->
            stringResource(R.string.ask_reading, state.analyzedPages, state.totalPages)
        state.analyzing -> stringResource(R.string.ask_reading_start)
        state.truncated -> stringResource(R.string.ask_truncated, state.analyzedPages)
        else -> stringResource(R.string.ask_scope)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = IndustryTheme.space.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.analyzing || state.thinking) {
            BlueprintSpinner(
                size = 14.dp,
                trackColor = DarkField.line,
                indicatorColor = DarkField.interactive,
            )
            Spacer(Modifier.width(IndustryTheme.space.s2))
        }
        Text(
            text = message,
            style = IndustryTheme.type.caption,
            color = DarkField.interactive,
        )
    }
}

@Composable
private fun TurnRow(turn: Turn) {
    when (turn) {
        is Turn.Question -> Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = turn.text,
                style = IndustryTheme.type.body,
                color = DarkField.onField,
                modifier = Modifier
                    .align(Alignment.End)
                    .blueprint(DarkField.interactive, corners = false)
                    .padding(IndustryTheme.space.s3),
            )
        }

        is Turn.Reply -> Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = turn.text,
                style = IndustryTheme.type.body,
                color = if (turn.refused) DarkField.interactive else DarkField.onField,
            )
            turn.citations.forEach { citation ->
                Spacer(Modifier.height(IndustryTheme.space.s2))
                Text(
                    text = stringResource(R.string.ask_page_citation, citation.pageIndex + 1)
                        .uppercase(),
                    style = IndustryTheme.type.label,
                    color = DarkField.interactive,
                )
            }
        }
    }
}

@Composable
private fun AskInput(
    draft: String,
    enabled: Boolean,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(IndustryTheme.space.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .blueprint(DarkField.line, corners = false)
                .padding(IndustryTheme.space.s3),
        ) {
            if (draft.isEmpty()) {
                Text(
                    text = stringResource(R.string.ask_hint),
                    style = IndustryTheme.type.body,
                    color = DarkField.interactive.copy(alpha = 0.6f),
                )
            }
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = enabled,
                singleLine = false,
                maxLines = 4,
                textStyle = IndustryTheme.type.body.copy(color = DarkField.onField),
                cursorBrush = SolidColor(DarkField.interactive),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onSend = { onSend() },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.width(IndustryTheme.space.s3))

        Box(
            modifier = Modifier
                .size(IndustryTheme.space.touch)
                .clickable(enabled = enabled && draft.isNotBlank(), onClick = onSend),
            contentAlignment = Alignment.Center,
        ) {
            PmIcon(
                PmIcons.ArrowRight,
                contentDescription = stringResource(R.string.ask_send),
                tint = if (enabled && draft.isNotBlank()) {
                    DarkField.interactive
                } else {
                    DarkField.interactive.copy(alpha = 0.35f)
                },
            )
        }
    }
}

package app.pdfmaster.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 11sp uppercase section label, wide tracking. */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = IndustryTheme.colors.neutral700,
) {
    Text(
        text = text.uppercase(),
        style = IndustryTheme.type.label,
        color = color,
        modifier = modifier,
    )
}

/** The hairline rule that separates every row in this system. */
@Composable
fun Hairline(
    modifier: Modifier = Modifier,
    color: Color = IndustryTheme.colors.divider,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

/**
 * The screen header: a leading action, a title, an optional trailing slot, and
 * the hairline underneath.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    background: Color = IndustryTheme.colors.bg,
    titleColor: Color = IndustryTheme.colors.text,
    subtitleColor: Color = IndustryTheme.colors.neutral700,
    dividerColor: Color = IndustryTheme.colors.divider,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Column(modifier = modifier.background(background)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = IndustryTheme.space.screen, vertical = IndustryTheme.space.s2),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
        ) {
            leading?.invoke()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title.uppercase(),
                    style = IndustryTheme.type.screenTitle,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = IndustryTheme.type.caption,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        Hairline(color = dividerColor)
    }
}

/** The 6dp filled square used beside the OFFLINE status word. */
@Composable
fun StatusSquare(
    modifier: Modifier = Modifier,
    color: Color = IndustryTheme.colors.accent,
    size: Dp = 6.dp,
) {
    Box(modifier = modifier.size(size).background(color))
}

/** Segmented control — square, hairline, the selected option filled accent. */
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
) {
    val colors = IndustryTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .blueprint(colors.divider, corners = false),
    ) {
        options.forEachIndexed { index, option ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(colors.divider),
                )
            }
            val isSelected = option == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (isSelected) colors.accent else Color.Transparent)
                    .clickable { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(option),
                    style = IndustryTheme.type.labelLarge,
                    color = if (isSelected) colors.bg else colors.text,
                )
            }
        }
    }
}

/**
 * Single-line text field on the blueprint surface.
 *
 * Takes a [TextFieldValue] so the caller can say where the cursor starts. A
 * field opened with words already in it wants the cursor at the end: that is
 * where anyone edits from, and a cursor parked at position zero makes the
 * backspace key do nothing at all.
 */
@Composable
fun BlueprintTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    textStyle: TextStyle = IndustryTheme.type.body,
    leading: @Composable (() -> Unit)? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    height: Dp = 44.dp,
    /**
     * Masks what is typed and asks for a password keyboard, which also keeps it
     * out of suggestions. The field then carries its own show/hide eye: a
     * password typed blind on a phone keyboard is the reason most of them are
     * mistyped, and only this viewer can see the screen.
     */
    password: Boolean = false,
    /** Labels for the eye, so the module holding the strings supplies them. */
    showPasswordLabel: String = "",
    hidePasswordLabel: String = "",
    /** Asks for the number pad. For page numbers, quantities and the like. */
    numeric: Boolean = false,
) {
    val colors = IndustryTheme.colors
    // Revealing lasts as long as the field is on screen and never leaves it.
    var revealed by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(colors.surface)
            .blueprint(colors.divider, corners = false)
            .padding(horizontal = IndustryTheme.space.s3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s2),
    ) {
        leading?.invoke()
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.text.isEmpty() && placeholder.isNotEmpty()) {
                Text(text = placeholder, style = textStyle, color = colors.ink(0.45f))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = textStyle.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(
                    imeAction = imeAction,
                    keyboardType = when {
                        password -> KeyboardType.Password
                        numeric -> KeyboardType.Number
                        else -> KeyboardType.Unspecified
                    },
                    autoCorrectEnabled = !password,
                ),
                visualTransformation = if (password && !revealed) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = { onImeAction() },
                    onSearch = { onImeAction() },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (password) {
            Box(
                modifier = Modifier
                    .size(IndustryTheme.space.touch)
                    .clickable(role = Role.Checkbox) { revealed = !revealed },
                contentAlignment = Alignment.Center,
            ) {
                PmIcon(
                    icon = if (revealed) PmIcons.EyeOff else PmIcons.Eye,
                    contentDescription = if (revealed) hidePasswordLabel else showPasswordLabel,
                    tint = colors.accent700,
                    size = 20.dp,
                )
            }
        }
    }
}

/** The same field for callers that only care about the text. */
@Composable
fun BlueprintTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    textStyle: TextStyle = IndustryTheme.type.body,
    leading: @Composable (() -> Unit)? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    height: Dp = 44.dp,
    password: Boolean = false,
    showPasswordLabel: String = "",
    hidePasswordLabel: String = "",
    numeric: Boolean = false,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = field.copy(text = value, selection = TextRange(value.length))

    BlueprintTextField(
        value = field,
        onValueChange = {
            field = it
            onValueChange(it.text)
        },
        modifier = modifier,
        placeholder = placeholder,
        textStyle = textStyle,
        leading = leading,
        imeAction = imeAction,
        onImeAction = onImeAction,
        height = height,
        password = password,
        showPasswordLabel = showPasswordLabel,
        hidePasswordLabel = hidePasswordLabel,
        numeric = numeric,
    )
}

/** A tappable row with a title, sub-line and hairline underneath. */
@Composable
fun BlueprintRow(
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = IndustryTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(vertical = IndustryTheme.space.s3),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
        ) {
            leading?.invoke()
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = IndustryTheme.type.row,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = IndustryTheme.type.caption,
                        color = colors.neutral700,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            trailing?.invoke()
        }
        Hairline()
    }
}

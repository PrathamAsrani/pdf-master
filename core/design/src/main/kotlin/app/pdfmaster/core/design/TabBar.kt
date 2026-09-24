package app.pdfmaster.core.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * One destination in the tab bar.
 *
 * The label is always shown. An icon alone saves a line of type and costs the
 * person a guess at what it means, which is the mistake this bar was added to
 * correct: settings lived behind an unlabelled glyph and nobody found it.
 */
class Tab(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onSelect: () -> Unit,
)

/**
 * The app's three top-level destinations, always in reach.
 *
 * Square like everything else in this system, separated from the content by a
 * hairline rather than by a shadow — nothing in Industry floats. The selected
 * tab is marked twice over, by colour and by a rule above it, so it reads
 * without relying on colour alone.
 */
@Composable
fun TabBar(tabs: List<Tab>) {
    val colors = IndustryTheme.colors
    Column(modifier = Modifier.fillMaxWidth().background(colors.bg)) {
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            for (tab in tabs) {
                TabItem(tab = tab, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TabItem(tab: Tab, modifier: Modifier) {
    val colors = IndustryTheme.colors
    // Colour and mark cross-fade rather than snap: switching tabs is the most
    // frequent thing anyone does here, and a hard swap reads as a flicker.
    val tint by animateColorAsState(
        targetValue = if (tab.selected) colors.accent else colors.neutral600,
        animationSpec = tween(durationMillis = 180),
        label = "tabTint",
    )
    val markAlpha by animateFloatAsState(
        targetValue = if (tab.selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "tabMark",
    )

    Box(modifier = modifier) {
        // The rule that marks the selected tab, drawn over the hairline above.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .alpha(markAlpha)
                .background(colors.accent)
                .align(Alignment.TopCenter),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = tab.selected,
                    onClick = tab.onSelect,
                    role = Role.Tab,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                )
                .padding(vertical = IndustryTheme.space.s3),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PmIcon(tab.icon, tint = tint, size = 22.dp, contentDescription = null)
            Spacer(Modifier.height(5.dp))
            Text(
                text = tab.label.uppercase(),
                style = IndustryTheme.type.label,
                color = tint,
            )
        }
    }
}

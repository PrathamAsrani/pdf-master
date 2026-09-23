package app.pdfmaster.feature.edit

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel

/** Why the sheet came up: the person tried to keep the result, one way or another. */
internal enum class PaywallReason { SAVE, SCREENSHOT }

/**
 * The one place money is mentioned.
 *
 * It says what the result costs and what paying gets, and it comes up only
 * after the work is done and visible — nobody is asked to pay for something
 * they have not already seen working.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaywallSheet(
    reason: PaywallReason,
    price: String,
    purchasing: Boolean,
    onPay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        shape = RectangleShape,
        containerColor = colors.bg,
        contentColor = colors.text,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(top = space.s6, bottom = space.s6),
        ) {
            SectionLabel(
                text = stringResource(
                    if (reason == PaywallReason.SCREENSHOT) R.string.paywall_title_screenshot
                    else R.string.paywall_title_save
                ),
                color = colors.accent700,
            )
            Spacer(Modifier.height(space.s3))
            Text(
                text = stringResource(R.string.paywall_price, price),
                style = IndustryTheme.type.title,
                color = colors.text,
            )
            Spacer(Modifier.height(space.s2))
            Text(
                text = stringResource(R.string.paywall_body),
                style = IndustryTheme.type.bodySmall,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s4))
            Hairline()
            Spacer(Modifier.height(space.s4))
            Text(
                text = stringResource(R.string.paywall_free_note),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s6))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(stringResource(R.string.paywall_not_now), onDismiss, color = colors.neutral700)
                Spacer(Modifier.width(space.s6))
                Box(Modifier.width(150.dp)) {
                    PrimaryButton(
                        text = stringResource(if (purchasing) R.string.paywall_paying else R.string.paywall_pay),
                        onClick = onPay,
                        enabled = !purchasing,
                        height = 44.dp,
                    )
                }
            }
        }
    }
}

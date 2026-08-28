package app.pdfmaster.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import app.pdfmaster.core.design.DarkField
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PdfMasterLockup
import app.pdfmaster.core.design.PrimaryButton

/**
 * 01 First run. Says what the app will and will not do, then gets out of the
 * way — one screen, one button, shown once.
 */
@Composable
internal fun FirstRunScreen(onStart: () -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg),
    ) {
        // The navy field carries the mark and the headline.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkField.field)
                .statusBarsPadding()
                .padding(horizontal = space.screen, vertical = space.s8),
        ) {
            // The loose fan, not the tile: an ink-blue tile would disappear
            // into the navy field behind it.
            PdfMasterLockup(
                markSize = 48.dp,
                tiled = false,
                textColor = DarkField.onField,
            )
            Spacer(Modifier.height(34.dp))
            Text(
                text = stringResource(R.string.first_run_headline),
                style = IndustryTheme.type.display,
                color = DarkField.onField,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.first_run_sub),
                style = IndustryTheme.type.body.copy(fontSize = 15.sp),
                color = DarkField.muted,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = space.screen),
            verticalArrangement = Arrangement.Center,
        ) {
            PromiseRow(
                index = "01",
                title = stringResource(R.string.first_run_promise_1_title),
                body = stringResource(R.string.first_run_promise_1_body),
            )
            Hairline()
            PromiseRow(
                index = "02",
                title = stringResource(R.string.first_run_promise_2_title),
                body = stringResource(R.string.first_run_promise_2_body),
            )
            Hairline()
            PromiseRow(
                index = "03",
                title = stringResource(R.string.first_run_promise_3_title),
                body = stringResource(R.string.first_run_promise_3_body),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s6),
        ) {
            PrimaryButton(
                text = stringResource(R.string.first_run_start),
                onClick = onStart,
            )
            Spacer(Modifier.height(space.s3))
            Text(
                text = stringResource(R.string.first_run_permission_note),
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PromiseRow(index: String, title: String, body: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = IndustryTheme.space.s4),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = index,
            style = IndustryTheme.type.labelLarge,
            color = IndustryTheme.colors.accent700,
        )
        Spacer(Modifier.width(IndustryTheme.space.s4))
        Column {
            Text(
                text = title.uppercase(),
                style = IndustryTheme.type.labelLarge,
                color = IndustryTheme.colors.text,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = body,
                style = IndustryTheme.type.bodySmall,
                color = IndustryTheme.colors.neutral700,
            )
        }
    }
}

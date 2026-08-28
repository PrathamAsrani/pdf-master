package app.pdfmaster.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.PageSize
import app.pdfmaster.core.model.Quality
import app.pdfmaster.core.model.ThemeMode

/** 20 Settings. Local preferences only — there is nothing here that leaves the phone. */
@Composable
internal fun SettingsScreen(
    settings: AppSettings,
    versionName: String,
    onPageSize: (PageSize) -> Unit,
    onQuality: (Quality) -> Unit,
    onTheme: (ThemeMode) -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = stringResource(R.string.settings_title),
            leading = {
                GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
            },
        )

        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = space.screen, vertical = space.s6),
        ) {
            SectionLabel(text = stringResource(R.string.settings_page_size))
            Spacer(Modifier.height(space.s3))
            SegmentedControl(
                options = PageSize.entries.toList(),
                selected = settings.defaultPageSize,
                onSelect = onPageSize,
                label = { it.label },
            )

            Spacer(Modifier.height(space.s8))
            SectionLabel(text = stringResource(R.string.settings_quality))
            Spacer(Modifier.height(space.s3))
            SegmentedControl(
                options = Quality.entries.toList(),
                selected = settings.defaultQuality,
                onSelect = onQuality,
                label = { it.label },
            )

            Spacer(Modifier.height(space.s8))
            SectionLabel(text = stringResource(R.string.settings_theme))
            Spacer(Modifier.height(space.s3))
            SegmentedControl(
                options = ThemeMode.entries.toList(),
                selected = settings.themeMode,
                onSelect = onTheme,
                label = { it.label },
            )

            Spacer(Modifier.height(space.s8))
            SectionLabel(text = stringResource(R.string.settings_storage))
            Spacer(Modifier.height(space.s2))
            Text(
                text = stringResource(R.string.settings_storage_value),
                style = IndustryTheme.type.bodySmall,
                color = colors.neutral700,
            )

            Spacer(Modifier.height(space.s8))
            Hairline()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAbout)
                    .padding(vertical = space.s4),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(space.s4),
            ) {
                PmIcon(PmIcons.Info, tint = colors.accent700, size = 18.dp)
                Text(
                    text = stringResource(R.string.settings_about).uppercase(),
                    style = IndustryTheme.type.labelLarge,
                    color = colors.text,
                )
                Spacer(Modifier.weight(1f))
                PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
            }
            Hairline()
            Spacer(Modifier.height(space.s4))
            Text(
                text = stringResource(R.string.about_version, versionName),
                style = IndustryTheme.type.caption,
                color = colors.neutral600,
            )
        }
    }
}

/** 21 About & privacy. The promises in plain words, no legal wall, no links. */
@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = stringResource(R.string.about_title),
            leading = {
                GhostButton(text = stringResource(R.string.back), onClick = onBack, leading = PmIcons.ArrowLeft)
            },
        )
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = space.screen, vertical = space.s6),
        ) {
            Text(
                text = stringResource(R.string.about_lead),
                style = IndustryTheme.type.body,
                color = colors.text,
            )
            Spacer(Modifier.height(space.s6))
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_1_title),
                stringResource(R.string.about_point_1_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_2_title),
                stringResource(R.string.about_point_2_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_3_title),
                stringResource(R.string.about_point_3_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_4_title),
                stringResource(R.string.about_point_4_body),
            )
            Hairline()
        }
    }
}

@Composable
private fun AboutPoint(title: String, body: String) {
    Column(modifier = Modifier.padding(vertical = IndustryTheme.space.s4)) {
        Text(
            text = title.uppercase(),
            style = IndustryTheme.type.labelLarge,
            color = IndustryTheme.colors.accent700,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = body,
            style = IndustryTheme.type.bodySmall,
            color = IndustryTheme.colors.neutral700,
        )
    }
}

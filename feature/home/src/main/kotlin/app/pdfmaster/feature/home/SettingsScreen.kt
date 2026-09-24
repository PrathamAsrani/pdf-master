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
    onBack: (() -> Unit)? = null,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding(),
    ) {
        // As a tab there is nowhere to go back to, so no back button is drawn.
        ScreenHeader(
            title = stringResource(R.string.settings_title),
            leading = onBack?.let { back ->
                {
                    GhostButton(
                        text = stringResource(R.string.back),
                        onClick = back,
                        leading = PmIcons.ArrowLeft,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = space.screen, vertical = space.s6),
        ) {
            // Appearance first: it is what most people open this screen for,
            // and it is the one setting whose effect is visible immediately.
            Setting(
                label = stringResource(R.string.settings_theme),
                help = stringResource(R.string.settings_theme_help),
            ) {
                SegmentedControl(
                    options = ThemeMode.entries.toList(),
                    selected = settings.themeMode,
                    onSelect = onTheme,
                    label = { it.label },
                )
            }

            Spacer(Modifier.height(space.s8))
            Setting(
                label = stringResource(R.string.settings_page_size),
                help = stringResource(R.string.settings_page_size_help),
            ) {
                SegmentedControl(
                    options = PageSize.entries.toList(),
                    selected = settings.defaultPageSize,
                    onSelect = onPageSize,
                    label = { it.label },
                )
            }

            Spacer(Modifier.height(space.s8))
            Setting(
                label = stringResource(R.string.settings_quality),
                help = stringResource(R.string.settings_quality_help),
            ) {
                SegmentedControl(
                    options = Quality.entries.toList(),
                    selected = settings.defaultQuality,
                    onSelect = onQuality,
                    label = { it.label },
                )
            }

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
/**
 * A setting: its name, one line saying what it does, then the control.
 *
 * The help line is the point. A bare label and three buttons make someone
 * choose between words whose consequence they have to guess at, and "Balanced"
 * means nothing to anyone who has not read the code.
 */
@Composable
private fun Setting(
    label: String,
    help: String,
    control: @Composable () -> Unit,
) {
    val space = IndustryTheme.space
    SectionLabel(text = label)
    Spacer(Modifier.height(space.s1))
    Text(
        text = help,
        style = IndustryTheme.type.bodySmall,
        color = IndustryTheme.colors.neutral700,
    )
    Spacer(Modifier.height(space.s3))
    control()
}

@Composable
internal fun AboutScreen(editPrice: String?, onBack: () -> Unit) {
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
                // The store's own figure when it has answered, already in this
                // reader's currency. Quoting a converted rupee figure ourselves
                // would go stale and would not match what Play actually charges.
                editPrice?.let { stringResource(R.string.about_point_3_body, it) }
                    ?: stringResource(R.string.about_point_3_body_unknown),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_4_title),
                stringResource(R.string.about_point_4_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_5_title),
                stringResource(R.string.about_point_5_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_6_title),
                stringResource(R.string.about_point_6_body),
            )
            Hairline()
            AboutPoint(
                stringResource(R.string.about_point_7_title),
                stringResource(R.string.about_point_7_body),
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

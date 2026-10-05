package app.pdfmaster.feature.images

import android.graphics.Bitmap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.pdfmaster.core.design.Blueprint
import app.pdfmaster.core.design.BlueprintProgress
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.Hairline
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.ScreenHeader
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.SegmentedControl
import app.pdfmaster.core.design.blueprint
import app.pdfmaster.core.design.stripes

/**
 * The frame both image tools share with the converter: header, a scrolling
 * body, and a footer that holds the one committing action. A screen lays out
 * its stages inside this and never re-implements the chrome.
 */
@Composable
internal fun ToolFrame(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    footer: @Composable () -> Unit,
    body: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IndustryTheme.colors.bg)
            .statusBarsPadding(),
    ) {
        ScreenHeader(
            title = title,
            subtitle = subtitle,
            leading = { GhostButton(text = stringResource(R.string.back), onClick = onBack) },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = IndustryTheme.space.screen),
        ) {
            Spacer(Modifier.height(IndustryTheme.space.s6))
            body()
            Spacer(Modifier.height(IndustryTheme.space.s6))
        }
        Hairline()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(IndustryTheme.space.screen),
            verticalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3),
        ) {
            footer()
        }
    }
}

/** A titled blueprint card: what the tool does, or what just happened. */
@Composable
internal fun InfoCard(title: String, body: String?, extra: (@Composable () -> Unit)? = null) {
    Blueprint(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(IndustryTheme.space.s6)) {
            Text(text = title, style = IndustryTheme.type.title, color = IndustryTheme.colors.text)
            if (body != null) {
                Spacer(Modifier.height(IndustryTheme.space.s2))
                Text(text = body, style = IndustryTheme.type.body, color = IndustryTheme.colors.accent700)
            }
            extra?.invoke()
        }
    }
}

/** One setting: a label, a segmented control, and a line saying what the choice does. */
@Composable
internal fun <T> OptionGroup(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    optionLabel: @Composable (T) -> String,
    help: String? = null,
) {
    val labels = options.associateWith { optionLabel(it) }
    SectionLabel(text = label)
    Spacer(Modifier.height(IndustryTheme.space.s2))
    SegmentedControl(options = options, selected = selected, onSelect = onSelect, label = { labels[it].orEmpty() })
    if (help != null) {
        Spacer(Modifier.height(IndustryTheme.space.s2))
        Text(text = help, style = IndustryTheme.type.caption, color = IndustryTheme.colors.neutral700)
    }
    Spacer(Modifier.height(IndustryTheme.space.s6))
}

/**
 * Something the user should read before going on — a file that was turned
 * away, a format that will be left out. A hairline box, not a colour: this
 * system has no alarm hue, and a notice does not need one to be read.
 */
@Composable
internal fun Notice(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .blueprint(IndustryTheme.colors.accent700, corners = false)
            .padding(IndustryTheme.space.s4),
    ) {
        Text(text = text, style = IndustryTheme.type.bodySmall, color = IndustryTheme.colors.text)
    }
}

/** The progress ring and a count, while pages are being written. */
@Composable
internal fun WorkingBody(title: String, completed: Int, total: Int, progress: Float) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = IndustryTheme.space.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BlueprintProgress(progress = progress)
        Spacer(Modifier.height(IndustryTheme.space.s6))
        Text(text = title, style = IndustryTheme.type.title, color = IndustryTheme.colors.text, textAlign = TextAlign.Center)
        if (total > 0) {
            Spacer(Modifier.height(IndustryTheme.space.s2))
            Text(
                text = stringResource(R.string.working_progress, completed, total),
                style = IndustryTheme.type.caption,
                color = IndustryTheme.colors.neutral700,
            )
        }
    }
}

/**
 * A picture loaded off the main thread, faded in when it lands. Until then —
 * or if it never does — the striped blueprint placeholder holds its place.
 */
@Composable
internal fun Thumbnail(
    key: Any,
    load: suspend () -> Bitmap?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var bitmap by remember(key) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(key) { bitmap = load() }
    Box(
        modifier = modifier
            .stripes(IndustryTheme.colors.accent200)
            .blueprint(IndustryTheme.colors.divider, corners = false),
    ) {
        AnimatedVisibility(visible = bitmap != null, enter = fadeIn(tween(180))) {
            bitmap?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** Buttons that share a row equally. */
@Composable
internal fun ButtonRow(vararg buttons: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s3)) {
        buttons.forEach { Box(Modifier.weight(1f)) { it() } }
    }
}

/** "4.2 MB", "380 KB" — for the result line. */
internal fun readableSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

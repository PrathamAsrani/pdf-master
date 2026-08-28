package app.pdfmaster.feature.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.pdfmaster.core.design.GhostButton
import app.pdfmaster.core.design.IndustryTheme
import app.pdfmaster.core.design.PmIcon
import app.pdfmaster.core.design.PmIcons
import app.pdfmaster.core.design.PrimaryButton
import app.pdfmaster.core.design.SectionLabel
import app.pdfmaster.core.design.blueprint

/**
 * 10 Add images. Two routes in, both local: the camera on this screen, or the
 * system photo picker. There is no third option and no cloud tab.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddImagesSheet(
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = colors.bg,
        contentColor = colors.text,
        dragHandle = {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(3.dp)
                        .background(colors.ink(0.28f)),
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = space.screen)
                .padding(bottom = space.s8),
            verticalArrangement = Arrangement.spacedBy(space.s3),
        ) {
            Text(
                text = stringResource(R.string.add_title).uppercase(),
                style = IndustryTheme.type.title,
                color = colors.text,
            )
            Spacer(Modifier.height(space.s1))
            AddRoute(
                icon = PmIcons.Camera,
                title = stringResource(R.string.add_camera),
                subtitle = stringResource(R.string.add_camera_sub),
                solid = true,
                onClick = onCamera,
            )
            AddRoute(
                icon = PmIcons.Image,
                title = stringResource(R.string.add_gallery),
                subtitle = stringResource(R.string.add_gallery_sub),
                solid = false,
                onClick = onGallery,
            )
        }
    }
}

@Composable
private fun AddRoute(
    icon: ImageVector,
    title: String,
    subtitle: String,
    solid: Boolean,
    onClick: () -> Unit,
) {
    val colors = IndustryTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .blueprint(colors.divider, corners = false)
            .clickable(onClick = onClick)
            .padding(IndustryTheme.space.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IndustryTheme.space.s4),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .then(
                    if (solid) {
                        Modifier.background(colors.accent)
                    } else {
                        Modifier.blueprint(colors.ink(0.45f), corners = false)
                    }
                ),
            contentAlignment = Alignment.Center,
        ) {
            PmIcon(icon, tint = if (solid) colors.bg else colors.accent700, size = 20.dp)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.uppercase(),
                style = IndustryTheme.type.labelLarge,
                color = colors.text,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = IndustryTheme.type.caption,
                color = colors.neutral700,
            )
        }
        PmIcon(PmIcons.ChevronRight, tint = colors.accent700, size = 18.dp)
    }
}

/**
 * 11 Camera permission. Shown before the system prompt so the reason is on
 * screen in our own words; a refusal is not a dead end — the gallery route stays.
 */
@Composable
internal fun CameraPermissionDialog(
    denied: Boolean,
    onAllow: () -> Unit,
    onUseGallery: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = IndustryTheme.colors
    val space = IndustryTheme.space
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.bg)
                .blueprint(colors.divider, cornerColor = colors.ink(0.55f))
                .padding(space.s6),
        ) {
            SectionLabel(text = stringResource(R.string.permission_title), color = colors.accent700)
            Spacer(Modifier.height(space.s3))
            Text(
                text = if (denied) {
                    stringResource(R.string.permission_denied)
                } else {
                    stringResource(R.string.permission_body)
                },
                style = IndustryTheme.type.bodySmall,
                color = colors.neutral700,
            )
            Spacer(Modifier.height(space.s6))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GhostButton(
                    text = stringResource(R.string.permission_use_gallery),
                    onClick = onUseGallery,
                    color = colors.neutral700,
                )
                Spacer(Modifier.weight(1f))
                if (!denied) {
                    Box(modifier = Modifier.width(110.dp)) {
                        PrimaryButton(
                            text = stringResource(R.string.permission_allow),
                            onClick = onAllow,
                            height = 44.dp,
                        )
                    }
                }
            }
        }
    }
}

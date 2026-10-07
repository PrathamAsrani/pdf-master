package app.pdfmaster.core.design

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lucide-shaped line icons at stroke-width 1.5, drawn as vectors so they stay
 * crisp at any size and cost nothing at runtime. Only the icons the app uses
 * live here — add one when a screen needs it, not before.
 */
object PmIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(block).build()

    private fun ImageVector.Builder.stroke(block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    val ArrowLeft: ImageVector by lazy {
        icon("ArrowLeft") {
            stroke { moveTo(19f, 12f); lineTo(5f, 12f) }
            stroke { moveTo(12f, 19f); lineTo(5f, 12f); lineTo(12f, 5f) }
        }
    }

    val ChevronLeft: ImageVector by lazy {
        icon("ChevronLeft") { stroke { moveTo(15f, 18f); lineTo(9f, 12f); lineTo(15f, 6f) } }
    }

    val ChevronRight: ImageVector by lazy {
        icon("ChevronRight") { stroke { moveTo(9f, 18f); lineTo(15f, 12f); lineTo(9f, 6f) } }
    }

    val X: ImageVector by lazy {
        icon("X") {
            stroke { moveTo(18f, 6f); lineTo(6f, 18f) }
            stroke { moveTo(6f, 6f); lineTo(18f, 18f) }
        }
    }

    val Plus: ImageVector by lazy {
        icon("Plus") {
            stroke { moveTo(12f, 5f); lineTo(12f, 19f) }
            stroke { moveTo(5f, 12f); lineTo(19f, 12f) }
        }
    }

    val Minus: ImageVector by lazy {
        icon("Minus") { stroke { moveTo(5f, 12f); lineTo(19f, 12f) } }
    }

    val Check: ImageVector by lazy {
        icon("Check") { stroke { moveTo(20f, 6f); lineTo(9f, 17f); lineTo(4f, 12f) } }
    }

    val Camera: ImageVector by lazy {
        icon("Camera") {
            stroke {
                moveTo(3f, 20f); lineTo(3f, 7f); lineTo(8f, 7f); lineTo(9.5f, 4f)
                lineTo(14.5f, 4f); lineTo(16f, 7f); lineTo(21f, 7f); lineTo(21f, 20f); close()
            }
            stroke {
                moveTo(15.5f, 13f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, -7f, 0f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, 7f, 0f)
                close()
            }
        }
    }

    val Image: ImageVector by lazy {
        icon("Image") {
            stroke { moveTo(3f, 3f); lineTo(21f, 3f); lineTo(21f, 21f); lineTo(3f, 21f); close() }
            stroke {
                moveTo(10f, 9f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, -3f, 0f)
                arcToRelative(1.5f, 1.5f, 0f, true, true, 3f, 0f)
                close()
            }
            stroke { moveTo(3f, 18f); lineTo(9f, 12f); lineTo(15f, 18f); lineTo(18f, 15f); lineTo(21f, 18f) }
        }
    }

    val RotateCw: ImageVector by lazy {
        icon("RotateCw") {
            stroke {
                moveTo(20.5f, 12f)
                arcToRelative(8.5f, 8.5f, 0f, true, true, -2.5f, -6f)
            }
            stroke { moveTo(21f, 3f); lineTo(21f, 9f); lineTo(15f, 9f) }
        }
    }

    /** A step back: the hooked arrow every editor uses for Undo. */
    val Undo: ImageVector by lazy {
        icon("Undo") {
            stroke { moveTo(9f, 14f); lineTo(4f, 9f); lineTo(9f, 4f) }
            stroke {
                moveTo(4f, 9f); lineTo(15f, 9f)
                arcToRelative(5f, 5f, 0f, false, true, 0f, 10f)
                lineTo(11f, 19f)
            }
        }
    }

    /** Two overlapping sheets: duplicate. */
    val Copy: ImageVector by lazy {
        icon("Copy") {
            stroke { moveTo(9f, 9f); lineTo(20f, 9f); lineTo(20f, 20f); lineTo(9f, 20f); close() }
            stroke { moveTo(5f, 15f); lineTo(4f, 15f); lineTo(4f, 4f); lineTo(15f, 4f); lineTo(15f, 5f) }
        }
    }

    val Crop: ImageVector by lazy {
        icon("Crop") {
            stroke { moveTo(6f, 2f); lineTo(6f, 18f); lineTo(22f, 18f) }
            stroke { moveTo(2f, 6f); lineTo(18f, 6f); lineTo(18f, 22f) }
        }
    }

    val Share: ImageVector by lazy {
        icon("Share") {
            stroke { moveTo(12f, 15f); lineTo(12f, 3f) }
            stroke { moveTo(8f, 7f); lineTo(12f, 3f); lineTo(16f, 7f) }
            stroke { moveTo(4f, 13f); lineTo(4f, 21f); lineTo(20f, 21f); lineTo(20f, 13f) }
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            stroke { moveTo(3f, 7f); lineTo(21f, 7f) }
            stroke { moveTo(3f, 17f); lineTo(21f, 17f) }
            stroke { moveTo(9f, 4.5f); lineTo(9f, 9.5f) }
            stroke { moveTo(16f, 14.5f); lineTo(16f, 19.5f) }
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            stroke {
                moveTo(18f, 11f)
                arcToRelative(7f, 7f, 0f, true, true, -14f, 0f)
                arcToRelative(7f, 7f, 0f, true, true, 14f, 0f)
                close()
            }
            stroke { moveTo(16f, 16f); lineTo(21f, 21f) }
        }
    }

    val FileText: ImageVector by lazy {
        icon("FileText") {
            stroke {
                moveTo(5f, 2f); lineTo(14f, 2f); lineTo(19f, 7f); lineTo(19f, 22f)
                lineTo(5f, 22f); close()
            }
            stroke { moveTo(14f, 2f); lineTo(14f, 7f); lineTo(19f, 7f) }
            stroke { moveTo(8f, 12f); lineTo(16f, 12f) }
            stroke { moveTo(8f, 16f); lineTo(16f, 16f) }
        }
    }

    /** A stack of sheets: the library of documents. */
    val Files: ImageVector by lazy {
        icon("Files") {
            stroke {
                moveTo(8f, 3f); lineTo(16f, 3f); lineTo(20f, 7f); lineTo(20f, 18f)
                lineTo(8f, 18f); close()
            }
            stroke { moveTo(16f, 3f); lineTo(16f, 7f); lineTo(20f, 7f) }
            stroke { moveTo(5f, 6f); lineTo(5f, 21f); lineTo(16f, 21f) }
        }
    }

    val Grid: ImageVector by lazy {
        icon("Grid") {
            stroke { moveTo(3f, 3f); lineTo(10f, 3f); lineTo(10f, 10f); lineTo(3f, 10f); close() }
            stroke { moveTo(14f, 3f); lineTo(21f, 3f); lineTo(21f, 10f); lineTo(14f, 10f); close() }
            stroke { moveTo(3f, 14f); lineTo(10f, 14f); lineTo(10f, 21f); lineTo(3f, 21f); close() }
            stroke { moveTo(14f, 14f); lineTo(21f, 14f); lineTo(21f, 21f); lineTo(14f, 21f); close() }
        }
    }

    val Trash: ImageVector by lazy {
        icon("Trash") {
            stroke { moveTo(3f, 6f); lineTo(21f, 6f) }
            stroke { moveTo(9f, 6f); lineTo(9f, 3f); lineTo(15f, 3f); lineTo(15f, 6f) }
            stroke { moveTo(6f, 6f); lineTo(6f, 21f); lineTo(18f, 21f); lineTo(18f, 6f) }
            stroke { moveTo(10f, 10f); lineTo(10f, 17f) }
            stroke { moveTo(14f, 10f); lineTo(14f, 17f) }
        }
    }

    val Pencil: ImageVector by lazy {
        icon("Pencil") {
            stroke { moveTo(4f, 20f); lineTo(8f, 19f); lineTo(20f, 7f); lineTo(17f, 4f); lineTo(5f, 16f); close() }
        }
    }

    val Flash: ImageVector by lazy {
        icon("Flash") {
            stroke { moveTo(13f, 2f); lineTo(4f, 14f); lineTo(11f, 14f); lineTo(10f, 22f); lineTo(19f, 10f); lineTo(12f, 10f); close() }
        }
    }

    val Info: ImageVector by lazy {
        icon("Info") {
            stroke {
                moveTo(21f, 12f)
                arcToRelative(9f, 9f, 0f, true, true, -18f, 0f)
                arcToRelative(9f, 9f, 0f, true, true, 18f, 0f)
                close()
            }
            stroke { moveTo(12f, 11f); lineTo(12f, 16.5f) }
            stroke { moveTo(12f, 7.6f); lineTo(12f, 8f) }
        }
    }

    /** Three dots, stacked: the menu behind a screen's secondary actions. */
    val MoreVertical: ImageVector by lazy {
        icon("MoreVertical") {
            for (y in listOf(5f, 12f, 19f)) {
                stroke { moveTo(12f, y - 0.6f); lineTo(12f, y + 0.6f) }
            }
        }
    }

    /** Save as: an arrow into a tray. */
    val Download: ImageVector by lazy {
        icon("Download") {
            stroke { moveTo(12f, 3f); lineTo(12f, 15f) }
            stroke { moveTo(8f, 11f); lineTo(12f, 15f); lineTo(16f, 11f) }
            stroke { moveTo(4f, 17f); lineTo(4f, 21f); lineTo(20f, 21f); lineTo(20f, 17f) }
        }
    }

    /** An open padlock: remove a password. */
    val Unlock: ImageVector by lazy {
        icon("Unlock") {
            stroke { moveTo(5f, 11f); lineTo(19f, 11f); lineTo(19f, 21f); lineTo(5f, 21f); close() }
            stroke {
                moveTo(8f, 11f); lineTo(8f, 7f)
                arcToRelative(4f, 4f, 0f, false, true, 7.75f, -1.4f)
            }
            stroke { moveTo(12f, 15f); lineTo(12f, 17f) }
        }
    }

    /** A closed padlock: Protect PDF. */
    val Lock: ImageVector by lazy {
        icon("Lock") {
            stroke { moveTo(5f, 11f); lineTo(19f, 11f); lineTo(19f, 21f); lineTo(5f, 21f); close() }
            stroke { moveTo(8f, 11f); lineTo(8f, 7f); arcToRelative(4f, 4f, 0f, false, true, 8f, 0f); lineTo(16f, 11f) }
            stroke { moveTo(12f, 15f); lineTo(12f, 17f) }
        }
    }

    /** Show the password. */
    val Eye: ImageVector by lazy {
        icon("Eye") {
            stroke {
                moveTo(2f, 12f)
                curveTo(4.5f, 7.5f, 8f, 5.5f, 12f, 5.5f)
                curveTo(16f, 5.5f, 19.5f, 7.5f, 22f, 12f)
                curveTo(19.5f, 16.5f, 16f, 18.5f, 12f, 18.5f)
                curveTo(8f, 18.5f, 4.5f, 16.5f, 2f, 12f)
                close()
            }
            stroke {
                moveTo(15f, 12f)
                arcToRelative(3f, 3f, 0f, true, true, -6f, 0f)
                arcToRelative(3f, 3f, 0f, true, true, 6f, 0f)
                close()
            }
        }
    }

    /** Hide the password: the same eye, struck through. */
    val EyeOff: ImageVector by lazy {
        icon("EyeOff") {
            stroke {
                moveTo(2f, 12f)
                curveTo(4.5f, 7.5f, 8f, 5.5f, 12f, 5.5f)
                curveTo(16f, 5.5f, 19.5f, 7.5f, 22f, 12f)
                curveTo(19.5f, 16.5f, 16f, 18.5f, 12f, 18.5f)
                curveTo(8f, 18.5f, 4.5f, 16.5f, 2f, 12f)
                close()
            }
            stroke {
                moveTo(15f, 12f)
                arcToRelative(3f, 3f, 0f, true, true, -6f, 0f)
                arcToRelative(3f, 3f, 0f, true, true, 6f, 0f)
                close()
            }
            stroke { moveTo(4f, 20f); lineTo(20f, 4f) }
        }
    }
}

/** Draws a [PmIcons] vector tinted to the given colour. */
@Composable
fun PmIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    tint: Color = IndustryTheme.colors.text,
    size: Dp = 20.dp,
) {
    Image(
        imageVector = icon,
        contentDescription = null,
        modifier = modifier
            .size(size)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                }
            ),
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(tint),
    )
}

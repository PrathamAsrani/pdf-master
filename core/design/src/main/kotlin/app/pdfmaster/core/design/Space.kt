package app.pdfmaster.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The 0.85x spacing scale from `industry.css`, rounded to whole dp. */
@Immutable
data class IndustrySpace(
    val s1: Dp = 3.dp,
    val s2: Dp = 7.dp,
    val s3: Dp = 10.dp,
    val s4: Dp = 14.dp,
    val s6: Dp = 20.dp,
    val s8: Dp = 27.dp,
    /** Screen side padding. */
    val screen: Dp = 20.dp,
    /** Minimum touch target. */
    val touch: Dp = 44.dp,
    /** Primary button height. */
    val button: Dp = 54.dp,
    /** Hairline border width. */
    val hairline: Dp = 1.dp,
)

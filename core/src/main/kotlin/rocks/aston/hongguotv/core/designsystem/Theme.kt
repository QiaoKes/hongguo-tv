package rocks.aston.hongguotv.core.designsystem

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.darkColorScheme

/** Values retained from the TV interface; focused and selected are separate states. */
object HongguoColors {
    val Background = Color(0xFF0C0D12)
    val Sidebar = Color(0xFF15151C)
    val Surface = Color(0xFF111217)
    val Raised = Color(0xFF22232B)
    val Text = Color(0xFFF7F7FB)
    val Muted = Color(0xFFC5C5CE)
    val Accent = Color(0xFFF35D7B)
    val Brand = Color(0xFFDB411E)
    val Selected = Accent.copy(alpha = .22f)
    val Focused = Color.White.copy(alpha = .17f)
    val Divider = Color.White.copy(alpha = .08f)
}

@Immutable
data class TvLayout(val viewportWidth: Int = 1280, val scale: Float = 1f) {
    fun dp(value: Float): Dp = (value * scale).dp
    fun sp(value: Float): TextUnit = (value * scale).sp
    // These breakpoints use the full CSS/dp viewport, matching @media in the TV UI.
    val catalogColumns: Int get() = if (viewportWidth > 1400) 7 else 5
    val actorWorkColumns: Int get() = if (viewportWidth > 1080) 6 else 4
    val followColumns: Int get() = when { viewportWidth > 1400 -> 6; viewportWidth > 1080 -> 5; else -> 4 }
    val relatedColumns: Int get() = if (viewportWidth > 1080) 5 else 4
}

val LocalTvLayout = staticCompositionLocalOf { TvLayout() }

/** Foundation's default keeps visible items still and reveals only the nearest edge. */
@OptIn(ExperimentalFoundationApi::class)
private object NearestEdgeBringIntoViewSpec : BringIntoViewSpec

/**
 * Baseline: 1920×1080 at density 320 gives a 960×540 CSS/dp viewport;
 * its 200 CSS-pixel sidebar renders at 400 physical pixels. Tokens therefore map
 * to dp 1:1. Keep viewport breakpoints independent of optional device calibration.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
fun HongguoTheme(
    locale: String = "zh-CN",
    referenceViewportWidth: Int = LocalConfiguration.current.screenWidthDp,
    tokenScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    require(tokenScale.isFinite() && tokenScale > 0f)
    val width = referenceViewportWidth.coerceAtLeast(1)
    CompositionLocalProvider(
        LocalTvLayout provides TvLayout(width, tokenScale),
        LocalBringIntoViewSpec provides NearestEdgeBringIntoViewSpec,
    ) {
        TvLocaleProvider(locale) {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = HongguoColors.Accent,
                    onPrimary = HongguoColors.Text,
                    background = HongguoColors.Background,
                    onBackground = HongguoColors.Text,
                    surface = HongguoColors.Surface,
                    onSurface = HongguoColors.Text,
                    surfaceVariant = HongguoColors.Raised,
                    onSurfaceVariant = HongguoColors.Muted,
                    border = HongguoColors.Divider,
                ),
            ) {
                // The root contains a persistent MPV Surface rather than a TV Surface.
                // Supply its foreground here; buttons still provide their own state colors.
                CompositionLocalProvider(LocalContentColor provides HongguoColors.Text, content = content)
            }
        }
    }
}

@Composable fun tvDp(value: Int): Dp = LocalTvLayout.current.dp(value.toFloat())
@Composable fun tvSp(value: Int): TextUnit = LocalTvLayout.current.sp(value.toFloat())

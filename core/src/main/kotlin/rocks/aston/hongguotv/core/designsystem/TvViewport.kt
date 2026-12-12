package rocks.aston.hongguotv.core.designsystem

import android.content.res.Configuration
import android.util.DisplayMetrics
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlin.math.min
import kotlin.math.roundToInt

internal val LocalTvViewportActive = staticCompositionLocalOf { false }

/**
 * Keeps the startup's logical layout when a supported display mode changes the root pixel size.
 * This changes only Compose measurement; it neither changes nor certifies the native UI buffer.
 * Supply the viewport captured before requesting the mode, or null to use platform defaults.
 */
@Composable
fun TvViewport(widthDp: Int?, heightDp: Int?, content: @Composable () -> Unit) {
    if (widthDp == null || heightDp == null || widthDp <= 0 || heightDp <= 0) {
        content()
        return
    }

    val platformConfiguration = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight ||
            constraints.maxWidth <= 0 || constraints.maxHeight <= 0
        ) {
            content()
        } else {
            val density = constraints.maxWidth.toFloat() / widthDp
            val configuration = remember(platformConfiguration, widthDp, heightDp, density, fontScale) {
                Configuration(platformConfiguration).apply {
                    screenWidthDp = widthDp
                    screenHeightDp = heightDp
                    smallestScreenWidthDp = min(widthDp, heightDp)
                    densityDpi = (density * DisplayMetrics.DENSITY_DEFAULT).roundToInt()
                    this.fontScale = fontScale
                }
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density, fontScale),
                LocalConfiguration provides configuration,
                LocalTvViewportActive provides true,
                content = content,
            )
        }
    }
}

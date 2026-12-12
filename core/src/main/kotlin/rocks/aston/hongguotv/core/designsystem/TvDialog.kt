package rocks.aston.hongguotv.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog as PlatformDialog
import androidx.compose.ui.window.DialogProperties

/** Dialog has its own Android owner, which otherwise replaces the TV logical viewport. */
@Composable
fun TvDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    val inheritViewport = LocalTvViewportActive.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    PlatformDialog(onDismissRequest = onDismissRequest, properties = properties) {
        if (inheritViewport) {
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalConfiguration provides configuration,
                content = content,
            )
        } else {
            content()
        }
    }
}

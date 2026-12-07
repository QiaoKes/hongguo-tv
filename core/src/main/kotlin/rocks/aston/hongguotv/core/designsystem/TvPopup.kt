package rocks.aston.hongguotv.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Popup as PlatformPopup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

/** Keep independently hosted tooltip content in the same logical TV viewport. */
@Composable
fun TvPopup(
    popupPositionProvider: PopupPositionProvider,
    onDismissRequest: (() -> Unit)? = null,
    properties: PopupProperties = PopupProperties(),
    content: @Composable () -> Unit,
) {
    val inheritViewport = LocalTvViewportActive.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    PlatformPopup(popupPositionProvider, onDismissRequest, properties) {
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

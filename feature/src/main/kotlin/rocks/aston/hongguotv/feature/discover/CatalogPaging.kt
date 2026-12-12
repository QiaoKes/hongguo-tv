package rocks.aston.hongguotv.feature.discover

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.distinctUntilChanged
import rocks.aston.hongguotv.core.designsystem.LocalTvFocusRegistry
import rocks.aston.hongguotv.core.designsystem.tvDp

/** The old TV listBoundary kept the same remote column after a tail request. */
@Stable
internal class CatalogBoundary {
    internal data class Pending(val key: String, val anchor: Int, val nextRow: Int, val target: Int)
    internal var focusedKey by mutableStateOf<String?>(null)
    internal var pending by mutableStateOf<Pending?>(null)

    fun focused(key: String) { focusedKey = key }
    fun blurred(key: String) { if (focusedKey == key) focusedKey = null }

    fun modifier(page: CatalogUiState, columns: Int, onMore: () -> Unit, allowBoundary: (String) -> Boolean = { true }): Modifier = Modifier
        .onFocusChanged { if (!it.hasFocus) { focusedKey = null; pending = null } }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionDown) return@onPreviewKeyEvent false
            val key = focusedKey ?: return@onPreviewKeyEvent false
            val id = key.substringAfter(':')
            val index = page.items.indexOfFirst { id == it.seriesId }
            if (!allowBoundary(key) || index < 0 ||
                index / columns != page.items.lastIndex / columns || !page.hasMore || page.failure != null) false
            else {
                pending = Pending(key, index, (index / columns + 1) * columns, index + columns)
                if (!page.loading && !page.loadingMore) onMore()
                true
            }
        }.focusGroup()
}

@Composable
internal fun rememberCatalogBoundary(
    page: CatalogUiState,
    scrollTo: suspend (target: Int, anchor: Int) -> Unit,
): CatalogBoundary {
    val boundary = remember { CatalogBoundary() }
    val focus = LocalTvFocusRegistry.current
    val scroll by rememberUpdatedState(scrollTo)
    LaunchedEffect(page.items, page.loading, page.loadingMore, page.failure, page.hasMore, boundary.pending) {
        val pending = boundary.pending ?: return@LaunchedEffect
        if (page.loading || boundary.focusedKey != pending.key || page.items.getOrNull(pending.anchor)?.seriesId != pending.key.substringAfter(':')) {
            boundary.pending = null
            return@LaunchedEffect
        }
        if (page.items.lastIndex >= pending.nextRow) {
            val target = pending.target.coerceAtMost(page.items.lastIndex)
            // Registry defers a lazy target until the scroll composes its card.
            focus?.request("${pending.key.substringBefore(':')}:${page.items[target].seriesId}")
            scroll(target, pending.anchor)
            boundary.pending = null
        } else if (!page.loadingMore && (page.failure != null || !page.hasMore)) boundary.pending = null
    }
    return boundary
}

/** No extra remote target: successful empty pages and a visible tail continue automatically. */
@Composable
internal fun CatalogListTail(page: CatalogUiState, list: LazyListState, tailKey: String, onMore: () -> Unit, lastContentKey: String? = page.items.lastOrNull()?.seriesId) {
    val load by rememberUpdatedState(onMore)
    val preload = with(LocalDensity.current) { tvDp(280).roundToPx() }
    LaunchedEffect(list, tailKey, lastContentKey, page.cursor, page.hasLoaded, page.hasMore, page.loading, page.loadingMore, page.failure) {
        if (!page.hasLoaded || !page.hasMore || page.loading || page.loadingMore || page.failure != null) return@LaunchedEffect
        snapshotFlow { page.items.isEmpty() || list.layoutInfo.visibleItemsInfo.any { it.key == tailKey || (it.key == lastContentKey && it.offset + it.size < list.layoutInfo.viewportEndOffset + preload) } }
            .distinctUntilChanged().collect { visible -> if (visible) load() }
    }
}

@Composable
internal fun CatalogEmptyContinuation(page: CatalogUiState, onMore: () -> Unit) {
    val load by rememberUpdatedState(onMore)
    LaunchedEffect(page.cursor, page.hasLoaded, page.items.isEmpty(), page.hasMore, page.loading, page.loadingMore, page.failure) {
        if (page.hasLoaded && page.items.isEmpty() && page.hasMore && !page.loading && !page.loadingMore && page.failure == null) load()
    }
}

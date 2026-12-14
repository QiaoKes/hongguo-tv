package rocks.aston.hongguotv.core.designsystem

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch

/** Screen-independent stable keys survive filtering, navigation and modal return. */
@Stable
class TvFocusRegistry internal constructor(initial: Map<String, String> = emptyMap()) {
    private val requesters = mutableMapOf<String, FocusRequester>()
    private val lastFocused = initial.toMutableMap()
    internal var pendingKey by mutableStateOf<String?>(null)
        private set

    fun lastKey(zone: String): String? = lastFocused[zone]
    fun pendingItem(zone: String): String? = pendingKey?.takeIf { it.startsWith("$zone:") }?.substringAfter(':')

    /** A request is deferred if its lazy item has not entered composition yet. */
    fun request(key: String) {
        // All composed targets observe pendingKey. Keep ordinary D-pad moves local.
        pendingKey = null
        val requester = requesters[key]
        if (requester == null || !runCatching { requester.requestFocus() }.getOrDefault(false)) {
            pendingKey = key
        }
    }

    fun restore(zone: String, fallback: String) = request(lastFocused[zone] ?: fallback)
    /** Enter only a currently composed content zone; hidden or removed controls cannot capture it. */
    fun enter(vararg zones: String): Boolean {
        val key = zones.firstNotNullOfOrNull { zone ->
            lastFocused[zone]?.takeIf { it in requesters }
                ?: requesters.keys.firstOrNull { it.substringBefore(':') == zone }
        } ?: return false
        request(key)
        return true
    }
    internal fun snapshot(): Map<String, String> = lastFocused.toMap()
    internal fun attach(key: String, requester: FocusRequester) { requesters[key] = requester }
    internal fun detach(key: String, requester: FocusRequester) {
        if (requesters[key] === requester) requesters.remove(key)
    }
    internal fun focused(key: String) {
        lastFocused[key.substringBefore(':')] = key
        if (pendingKey == key) pendingKey = null
    }
}

val LocalTvFocusRegistry = staticCompositionLocalOf<TvFocusRegistry?> { null }

@Composable
fun rememberTvFocusRegistry(): TvFocusRegistry = rememberSaveable(
    saver = mapSaver(
        save = { it.snapshot() },
        restore = { saved -> TvFocusRegistry(saved.mapValues { it.value as String }) },
    ),
) { TvFocusRegistry() }

/** Attach before the component's focus target. Lazy containers scroll the item into view. */
fun Modifier.tvFocus(
    key: String?,
    onFocused: (() -> Unit)? = null,
): Modifier = composed {
    if (key == null) return@composed this
    val registry = LocalTvFocusRegistry.current
    val requester = remember(key) { FocusRequester() }
    val scroll = remember(key) { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    DisposableEffect(registry, key, requester) {
        registry?.attach(key, requester)
        onDispose { registry?.detach(key, requester) }
    }
    LaunchedEffect(registry?.pendingKey, key) {
        if (registry?.pendingKey == key) requester.requestFocus()
    }
    this.focusRequester(requester).bringIntoViewRequester(scroll).onFocusChanged {
        if (it.isFocused) {
            registry?.focused(key)
            onFocused?.invoke()
            scope.launch { scroll.bringIntoView() }
        }
    }
}

@Composable
fun TvFocusZone(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.focusRestorer().focusGroup()) { content() }
}

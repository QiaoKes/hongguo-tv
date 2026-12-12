package rocks.aston.hongguotv

import rocks.aston.hongguotv.core.model.Destination
import rocks.aston.hongguotv.core.model.NotificationItem

internal fun usesDetailDrawer(destination: Destination, overlay: Destination?): Boolean =
    destination is Destination.Player && overlay is Destination.Detail

internal fun canShowNotificationPopup(
    destination: Destination,
    overlay: Destination?,
    foreground: Boolean,
    exitRequested: Boolean,
    modalOpen: Boolean,
): Boolean = foreground && destination !is Destination.Home && destination !is Destination.Player &&
    overlay == null && !exitRequested && !modalOpen

internal data class NotificationPopupBatch(val state: NotificationPopupState, val seenIds: Set<String>)

/** The first inbox initializes seen IDs; later arrivals wait through playback and dialogs. */
internal data class NotificationPopupState(
    val initialized: Boolean = false,
    val pending: List<NotificationItem> = emptyList(),
) {
    fun receive(items: List<NotificationItem>): NotificationPopupBatch {
        val unseen = items.filter { it.id.isNotBlank() && !it.popupSeen }.distinctBy { it.id }
        val pendingIds = pending.mapTo(mutableSetOf()) { it.id }
        val arrivals = if (initialized) unseen.filter { it.id !in pendingIds } else emptyList()
        return NotificationPopupBatch(copy(initialized = true, pending = pending + arrivals), unseen.mapTo(mutableSetOf()) { it.id })
    }

    fun current(allowed: Boolean): NotificationItem? = pending.firstOrNull().takeIf { allowed }
    fun dismiss(id: String): NotificationPopupState = copy(pending = pending.filterNot { it.id == id })
}

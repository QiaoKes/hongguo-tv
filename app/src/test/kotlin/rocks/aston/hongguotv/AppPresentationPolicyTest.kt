package rocks.aston.hongguotv

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class AppPresentationPolicyTest {
    private fun notification(id: String, seen: Boolean = false) = NotificationItem(
        id, NotificationKind.SERIES_UPDATE, "Title $id", "Update $id", 1, false, popupSeen = seen,
    )

    @Test fun onlyDedicatedPlaybackUsesTheRestrictedDetailDrawer() {
        val detail = Destination.Detail("series-a")
        assertFalse(usesDetailDrawer(Destination.Home(), detail))
        assertFalse(usesDetailDrawer(Destination.Search(), detail))
        assertTrue(usesDetailDrawer(Destination.Player(PlayIntent("series-a")), detail))
        assertFalse(usesDetailDrawer(Destination.Player(PlayIntent("series-a")), Destination.ActorDetail("actor-a")))
    }

    @Test fun firstInboxMarksOldItemsWithoutShowingThem() {
        val first = NotificationPopupState().receive(listOf(notification("old-a"), notification("old-b")))
        assertEquals(setOf("old-a", "old-b"), first.seenIds)
        assertTrue(first.state.initialized)
        assertNull(first.state.current(true))
        val next = first.state.receive(listOf(notification("old-a", true), notification("new")))
        assertEquals(setOf("new"), next.seenIds)
        assertEquals("new", next.state.current(true)?.id)
    }

    @Test fun everyArrivalInOneBatchIsQueuedOnceAndDismissedInOrder() {
        val initialized = NotificationPopupState().receive(emptyList()).state
        val arrivals = listOf(notification("a"), notification("b"), notification("a"), notification("seen", true))
        val received = initialized.receive(arrivals)
        assertEquals(setOf("a", "b"), received.seenIds)
        val repeated = received.state.receive(arrivals).state
        assertEquals(listOf("a", "b"), repeated.pending.map { it.id })
        assertEquals("a", repeated.current(true)?.id)
        val afterFirst = repeated.dismiss("a")
        assertEquals("b", afterFirst.current(true)?.id)
        assertNull(afterFirst.dismiss("b").current(true))
    }

    @Test fun playbackDialogsAndBackgroundDeferRatherThanDropTheQueue() {
        val queued = NotificationPopupState(initialized = true).receive(listOf(notification("a"), notification("b"))).state
        fun allowed(destination: Destination = Destination.Search(), overlay: Destination? = null,
                    foreground: Boolean = true, exit: Boolean = false, modal: Boolean = false) =
            canShowNotificationPopup(destination, overlay, foreground, exit, modal)
        assertNull(queued.current(allowed(Destination.Home())))
        assertNull(queued.current(allowed(Destination.Player(PlayIntent("series-a")))))
        assertNull(queued.current(allowed(overlay = Destination.Detail("series-a"))))
        assertNull(queued.current(allowed(overlay = Destination.ActorDetail("actor-a"))))
        assertNull(queued.current(allowed(foreground = false)))
        assertNull(queued.current(allowed(exit = true)))
        assertNull(queued.current(allowed(modal = true)))
        assertEquals(listOf("a", "b"), queued.pending.map { it.id })
        assertEquals("a", queued.current(allowed())?.id)
        assertEquals("b", queued.dismiss("a").current(allowed())?.id)
    }

    @Test fun aReplacementOwnerStartsWithAnIndependentFirstInbox() {
        val oldOwner = NotificationPopupState(initialized = true).receive(listOf(notification("old"))).state
        val replacement = NotificationPopupState().receive(listOf(notification("new-owner-existing"))).state
        assertEquals("old", oldOwner.current(true)?.id)
        assertNull(replacement.current(true))
    }
}

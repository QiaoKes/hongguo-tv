package rocks.aston.hongguotv

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class AppNavigationTest {
    @Test fun startupPagesRequestInitialFocusOnTheirMatchingSidebarItem() {
        val cases = listOf(
            Triple(StartupPage.RECOMMENDED, Destination.Home(), "home"),
            Triple(StartupPage.RANKS, Destination.Ranks(), "ranks"),
            Triple(StartupPage.NEW_SERIES, Destination.NewSeries(), "new"),
            Triple(StartupPage.HISTORY, Destination.Library(LibraryKind.HISTORY), "history"),
            Triple(StartupPage.FAVORITES, Destination.Library(LibraryKind.FAVORITES), "favorites"),
        )
        cases.forEach { (page, destination, railKey) ->
            val navigation = AppNavigation()
            navigation.start(page)
            val state = navigation.state.value
            assertEquals(page.name, listOf(destination), state.stack)
            assertEquals(page.name, FocusKey("rail", railKey), state.restoreFocus)
            assertEquals(0L, state.playRequestId)
        }
    }

    @Test fun repeatedStartupDoesNotReplaceThePageOrReissueConsumedFocus() {
        val navigation = AppNavigation()
        navigation.start(StartupPage.HISTORY)
        navigation.focusRestored()
        val started = navigation.state.value
        navigation.start(StartupPage.FAVORITES)
        assertEquals(started, navigation.state.value)
        assertNull(navigation.state.value.restoreFocus)
    }

    @Test fun explicitNavigationBeforeDeferredStartupKeepsItsPageAndFocus() {
        val navigation = AppNavigation()
        navigation.open(Destination.Search())
        val focus = FocusKey("search", "input")
        navigation.restoreFocus(focus)
        val opened = navigation.state.value
        navigation.start(StartupPage.HISTORY)
        assertEquals(opened, navigation.state.value)
    }

    @Test fun activityRecreationDoesNotReplayAConsumedPlayerEntry() {
        val navigation = AppNavigation()
        navigation.play(PlayIntent("series-a", episodeIndex = 1))
        val entry = navigation.state.value.playRequestId
        assertTrue(navigation.consumePlaybackRequest(entry))
        // A new composition may observe the original navigation intent after the VM advanced.
        assertFalse(navigation.consumePlaybackRequest(entry))
        navigation.open(Destination.Detail("series-a"))
        navigation.back()
        assertFalse(navigation.consumePlaybackRequest(entry))
    }

    @Test fun explicitReplayOfAnIdenticalIntentIsANewRequestAndStaleEntriesCannotOpen() {
        val navigation = AppNavigation()
        val intent = PlayIntent("series-a", episodeIndex = 1)
        navigation.play(intent)
        val first = navigation.state.value.playRequestId
        navigation.play(intent)
        val second = navigation.state.value.playRequestId
        assertTrue(second > first)
        assertFalse(navigation.consumePlaybackRequest(first))
        assertTrue(navigation.consumePlaybackRequest(second))
        assertFalse(navigation.consumePlaybackRequest(second + 1))
        assertFalse(navigation.consumePlaybackRequest(second))
    }

    @Test fun openingTheSameDetailThroughAnActorKeepsBothReturnOrigins() {
        val navigation = AppNavigation()
        navigation.selectSidebar(Destination.Search())
        val search = FocusKey("search-result", "series-a")
        val actor = FocusKey("actor-result", "series-a")
        navigation.open(Destination.Detail("series-a"), NavigationOrigin("search", search))
        navigation.open(Destination.ActorDetail("actor-six"))
        navigation.open(Destination.Detail("series-a"), NavigationOrigin("actor", actor))
        navigation.back()
        assertEquals(actor, navigation.state.value.restoreFocus)
        navigation.back()
        navigation.back()
        assertEquals(search, navigation.state.value.restoreFocus)
        assertEquals(Destination.Search(), navigation.state.value.destination)
    }

    @Test fun nestedOverlayPresentationSurvivesBackButFreshOpenHasANewIdentity() {
        val navigation = AppNavigation()
        val detail = Destination.Detail("series-a")
        navigation.open(detail)
        val detailPresentation = navigation.state.value.overlayIds.single()
        navigation.open(Destination.ActorDetail("actor-six"))
        assertEquals(2, navigation.state.value.overlayIds.size)
        assertEquals(2, navigation.state.value.overlayIds.distinct().size)
        navigation.back()
        assertEquals(listOf(detailPresentation), navigation.state.value.overlayIds)
        navigation.back()
        navigation.open(detail)
        assertTrue(navigation.state.value.overlayIds.single() > detailPresentation)
        navigation.selectSidebar(Destination.Settings)
        assertTrue(navigation.state.value.overlayIds.isEmpty())
    }

    @Test fun coldChannelLaunchSurvivesDeferredStartupPage() {
        val navigation = AppNavigation()
        val intent = PlayIntent("7351234567890123456", drama = Drama("7351234567890123456", "Channel item"))
        navigation.play(intent)
        val launched = navigation.state.value
        navigation.start(StartupPage.HISTORY)
        assertEquals(Destination.Player(intent), navigation.state.value.destination)
        assertEquals(launched, navigation.state.value)
        assertNull(navigation.state.value.restoreFocus)
    }

    @Test fun channelLaunchAfterStartupClearsRailFocusAndKeepsTheActualReturnOrigin() {
        val history = Destination.Library(LibraryKind.HISTORY)
        val cardFocus = FocusKey("library", "series-a", "library:HISTORY:series-a")
        val origins = listOf(null, NavigationOrigin("history", cardFocus))
        origins.forEach { origin ->
            val navigation = AppNavigation()
            navigation.start(StartupPage.HISTORY)
            assertEquals(FocusKey("rail", "history"), navigation.state.value.restoreFocus)
            val intent = PlayIntent("series-a", origin = origin)
            navigation.play(intent)
            val launched = navigation.state.value
            assertEquals(listOf(history, Destination.Player(intent)), launched.stack)
            assertNull(launched.restoreFocus)
            assertTrue(navigation.consumePlaybackRequest(launched.playRequestId))

            navigation.back()
            assertEquals(listOf(history), navigation.state.value.stack)
            assertEquals(origin?.focus, navigation.state.value.restoreFocus)
        }
    }

    @Test fun runningChannelLaunchKeepsBackDestinationAndClosesOverlay() {
        val navigation = AppNavigation()
        navigation.start(StartupPage.RANKS)
        navigation.open(Destination.Detail("7351234567890123456"))
        val intent = PlayIntent("7359876543210987654")
        navigation.play(intent)
        assertNull(navigation.state.value.overlay)
        navigation.back()
        assertEquals(Destination.Ranks(), navigation.state.value.destination)
    }

    @Test fun nestedModalReturnsToExactOriginWithoutPoppingItsPage() {
        val navigation = AppNavigation()
        navigation.selectSidebar(Destination.Search())
        val focus = FocusKey("search", "7351234567890123456", "search-suggestion:series:7351234567890123456")
        navigation.open(Destination.Detail("7351234567890123456"), NavigationOrigin("search", focus))
        navigation.open(Destination.ActorDetail("7123456789"))
        navigation.back()
        assertTrue(navigation.state.value.overlay is Destination.Detail)
        navigation.back()
        assertEquals(Destination.Search(), navigation.state.value.destination)
        assertEquals(focus, navigation.state.value.restoreFocus)
        assertFalse(navigation.state.value.exitRequested)
    }

    @Test fun playbackFromNestedModalRestoresItsOuterCardAndEpisodeChangesKeepOrigin() {
        val navigation = AppNavigation()
        navigation.selectSidebar(Destination.Search())
        val outerFocus = FocusKey("search-result", "series-a", "search-result:series-a")
        navigation.open(Destination.Detail("series-a"), NavigationOrigin("search", outerFocus))
        navigation.open(Destination.ActorDetail("actor-a"), NavigationOrigin("detail", FocusKey("detail", "actor-a")))
        navigation.play(PlayIntent("series-b", origin = NavigationOrigin("actor", FocusKey("actor-result", "series-b"))))
        navigation.play(PlayIntent("series-b", episodeIndex = 2))
        assertEquals(2, navigation.state.value.stack.size)
        navigation.back()
        assertEquals(Destination.Search(), navigation.state.value.destination)
        assertEquals(outerFocus, navigation.state.value.restoreFocus)
        assertNull(navigation.state.value.overlay)
    }
}

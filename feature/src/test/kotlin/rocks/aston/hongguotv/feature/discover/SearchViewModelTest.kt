package rocks.aston.hongguotv.feature.discover

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @Test fun emptyAndFailedSuggestionsCloseTheActualPopupWithoutFailingResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val catalog = object : Catalog({ CatalogPage(Page(emptyList())) }) {
                override suspend fun suggestions(context: RequestContext, query: String) = when (query) {
                    "shown" -> listOf(SearchSuggestion("shown", "Shown", SuggestionKind.KEYWORD))
                    "empty" -> emptyList()
                    else -> throw AppException(AppFailure(FailureKind.NETWORK, "offline"))
                }
            }
            val vm = SearchViewModel(catalog, settings(), Accounts(), phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            listOf("empty", "failed").forEach { query ->
                vm.edit("shown")
                assertFalse("A pending request alone is not a visible popup", vm.state.value.suggestionsVisible)
                advanceTimeBy(221); runCurrent()
                assertTrue(vm.state.value.suggestionsVisible)
                vm.edit(query)
                assertTrue("Keep actual existing suggestions until the replacement arrives", vm.state.value.suggestionsVisible)
                advanceTimeBy(221); runCurrent()
                assertTrue(vm.state.value.suggestions.isEmpty())
                assertFalse(vm.state.value.suggestionsVisible)
                assertFalse(vm.dismissSuggestions())
                assertNull(vm.state.value.results.failure)
                assertTrue(vm.state.value.results.hasLoaded)
            }
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun lateEmptySuggestionsCannotCloseANewerResponseForTheSameQuery() = checkLateSuggestion(false)

    @Test fun lateFailedSuggestionsCannotCloseANewerResponseForTheSameQuery() = checkLateSuggestion(true)

    private fun checkLateSuggestion(fails: Boolean) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            var repeatedCalls = 0
            val catalog = object : Catalog({ CatalogPage(Page(emptyList())) }) {
                override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> {
                    if (query == "repeated" && ++repeatedCalls == 1) return withContext(NonCancellable) {
                        delay(1_000)
                        if (fails) throw AppException(AppFailure(FailureKind.NETWORK, "stale offline"))
                        emptyList()
                    }
                    return listOf(SearchSuggestion("latest-$query", "Latest $query", SuggestionKind.KEYWORD))
                }
            }
            val vm = SearchViewModel(catalog, settings(), Accounts(), phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.edit("repeated"); advanceTimeBy(221); runCurrent()
            vm.edit("other"); advanceTimeBy(221); runCurrent()
            vm.edit("repeated"); advanceTimeBy(221); runCurrent()
            assertEquals(listOf("latest-repeated"), vm.state.value.suggestions.map { it.key })
            advanceTimeBy(1_001); runCurrent()
            assertEquals("repeated", vm.state.value.query)
            assertEquals(listOf("latest-repeated"), vm.state.value.suggestions.map { it.key })
            assertTrue(vm.state.value.suggestionsVisible)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun lateSuggestionsCannotClearTheSameQueryUnderANewerAccountRevision() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = Accounts()
            val catalog = object : Catalog({ CatalogPage(Page(emptyList())) }) {
                override suspend fun suggestions(context: RequestContext, query: String): List<SearchSuggestion> =
                    if (context.accountRevision == 1L) withContext(NonCancellable) { delay(1_000); emptyList() }
                    else listOf(SearchSuggestion("new-owner", "New owner", SuggestionKind.KEYWORD))
            }
            val vm = SearchViewModel(catalog, settings(), accounts, phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.edit("same"); advanceTimeBy(221); runCurrent()
            accounts.mutable.value = AccountState(RequestContext("owner-a", 2)); runCurrent()
            vm.edit("same"); advanceTimeBy(221); runCurrent()
            advanceTimeBy(1_001); runCurrent()
            assertEquals(listOf("new-owner"), vm.state.value.suggestions.map { it.key })
            assertTrue(vm.state.value.suggestionsVisible)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun dismissingPendingSuggestionsPreventsALatePopupFromReopening() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val catalog = object : Catalog({ CatalogPage(Page(emptyList())) }) {
                override suspend fun suggestions(context: RequestContext, query: String) = withContext(NonCancellable) {
                    delay(1_000)
                    listOf(SearchSuggestion("late", "Late", SuggestionKind.KEYWORD))
                }
            }
            val vm = SearchViewModel(catalog, settings(), Accounts(), phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.edit("same"); advanceTimeBy(221); runCurrent()
            assertFalse(vm.dismissSuggestions())
            advanceTimeBy(1_001); runCurrent()
            assertTrue(vm.state.value.suggestions.isEmpty())
            assertFalse(vm.state.value.suggestionsVisible)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun discoverySeriesPlaysItsExactTypeWhileQueryOnlyGuessStartsSearch() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val played = mutableListOf<PlayIntent>()
            val searches = mutableListOf<String>()
            val navigation = Proxy.newProxyInstance(Navigator::class.java.classLoader, arrayOf(Navigator::class.java)) { _, method, arguments ->
                if (method.name == "play") { played += arguments!![0] as PlayIntent; Unit }
                else error("Unexpected navigation ${method.name}")
            } as Navigator
            val vm = SearchViewModel(Catalog { query -> searches += query; CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone(), navigation)
            store.put("search", vm)
            vm.initialize(); runCurrent()
            val series = Drama("9223372036854775807", "Album", contentType = "1003")
            vm.activateDiscovery(SearchHotItem(series, score = "9.9"), "search-hot:short:${series.seriesId}")
            assertEquals(series.seriesId, played.single().seriesId)
            assertEquals("1003", played.single().contentType)
            assertEquals("search-hot:short:${series.seriesId}", played.single().origin?.focus?.actionKey)
            assertTrue(searches.isEmpty())
            vm.activateDiscovery(SearchHotItem(Drama("query:keyword", "keyword"), query = "keyword"), "search-guess:query:keyword")
            runCurrent()
            assertEquals(listOf("keyword"), searches)
            assertEquals("keyword", vm.state.value.submittedQuery)
            assertEquals(1, played.size)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun abandonedNonCancellableQueryCannotReplaceNewResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = Accounts()
            val catalog = Catalog { query ->
                if (query == "old") withContext(NonCancellable) { delay(1000); CatalogPage(Page(listOf(Drama("old", "Old")))) }
                else CatalogPage(Page(listOf(Drama("new", "New"))))
            }
            val vm = SearchViewModel(catalog, settings(), accounts, phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.search("old"); runCurrent()
            vm.search("new"); runCurrent()
            advanceTimeBy(1001); runCurrent()
            assertEquals("new", vm.state.value.submittedQuery)
            assertEquals(listOf("new"), vm.state.value.results.items.map { it.seriesId })
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun lateOldOwnerResultCannotEnterReplacementAccount() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = Accounts()
            val catalog = Catalog { query -> withContext(NonCancellable) { delay(1000); CatalogPage(Page(listOf(Drama(query, query)))) } }
            val vm = SearchViewModel(catalog, settings(), accounts, phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.search("owner-a"); runCurrent()
            accounts.mutable.value = AccountState(RequestContext("owner-b", 2))
            runCurrent()
            vm.search("owner-b"); runCurrent()
            advanceTimeBy(1001); runCurrent()
            assertEquals(listOf("owner-b"), vm.state.value.results.items.map { it.seriesId })
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun failedContinuationKeepsExistingCardsAndRetryUsesSameCursor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            var failed = false
            val expected = PageCursor.SearchApp("query", 20, "sid", "pass")
            val calls = mutableListOf<PageCursor?>()
            val catalog = object : Catalog({ CatalogPage(Page(emptyList())) }) {
                override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?): CatalogPage {
                    calls += cursor
                    if (cursor == null) return CatalogPage(Page(listOf(Drama("first", "First")), expected))
                    if (!failed) { failed = true; throw AppException(AppFailure(FailureKind.NETWORK, "offline")) }
                    return CatalogPage(Page(listOf(Drama("second", "Second"))))
                }
            }
            val vm = SearchViewModel(catalog, settings(), Accounts(), phone(), navigator())
            store.put("search", vm)
            vm.initialize(); runCurrent()
            vm.search("query"); runCurrent()
            vm.loadMore(); runCurrent()
            assertEquals(listOf("first"), vm.state.value.results.items.map { it.seriesId })
            assertNotNull(vm.state.value.results.failure)
            vm.loadMore(); runCurrent()
            assertEquals(listOf("first", "second"), vm.state.value.results.items.map { it.seriesId })
            assertEquals(listOf(null, expected, expected), calls)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun bookmarkQrAndLeaseRemainReusableWithoutTouchingAnotherEditor() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val phone = Phone()
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            vm.openPhone(); runCurrent()
            assertTrue(vm.state.value.phoneDialog)
            assertEquals("stable-bookmark-qr", vm.state.value.phone.bookmark?.qr)
            assertEquals("foreign-editor", vm.state.value.phone.editor?.id)
            vm.closePhone()
            advanceTimeBy(3_001); runCurrent()
            assertEquals(listOf("lease-1"), phone.renewed)
            assertEquals("lease-1", phone.mutable.value.foregroundLease?.id)
            phone.pending.emit(PhoneInputSubmission("first", "lease-1", PhoneInputPurpose.SEARCH, "first query")); runCurrent()
            phone.pending.emit(PhoneInputSubmission("second", "lease-1", PhoneInputPurpose.SEARCH, "second query")); runCurrent()
            assertEquals("second query", vm.state.value.submittedQuery)
            assertEquals(listOf("first" to "lease-1", "second" to "lease-1"), phone.acknowledged)
            vm.foreground(false); runCurrent()
            assertEquals(listOf("lease-1"), phone.released)
            assertEquals("stable-bookmark-qr", phone.mutable.value.bookmark?.qr)
            assertEquals("foreign-editor", phone.mutable.value.editor?.id)
            assertEquals(0, phone.editorStarts)
            assertTrue(phone.editorCancels.isEmpty())
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun leaseCreatedAfterPauseIsRetiredWithoutReopeningOrConsumingInput() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val phone = Phone(acquire = { withContext(NonCancellable) { delay(1_000) } })
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            vm.openPhone()
            vm.foreground(false); runCurrent()
            phone.pending.emit(PhoneInputSubmission("stale", "lease-1", PhoneInputPurpose.SEARCH, "background")); runCurrent()
            advanceTimeBy(1_001); runCurrent()
            vm.openPhone()
            assertFalse(vm.state.value.phoneDialog)
            assertEquals("", vm.state.value.submittedQuery)
            assertNull(phone.mutable.value.foregroundLease)
            assertEquals(listOf("lease-1"), phone.released)
            assertTrue(phone.acknowledged.isEmpty())
            assertEquals("foreign-editor", phone.mutable.value.editor?.id)
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun leaseCreatedAfterRouteRemovalIsRetired() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val phone = Phone(acquire = { withContext(NonCancellable) { delay(1_000) } })
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            vm.openPhone()
            store.clear(); runCurrent()
            advanceTimeBy(1_001); runCurrent()
            assertFalse(vm.state.value.phoneDialog)
            assertNull(phone.mutable.value.foregroundLease)
            assertEquals(listOf("lease-1"), phone.released)
            assertTrue(phone.editorCancels.isEmpty())
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun reconnectRetiresLateCreationBeforeAcquiringReplacementAndIgnoresOtherSessions() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val phone = Phone(acquire = { index -> if (index == 1) withContext(NonCancellable) { delay(1_000) } })
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            vm.openPhone()
            vm.reconnectPhone(); runCurrent()
            assertEquals(listOf("acquire:lease-1"), phone.events)
            advanceTimeBy(1_001); runCurrent()
            assertEquals(listOf("acquire:lease-1", "release:lease-1", "acquire:lease-2"), phone.events)
            assertEquals("lease-2", phone.mutable.value.foregroundLease?.id)
            phone.pending.emit(PhoneInputSubmission("old", "lease-1", PhoneInputPurpose.SEARCH, "stale"))
            phone.pending.emit(PhoneInputSubmission("other", "foreign-editor", PhoneInputPurpose.SEARCH, "other editor"))
            phone.pending.emit(PhoneInputSubmission("wrong-purpose", "lease-2", PhoneInputPurpose.COMMENT, "comment"))
            runCurrent()
            assertTrue(phone.acknowledged.isEmpty())
            assertTrue(vm.state.value.phoneDialog)
            phone.pending.emit(PhoneInputSubmission("current", "lease-2", PhoneInputPurpose.SEARCH, "accepted")); runCurrent()
            assertEquals("accepted", vm.state.value.submittedQuery)
            assertFalse(vm.state.value.phoneDialog)
            assertEquals(listOf("current" to "lease-2"), phone.acknowledged)
            assertEquals("foreign-editor", phone.mutable.value.editor?.id)
            vm.foreground(false); runCurrent()
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun closingQrWhileLeaseIsBeingCreatedDoesNotReopenIt() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val phone = Phone(acquire = { withContext(NonCancellable) { delay(1_000) } })
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), Accounts(), phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            vm.openPhone(); vm.closePhone()
            advanceTimeBy(1_001); runCurrent()
            assertFalse(vm.state.value.phoneDialog)
            assertEquals("lease-1", phone.mutable.value.foregroundLease?.id)
            vm.foreground(false); runCurrent()
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    @Test fun acknowledgementFinishingAfterAccountSwitchCannotSearchOrCloseReplacementQr() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        try {
            val accounts = Accounts()
            val phone = Phone(acknowledge = { id -> if (id == "old-owner") delay(1_000) })
            val vm = SearchViewModel(Catalog { CatalogPage(Page(emptyList())) }, settings(), accounts, phone, navigator())
            store.put("search", vm)
            vm.foreground(true); runCurrent()
            phone.pending.emit(PhoneInputSubmission("old-owner", "lease-1", PhoneInputPurpose.SEARCH, "old owner query")); runCurrent()
            accounts.mutable.value = AccountState(RequestContext("owner-b", 2)); runCurrent()
            vm.openPhone()
            advanceTimeBy(1_001); runCurrent()
            assertEquals("lease-2", phone.mutable.value.foregroundLease?.id)
            assertEquals("", vm.state.value.submittedQuery)
            assertTrue(vm.state.value.phoneDialog)
            assertEquals(listOf("old-owner" to "lease-1"), phone.acknowledged)
            phone.pending.emit(PhoneInputSubmission("new-owner", "lease-2", PhoneInputPurpose.SEARCH, "new owner query")); runCurrent()
            assertEquals("new owner query", vm.state.value.submittedQuery)
            assertFalse(vm.state.value.phoneDialog)
            vm.foreground(false); runCurrent()
        } finally { store.clear(); Dispatchers.resetMain() }
    }

    private class Accounts : AccountRepository {
        val mutable = MutableStateFlow(AccountState(RequestContext("owner-a", 1)))
        override val state = mutable.asStateFlow()
        override suspend fun initialize() = Unit
        override suspend fun refresh(context: RequestContext) = Unit
        override suspend fun requestPhoneCode(phone: String, countryCode: String) = error("Unexpected SMS write")
        override suspend fun loginWithPhoneCode(phone: String, countryCode: String, code: String) = error("Unexpected login")
        override suspend fun loginWithAppCode(phone: String, countryCode: String, code: String) = error("Unexpected login")
        override suspend fun confirmOutgoingSms() = error("Unexpected SMS write")
        override suspend fun startQrLogin() = error("Unexpected login")
        override suspend fun cancelLogin() = Unit
        override suspend fun logout(context: RequestContext) = Unit
        override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport = error("Unexpected write")
    }
    private open class Catalog(private val read: suspend (String) -> CatalogPage) : CatalogRepository {
        override suspend fun search(context: RequestContext, query: String, cursor: PageCursor?) = read(query)
        override suspend fun categories(context: RequestContext, query: CategoryQuery, cursor: PageCursor?) = CatalogPage(Page(emptyList<Drama>()))
        override suspend fun searchDiscovery(context: RequestContext) = SearchDiscovery(emptyList(), emptyList())
        override suspend fun suggestions(context: RequestContext, query: String) = emptyList<SearchSuggestion>()
        override suspend fun recommendations(context: RequestContext, channel: RecommendationChannel, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun ranks(context: RequestContext, query: RankQuery, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun newSeries(context: RequestContext, query: NewSeriesQuery, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun calendar(context: RequestContext, query: CalendarQuery, cursor: PageCursor?): CatalogPage = error("Unused")
        override suspend fun radar(context: RequestContext, forceRefresh: Boolean): RadarSnapshot = error("Unused")
    }
    private fun settings(): SettingsRepository = object : SettingsRepository {
        override val preferences = MutableStateFlow(AppPreferences())
        override val searchHistory = MutableStateFlow(emptyList<String>())
        override suspend fun initialize() = MigrationReport(true, emptySet())
        override suspend fun update(change: PreferenceChange) = Unit
        override suspend fun recordSearch(query: String) = Unit
        override suspend fun removeSearch(query: String) = Unit
        override suspend fun clearSearchHistory() = Unit
        override suspend fun markAnnouncementRead(id: String) = Unit
        override suspend fun isAnnouncementRead(id: String) = false
    }
    private class Phone(
        private val acquire: suspend (Int) -> Unit = {},
        private val acknowledge: suspend (String) -> Unit = {},
    ) : PhoneInputRepository {
        val mutable = MutableStateFlow(PhoneInputState(
            bookmark = PhoneSearchBookmark("http://tv/search/stable/", "stable-bookmark-qr", 9978),
            editor = PhoneInputSession("foreign-editor", PhoneInputPurpose.PHONE_NUMBER, PhoneInputPhase.WAITING, "foreign-qr", 300_000),
        ))
        override val state = mutable.asStateFlow()
        val pending = MutableSharedFlow<PhoneInputSubmission>(extraBufferCapacity = 10)
        override val submissions = pending.asSharedFlow()
        val events = mutableListOf<String>()
        val renewed = mutableListOf<String>()
        val released = mutableListOf<String>()
        val acknowledged = mutableListOf<Pair<String, String>>()
        val editorCancels = mutableListOf<String>()
        var editorStarts = 0
        private var count = 0
        override suspend fun initialize() = Unit
        override suspend fun acquireSearchLease(): PhoneInputLease {
            val index = ++count
            val id = "lease-$index"
            events += "acquire:$id"
            acquire(index)
            return PhoneInputLease(id, PhoneInputPurpose.SEARCH, 10_000).also { mutable.update { state -> state.copy(foregroundLease = it) } }
        }
        override suspend fun renewSearchLease(leaseId: String): PhoneInputLease {
            renewed += leaseId
            return requireNotNull(mutable.value.foregroundLease).also { check(it.id == leaseId) }
        }
        override suspend fun releaseSearchLease(leaseId: String) {
            events += "release:$leaseId"
            released += leaseId
            mutable.update { if (it.foregroundLease?.id == leaseId) it.copy(foregroundLease = null) else it }
        }
        override suspend fun startEditor(purpose: PhoneInputPurpose, initialValue: String, countryCode: String): PhoneInputSession {
            editorStarts++
            error("Search must use its bookmark rather than an editor")
        }
        override suspend fun cancelEditor(sessionId: String) { editorCancels += sessionId }
        override suspend fun acknowledge(submissionId: String, sessionId: String) {
            acknowledge(submissionId)
            acknowledged += submissionId to sessionId
        }
        override suspend fun close() = error("Search cannot close the shared repository")
    }
    /** Unused capabilities fail immediately rather than quietly emulating success. */
    private fun phone(): PhoneInputRepository = Proxy.newProxyInstance(PhoneInputRepository::class.java.classLoader, arrayOf(PhoneInputRepository::class.java)) { _, method, _ ->
        when (method.name) { "getState" -> MutableStateFlow(PhoneInputState()); "getSubmissions" -> emptyFlow<PhoneInputSubmission>(); else -> error("Unexpected phone operation ${method.name}") }
    } as PhoneInputRepository
    private fun navigator(): Navigator = Proxy.newProxyInstance(Navigator::class.java.classLoader, arrayOf(Navigator::class.java)) { _, method, _ -> error("Unexpected navigation ${method.name}") } as Navigator
}

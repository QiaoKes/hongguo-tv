package rocks.aston.hongguotv

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.NetworkException

/** Opt-in guest reads through the real composition root. No activity or existing account is used. */
@RunWith(AndroidJUnit4::class)
class NativeCatalogReadSmokeTest {
    private val outcomes = mutableListOf<JSONObject>()
    private var domainReads = 0

    @Test fun guestCatalogReadPathsUseRealProtocols() {
        assumeTrue("Pass instrumentation argument liveReads=true to permit public network reads",
            InstrumentationRegistry.getArguments().getString("liveReads") == "true")
        runBlocking {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val candidateArgument = InstrumentationRegistry.getArguments().getString("actorCandidateId")
            val explicitActorCandidate = candidateArgument?.takeIf(::validId)
            if (candidateArgument != null && explicitActorCandidate == null) failed("actor.candidate", "INVALID_CANDIDATE_ID")
            val isolated = IsolatedContext(instrumentation.targetContext)
            var container: AppContainer? = null
            try {
                val completed = withTimeoutOrNull(180_000L) {
                    val app = step("guest.initialize", networkRead = false) {
                        structural(Build.VERSION.SDK_INT >= 34 && isolated.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK), "ANDROID_TV_14_REQUIRED")
                        withContext(Dispatchers.Main.immediate) { AppContainer(isolated) }
                            .also { container = it; it.accounts.initialize() }
                    } ?: return@withTimeoutOrNull
                    val owner = app.accounts.currentContext()
                    structural(owner.isGuest, "GUEST_CONTEXT_REQUIRED")
                    val catalog: CatalogRepository = app.catalog
                    val series: SeriesRepository = app.series
                    val actors: ActorRepository = app.actors

                    val recommended = step("recommendations.first", metrics = ::pageMetrics) {
                        catalog.recommendations(owner, RecommendationChannel.RECOMMENDED).also { validatePage(it.page, true) }
                    }
                    val category = step("categories.default", metrics = ::pageMetrics) {
                        catalog.categories(owner, CategoryQuery()).also {
                            validatePage(it.page, true)
                            structural(it.filters.isNotEmpty(), "CATEGORY_SELECTORS_MISSING")
                            validateFilters(it.filters)
                        }
                    }
                    val seed = category?.page?.items?.firstOrNull { it.actorId == null }
                        ?: recommended?.page?.items?.firstOrNull { it.actorId == null }
                    val query = seed?.title?.let { it.substring(0, it.offsetByCodePoints(0, minOf(24, it.codePointCount(0, it.length)))) } ?: "修仙"
                    val search = step("search.first", metrics = ::pageMetrics) {
                        catalog.search(owner, query).also { validatePage(it.page, true) }
                    }
                    val suggestions = step("search.suggestions", metrics = { hintMetrics(counts("itemCount" to it.size), it.mapNotNull(SearchSuggestion::drama)) }) {
                        catalog.suggestions(owner, query).also { rows -> rows.forEach {
                            structural(it.key.isNotBlank() && it.name.isNotBlank(), "SUGGESTION_FIELDS")
                            if (it.kind == SuggestionKind.ACTOR) structural(validId(it.actorId), "ACTOR_ID")
                            it.drama?.let(::validateDrama)
                        } }
                    }
                    step("search.discovery", metrics = {
                        hintMetrics(counts("guessCount" to it.guesses.size, "boardCount" to it.boards.size), (it.guesses + it.boards.flatMap(SearchHotBoard::items)).map(SearchHotItem::drama))
                    }) {
                        catalog.searchDiscovery(owner).also {
                            structural(it.guesses.isNotEmpty() || it.boards.isNotEmpty(), "SEARCH_DISCOVERY_EMPTY")
                            val rows = it.guesses + it.boards.flatMap(SearchHotBoard::items)
                            it.boards.forEach { board -> structural(board.id.isNotBlank() && board.items.isNotEmpty(), "SEARCH_BOARD_FIELDS") }
                            rows.forEach { row ->
                                if (row.query.isNullOrBlank()) validateDrama(row.drama)
                                else structural(row.drama.title.isNotBlank(), "SEARCH_QUERY_TITLE")
                            }
                        }
                    }
                    val ranks = step("ranks.default", metrics = ::rankMetrics) {
                        catalog.ranks(owner, RankQuery()).also {
                            validatePage(it.page, true)
                            structural(it.ranks.isNotEmpty(), "RANK_SELECTORS_MISSING")
                            validateRanks(it.ranks)
                        }
                    }
                    step("radar.fresh", limitMs = 25_000, metrics = {
                        counts("rankBucketCount" to it.ranks.size, "rankItemCount" to it.ranks.values.sumOf { bucket -> bucket.items.size }, "growthItemCount" to (it.growth?.items?.size ?: 0))
                    }) {
                        catalog.radar(owner, forceRefresh = true).also { snapshot ->
                            structural(!snapshot.ranksStale && !snapshot.growthStale, "RADAR_PARTIAL_OR_STALE")
                            structural(snapshot.ranks.keys == RadarRankKind.entries.toSet(), "RADAR_BUCKETS")
                            snapshot.ranks.values.forEach { bucket ->
                                structural(isoDate(bucket.date) && bucket.items.isNotEmpty(), "RADAR_RANK_FIELDS")
                                bucket.items.forEach { structural(validId(it.seriesId) && it.rank > 0 && it.title.isNotBlank(), "RADAR_RANK_ITEM") }
                            }
                            val growth = snapshot.growth
                            structural(growth != null && isoDate(growth.date) && growth.items.isNotEmpty(), "RADAR_GROWTH_FIELDS")
                            growth!!.items.forEach { structural(validId(it.seriesId) && it.title.isNotBlank() && it.heatRate.isFinite(), "RADAR_GROWTH_ITEM") }
                        }
                    }
                    val newSeries = step("new.default", metrics = ::pageMetrics) {
                        catalog.newSeries(owner, NewSeriesQuery()).also { validatePage(it.page, true) }
                    }
                    step("calendar.default", metrics = ::pageMetrics) {
                        catalog.calendar(owner, CalendarQuery()).also {
                            validatePage(it.page, false)
                            val schema = it.calendar
                            structural(schema != null && schema.dates.isNotEmpty(), "CALENDAR_SCHEMA_MISSING")
                            structural(schema!!.dates.all(::calendarDate), "CALENDAR_DATES")
                            structural(schema.defaultDate?.let(::calendarDate) == true && schema.currentDate?.let(::calendarDate) == true, "CALENDAR_DEFAULT_DATES")
                            structural(it.onlineTotal?.let { total -> total >= 0 } != false, "CALENDAR_ONLINE_TOTAL")
                            structural(it.offlineTotal?.let { total -> total >= 0 } != false, "CALENDAR_OFFLINE_TOTAL")
                        }
                    }

                    // Follow only cursors returned above. Missing cursors are explicitly untested continuations.
                    nextPage("recommendations.next", recommended) { cursor -> catalog.recommendations(owner, RecommendationChannel.RECOMMENDED, cursor) }
                    nextPage("categories.next", category) { cursor -> catalog.categories(owner, CategoryQuery(), cursor) }
                    nextPage("search.next", search) { cursor -> catalog.search(owner, query, cursor) }

                    val candidates = listOfNotNull(category, newSeries, ranks, recommended, search)
                        .flatMap { it.page.items }.filter { validId(it.seriesId) && it.actorId == null && it.contentType == "1004" }
                        .distinctBy(Drama::seriesId).take(2)
                    val details = mutableListOf<SeriesDetail>()
                    for ((index, candidate) in candidates.withIndex()) {
                        if (index > 0 && details.any { it.actors.isNotEmpty() }) break
                        step(if (index == 0) "detail.primary" else "detail.actor_probe", limitMs = 25_000, metrics = {
                            hintMetrics(counts("episodeCount" to it.episodes.size, "actorCount" to it.actors.size, "relatedCount" to it.related.size), listOf(it.drama) + it.related)
                        }) {
                            series.detail(owner, candidate.seriesId, candidate.contentType).also {
                                validateDrama(it.drama)
                                structural(it.drama.seriesId == candidate.seriesId, "DETAIL_IDENTITY")
                                structural(it.episodes.isNotEmpty(), "EPISODES_EMPTY")
                                structural(it.episodes.map(Episode::index).distinct().size == it.episodes.size, "EPISODE_INDEX_DUPLICATE")
                                it.episodes.forEach { episode -> structural(episode.index > 0 && validId(episode.videoId), "EPISODE_FIELDS") }
                                it.actors.forEach { actor -> structural(validId(actor.id) && actor.name.isNotBlank(), "ACTOR_FIELDS") }
                                it.related.forEach(::validateDrama)
                            }
                        }?.let(details::add)
                    }
                    val detailActor = details.flatMap(SeriesDetail::actors).firstOrNull()?.id
                    val suggestionActor = suggestions?.firstOrNull { it.kind == SuggestionKind.ACTOR && validId(it.actorId) }?.actorId
                    val defaultRankActor = ranks?.page?.items?.firstNotNullOfOrNull(Drama::actorId)
                    var actorId = detailActor ?: suggestionActor ?: defaultRankActor
                    var actorSource = when {
                        detailActor != null -> "detail"
                        suggestionActor != null -> "search_suggestion"
                        defaultRankActor != null -> "default_rank"
                        else -> "NONE"
                    }
                    if (actorId == null) {
                        // Default drama rankings and a valid detail need not contain actors.
                        // Select a real actor rank only when its parent/child came from this run.
                        val actorRank = actorRankQuery(ranks?.ranks.orEmpty())
                        if (actorRank == null) {
                            if (explicitActorCandidate == null) blocked("ranks.actor", "ACTOR_RANK_SELECTOR_MISSING")
                            else record(counts().put("endpoint", "ranks.actor").put("status", "NOT_APPLICABLE").put("kind", "NO_SELECTOR_EXPLICIT_CANDIDATE"))
                        }
                        else {
                            val actorPage = step("ranks.actor", metrics = {
                                pageMetrics(it).put("actorItemCount", it.page.items.count { item -> validId(item.actorId) })
                            }) {
                                catalog.ranks(owner, actorRank).also {
                                    validatePage(it.page, true)
                                    structural(it.page.items.any { item -> validId(item.actorId) }, "ACTOR_RANK_ITEMS_MISSING")
                                }
                            }
                            actorId = actorPage?.page?.items?.firstNotNullOfOrNull(Drama::actorId)
                            if (actorId != null) actorSource = "actor_rank"
                        }
                    }
                    if (actorId == null && explicitActorCandidate != null) {
                        actorId = explicitActorCandidate
                        actorSource = "explicit_candidate"
                    }
                    val selectedActorId = actorId
                    if (selectedActorId == null) blocked("actor.works", "NO_ACTOR_IN_CURRENT_RESPONSES")
                    else step("actor.works", source = actorSource, metrics = { hintMetrics(counts("itemCount" to it.works.items.size), it.works.items) }) {
                        actors.works(owner, selectedActorId).also {
                            structural(it.actor.id == selectedActorId && it.actor.name.isNotBlank(), "ACTOR_IDENTITY")
                            validatePage(it.works, true)
                        }
                    }
                    structural(app.accounts.currentContext() == owner && owner.isGuest, "GUEST_CONTEXT_CHANGED")
                }
                if (completed == null) failed("suite.deadline", "TIMEOUT")
            } catch (cancel: CancellationException) {
                failed("suite.cancelled", "CANCELLED")
                throw cancel
            } catch (failure: Exception) {
                recordFailure("suite", failure, 0)
            } finally {
                withContext(NonCancellable) {
                    val closeActions: List<suspend () -> Unit> = listOf(
                        { container?.scope?.coroutineContext?.get(Job)?.cancelAndJoin() },
                        { container?.tvHome?.close() },
                        { container?.accounts?.close() },
                        { container?.phoneInput?.close() },
                        { container?.media?.close() },
                        { isolated.clear() },
                    )
                    closeActions.forEach { close -> try { close() } catch (failure: Exception) { recordFailure("cleanup", failure, 0) } }
                    val required = listOf("guest.initialize", "recommendations.first", "categories.default", "search.first", "search.suggestions", "search.discovery", "ranks.default", "radar.fresh", "new.default", "calendar.default", "detail.primary", "actor.works")
                    required.filter { endpoint -> outcomes.none { it.getString("endpoint") == endpoint } }.forEach { blocked(it, "DEPENDENCY_OR_DEADLINE") }
                    try {
                        withContext(Dispatchers.IO) {
                            // Instrumentation runs as the target UID; the test APK data directory
                            // is not necessarily created or writable from this process.
                            val directory = File(instrumentation.targetContext.filesDir, REPORT_DIRECTORY)
                            check(directory.isDirectory || directory.mkdirs())
                            val report = JSONObject().put("runAt", Instant.now().toString()).put("sdk", Build.VERSION.SDK_INT)
                                .put("versionName", BuildConfig.VERSION_NAME).put("versionCode", BuildConfig.VERSION_CODE)
                                .put("domainReadCalls", domainReads).put("outcomes", JSONArray(outcomes))
                            File(directory, REPORT_FILE).writeText(report.toString(2))
                        }
                    } catch (_: Exception) {
                        // Preserve earlier endpoint failures (or cancellation) if export fails.
                        failed("report.write", "REPORT_WRITE_FAILED")
                    }
                }
            }
            val failures = outcomes.filter { it.optString("status") in setOf("FAIL", "BLOCKED") }
            if (failures.isNotEmpty()) throw AssertionError(failures.joinToString(prefix = "Live guest reads failed: ", separator = ", ") { "${it.getString("endpoint")}:${it.getString("kind")}" })
        }
    }

    private suspend fun nextPage(endpoint: String, first: CatalogPage?, load: suspend (PageCursor) -> CatalogPage) {
        if (first == null) { blocked(endpoint, "FIRST_PAGE_FAILED"); return }
        val cursor = first.page.nextCursor
        if (cursor == null) { record(counts().put("endpoint", endpoint).put("status", "NOT_APPLICABLE").put("kind", "NO_CURSOR")); return }
        step(endpoint, metrics = ::pageMetrics) {
            load(cursor).also {
                validatePage(it.page, false)
                structural(it.page.nextCursor == null || it.page.nextCursor != cursor, "CURSOR_DID_NOT_ADVANCE")
            }
        }
    }

    private suspend fun <T : Any> step(endpoint: String, limitMs: Long = 18_000, networkRead: Boolean = true, source: String? = null, metrics: (T) -> JSONObject = { counts() }, load: suspend () -> T): T? {
        val started = SystemClock.elapsedRealtime()
        if (networkRead) { structural(domainReads < 16, "READ_BUDGET_EXCEEDED"); domainReads++ }
        return try {
            val result = withTimeoutOrNull(limitMs) { load() }
            val elapsed = SystemClock.elapsedRealtime() - started
            if (result == null) { failed(endpoint, "TIMEOUT", elapsed, source); null }
            else { record(metrics(result).put("endpoint", endpoint).put("status", "PASS").put("elapsedMs", elapsed).apply { source?.let { put("source", it) } }); result }
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: Exception) { recordFailure(endpoint, failure, SystemClock.elapsedRealtime() - started, source); null }
    }

    private fun recordFailure(endpoint: String, failure: Exception, elapsed: Long, source: String? = null) {
        val kind = when (failure) {
            is AppException -> "DOMAIN_${failure.failure.kind.name}"
            is NetworkException -> "NETWORK_${failure.kind.name}"
            is StructureFailure -> failure.reason
            else -> "UNEXPECTED_ERROR"
        }
        val status = when (failure) { is AppException -> failure.failure.httpStatus; is NetworkException -> failure.status; else -> null }
        record(counts().put("endpoint", endpoint).put("status", "FAIL").put("kind", kind).put("elapsedMs", elapsed).apply {
            status?.let { put("httpStatus", it) }; source?.let { put("source", it) }
        })
    }
    private fun failed(endpoint: String, kind: String, elapsed: Long = 0, source: String? = null) = record(counts().put("endpoint", endpoint).put("status", "FAIL").put("kind", kind).put("elapsedMs", elapsed).apply { source?.let { put("source", it) } })
    private fun blocked(endpoint: String, kind: String) = record(counts().put("endpoint", endpoint).put("status", "BLOCKED").put("kind", kind))
    private fun record(outcome: JSONObject) { outcomes += outcome; Log.i("HongguoLiveRead", outcome.toString()) }
    private fun counts(vararg values: Pair<String, Int>) = JSONObject().apply { values.forEach { (key, count) -> put(key, count) } }
    private fun pageMetrics(value: CatalogPage) = hintMetrics(counts("itemCount" to value.page.items.size, "selectorCount" to value.filters.size, "rankSelectorCount" to value.ranks.size), value.page.items)
        .put("hasMore", value.page.hasMore).put("cursorType", value.page.nextCursor?.javaClass?.simpleName ?: "NONE")
    private fun hintMetrics(metrics: JSONObject, dramas: List<Drama>): JSONObject {
        val hints = dramas.flatMap { (listOfNotNull(it.videoId) + it.videoIds).distinct() }
        val numeric = hints.count { it.all(Char::isDigit) }
        return metrics.put("metadataHintFormats", counts("numeric" to numeric, "opaque" to (hints.size - numeric)))
    }
    private fun rankMetrics(value: CatalogPage) = pageMetrics(value)
        .put("rankSelectorIds", JSONArray(value.ranks.mapNotNull { publicRankSelector(it.id) }))
        .put("rankSelectorChildren", publicRankTree(value.ranks))
    private fun publicRankTree(rows: List<RankOption>): JSONArray = JSONArray(rows.mapNotNull { row ->
        publicRankSelector(row.id)?.let { id -> JSONObject().put("id", id).put("children", publicRankTree(row.children)) }
    })
    private fun publicRankSelector(value: String): String? = value.takeIf { it == "all" || it.matches(Regex("ranklist_[a-z0-9_]{1,64}")) }

    private fun validatePage(page: Page<Drama>, requireItems: Boolean) {
        structural(!requireItems || page.items.isNotEmpty(), "PAGE_EMPTY")
        structural(page.hasMore == (page.nextCursor != null), "PAGE_CURSOR_CONTRACT")
        structural(page.total?.let { it >= 0 } != false, "PAGE_TOTAL")
        structural(page.items.map(Drama::seriesId).distinct().size == page.items.size, "PAGE_DUPLICATE_ID")
        page.nextCursor?.let { cursor ->
            structural(cursor.queryKey.isNotBlank(), "CURSOR_QUERY_MISSING")
            val advances = when (cursor) {
                is PageCursor.Category -> cursor.offset > 0
                is PageCursor.Recommendation -> cursor.offset > 0 && cursor.cellId.isNotBlank()
                is PageCursor.Rank -> cursor.offset > 0
                is PageCursor.NewSeries -> cursor.offset > 0
                is PageCursor.SearchApp -> cursor.offset > 0
                is PageCursor.SearchWeb -> cursor.consumedPages > 0
                is PageCursor.Subscription -> cursor.offset > 0 || (cursor.subscribeOffset ?: 0) > 0
                is PageCursor.Opaque -> false
            }
            structural(advances, "CURSOR_FIELDS")
        }
        page.items.forEach(::validateDrama)
    }
    private fun validateDrama(value: Drama) {
        structural(if (value.actorId != null) validId(value.actorId) && value.seriesId == "actor-${value.actorId}" else validId(value.seriesId), "DRAMA_ID")
        structural(value.title.isNotBlank() && value.contentType.isNotBlank() && value.episodeCount >= 0, "DRAMA_FIELDS")
        // Catalog hints are opaque metadata, not a playback directory. Actual episode IDs
        // remain strictly numeric in the detail assertion before playback can use them.
        structural(value.videoId?.let(::validMetadataHint) != false && value.videoIds.all(::validMetadataHint), "DRAMA_VIDEO_HINT")
    }
    private fun validateFilters(rows: List<FilterRow>) = rows.forEach { row ->
        structural(row.type.isNotBlank() && row.label.isNotBlank() && row.options.isNotEmpty(), "FILTER_FIELDS")
        structural(row.options.all { it.label.isNotBlank() } && row.options.map(FilterOption::id).distinct().size == row.options.size, "FILTER_OPTIONS")
    }
    private fun validateRanks(rows: List<RankOption>) { rows.forEach { structural(it.label.isNotBlank(), "RANK_FIELDS"); validateFilters(it.panels); validateFilters(it.backgrounds); validateRanks(it.children) } }
    private fun actorRankQuery(rows: List<RankOption>): RankQuery? {
        for (parent in rows) {
            if (parent.id == "ranklist_celebrity") {
                val child = parent.children.firstOrNull { it.id == "ranklist_actor_fans" }
                if (child != null) return RankQuery(rankId = parent.id, subRankId = child.id)
            }
            actorRankQuery(parent.children)?.let { return it }
        }
        return null
    }
    private fun validId(value: String?) = value != null && value.isNotEmpty() && value.length <= 30 && value.all(Char::isDigit) && value.any { it != '0' }
    private fun validMetadataHint(value: String) = value.isNotBlank() && value.length <= 512 && value.none(Char::isISOControl)
    private fun isoDate(value: String) = runCatching { LocalDate.parse(value) }.isSuccess
    private fun calendarDate(value: String) = value.matches(Regex("[0-9]{8}")) && runCatching { LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE) }.isSuccess
    private fun structural(condition: Boolean, reason: String) { if (!condition) throw StructureFailure(reason) }
    private class StructureFailure(val reason: String) : Exception()

    /** The updater starts in the real constructor; isolate preferences and suppress its auto check. */
    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val prefix = "live_read_${UUID.randomUUID()}_"
        private val preferences = mutableSetOf<String>()
        private val root = File(base.cacheDir, prefix).apply { check(mkdirs()) }
        init { check(getSharedPreferences("HongguoTVUpdates", MODE_PRIVATE).edit().putLong("last_auto_attempt", System.currentTimeMillis()).commit()) }
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = prefix + name
            synchronized(preferences) { preferences += isolatedName }
            return baseContext.getSharedPreferences(isolatedName, mode)
        }
        fun clear() { synchronized(preferences) { preferences.forEach(baseContext::deleteSharedPreferences) }; check(root.deleteRecursively()) }
    }

    companion object {
        private const val REPORT_DIRECTORY = "native-live-read-validation"
        private const val REPORT_FILE = "native-live-read-result.json"
    }
}

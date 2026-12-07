package rocks.aston.hongguotv.core.data.library

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.data.notifications.NotificationStore
import rocks.aston.hongguotv.core.data.statistics.WatchStatisticsStore
import rocks.aston.hongguotv.core.data.storage.AtomicJsonStore
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class LibraryRemoteTest {
    private val context = RequestContext("7123456789012345678", 1)
    private val credentials = object : CredentialProvider {
        override suspend fun snapshot(context: RequestContext) = CredentialSnapshot(context, PassportDevice("123", "456", "cdid", "udid", "open", 1), emptyMap(), "test-token", true)
        override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) = Unit
    }

    @Test fun partialHistorySnapshotNeverErasesLocalFavoritesOrFlushesOutbox() = runTest {
        val server = MockWebServer(); val root = Files.createTempDirectory("library-remote").toFile()
        try {
            server.start()
            val api = HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/')))
            val disk = AtomicJsonStore(root); val store = LibraryStore(disk, { context }, { 1000 }); val remote = LibraryRemote(api, credentials)
            val drama = Drama("7351234567890123456", "本地收藏")
            store.favorite(context, drama, true)
            val payload = """{"code":0,"data":{"data_list":[{"book_id_str":"7351234567890123456","book_name":"云端剧集","vid":"7351234567890123457","vid_index":1,"read_timestamp_ms":2000,"current_play_position":0,"duration":60000}],"has_more":true,"next_offset":500}}"""
            server.enqueue(MockResponse().setBody(payload)); server.enqueue(MockResponse().setBody(payload))
            val repository = NativeLibraryRepository(store, remote, WatchStatisticsStore(disk, { context }), NotificationStore(disk, remote, { context }), { context }, this)
            // This integration crosses real disk/OkHttp workers. Its production timeout must
            // use a real dispatcher; runTest otherwise advances three virtual minutes while
            // the first disk read is still returning. A shorter real test deadline also
            // fails a genuine lock/network stall instead of hiding it behind a longer wait.
            try {
                withContext(Dispatchers.Default) { withTimeout(10_000) { repository.synchronize(context) } }
                fail("repeated partial snapshot must fail")
            } catch(error: AppException) { assertEquals(FailureKind.INVALID_DATA, error.failure.kind) }
            assertEquals(1000L, store.entries(context).single().favoriteAtMs)
            assertEquals(1, repository.state.value.sync.pendingCount)
            assertEquals(SyncFailureStage.PULL, repository.state.value.sync.failureStage)
            assertEquals(2, server.requestCount)
            val requests = List(2) { checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
            assertEquals(listOf("0", "500"), requests.map { it.requestUrl!!.queryParameter("offset") })
            assertTrue(requests.all { it.method == "GET" && it.requestUrl!!.encodedPath == "/reading/bookapi/read_history/list/v" })
        } finally { server.shutdown(); root.deleteRecursively() }
    }

    @Test fun confirmedVideoLikeUsesVidIdentityAndRejectsMissingOrNestedFailure() = runTest {
        val server = MockWebServer()
        try {
            server.start(); val remote = LibraryRemote(HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'))), credentials)
            server.enqueue(MockResponse().setBody("""{"message":"success","data":{}}"""))
            try { remote.setLike(context, "7351234567890123456", "7351234567890123457", true); fail("missing code accepted") } catch (_: AppException) { }
            val first = server.takeRequest(); val body = Json.parseToJsonElement(first.body.readUtf8()).jsonObject
            assertEquals("7351234567890123457", body.getValue("object_id").jsonPrimitive.content)
            assertEquals("7351234567890123456", body.getValue("business_param").jsonObject.getValue("video_id").jsonPrimitive.content)
            assertEquals("3", body.getValue("action_type").jsonPrimitive.content)
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"error_code":9}}"""))
            try { remote.setLike(context, "7351234567890123456", "7351234567890123457", true); fail("nested failure accepted") } catch (_: AppException) { }
            server.enqueue(MockResponse().setBody("""{"code":101045,"data":{}}"""))
            remote.setLike(context, "7351234567890123456", "7351234567890123457", true)
        } finally { server.shutdown() }
    }

    @Test fun popupSeenUpgradeDoesNotMarkInboxRead() = runTest {
        val root = Files.createTempDirectory("notification-seen").toFile()
        try {
            val disk = AtomicJsonStore(root); val remote = LibraryRemote(HongguoApi(), credentials); val inbox = NotificationStore(disk, remote, { context })
            disk.write("accounts/${context.ownerId}/notifications.json", Json.parseToJsonElement("""{"version":1,"follow_snapshots":{},"reservation_snapshots":{},"items":[{"id":"follow:1:2:3","kind":"follow_update","title":"剧集","message":"更新","created_at":1000,"read":false}],"last_check_at":1000}""").jsonObject)
            disk.write("web-preferences.json", buildJsonObject { put("hongguo-notification-seen:${context.ownerId}", "[\"follow:1:2:3\"]") })
            val value = inbox.inbox(context, false)
            assertTrue(value.items.single().popupSeen); assertFalse(value.items.single().read); assertEquals(1, value.unreadCount)
            inbox.markRead(context, emptySet()); assertEquals(0, inbox.inbox(context, false).unreadCount)
        } finally { root.deleteRecursively() }
    }

    @Test fun cancellationAfterAtomicCommitBeginsStillPublishesCommittedLocalState() = runTest {
        val root = Files.createTempDirectory("library-cancel-commit").toFile()
        val reachedCommit = CountDownLatch(1); val release = CountDownLatch(1)
        try {
            val disk = AtomicJsonStore(root, beforeReplace = { reachedCommit.countDown(); check(release.await(5, TimeUnit.SECONDS)) })
            val store = LibraryStore(disk, { context }, { 1234 }); val remote = LibraryRemote(HongguoApi(), credentials)
            val repository = NativeLibraryRepository(store, remote, WatchStatisticsStore(disk, { context }), NotificationStore(disk, remote, { context }), { context }, backgroundScope)
            val mutation = launch { repository.setFavorite(context, Drama("7351234567890123456", "已提交收藏"), true) }
            assertTrue(withContext(Dispatchers.IO) { reachedCommit.await(5, TimeUnit.SECONDS) })
            mutation.cancel(); release.countDown(); mutation.join()
            assertEquals(1234L, repository.state.value.entries.single().favoriteAtMs)
            assertEquals(1234L, store.entries(context).single().favoriteAtMs)
        } finally { release.countDown(); root.deleteRecursively() }
    }

    /** Port of lists_test.go TestReservationPaginationCarriesServerSession. */
    @Test fun emptyReservationPageCarriesAdvancingOffsetAndServerSession() = runBlocking {
        MockWebServer().use { server ->
            val remote = LibraryRemote(HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'))), credentials)
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"has_more":true,"next_offset":20,"session_id":"server-session","subscribe_items":[]}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"has_more":false,"next_offset":40,"session_id":"server-session","subscribe_items":[]}}"""))
            val first = remote.reservationPage(context, upcoming = false)
            assertTrue(first.items.isEmpty()); assertTrue(first.hasMore)
            val cursor = first.nextCursor as PageCursor.Subscription
            assertEquals(20L, cursor.offset); assertEquals("server-session", cursor.sessionId)
            val second = remote.reservationPage(context, upcoming = false, offset = cursor.offset, session = cursor.sessionId)
            assertTrue(second.items.isEmpty()); assertFalse(second.hasMore)
            val initial = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).requestUrl!!
            val continuation = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).requestUrl!!
            assertNull(initial.queryParameter("session_id")); assertEquals("0", initial.queryParameter("offset"))
            assertEquals("server-session", continuation.queryParameter("session_id")); assertEquals("20", continuation.queryParameter("offset"))
            listOf(initial, continuation).forEach { url ->
                assertEquals("13", url.queryParameter("tab_type")); assertEquals("0", url.queryParameter("subscribe_offset")); assertEquals("true", url.queryParameter("is_online"))
            }
        }
    }

    @Test fun emptyReservationPageWithoutCursorProgressIsRejected() = runBlocking {
        MockWebServer().use { server ->
            val remote = LibraryRemote(HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'))), credentials)
            listOf("""{"has_more":true,"next_offset":20,"subscribe_items":[]}""", """{"has_more":true,"subscribe_items":[]}""").forEach { data ->
                server.enqueue(MockResponse().setBody("""{"code":0,"data":$data}"""))
                try { remote.reservationPage(context, upcoming = true, offset = 20); fail("stalled empty page accepted") }
                catch(error: AppException) { assertEquals(FailureKind.INVALID_DATA, error.failure.kind) }
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun populatedReservationPageKeepsOfficialFallbackStrideWhenCursorIsOmitted() = runBlocking {
        MockWebServer().use { server ->
            val remote = LibraryRemote(HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/'))), credentials)
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"has_more":true,"subscribe_items":[{"item_id":"7692049770637954110","is_online":true,"subscribe_data":{"series_id":"7690163276214176792","title":"已上线剧","episode_cnt":80}}]}}"""))
            val page = remote.reservationPage(context, upcoming = false, offset = 20)
            assertEquals(1, page.items.size); assertTrue(page.hasMore)
            assertEquals(40L, (page.nextCursor as PageCursor.Subscription).offset)
            assertFalse(page.items.single().upcoming)
        }
    }
}

package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class SeasonContinuationTest {
    private val context = RequestContext("9", 1)
    private val credentials = object : CredentialProvider {
        override suspend fun snapshot(context: RequestContext) = CredentialSnapshot(context,
            PassportDevice("123", "456", "cdid", "udid", "open", 1), mapOf("sessionid" to "secret"), "secret", true)
        override suspend fun commitResponse(snapshot: CredentialSnapshot, cookies: Map<String, String?>, token: String?) = Unit
    }
    private fun repository(server: MockWebServer): NativeSeriesRepository {
        val base = server.url("/").toString().trimEnd('/')
        return NativeSeriesRepository(HongguoApi(SignedApiClient(apiBase = base, websiteBase = base, deviceBase = base)), credentials, { context })
    }
    private fun MockWebServer.rows(rows: String, related: Boolean = false) {
        val block = if (related) "\"show_type\":547," else ""
        enqueue(MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"code":0,"data":[{$block"video_data":[$rows]}]}"""))
    }
    private fun season(id: String, number: Int, extra: String = "") =
        """{"series_id":"$id","title":"剧第${number}季","content_type":1004,"season_index":$number,"tag_info":{"text":"第${number}季"},"vid":"${id}1","episode_cnt":1$extra}"""

    @Test fun completePrimaryNoNextMayAdvanceHomeRecommendation() = runBlocking {
        MockWebServer().use { server ->
            server.rows(season("1", 1))
            val result = repository(server).continuation(context, "1")
            assertEquals(1, result.currentSeason); assertNull(result.next)
            assertEquals(SeasonContinuationSource.PRIMARY_SELECTOR, result.source)
            assertTrue(result.complete); assertTrue(result.allowRecommendationAdvance)
            val request = server.takeRequest()
            assertEquals("single_col_same_ip_series", request.requestUrl!!.queryParameter("from"))
            assertEquals("secret", request.getHeader("X-Tt-Token"))
        }
    }
    @Test fun primaryUpcomingSuccessorIsReturnedWithoutSkippingToLaterPlayable() = runBlocking {
        MockWebServer().use { server ->
            server.rows(listOf(season("1", 1), season("2", 2, """, "subscribe_item":{"item_id":"222","is_subscribed":true}"""), season("3", 3)).joinToString(","))
            val result = repository(server).continuation(context, "1")
            val next = result.next!!
            assertEquals("2", next.drama.seriesId); assertTrue(next.drama.upcoming); assertTrue(next.drama.reserved)
            assertEquals("2", next.drama.reservationId); assertFalse(next.playable)
            assertTrue(result.complete); assertFalse(result.allowRecommendationAdvance)
        }
    }
    @Test fun missingCurrentUsesReciprocalRelationshipOnlyForItsNumber() = runBlocking {
        MockWebServer().use { server ->
            // The relationship response deliberately offers season 3. It cannot replace selector season 2.
            server.rows(season("2", 2))
            server.rows(season("3", 3))
            server.rows(season("1", 1))
            val result = repository(server).continuation(context, "1")
            assertEquals(1, result.currentSeason); assertEquals("2", result.next!!.drama.seriesId)
            assertTrue(result.complete); assertFalse(result.allowRecommendationAdvance)
            server.takeRequest()
            val relation = server.takeRequest(); val reciprocal = server.takeRequest()
            assertEquals("series_short_play_info", relation.requestUrl!!.queryParameter("from"))
            assertEquals("3", reciprocal.requestUrl!!.queryParameter("book_id"))
            assertEquals(relation.requestUrl!!.queryParameter("device_id"), reciprocal.requestUrl!!.queryParameter("device_id"))
            assertNull(relation.getHeader("Cookie")); assertNull(relation.getHeader("X-Tt-Token"))
        }
    }
    @Test fun primaryGapIsAnErrorRatherThanSkippingOrAdvancingFeed() = runBlocking {
        MockWebServer().use { server ->
            server.rows("${season("1", 1)},${season("3", 3)}")
            try { repository(server).continuation(context, "1"); fail("Expected missing exact successor") }
            catch (error: AppException) { assertEquals(FailureKind.INVALID_DATA, error.failure.kind) }
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun relatedNoNextDoesNotAuthorizeRecommendationAutoplay() = runBlocking {
        MockWebServer().use { server ->
            server.rows("")
            server.rows(season("1", 1), related = true)
            server.rows(season("2", 2), related = true)
            val result = repository(server).continuation(context, "2")
            assertEquals(2, result.currentSeason); assertNull(result.next)
            assertEquals(SeasonContinuationSource.RELATED_RELATION, result.source)
            assertFalse(result.complete); assertFalse(result.allowRecommendationAdvance)
            server.takeRequest(); val related = server.takeRequest()
            assertEquals("123", related.requestUrl!!.queryParameter("device_id"))
            assertEquals("detail_page_more_related", related.requestUrl!!.queryParameter("from"))
            assertEquals("72232", related.requestUrl!!.queryParameter("pv_player"))
            assertEquals("false", related.requestUrl!!.queryParameter("reader_single_col_from_ip_strategy"))
            assertNull(related.getHeader("Cookie")); assertNull(related.getHeader("X-Tt-Token"))
        }
    }
    @Test fun verifiedRelatedNextIsPlayableButDoesNotClaimCompleteCatalog() = runBlocking {
        MockWebServer().use { server ->
            server.rows("")
            server.rows(season("2", 2), related = true)
            server.rows(season("1", 1), related = true)
            val result = repository(server).continuation(context, "1")
            assertEquals("2", result.next!!.drama.seriesId); assertTrue(result.next!!.playable)
            assertEquals(SeasonContinuationSource.RELATED_RELATION, result.source)
            assertFalse(result.complete); assertFalse(result.allowRecommendationAdvance)
        }
    }
    @Test fun emptyRelatedIsConfirmedNoRelationRatherThanCompleteCatalog() = runBlocking {
        MockWebServer().use { server ->
            server.rows(""); server.rows("", related = true)
            val result = repository(server).continuation(context, "1")
            assertEquals(SeasonContinuationSource.NO_RELATION, result.source)
            assertNull(result.currentSeason); assertNull(result.next)
            assertFalse(result.complete); assertFalse(result.allowRecommendationAdvance)
        }
    }
    @Test fun standaloneRelationshipKeepsLowestPlayableLaterSeasonSemantics() = runBlocking {
        MockWebServer().use { server ->
            server.rows("${season("1", 1)},${season("3", 3)},${season("4", 4)}")
            assertEquals("3", repository(server).nextSeason(context, "1")!!.drama.seriesId)
        }
    }
}

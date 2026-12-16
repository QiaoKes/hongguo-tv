package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class CatalogProtocolTest {
    private val context=RequestContext("9",1)
    private class Credentials(private val context:RequestContext):CredentialProvider {
        var committedCookies:Map<String,String?> = emptyMap()
        var committedToken:String?=null
        override suspend fun snapshot(context:RequestContext)=CredentialSnapshot(context,PassportDevice("123","456","cdid","udid","open",1),mapOf("sessionid" to "test-cookie"),"test-token",true)
        override suspend fun commitResponse(snapshot:CredentialSnapshot,cookies:Map<String,String?>,token:String?) { committedCookies=cookies;committedToken=token }
    }
    private fun api(server:MockWebServer):HongguoApi {
        val base=server.url("/").toString().trimEnd('/')
        return HongguoApi(SignedApiClient(apiBase=base,websiteBase=base,deviceBase=base))
    }
    private fun MockWebServer.json(body:String)=enqueue(MockResponse().setHeader("Content-Type","application/json").setBody(body))

    @Test fun webFallbackContinuationKeepsSourceAndOmitsCredentials()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":500,"message":"unavailable"}""")
            server.json("""{"searchList":[{"video_data":{"series_id":"1","title":"结果"}}],"hasMore":true,"pageNum":1,"totalPages":2}""")
            server.json("""{"searchList":[],"hasMore":false,"pageNum":2,"totalPages":2}""")
            val repository=NativeCatalogRepository(api(server),Credentials(context),{context})
            val first=repository.search(context,"结果")
            assertTrue(first.page.nextCursor is PageCursor.SearchWeb)
            val second=repository.search(context,"结果",first.page.nextCursor)
            assertFalse(second.page.hasMore)
            assertTrue(server.takeRequest().path!!.startsWith("/reading/bookapi/search/tab/v?"))
            val web=server.takeRequest();assertEquals("/api/search/result",web.requestUrl!!.encodedPath);assertNull(web.getHeader("X-Tt-Token"));assertNull(web.getHeader("Cookie"))
            val continuation=server.takeRequest();assertEquals("2",continuation.requestUrl!!.queryParameter("page"));assertNull(continuation.getHeader("Cookie"))
        }
    }
    @Test fun appContinuationFailureDoesNotSwitchToWebsite()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":{"search_tabs":[{"tab_type":11,"has_more":true,"next_offset":20,"search_id":"id","passback":"opaque","video_data":[]}]}}""")
            server.json("""{"code":500}""")
            val repository=NativeCatalogRepository(api(server),Credentials(context),{context})
            val first=repository.search(context,"关键词")
            assertTrue(first.page.nextCursor is PageCursor.SearchApp)
            try { repository.search(context,"关键词",first.page.nextCursor);fail("Expected continuation failure") } catch(_:AppException) { }
            assertEquals(2,server.requestCount)
            server.takeRequest();val next=server.takeRequest();assertEquals("20",next.requestUrl!!.queryParameter("offset"));assertEquals("opaque",next.requestUrl!!.queryParameter("passback"))
        }
    }
    @Test fun calendarOmitsInitialSubscribeOffsetAndKeepsEmptyAdvancingPages()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":{"has_more":true,"next_offset":0,"calendar_loc_info":{"subscribe_offset":3},"subscribe_items":[]}}""")
            server.json("""{"code":0,"data":{"has_more":false,"next_offset":0,"subscribe_items":[]}}""")
            val repository=NativeCatalogRepository(api(server),Credentials(context),{context})
            val first=repository.calendar(context,CalendarQuery())
            assertTrue(first.page.hasMore);assertTrue(first.page.items.isEmpty())
            repository.calendar(context,CalendarQuery(),first.page.nextCursor)
            assertNull(server.takeRequest().requestUrl!!.queryParameter("subscribe_offset"))
            assertEquals("3",server.takeRequest().requestUrl!!.queryParameter("subscribe_offset"))
        }
    }
    @Test fun responseTokenAndCookieDeletionReachCredentialOwner()=runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setHeader("X-Tt-Token","new-token").setHeader("Set-Cookie","sessionid=; Max-Age=0; Path=/").setBody("""{"code":0,"data":{"cell_view":{"video_data":[]}}}"""))
            val credentials=Credentials(context)
            NativeCatalogRepository(api(server),credentials,{context}).newSeries(context,NewSeriesQuery())
            assertTrue(credentials.committedCookies.containsKey("sessionid"));assertNull(credentials.committedCookies["sessionid"]);assertEquals("new-token",credentials.committedToken)
        }
    }
    @Test fun changedOwnerRejectsReadBeforeNetwork()=runBlocking {
        MockWebServer().use { server->
            val repository=NativeCatalogRepository(api(server),Credentials(context),{RequestContext("10",2)})
            try { repository.search(context,"词");fail("Expected account fence") } catch(e:AppException) { assertEquals(FailureKind.SESSION_CHANGED,e.failure.kind) }
            assertEquals(0,server.requestCount)
        }
    }
    @Test fun danmakuUsesFullDurationAndCurrentVidInPath()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":{"common_list_info":{"total":0,"has_more":false,"cursor":""},"data_list":[]}}""")
            NativeEngagementRepository(api(server),Credentials(context),{context}).discussions(context,DiscussionQuery("1","12",DiscussionKind.DANMAKU,windowStartMs=30000,windowEndMs=60000,durationMs=90000))
            val request=server.takeRequest()
            assertEquals("/novel/commentapi/comment/list/12/v1/",request.requestUrl!!.encodedPath)
            assertEquals("GET", request.method)
            mapOf("comment_source" to "601", "server_channel" to "1000", "comment_type" to "20",
                "count" to "90", "cursor" to "0", "need_danmaku_guide_type" to "24").forEach { (name, value) ->
                assertEquals(value, request.requestUrl!!.queryParameter(name))
            }
            assertEquals("90000",request.requestUrl!!.queryParameter("playlet_item_duration"))
            assertEquals("30000",request.requestUrl!!.queryParameter("start_offset_time"))
        }
    }
    @Test fun categoryUsesUnregisteredOneShotIdentityAndPreservesExplicitAll()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":{"video_data":[],"has_more":false}}""")
            NativeCatalogRepository(api(server),Credentials(context),{context}).categories(context,CategoryQuery("/category/comic-drama",mapOf("genre" to "")))
            val request=server.takeRequest();val body=catalogJson.parseToJsonElement(request.body.readUtf8()).obj()
            assertEquals("/reading/distribution/category/landpage/v/",request.requestUrl!!.encodedPath)
            assertTrue(Regex("[0-9]{19}").matches(request.requestUrl!!.queryParameter("device_id").orEmpty()))
            assertNull(request.getHeader("Cookie"));assertNull(request.getHeader("X-Tt-Token"))
            assertEquals("comic_series",body.s("req_scene"));assertTrue(body.o("select_items").a("genre").isEmpty())
            assertEquals("application/json; charset=utf-8",request.getHeader("Content-Type"))
        }
    }
    @Test fun categoryRotatesOnlyOnEmptyBodyWithoutDeviceRegistration()=runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setBody(""))
            server.json("""{"code":0,"data":{"video_data":[]}}""")
            NativeCatalogRepository(api(server),Credentials(context),{context}).categories(context,CategoryQuery())
            val first=server.takeRequest();val second=server.takeRequest()
            assertEquals(first.requestUrl!!.encodedPath,second.requestUrl!!.encodedPath)
            assertNotEquals(first.requestUrl!!.queryParameter("device_id"),second.requestUrl!!.queryParameter("device_id"))
            assertEquals(2,server.requestCount)
        }
    }
    @Test fun searchDiscoveryRetainsCurrentRegisteredDeviceWithOnlyInstallCookie()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":[]}""")
            NativeCatalogRepository(api(server),Credentials(context),{context}).searchDiscovery(context)
            val request=server.takeRequest()
            assertEquals("123",request.requestUrl!!.queryParameter("device_id"));assertEquals("456",request.requestUrl!!.queryParameter("iid"))
            assertEquals("install_id=456",request.getHeader("Cookie"));assertNull(request.getHeader("X-Tt-Token"))
        }
    }
    @Test fun mobileDirectoryPreservesEpisodeIdentityAndLocks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            val repo = NativeSeriesRepository(api(server), Credentials(context), { context }) { body ->
                assertEquals(preloadBody("1"), body)
                kotlinx.serialization.json.Json.parseToJsonElement(
                    """{"code":0,"data":{"1":{"video_data":{"series_id":"1","episode_cnt":1,"video_list":[{"vid":"7691184456421362713","vid_index":1,"disable_play":true}]}}}}"""
                ) as kotlinx.serialization.json.JsonObject
            }
            val episode = repo.detail(context, "1").episodes.single()
            assertEquals("7691184456421362713", episode.videoId)
            assertTrue(episode.locked)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun emptyMobileDirectoryFallsBackToPublicRequest() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.json("""{"code":0,"data":{"1":{"video_data":{"series_id":"1","episode_cnt":1,"video_list":[{"vid":"11","vid_index":1}]}}}}""")
            val repo = NativeSeriesRepository(api(server), Credentials(context), { context }) {
                throw AppException(AppFailure(FailureKind.INVALID_DATA, "empty", code = "DIRECTORY_EMPTY"))
            }
            assertEquals("11", repo.detail(context, "1").episodes.single().videoId)
            server.takeRequest()
            assertNull(server.takeRequest().getHeader("Cookie"))
        }
    }

    @Test fun emptyPublicDirectoryRetriesOnceAndPreservesLocks() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setBody(""))
            server.json("""{"code":0,"data":{"1":{"video_data":{"series_id":"1","episode_cnt":2,"video_list":[{"vid":"11","vid_index":1},{"vid":"12","vid_index":2,"disable_play":true}]}}}}""")
            val result = NativeSeriesRepository(api(server), Credentials(context), { context }).detail(context,"1")
            assertEquals(listOf("11","12"),result.episodes.map { it.videoId })
            assertTrue(result.episodes.last().locked)
            assertEquals(3,server.requestCount)
        }
    }

    @Test fun directoryUsesOneShotIdentityAndRetainsAppActorsWhenWebsiteHasNone()=runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setBody("""_ROUTER_DATA={"seriesDetail":{"series_id":"1","title":"官网标题","episode_cnt":1,"vid_list":["v1_preview"]}}"""))
            server.json("""{"code":0,"data":{"1":{"video_data":{"series_id":"1","episode_cnt":1,"actors":[{"actor_id":"5","name":"演员"}],"video_list":[{"vid":"11","vid_index":1}]}}}}""")
            val result=NativeSeriesRepository(api(server),Credentials(context),{context}).detail(context,"1")
            assertEquals("官网标题",result.drama.title);assertEquals("5",result.actors.single().id)
            server.takeRequest();val request=server.takeRequest()
            assertTrue(Regex("[0-9]{19}").matches(request.requestUrl!!.queryParameter("device_id").orEmpty()))
            assertNull(request.getHeader("Cookie"));assertNull(request.getHeader("X-Tt-Token"))
        }
    }
}

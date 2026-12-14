package rocks.aston.hongguotv.core.data.catalog

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import rocks.aston.hongguotv.core.model.*

class CatalogMappingTest {
    @Test fun radarCoverRequiresMatchingSeriesAndKnownImageOrigin() {
        val html = """<meta property="og:url" content="https://hongguoduanju.com/detail?series_id=123"/>
            <meta property="og:image" content="https://p3-reading-sign.fqnovelpic.com/novel-pic/abc~large.image"/>"""
        assertEquals("https://p3-novel.byteimg.com/novel-pic/abc~tplv-shrink:120:0.image", radarThumbnail(html, "123"))
        assertNull(radarThumbnail(html, "12"))
        assertNull(radarThumbnail(html.replace("fqnovelpic.com", "example.org"), "123"))
    }
    private fun json(text:String)=catalogJson.parseToJsonElement(text) as JsonObject
    @Test fun availabilityPreservesExplicitFalseAndUnknownAcrossCatalogAndDisk() {
        listOf("false" to false, "true" to true, "null" to null, "\"unknown\"" to null).forEach { (wire, expected) ->
            val drama = normalizeDrama(json("""{"series_id":"1","title":"可播状态","playable":$wire}"""))!!
            assertEquals(expected, drama.playable)
            assertEquals(expected, rocks.aston.hongguotv.core.data.library.LibraryCodec.drama(
                rocks.aston.hongguotv.core.data.library.LibraryCodec.encode(drama)).playable)
        }
        assertNull(normalizeDrama(json("""{"series_id":"1","title":"未声明"}"""))!!.playable)
        val album = normalizeDrama(json("""{"content_type":"1003","album_info":{"album_id":"2","title":"合集","playable":false}}"""))!!
        assertEquals(false, album.playable)
        assertTrue(normalizeDrama(json("""{"series_id":"3","title":"待上新","upcoming":true}"""))!!.upcoming)
        assertFalse(normalizeDrama(json("""{"series_id":"3","title":"未声明"}"""))!!.upcoming)
    }
    @Test fun catalogIdsPreserve31And32AsciiDigitsWithoutNumericConversion() {
        listOf("1".repeat(31),"0".repeat(31)+"1").forEach { id->
            requireId(id)
            val rows=catalogJson.parseToJsonElement("""[{"series_id":"$id","series_title":"长 ID"}]""")
            assertEquals(id,dramas(rows).single().seriesId)
        }
    }
    @Test fun catalogIdsReject33DigitsUnicodeAndAllZero() {
        listOf("1".repeat(33),"１２３","١٢٣","1２3","","0","0".repeat(32)).forEach { id->
            assertFalse(id,id.id())
            assertEquals(FailureKind.INVALID_INPUT,fails { requireId(id) }.failure.kind)
            val rows=catalogJson.parseToJsonElement("""[{"series_id":"$id","series_title":"无效 ID"}]""")
            assertTrue(id,dramas(rows).isEmpty())
        }
    }
    @Test fun preservesIdsAboveDoublePrecisionAndNullableCounts() {
        val drama=normalizeDrama(json("""{"series_id":7453212345678901234,"series_title":"测试","episode_cnt":2,"vid_list":["7453212345678901235","7453212345678901236"]}"""))!!
        assertEquals("7453212345678901234",drama.seriesId)
        assertNull(drama.playCount)
        assertEquals("7453212345678901235",drama.videoId)
    }
    @Test fun feedRejectsDisabledParentAndOpaqueWebsiteVidsAreNotDirectory() {
        val rows=catalogJson.parseToJsonElement("""[{"disable_play":true,"video_detail":{"series_id":"1","episode_cnt":1}},{"video_detail":{"series_id":"2","episode_cnt":2,"vid_list":["v1_x","v1_y"]}}]""")
        val result=feedDramas(rows)
        assertEquals(listOf("2"),result.map(Drama::seriesId));assertFalse(completeDirectory(result.single()))
    }
    @Test fun feedVideoBadgeComesFromExactParent() {
        val rows=catalogJson.parseToJsonElement("""[{"video_data":[{"rec_tags":[{"rec_type":9,"content":"热播榜 No.1"}],"video_detail":{"series_id":"1","episode_cnt":1,"first_vid":"12"}}]}]""")
        assertEquals("热播榜 No.1",feedDramas(rows).single().rankBadge)
        assertEquals("12",feedDramas(rows).single().videoId)
    }
    @Test fun appDirectoryRequiresExactOrderCountAndIdentity() {
        val valid=json("""{"code":0,"data":{"1":{"video_data":{"series_id":"1","episode_cnt":2,"video_list":[{"vid":"11","vid_index":1},{"vid":"12","vid_index":2,"disable_play":true}]}}}}""")
        val detail=parseDirectory(valid,"1")
        assertEquals(2,detail.episodes.size);assertTrue(detail.episodes.last().locked);assertFalse(detail.episodes.last().lockedInferred)
        fails { parseDirectory(json(valid.toString().replace("\"vid_index\":2","\"vid_index\":3")),"1") }
        fails { parseDirectory(json(valid.toString().replace("\"vid\":\"12\"","\"vid\":\"11\"")),"1") }
        fails { parseDirectory(json(valid.toString().replace("\"series_id\":\"1\"","\"series_id\":\"2\"")),"1") }
    }
    @Test fun albumDirectoryPreservesCatalogueAndUploadIdentity() {
        val detail=parseAlbum(json("""{"code":0,"data":{"album_data":{"album_id":"99","title":"合集","episode_cnt":1,"video_detail_list":[{"series_id":"11","content_type":1001,"series_title":"上传"}]}}}"""),"99")
        assertEquals("99",detail.drama.seriesId);assertEquals("1003",detail.drama.contentType)
        assertEquals("11",detail.episodes.single().playbackSeriesId);assertEquals("1001",detail.episodes.single().contentType)
    }
    @Test fun detailRejectsWrongIdentityAndBalancesQuotedBraces() {
        val html="""<script>window._ROUTER_DATA = {"seriesDetail":{"series_id":"1","title":"}字串","vid_list":["11"],"episode_cnt":1}};</script>"""
        assertEquals("}字串",parseWebDetail(html,"1").drama.title)
        val failure=fails { parseWebDetail(html,"2") };assertEquals("DETAIL_IDENTITY",failure.failure.code)
    }
    @Test fun webDirectoryInfersOnlyAccessibleLocks() {
        val html="""_ROUTER_DATA={"seriesDetail":{"series_id":"1","vid_list":["11","12"],"episode_cnt":2,"accessible_episode_cnt":1}}"""
        val result=parseWebDetail(html,"1")
        assertFalse(result.episodes.first().locked);assertTrue(result.episodes.last().lockedInferred)
    }
    @Test fun statisticsUseRequestedVideoAndMissingCountRemainsNull() {
        val video=json("""{"series_id":"1","followed_cnt":0,"video_list":[{"vid":"11","digged_count":99,"comment_count":25},{"vid":"12","digged_count":0}]}""")
        val result=parseEngagement(video,"1","12")
        assertEquals(0L,result.likes);assertEquals(0L,result.favorites);assertNull(result.comments)
        fails { parseEngagement(video,"1","13") }
    }
    @Test fun statisticsRejectContradictoryNumericAndStringIds() {
        fails { parseEngagement(json("""{"series_id":"2","series_id_str":"1","video_list":[{"vid":"11"}]}"""),"1","11") }
        assertNull(count(catalogJson.parseToJsonElement("9007199254740992")))
        assertNull(count(catalogJson.parseToJsonElement("-1")))
    }
    @Test fun discussionKeepsEmptyAdvancingPageAndTrueZeroTotal() {
        val result=parseDiscussion(json("""{"common_list_info":{"total":0,"cursor":"next","has_more":true},"data_list":[]}"""),DiscussionKind.COMMENT,"","key","0")
        assertTrue(result.page.hasMore);assertEquals(0L,result.total);assertTrue(result.page.items.isEmpty())
        val stalled=parseDiscussion(json("""{"common_list_info":{"total":0,"cursor":"0","has_more":true},"data_list":[]}"""),DiscussionKind.COMMENT,"","key","0")
        assertFalse(stalled.page.hasMore)
        fails { parseDiscussion(json("""{"common_list_info":{"cursor":"0"},"data_list":[]}"""),DiscussionKind.COMMENT,"","key","0") }
    }
    @Test fun discussionOwnershipAndSecondsAreNormalized() {
        val item=discussionItem(json("""{"comment_id":"1","common":{"create_timestamp":1700000000,"content":{"text":"评论"},"user_info":{"base_info":{"user_id":"9","user_name":"用户"}}}}"""),false,"9")!!
        assertTrue(item.own);assertEquals(1700000000000,item.createdAtMs)
    }
    @Test fun cursorCannotCrossAccountRevisionOrSearchSource() {
        val old=cursorKey(RequestContext("1",1),"search","词");val new=cursorKey(RequestContext("1",2),"search","词")
        assertNotEquals(old,new);fails { checkCursor(PageCursor.SearchWeb(old,1),new) }
    }
    @Test fun statusFilterIsStableAcrossMissingServerSelector() {
        val result=parseCategoryFilters(catalogJson.parseToJsonElement("""[{"type":"category_dim_theme","items":[{"selector_item_id":"cate_123","show_name":"都市"}]},{"type":"online_time","items":[{"selector_item_id":"days_7","show_name":"7日"}]}]"""))
        assertEquals(listOf("category_dim_theme","creation_status","online_time"),result.map(FilterRow::type))
    }
    @Test fun relatedSeasonsRequireOfficialEvidenceAndRejectConflict() {
        val payload=json("""{"code":0,"data":[{"show_type":547,"video_data":[{"series_id":"2","title":"剧第二季","content_type":1004,"tag_info":{"text":"第2季"},"vid":"22","episode_cnt":1},{"series_id":"3","title":"同IP","content_type":1004,"tag_info":{"text":"同IP"}}]}]}""")
        val rows=parseRelatedSeasons(payload,"1");assertEquals(1,rows.size);assertEquals(2,rows.single().drama.seasonIndex)
        fails { parseRelatedSeasons(json(payload.toString().replace("第2季","第3季")),"1") }
    }
    @Test fun automaticSeasonsRejectSameNumberForDifferentSeries() {
        val rows=json("""{"code":0,"data":[{"video_data":[{"series_id":"1","title":"甲","season_index":1,"vid":"11","episode_cnt":1},{"series_id":"2","title":"乙","season_index":1,"vid":"22","episode_cnt":1}]}]}""")
        fails { parseAutomaticSeasons(rows) }
    }
    @Test fun radarGrowthValidatesAndSortsByDeltaWithoutChangingCounts() {
        val result=parseRadarGrowth(json("""{"date":"2026-12-06","gap":1,"items":[{"id":"1","title":"甲","type":"real","d_hot":-2,"hot":5},{"id":"2","title":"乙","type":"comic","d_hot":10,"hot":1}]}"""))
        assertEquals(listOf("2","1"),result.items.map(RadarGrowthItem::seriesId));assertEquals(5L,result.items.last().heat)
        fails { parseRadarGrowth(json("""{"date":"bad","items":[]}""")) }
    }
    @Test fun badgesRejectHeatAndRemoteMarkup() {
        assertNull(rankBadge(json("""{"rec_tags":[{"rec_type":9,"content":"热度1亿"},{"rec_type":9,"content":"<b>榜</b>"}]}""")))
    }
    @Test fun repositoryDeadlineIsVisibleWhileCallerCancellationAndNullRemainDistinct()=runTest {
        try { catalogDeadline(1) { delay(2) };fail("Expected deadline failure") }
        catch(error:AppException) { assertEquals(FailureKind.TIMEOUT,error.failure.kind) }
        assertNull(catalogDeadline<String?>(1) { null })
        val pending=async { catalogDeadline(100) { delay(1000) } }
        pending.cancel()
        try { pending.await();fail("Expected caller cancellation") } catch(_:CancellationException) { }
    }
    private fun fails(block:()->Unit):AppException { try { block();fail("Expected typed failure") } catch(e:AppException) { return e };throw AssertionError() }
}

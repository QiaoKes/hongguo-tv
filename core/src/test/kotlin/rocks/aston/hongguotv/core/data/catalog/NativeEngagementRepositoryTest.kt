package rocks.aston.hongguotv.core.data.catalog

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.*

class NativeEngagementRepositoryTest {
    private val context=RequestContext("9",1)
    private val credentials=object:CredentialProvider {
        override suspend fun snapshot(context:RequestContext)=CredentialSnapshot(context,PassportDevice("123","456","cdid","udid","open",1),emptyMap(),"test-token",true)
        override suspend fun commitResponse(snapshot:CredentialSnapshot,cookies:Map<String,String?>,token:String?)=Unit
    }
    private enum class Mutation(val path:String,val actionType:String?=null) {
        LIKE("/novel/commentapi/comment/do_action/v1/","8"),
        UNLIKE("/novel/commentapi/comment/do_action/v1/","9"),
        DELETE("/novel/commentapi/comment/del/v1/");

        suspend fun execute(repository:NativeEngagementRepository,context:RequestContext):MutationReceipt=when(this) {
            LIKE->repository.setDiscussionLike(context,"11",true)
            UNLIKE->repository.setDiscussionLike(context,"11",false)
            DELETE->repository.deleteDiscussion(context,"11")
        }
    }
    private fun repository(server:MockWebServer):NativeEngagementRepository {
        val api=HongguoApi(SignedApiClient(apiBase=server.url("/").toString().trimEnd('/')))
        return NativeEngagementRepository(api,credentials,{context})
    }

    @Test fun mobileCountsUseRequestedEpisodeAndSeriesFavorites() = runBlocking {
        val repo = NativeEngagementRepository(HongguoApi(), credentials, { context }) { body ->
            assertEquals(preloadBody("1"), body)
            kotlinx.serialization.json.Json.parseToJsonElement(
                """{"code":0,"data":{"1":{"video_data":{"series_id":"1","followed_cnt":39,"video_list":[
                    {"vid":"11","digged_count":18,"comment_count":23},
                    {"vid":"12","digged_count":7,"comment_count":0}
                ]}}}}"""
            ) as kotlinx.serialization.json.JsonObject
        }
        val counts = repo.engagement(context, "1", "12")
        assertEquals(7L, counts.likes)
        assertEquals(39L, counts.favorites)
        assertEquals(0L, counts.comments)
    }

    @Test fun emptyMobileCountsFallBackToLegacyRead() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"code":0,"data":{"1":{"video_data":{"series_id":"1","video_list":[{"vid":"12","digged_count":3,"comment_count":4}]}}}}"""
            ))
            val api = HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/')))
            val repo = NativeEngagementRepository(api, credentials, { context }) {
                throw AppException(AppFailure(FailureKind.INVALID_DATA, "empty", code = "DIRECTORY_EMPTY"))
            }
            assertEquals(3L, repo.engagement(context, "1", "12").likes)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun malformedMobileDirectoryFallsBackToLegacyRead() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"code":0,"data":{"1":{"video_data":{"series_id":"1","video_list":[{"vid":"12","digged_count":5,"comment_count":6}]}}}}"""
            ))
            val api = HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/')))
            val repo = NativeEngagementRepository(api, credentials, { context }) {
                throw AppException(AppFailure(FailureKind.INVALID_DATA, "malformed", code = "DIRECTORY_JSON", httpStatus = 200, responseBytes = 17))
            }
            val counts = repo.engagement(context, "1", "12")
            assertEquals(5L, counts.likes)
            assertEquals(6L, counts.comments)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun legacyBusinessFailureDoesNotFallBackToMobileRead() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":9}"""))
            val api = HongguoApi(SignedApiClient(apiBase = server.url("/").toString().trimEnd('/')))
            val repo = NativeEngagementRepository(api, credentials, { context }) {
                error("mobile fallback must not run for a business response")
            }
            try {
                repo.engagement(context, "1", "12")
                fail("Expected provider business failure")
            } catch (error: AppException) {
                assertEquals(FailureKind.BUSINESS, error.failure.kind)
                assertEquals("9", error.failure.code)
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun mutationsRejectMissingNullAndMalformedSuccessCodes()=runBlocking {
        listOf("""{"message":"success","data":{}}""","""{"code":null}""","""{"code":""}""","""{"code":{}}""","""{"code":[]}""").forEach {
            assertRejected(it,FailureKind.INVALID_DATA)
        }
    }

    @Test fun mutationsRejectBooleanAndNonzeroCodes()=runBlocking {
        listOf("true","false","9","\"9\"").forEach { code->
            assertRejected("""{"code":$code}""",FailureKind.BUSINESS,code.trim('"'))
        }
    }

    @Test fun mutationsPreserveNestedBusinessAndAuthenticationFailures()=runBlocking {
        assertRejected("""{"code":0,"data":{"error_code":9}}""",FailureKind.BUSINESS,"9")
        assertRejected("""{"code":"0","data":{"error_code":"10007"}}""",FailureKind.LOGIN_REQUIRED,"10007")
    }

    @Test fun mutationsRejectTopLevelErrorWhenNestedErrorIsAbsent()=runBlocking {
        assertRejected("""{"code":0,"error_code":9}""",FailureKind.INVALID_DATA)
        assertRejected("""{"code":0,"error_code":"9","data":{}}""",FailureKind.INVALID_DATA)
    }

    @Test fun mutationsConfirmExplicitNumericOrStringZeroWithOneRequest()=runBlocking {
        listOf("""{"code":0}""","""{"code":"0"}""","""{"code":0,"data":{"error_code":0}}""","""{"code":0,"error_code":9,"data":{"error_code":0}}""").forEach { payload->
            Mutation.entries.forEach { mutation->
                MockWebServer().use { server->
                    server.enqueue(MockResponse().setBody(payload))
                    val receipt=mutation.execute(repository(server),context)
                    assertEquals(context,receipt.context)
                    assertEquals(MutationAcknowledgement.SERVER_CONFIRMED,receipt.acknowledgement)
                    assertEquals(0,receipt.pendingCount)
                    assertEquals(mutation.name,1,server.requestCount)
                    val request=checkNotNull(server.takeRequest(1,TimeUnit.SECONDS))
                    assertEquals("POST",request.method)
                    assertEquals(mutation.path,request.requestUrl!!.encodedPath)
                    val body=catalogJson.parseToJsonElement(request.body.readUtf8()).obj()
                    assertEquals("11",body.s(if(mutation==Mutation.DELETE) "comment_id" else "object_id"))
                    mutation.actionType?.let { assertEquals(it,body.s("action_type")) }
                }
            }
        }
    }

    @Test fun discussionReadStillAcceptsAnEnvelopeWithoutCode()=runBlocking {
        MockWebServer().use { server->
            server.enqueue(MockResponse().setBody("""{"data":{"common_list_info":{"total":0,"has_more":false,"cursor":""},"data_list":[]}}"""))
            val page=repository(server).discussions(context,DiscussionQuery("1","12",DiscussionKind.COMMENT))
            assertEquals(0L,page.total)
            assertTrue(page.page.items.isEmpty())
            assertEquals(1,server.requestCount)
        }
    }

    private suspend fun assertRejected(payload:String,kind:FailureKind,code:String?=null) {
        Mutation.entries.forEach { mutation->
            MockWebServer().use { server->
                server.enqueue(MockResponse().setBody(payload))
                // A mistaken retry would receive success and fail the rejection assertion.
                server.enqueue(MockResponse().setBody("""{"code":0}"""))
                try {
                    mutation.execute(repository(server),context)
                    fail("${mutation.name} accepted $payload")
                } catch(error:AppException) {
                    assertEquals(mutation.name,kind,error.failure.kind)
                    assertEquals(mutation.name,code,error.failure.code)
                }
                assertEquals(mutation.name,1,server.requestCount)
                val request=checkNotNull(server.takeRequest(1,TimeUnit.SECONDS))
                assertEquals(mutation.path,request.requestUrl!!.encodedPath)
            }
        }
    }
}

package rocks.aston.hongguotv.core.data.catalog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.HongguoApi
import rocks.aston.hongguotv.core.network.SignedApiClient

class SearchDiscoveryCacheTest {
    private val context=RequestContext("9",1)
    private class Credentials(private val beforeSnapshot:suspend (Int)->Unit = {}) : CredentialProvider {
        var snapshots=0
            private set
        override suspend fun snapshot(context:RequestContext):CredentialSnapshot {
            beforeSnapshot(++snapshots)
            return CredentialSnapshot(context,PassportDevice("123","456","cdid","udid","open",1),mapOf("sessionid" to "private-cookie"),"private-token",true)
        }
        override suspend fun commitResponse(snapshot:CredentialSnapshot,cookies:Map<String,String?>,token:String?) = Unit
    }
    private fun api(server:MockWebServer):HongguoApi {
        val base=server.url("/").toString().trimEnd('/')
        return HongguoApi(SignedApiClient(apiBase=base,websiteBase=base,deviceBase=base))
    }
    private fun MockWebServer.json(body:String)=enqueue(MockResponse().setHeader("Content-Type","application/json").setBody(body))
    private fun response(title:String)="""{"code":0,"data":[{"cell_name":"猜你想搜","video_data":[{"series_id":"1","title":"$title","content_type":1}]}]}"""
    private suspend fun failure(repository:NativeCatalogRepository,context:RequestContext):AppException {
        try { repository.searchDiscovery(context) } catch(e:AppException) { return e }
        throw AssertionError("Expected search discovery failure")
    }

    @Test fun nonemptyCacheLivesTenMinutesFromFetchCompletion()=runBlocking {
        MockWebServer().use { server->
            server.json(response("首批"));server.json(response("刷新"))
            var now=1000L
            val credentials=Credentials { if(it==1) now+=20000 }
            val repository=NativeCatalogRepository(api(server),credentials,{context},clock={now})
            assertEquals("首批",repository.searchDiscovery(context).guesses.single().drama.title)
            now=321000
            assertEquals("首批",repository.searchDiscovery(context).guesses.single().drama.title)
            now=620999
            assertEquals("首批",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(1,server.requestCount)
            now=621000
            assertEquals("刷新",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(2,server.requestCount)
        }
    }

    @Test fun emptySuccessExpiresAfterOneMinute()=runBlocking {
        MockWebServer().use { server->
            server.json("""{"code":0,"data":[]}""");server.json(response("新结果"))
            var now=0L
            val repository=NativeCatalogRepository(api(server),Credentials(),{context},clock={now})
            assertTrue(repository.searchDiscovery(context).guesses.isEmpty())
            now=59999
            assertTrue(repository.searchDiscovery(context).guesses.isEmpty())
            assertEquals(1,server.requestCount)
            now=60000
            assertEquals("新结果",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(2,server.requestCount)
        }
    }

    @Test fun failedRefreshReplacesExpiredSuccessAndCachesFailureForOneMinute()=runBlocking {
        MockWebServer().use { server->
            server.json(response("已过期"));server.json("""{"code":500,"message":"fixture failure"}""");server.json(response("恢复"))
            var now=0L
            val repository=NativeCatalogRepository(api(server),Credentials(),{context},clock={now})
            repository.searchDiscovery(context)
            now=600000
            val first=failure(repository,context)
            assertEquals(FailureKind.INVALID_DATA,first.failure.kind)
            now=659999
            assertSame(first,failure(repository,context))
            assertEquals(2,server.requestCount)
            now=660000
            assertEquals("恢复",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(3,server.requestCount)
        }
    }

    @Test fun canceledOwnerDoesNotCacheFailureAndWaitingVisitorFetchesAgain()=runBlocking {
        MockWebServer().use { server->
            server.json(response("等待者结果"))
            val entered=CompletableDeferred<Unit>()
            val hold=CompletableDeferred<Unit>()
            val credentials=Credentials { if(it==1) { entered.complete(Unit);hold.await() } }
            val repository=NativeCatalogRepository(api(server),credentials,{context},clock={0})
            val owner=async { repository.searchDiscovery(context) }
            entered.await()
            val waiter=async(start=CoroutineStart.UNDISPATCHED) { repository.searchDiscovery(context) }
            owner.cancelAndJoin()
            assertEquals("等待者结果",waiter.await().guesses.single().drama.title)
            assertEquals("等待者结果",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(2,credentials.snapshots)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun canceledWaiterDoesNotCancelOwnerOrInvalidateItsResult()=runBlocking {
        MockWebServer().use { server->
            server.json(response("原请求结果"))
            val entered=CompletableDeferred<Unit>()
            val release=CompletableDeferred<Unit>()
            val credentials=Credentials { entered.complete(Unit);release.await() }
            val repository=NativeCatalogRepository(api(server),credentials,{context},clock={0})
            val owner=async { repository.searchDiscovery(context) }
            entered.await()
            val waiter=async(start=CoroutineStart.UNDISPATCHED) { repository.searchDiscovery(context) }
            waiter.cancelAndJoin()
            assertTrue(owner.isActive)
            release.complete(Unit)
            assertEquals("原请求结果",owner.await().guesses.single().drama.title)
            assertEquals("原请求结果",repository.searchDiscovery(context).guesses.single().drama.title)
            assertEquals(1,credentials.snapshots)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun cacheIncludesAccountRevisionAndRejectsStaleContextBeforeServingData()=runBlocking {
        MockWebServer().use { server->
            server.json(response("旧会话"));server.json(response("新会话"))
            var active=context
            val repository=NativeCatalogRepository(api(server),Credentials(),{active},clock={0})
            assertEquals("旧会话",repository.searchDiscovery(active).guesses.single().drama.title)
            active=RequestContext(context.ownerId,context.accountRevision+1)
            assertEquals("新会话",repository.searchDiscovery(active).guesses.single().drama.title)
            assertEquals(FailureKind.SESSION_CHANGED,failure(repository,context).failure.kind)
            assertEquals(2,server.requestCount)
        }
    }
}

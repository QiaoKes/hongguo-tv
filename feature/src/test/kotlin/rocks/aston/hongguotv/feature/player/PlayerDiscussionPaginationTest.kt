package rocks.aston.hongguotv.feature.player

import androidx.lifecycle.ViewModelStore
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.playback.*

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerDiscussionPaginationTest {
    private inline fun <reified T> repository(crossinline call: (Method,Array<out Any?>)->Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader,arrayOf(T::class.java)) { _,method,args -> call(method,args ?: emptyArray()) } as T
    private fun row(id: String) = DiscussionItem(id,"Comment $id","Viewer",createdAtMs = 0,replies = 50)
    private fun cursor(value: String) = PageCursor.Opaque("discussion","discussion",value)
    private fun page(ids: List<String>,next: String?) = DiscussionPage(Page(ids.map(::row),next?.let(::cursor)),50)
    private data class Request(val context: RequestContext,val query: DiscussionQuery,val cursor: PageCursor?)
    private inner class Discussions: EngagementRepository {
        val pending = ArrayDeque<CompletableDeferred<DiscussionPage>>()
        val gates = mutableListOf<CompletableDeferred<DiscussionPage>>()
        val requests = mutableListOf<Request>()
        fun enqueue(result: DiscussionPage? = null): CompletableDeferred<DiscussionPage> = CompletableDeferred<DiscussionPage>().also {
            if (result != null) it.complete(result)
            pending.addLast(it)
            gates += it
        }
        override suspend fun engagement(context: RequestContext,seriesId: String,videoId: String) = Engagement(seriesId,videoId)
        override suspend fun discussions(context: RequestContext,query: DiscussionQuery,cursor: PageCursor?): DiscussionPage {
            requests += Request(context,query,cursor)
            val result = pending.removeFirst()
            return withContext(NonCancellable) { result.await() }
        }
        override suspend fun publish(context: RequestContext,publication: DiscussionPublication): DiscussionItem = error("Not called")
        override suspend fun setDiscussionLike(context: RequestContext,itemId: String,liked: Boolean) = error("Not called")
        override suspend fun deleteDiscussion(context: RequestContext,itemId: String) = error("Not called")
    }
    private inner class Rig(clock: ()->Long) {
        val discussions = Discussions()
        val account = MutableStateFlow(AccountState(RequestContext("",0)))
        private val snapshot = MutableStateFlow(PlaybackSnapshot(null))
        private val preferences = MutableStateFlow(AppPreferences(playback = PlaybackPreferences(prefetch = PrefetchMode.DISABLED)))
        private val controller = repository<PlaybackController> { method,args -> when(method.name) {
            "getState" -> snapshot
            "getEvents" -> emptyFlow<PlaybackEvent>()
            "play" -> { val identity = args[0] as PlaybackIdentity; val source = args[1] as PreparedMedia
                snapshot.value = PlaybackSnapshot(identity,PlaybackSourceIdentity(identity,identity.sessionRevision,source.id),PlaybackPhase.PREPARING); Unit }
            "stop", "close" -> { snapshot.value = PlaybackSnapshot(null); Unit }
            else -> Unit
        } }
        val vm = PlayerViewModel(controller,
            repository<MediaRepository> { method,args -> when(method.name) {
                "prepare" -> object: MediaLease {
                    override val media = PreparedMedia((args[0] as MediaRequest).videoId,"source","video","http://127.0.0.1/media/test.mp4","720P",listOf("720P"),"h264",1280,720,60_000,null,MediaDiagnostics())
                    override fun close() {}
                }
                else -> error("Unexpected media ${method.name}")
            } },
            object: SeriesRepository {
                override suspend fun detail(context: RequestContext,seriesId: String,contentType: String) =
                    SeriesDetail(Drama(seriesId,"Title",episodeCount = 2),listOf(Episode(1,"$seriesId-1"),Episode(2,"$seriesId-2")))
                override suspend fun seasons(context: RequestContext,seriesId: String) = emptyList<SeriesSeason>()
                override suspend fun nextSeason(context: RequestContext,seriesId: String): SeriesSeason? = null
                override suspend fun continuation(context: RequestContext,seriesId: String) = error("Not called")
            },
            repository<CatalogRepository> { method,_ -> error("Unexpected catalog ${method.name}") },
            repository<LibraryRepository> { method,args -> when(method.name) {
                "getState" -> MutableStateFlow(LibraryState(account.value.context))
                "observeStatistics" -> flowOf(WatchStatistics(args[0] as RequestContext,"",0,null,emptyList()))
                "progress" -> null
                "saveProgress" -> MutationReceipt(args[0] as RequestContext,MutationAcknowledgement.LOCAL_COMMITTED)
                "recordWatch" -> Unit
                else -> error("Unexpected library ${method.name}")
            } },discussions,
            repository<SettingsRepository> { method,_ -> when(method.name) {
                "getPreferences" -> preferences
                "getSearchHistory" -> MutableStateFlow(emptyList<String>())
                else -> error("Unexpected settings ${method.name}")
            } },
            repository<AccountRepository> { method,_ -> when(method.name) { "getState" -> account; else -> error("Unexpected account ${method.name}") } },
            repository<PhoneInputRepository> { method,_ -> when(method.name) {
                "getState" -> MutableStateFlow(PhoneInputState())
                "getSubmissions" -> emptyFlow<PhoneInputSubmission>()
                else -> error("Unexpected phone ${method.name}")
            } },
            repository<RuleUpdateRepository> { method,_ -> error("Unexpected rule ${method.name}") },
            repository<Navigator> { method,_ -> error("Unexpected navigation ${method.name}") },clock,{ 1_000_000+clock() })
        val store = ViewModelStore().apply { put("player",vm) }
    }
    private fun scenario(block: suspend TestScope.(Rig)->Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rig = Rig { testScheduler.currentTime }
        try { runCurrent(); block(rig) }
        finally {
            rig.discussions.gates.forEach { it.complete(page(emptyList(),null)) }
            rig.vm.closeAndFlush(); rig.store.clear(); runCurrent(); Dispatchers.resetMain()
        }
    }
    private fun TestScope.open(rig: Rig,initial: DiscussionPage = page(listOf("parent"),"c1")) {
        rig.discussions.enqueue(initial)
        rig.vm.open(PlayIntent("current")); runCurrent(); rig.vm.showPanel(PlayerPanel.COMMENTS); runCurrent()
    }
    private fun TestScope.comments(rig: Rig,result: DiscussionPage) {
        rig.discussions.enqueue(result); rig.vm.loadComments(true); runCurrent()
    }
    private fun TestScope.replies(rig: Rig,parent: DiscussionItem,result: DiscussionPage) {
        rig.discussions.enqueue(result); rig.vm.loadReplies(parent,true); runCurrent()
    }

    @Test fun commentPaginationAllowsTwoSparsePagesAndStopsOnTheThirdWithoutNewIds() = scenario { rig ->
        open(rig)
        comments(rig,page(emptyList(),"c2")); assertEquals(cursor("c2"),rig.vm.state.value.discussionCursor)
        comments(rig,page(listOf("parent",""),"c3")); assertEquals(cursor("c3"),rig.vm.state.value.discussionCursor)
        comments(rig,page(listOf("parent"," "),"c4")); assertNull(rig.vm.state.value.discussionCursor)
        assertEquals(listOf("parent"),rig.vm.state.value.comments.map { it.id })
        rig.vm.loadComments(true); runCurrent()
        assertEquals(4,rig.discussions.requests.size)
    }

    @Test fun anEmptyFirstPageCountsAndANewIdResetsTheConsecutiveEmptyLimit() = scenario { rig ->
        open(rig,page(emptyList(),"c1"))
        comments(rig,page(emptyList(),"c2")); assertNotNull(rig.vm.state.value.discussionCursor)
        comments(rig,page(listOf("new","new"),"c3"))
        comments(rig,page(listOf("new"),"c4")); assertNotNull(rig.vm.state.value.discussionCursor)
        comments(rig,page(emptyList(),"c5")); assertNotNull(rig.vm.state.value.discussionCursor)
        comments(rig,page(emptyList(),"c6")); assertNull(rig.vm.state.value.discussionCursor)
        assertEquals(listOf("new"),rig.vm.state.value.comments.map { it.id })
    }

    @Test fun eachReplyThreadHasItsOwnThreePageLimitAfterFilteringAndDeduplication() = scenario { rig ->
        open(rig,page(listOf("parent","other"),null))
        val parent = rig.vm.state.value.comments.first(); val other = rig.vm.state.value.comments.last()
        rig.discussions.enqueue(page(listOf("r1"),"r1")); rig.vm.toggleReplies(parent); runCurrent()
        rig.discussions.enqueue(page(listOf("s1"),"s1")); rig.vm.toggleReplies(other); runCurrent()
        replies(rig,parent,page(listOf("r1",""),"r2"))
        replies(rig,other,page(emptyList(),"s2"))
        replies(rig,parent,page(emptyList(),"r3")); assertNotNull(rig.vm.state.value.replyCursors[parent.id])
        replies(rig,parent,page(emptyList(),"r4")); assertNull(rig.vm.state.value.replyCursors[parent.id])
        assertEquals(cursor("s2"),rig.vm.state.value.replyCursors[other.id])
        replies(rig,other,page(emptyList(),"s3")); assertNotNull(rig.vm.state.value.replyCursors[other.id])
        replies(rig,other,page(emptyList(),"s4")); assertNull(rig.vm.state.value.replyCursors[other.id])
        assertEquals(listOf("r1"),rig.vm.state.value.replies[parent.id]!!.map { it.id })
        rig.vm.loadReplies(parent,true); runCurrent()
        assertEquals(9,rig.discussions.requests.size)
    }

    @Test fun failedContinuationDoesNotCountAsAnEmptyPageOrRetryItselfAndExplicitRetryCanAdvance() = scenario { rig ->
        open(rig)
        comments(rig,page(emptyList(),"c2")); comments(rig,page(emptyList(),"c3"))
        val failure = rig.discussions.enqueue()
        rig.vm.loadComments(true); runCurrent()
        failure.completeExceptionally(AppException(AppFailure(FailureKind.NETWORK,"Offline",retryable = true))); runCurrent()
        assertEquals(cursor("c3"),rig.vm.state.value.discussionCursor)
        assertNotNull(rig.vm.state.value.commentsFailure)
        advanceTimeBy(10_000); runCurrent(); assertEquals(4,rig.discussions.requests.size)
        comments(rig,page(listOf("fresh"),"c4"))
        assertNull(rig.vm.state.value.commentsFailure)
        assertEquals(listOf("parent","fresh"),rig.vm.state.value.comments.map { it.id })
        comments(rig,page(emptyList(),"c5")); assertNotNull(rig.vm.state.value.discussionCursor)
    }

    @Test fun failedFirstPageReloadClearsTheOldCursorSoRetryStartsAtTheFirstPage() = scenario { rig ->
        open(rig); rig.vm.closePanel()
        val failure = rig.discussions.enqueue()
        rig.vm.showPanel(PlayerPanel.COMMENTS); runCurrent()
        failure.completeExceptionally(AppException(AppFailure(FailureKind.NETWORK,"Offline",retryable = true))); runCurrent()
        assertNull(rig.vm.state.value.discussionCursor)
        rig.discussions.enqueue(page(listOf("replacement"),"new")); rig.vm.loadComments(); runCurrent()
        assertNull(rig.discussions.requests.last().cursor)
        assertEquals(listOf("replacement"),rig.vm.state.value.comments.map { it.id })
    }

    @Test fun replyFailureRetainsItsCursorAndSparseCountUntilAnExplicitSuccessfulRetry() = scenario { rig ->
        open(rig)
        val parent = rig.vm.state.value.comments.single()
        rig.discussions.enqueue(page(listOf("r1"),"r1")); rig.vm.toggleReplies(parent); runCurrent()
        replies(rig,parent,page(emptyList(),"r2")); replies(rig,parent,page(listOf("r1"),"r3"))
        val failure = rig.discussions.enqueue(); rig.vm.loadReplies(parent,true); runCurrent()
        failure.completeExceptionally(AppException(AppFailure(FailureKind.NETWORK,"Offline",retryable = true))); runCurrent()
        assertEquals(cursor("r3"),rig.vm.state.value.replyCursors[parent.id])
        assertNotNull(rig.vm.state.value.replyFailures[parent.id])
        advanceTimeBy(10_000); runCurrent(); assertEquals(5,rig.discussions.requests.size)
        replies(rig,parent,page(listOf("r2"),"r4"))
        assertFalse(rig.vm.state.value.replyFailures.containsKey(parent.id))
        replies(rig,parent,page(emptyList(),"r5")); replies(rig,parent,page(emptyList(),"r6"))
        assertEquals(cursor("r6"),rig.vm.state.value.replyCursors[parent.id])
        replies(rig,parent,page(emptyList(),"r7")); assertNull(rig.vm.state.value.replyCursors[parent.id])
        assertEquals(listOf("r1","r2"),rig.vm.state.value.replies[parent.id]!!.map { it.id })
    }

    @Test fun staleCommentPagesCannotChangeTheNewSourceAccountOrPanelPagerOrItsEmptyCount() {
        for (change in listOf("source","account","panel")) scenario { rig ->
            open(rig)
            val stale = rig.discussions.enqueue(); rig.vm.loadComments(true); runCurrent()
            when (change) {
                "source" -> { rig.vm.open(PlayIntent("replacement")); runCurrent() }
                "account" -> { rig.account.value = AccountState(RequestContext("other",1)); runCurrent(); rig.vm.open(PlayIntent("replacement")); runCurrent() }
                "panel" -> rig.vm.closePanel()
            }
            rig.discussions.enqueue(page(listOf("accepted"),"new1")); rig.vm.showPanel(PlayerPanel.COMMENTS); runCurrent()
            stale.complete(page(emptyList(),"stale")); runCurrent()
            assertEquals(change,cursor("new1"),rig.vm.state.value.discussionCursor)
            assertEquals(change,listOf("accepted"),rig.vm.state.value.comments.map { it.id })
            comments(rig,page(emptyList(),"new2")); comments(rig,page(emptyList(),"new3"))
            assertEquals(change,cursor("new3"),rig.vm.state.value.discussionCursor)
            comments(rig,page(emptyList(),"new4")); assertNull(rig.vm.state.value.discussionCursor)
        }
    }
}

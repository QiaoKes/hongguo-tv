package rocks.aston.hongguotv.core.data.library

import java.util.concurrent.atomic.AtomicLong
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import rocks.aston.hongguotv.core.data.notifications.NotificationStore
import rocks.aston.hongguotv.core.data.account.AccountLibraryBridge
import rocks.aston.hongguotv.core.data.statistics.WatchStatisticsStore
import rocks.aston.hongguotv.core.data.storage.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.core.network.NetworkException
import rocks.aston.hongguotv.core.network.NetworkFailure

class NativeLibraryRepository(
    private val store: LibraryStore,
    private val remote: LibraryRemote,
    private val statistics: WatchStatisticsStore,
    private val inbox: NotificationStore,
    private val current: () -> RequestContext,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) : LibraryRepository, AccountLibraryBridge {
    private val mutableState = MutableStateFlow(LibraryState(current()))
    override val state: StateFlow<LibraryState> = mutableState.asStateFlow()
    private val mutableHistoryRemovals = MutableSharedFlow<HistoryRemoval>()
    val historyRemovals: SharedFlow<HistoryRemoval> = mutableHistoryRemovals.asSharedFlow()
    private val syncGate = Mutex(); private val likeGate = Mutex(); private val publishGate = Mutex()
    private val likeRevision = AtomicLong()
    private var syncJob: Job? = null
    private var wakeJob: Job? = null
    private data class PageSnapshot(val queryKey: String, val entries: List<LibraryEntry>, val createdAtMs: Long)
    private val pages = ConcurrentHashMap<String, PageSnapshot>()

    override suspend fun prepareOwner(ownerId: String) = store.prepareOwner(ownerId)

    /** Called by the account composition bridge after its durable session commit. */
    override suspend fun onOwnerChanged(context: RequestContext) {
        syncJob?.cancel(); wakeJob?.cancel()
        pages.clear()
        requireCurrent(context, current)
        mutableState.value = LibraryState(context, load = LoadState.Loading)
        load(context)
        if(!context.isGuest) syncJob = scope.launch {
            while(isActive && current() == context) { runCatchingSync(context); delay(90_000) }
        }
    }
    override suspend fun guestHistoryAvailability(context: RequestContext): GuestHistoryAvailability = store.guestHistoryAvailability(context)
    override suspend fun importGuestHistory(context: RequestContext): GuestHistoryImport = localCommit { store.importGuestHistory(context).also { publish(context); signal(context) } }

    override suspend fun load(context: RequestContext) {
        try { publish(context) } catch(cancel: CancellationException) { throw cancel } catch(error: Exception) {
            if(current() == context) mutableState.value = LibraryState(context, load = LoadState.Failed(failure(error)))
            throw error
        }
    }
    override fun observeStatistics(context: RequestContext): Flow<WatchStatistics> = statistics.observe(context)
    override suspend fun progress(context: RequestContext, seriesId: String): LibraryEntry? = store.entries(context).firstOrNull { it.drama.seriesId == seriesId && it.lastPlayedAtMs > 0 }

    override suspend fun page(context: RequestContext, query: LibraryQuery, cursor: PageCursor?): Page<LibraryEntry> {
        return domain { pageInternal(context, query, cursor) }
    }
    private suspend fun pageInternal(context: RequestContext, query: LibraryQuery, cursor: PageCursor?): Page<LibraryEntry> {
        requireCurrent(context, current)
        val key = "library:$context:$query"
        if(cursor != null) {
            val opaque = (cursor as? PageCursor.Opaque)?.takeIf { it.queryKey == key && it.endpoint == "library" } ?: invalidLibrary("书架分页游标无效")
            val parts = opaque.value.split(':'); val snapshot = pages[parts.firstOrNull()]?.takeIf { it.queryKey == key && now() - it.createdAtMs <= 300_000 } ?: invalidLibrary("列表已更新，请重新打开页面")
            val offset = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 } ?: invalidLibrary("书架分页游标无效")
            val end = minOf(offset + 60, snapshot.entries.size)
            return Page(if(offset < snapshot.entries.size) snapshot.entries.subList(offset, end) else emptyList(), if(end < snapshot.entries.size) PageCursor.Opaque(key, "library", "${parts[0]}:$end") else null, total = snapshot.entries.size.toLong())
        }
        val source = when(query.kind) {
            LibraryKind.FOLLOWING -> completeFollowing(context).map { LibraryEntry(it) }
            LibraryKind.RESERVATIONS -> completeReservations(context, query.reservation).map { LibraryEntry(it) }
            else -> store.entries(context).filter { when(query.kind) { LibraryKind.HISTORY -> it.lastPlayedAtMs > 0; LibraryKind.FAVORITES -> it.favoriteAtMs > 0; LibraryKind.LIKES -> it.likedAtMs > 0; else -> false } }
        }
        requireCurrent(context, current)
        val filtered = source.filter { value ->
            (query.keyword.isBlank() || value.drama.title.contains(query.keyword.trim(), ignoreCase = true)) &&
                (query.completion == CompletionFilter.ALL || (query.completion == CompletionFilter.COMPLETED) == finished(value)) &&
                (query.contentKind == ContentKind.ALL || contentKind(value.drama) == query.contentKind)
        }
        val sorted = when(query.sort) {
            LibrarySort.TITLE -> filtered.sortedBy { it.drama.title }
            LibrarySort.PROGRESS -> filtered.sortedWith(compareByDescending<LibraryEntry> { if(it.durationMs > 0) it.positionMs.toDouble() / it.durationMs else 0.0 }.thenByDescending { it.lastPlayedAtMs })
            LibrarySort.RECENT -> filtered.sortedByDescending { when(query.kind) { LibraryKind.FAVORITES -> it.favoriteAtMs; LibraryKind.LIKES -> it.likedAtMs; LibraryKind.FOLLOWING -> it.drama.followUpdatedAtMs ?: 0; LibraryKind.RESERVATIONS -> it.drama.publishAtMs ?: 0; else -> it.lastPlayedAtMs } }
        }
        val end = minOf(60, sorted.size)
        val id = UUID.randomUUID().toString()
        if(end < sorted.size) {
            pages.entries.removeIf { now() - it.value.createdAtMs > 300_000 }
            if(pages.size >= 8) pages.entries.minByOrNull { it.value.createdAtMs }?.let { pages.remove(it.key) }
            pages[id] = PageSnapshot(key, sorted, now())
        }
        return Page(sorted.take(end), if(end < sorted.size) PageCursor.Opaque(key, "library", "$id:$end") else null, total = sorted.size.toLong())
    }

    override suspend fun saveProgress(context: RequestContext, progress: PlaybackProgress): MutationReceipt =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            localCommit { receipt(context, store.saveProgress(context, progress)).also { publish(context); signal(context) } }
        }
    override suspend fun setFavorite(context: RequestContext, drama: Drama, favorite: Boolean): MutationReceipt = localCommit { receipt(context, store.favorite(context, drama, favorite)).also { publish(context); signal(context) } }
    override suspend fun setVideoLike(context: RequestContext, drama: Drama, videoId: String, episode: Int, liked: Boolean): MutationReceipt = domain { likeGate.withLock {
        if(context.isGuest) loginRequired()
        requireCurrent(context, current)
        if(!validId(drama.seriesId) || drama.seriesId == "0" || drama.title.isEmpty() || !validId(videoId) || videoId == "0" || episode !in 1..10000) invalidLibrary("缺少当前短剧或播放集")
        likeRevision.incrementAndGet()
        try {
            withTimeout(20_000) { remote.setLike(context, drama.seriesId, videoId, liked) }
            requireCurrent(context, current)
            localCommit { store.confirmedLike(context, drama, videoId, episode, liked); publish(context) }
            MutationReceipt(context, MutationAcknowledgement.SERVER_CONFIRMED)
        } finally { likeRevision.incrementAndGet() }
    } }

    override suspend fun remove(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt {
        return domain { removeInternal(context, kind, seriesIds) }
    }
    private suspend fun removeInternal(context: RequestContext, kind: LibraryKind, seriesIds: Set<String>): MutationReceipt {
        if(kind == LibraryKind.FOLLOWING || kind == LibraryKind.RESERVATIONS) {
            val dramas = if(kind == LibraryKind.FOLLOWING) completeFollowing(context) else completeReservations(context)
            dramas.filter { it.seriesId in seriesIds }.forEach { if(kind == LibraryKind.FOLLOWING) setFollow(context, it, false) else setReservation(context, it, false) }
            return MutationReceipt(context, MutationAcknowledgement.SERVER_CONFIRMED)
        }
        return localCommit { receipt(context, store.remove(context, kind, seriesIds)).also {
            publish(context); signal(context)
            if (kind == LibraryKind.HISTORY) mutableHistoryRemovals.emit(HistoryRemoval(context, seriesIds.toSet()))
        } }
    }
    override suspend fun clear(context: RequestContext, kind: LibraryKind): MutationReceipt {
        return domain { clearInternal(context, kind) }
    }
    private suspend fun clearInternal(context: RequestContext, kind: LibraryKind): MutationReceipt {
        if(kind == LibraryKind.FOLLOWING || kind == LibraryKind.RESERVATIONS) {
            val dramas = if(kind == LibraryKind.FOLLOWING) completeFollowing(context) else completeReservations(context)
            dramas.forEach { if(kind == LibraryKind.FOLLOWING) setFollow(context, it, false) else setReservation(context, it, false) }
            return MutationReceipt(context, MutationAcknowledgement.SERVER_CONFIRMED)
        }
        return localCommit { receipt(context, store.remove(context, kind, null)).also {
            publish(context); signal(context)
            if (kind == LibraryKind.HISTORY) mutableHistoryRemovals.emit(HistoryRemoval(context, null))
        } }
    }

    override suspend fun synchronize(context: RequestContext) {
        if(context.isGuest) return
        syncGate.withLock {
            requireCurrent(context, current)
            var stage = SyncFailureStage.PULL
            val revision = likeRevision.get()
            try {
                setSync(context, SyncPhase.PULLING)
                // Only this deadline becomes a retryable failure. Parent cancellation,
                // including an outer deadline, still propagates and stops the owner job.
                withTimeoutOrNull(180_000) {
                    val pulled = remote.pull(context, store.entries(context))
                    store.mergeCloud(context, pulled)
                    stage = SyncFailureStage.UPLOAD; setSync(context, SyncPhase.UPLOADING)
                    for (index in 0 until 2000) {
                        val pending = store.read(context).obj("cloud").array("pending")
                        if(pending.isEmpty()) break
                        val op = pending.first() as? JsonObject ?: storageFailure("本地同步队列无效")
                        remote.upload(context, op)
                        store.update(context) { before ->
                            val cloud = before.obj("cloud")
                            before.fields("cloud" to cloud.fields("pending" to JsonArray(cloud.array("pending").filter { (it as? JsonObject)?.text("sequence") != op.text("sequence") })))
                        }
                    }
                    if(store.read(context).obj("cloud").array("pending").isNotEmpty()) invalidLibrary("待同步记录较多，将在下一轮继续")
                    stage = SyncFailureStage.PULL
                    val likes = remote.likes(context)
                    store.mergeLikes(context, likes) { revision == likeRevision.get() }
                    store.update(context) { before -> before.fields("cloud" to before.obj("cloud").fields("last_sync" to JsonPrimitive(now()))) }
                    true
                } ?: throw AppException(AppFailure(FailureKind.TIMEOUT, "同步超时，请稍后重试", retryable = true))
                setSync(context, SyncPhase.COMPLETE)
            } catch(cancel: CancellationException) {
                throw cancel
            } catch(error: Exception) {
                setSync(context, SyncPhase.FAILED, stage, failure(error)); throw AppException(failure(error))
            }
        }
    }
    override suspend fun setFollow(context: RequestContext, drama: Drama, followed: Boolean): FollowState = domain { remote.setFollow(context, drama, followed).also { requireCurrent(context, current) } }
    override suspend fun setReservation(context: RequestContext, drama: Drama, reserved: Boolean): ReservationState = domain { remote.setReservation(context, drama, reserved).also { requireCurrent(context, current) } }
    override suspend fun notifications(context: RequestContext, forceRefresh: Boolean): NotificationInbox = inbox.inbox(context, forceRefresh)
    override suspend fun markNotificationsRead(context: RequestContext, ids: Set<String>) = inbox.markRead(context, ids)
    override suspend fun markNotificationPopupsSeen(context: RequestContext, ids: Set<String>) = inbox.markPopupsSeen(context, ids)
    override suspend fun recordWatch(context: RequestContext, batch: WatchBatch) = statistics.record(context, batch)
    override suspend fun resetStatistics(context: RequestContext): WatchStatistics = statistics.reset(context)

    private suspend fun publish(context: RequestContext) = publishGate.withLock {
        val value = store.read(context)
        if(current() == context) {
            val previous = mutableState.value.takeIf { it.context == context }?.sync ?: SyncState()
            mutableState.value = LibraryState(context, LibraryCodec.entries(value), previous.copy(pendingCount = value.obj("cloud").array("pending").size, lastSyncedAtMs = value.obj("cloud").number("last_sync").takeIf { it > 0 }), LoadState.Ready)
        }
    }
    private suspend fun setSync(context: RequestContext, phase: SyncPhase, stage: SyncFailureStage? = null, error: AppFailure? = null) {
        publish(context)
        if(current() == context) mutableState.value = mutableState.value.copy(sync = mutableState.value.sync.copy(phase = phase, failureStage = stage, failure = error))
    }
    private fun receipt(context: RequestContext, value: JsonObject): MutationReceipt { val count = value.obj("cloud").array("pending").size; return MutationReceipt(context, if(count > 0) MutationAcknowledgement.SYNC_PENDING else MutationAcknowledgement.LOCAL_COMMITTED, count) }
    private fun signal(context: RequestContext) { if(!context.isGuest) { wakeJob?.cancel(); wakeJob = scope.launch { delay(2000); runCatchingSync(context) } } }
    private suspend fun runCatchingSync(context: RequestContext) { try { synchronize(context) } catch(cancel: CancellationException) { throw cancel } catch (_: Exception) { /* Structured failure was published by synchronize; next foreground/periodic refresh retries. */ } }
    private suspend fun completeFollowing(context: RequestContext): List<Drama> {
        val values = linkedMapOf<String, Drama>(); var cursor = ""; val seen = hashSetOf<String>()
        repeat(1000) { val page = remote.followPage(context, cursor); page.items.forEach { values.putIfAbsent(it.seriesId, it) }; if(!page.hasMore) return values.values.toList(); cursor = (page.nextCursor as? PageCursor.Opaque)?.value ?: invalidLibrary("追更分页无效"); if(!seen.add(cursor)) invalidLibrary("追更分页重复") }
        invalidLibrary("追更分页未完成")
    }
    private suspend fun completeReservations(context: RequestContext, mode: ReservationFilter = ReservationFilter.ALL): List<Drama> {
        val values = linkedMapOf<String, Drama>()
        for(upcoming in when(mode) { ReservationFilter.ALL -> listOf(false, true); ReservationFilter.ONLINE -> listOf(false); ReservationFilter.UPCOMING -> listOf(true) }) {
            var offset = 0L; var session: String? = null; var complete = false
            for(index in 0 until 1000) { val page = remote.reservationPage(context, upcoming, offset, session); page.items.forEach { values.putIfAbsent(it.reservationId ?: it.seriesId, it) }; if(!page.hasMore) { complete = true; break }; val cursor = page.nextCursor as? PageCursor.Subscription ?: invalidLibrary("预约分页无效"); if(cursor.offset <= offset) invalidLibrary("预约分页重复"); offset = cursor.offset; session = cursor.sessionId }
            if(!complete) invalidLibrary("预约分页未完成")
        }
        return values.values.toList()
    }
    private fun finished(entry: LibraryEntry): Boolean = entry.lastPlayedAtMs > 0 && entry.drama.episodeCount > 0 && entry.episode >= entry.drama.episodeCount
    private fun contentKind(drama: Drama): ContentKind {
        val value = (drama.videoCategoryType?.takeIf { it.isNotEmpty() } ?: drama.contentType).lowercase()
        return when { "ai" in value -> ContentKind.AI; "comic" in value || "漫" in value -> ContentKind.COMIC; "real" in value || "真人" in value || value in setOf("1", "short_play") -> ContentKind.REAL; value == "1004" -> ContentKind.COMIC; else -> ContentKind.UNKNOWN }
    }
    private suspend fun <T> domain(block: suspend () -> T): T = try { block() } catch(cancel: CancellationException) { throw cancel } catch(error: AppException) { throw error } catch(error: Exception) { throw AppException(failure(error)) }
    private suspend fun <T> localCommit(block: suspend () -> T): T { currentCoroutineContext().ensureActive(); return withContext(NonCancellable) { block() } }
}

internal fun failure(error: Exception): AppFailure = when(error) {
    is AppException -> error.failure
    is NetworkException -> AppFailure(when(error.kind) { NetworkFailure.AUTH -> FailureKind.LOGIN_REQUIRED; NetworkFailure.HTTP -> FailureKind.HTTP; NetworkFailure.TIMEOUT -> FailureKind.TIMEOUT; NetworkFailure.TLS -> FailureKind.TLS; NetworkFailure.SCHEMA -> FailureKind.INVALID_DATA; NetworkFailure.SIGNATURE -> FailureKind.SIGNATURE; NetworkFailure.BUSINESS -> FailureKind.BUSINESS; NetworkFailure.RATE_LIMIT -> FailureKind.RATE_LIMITED; NetworkFailure.INPUT -> FailureKind.INVALID_INPUT; else -> FailureKind.NETWORK }, "请求暂时失败，请稍后重试", error.code, httpStatus = error.status, retryable = error.kind in setOf(NetworkFailure.CONNECTION, NetworkFailure.TIMEOUT), retryAfterMs = error.retryAfterSeconds?.times(1000L), networkReason = error.networkReason, responseBytes = error.responseBytes)
    else -> AppFailure(FailureKind.STORAGE, "读取或保存本地记录失败")
}

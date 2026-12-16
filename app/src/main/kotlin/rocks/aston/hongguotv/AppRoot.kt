package rocks.aston.hongguotv

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.Brush
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import rocks.aston.hongguotv.core.designsystem.TvDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*
import rocks.aston.hongguotv.feature.account.AccountRoute
import rocks.aston.hongguotv.feature.detail.*
import rocks.aston.hongguotv.feature.discover.*
import rocks.aston.hongguotv.feature.home.HomeRoute
import rocks.aston.hongguotv.feature.library.*
import rocks.aston.hongguotv.feature.player.SharedPlayerStage
import rocks.aston.hongguotv.feature.player.playerMenuKeys
import rocks.aston.hongguotv.feature.player.PlayerUiState
import rocks.aston.hongguotv.feature.player.PlayerPanel
import rocks.aston.hongguotv.feature.player.playerDiscussionPanelWidth
import rocks.aston.hongguotv.feature.settings.SettingsRoute

@Composable
fun AppRoot(container: AppContainer, navigation: AppNavigation, screenModels: () -> ScreenModels, onExit: () -> Unit, onExportDiagnostics: (String) -> Unit, platformReady: Boolean = true) {
    val startup by container.startup.collectAsStateWithLifecycle()
    val preferences by container.settings.preferences.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var migrationDismissed by remember { mutableStateOf(false) }
    HongguoTheme(locale = preferences.locale.languageTag) {
        val focus = rememberTvFocusRegistry()
        CompositionLocalProvider(LocalTvFocusRegistry provides focus) {
            Box(Modifier.fillMaxSize().background(HongguoColors.Background)) {
                when {
                    startup.loading || startup.ready && !platformReady -> StartupSplash()
                    startup.failure != null -> TvError(startup.failure!!, onRetry = { scope.launch { container.initialize() } })
                    startup.ready -> {
                        val models = remember(container) { screenModels() }
                        NativeScreens(container, models, navigation, onExit, onExportDiagnostics,
                            blockingModal = startup.migration?.needsUserAttention() == true && !migrationDismissed)
                    }
                }
                val migration = startup.migration
                if (startup.ready && platformReady && migration?.needsUserAttention() == true && !migrationDismissed) {
                    Dialog(onDismissRequest = { migrationDismissed = true }) {
                        Column(Modifier.widthIn(max = tvDp(620)).background(HongguoColors.Raised, RoundedCornerShape(tvDp(18))).padding(tvDp(28)), verticalArrangement = Arrangement.spacedBy(tvDp(18))) {
                            Text(tvText("app.migrationPending"), fontSize = tvSp(23))
                            migration.actionableWarnings().distinctBy { it.code }.forEach { Text(it.message, fontSize = tvSp(17)) }
                            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                                TvButton(tvText("common.retry"), { scope.launch { container.retryMigration() } }, focusKey = "migration:retry")
                                TvButton(tvText("common.close"), { migrationDismissed = true }, focusKey = "migration:close")
                            }
                            LaunchedEffect(Unit) { focus.request("migration:close") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeScreens(container: AppContainer, models: ScreenModels, navigation: AppNavigation, onExit: () -> Unit, onExportDiagnostics: (String) -> Unit, blockingModal: Boolean) {
    val nav by navigation.state.collectAsStateWithLifecycle()
    val preferences by container.settings.preferences.collectAsStateWithLifecycle()
    val playbackState = models.player.state.collectAsStateWithLifecycle()
    val player by remember(playbackState) {
        // Progress ticks alone should not recompose the navigation shell.
        val policy = object : SnapshotMutationPolicy<PlayerUiState> {
            override fun equivalent(a: PlayerUiState, b: PlayerUiState) =
                a.context == b.context && a.recommendation == b.recommendation &&
                a.selectionRevision == b.selectionRevision && a.drama?.seriesId == b.drama?.seriesId &&
                a.episode?.videoId == b.episode?.videoId && a.panel == b.panel &&
                a.fullscreen == b.fullscreen && a.controlsVisible == b.controlsVisible &&
                a.presentationSource == b.presentationSource &&
                a.playback.phase == b.playback.phase && a.playback.source == b.playback.source
        }
        derivedStateOf(policy) { playbackState.value }
    }
    val home by models.home.state.collectAsStateWithLifecycle()
    val accounts by container.accounts.state.collectAsStateWithLifecycle()
    val focus = checkNotNull(LocalTvFocusRegistry.current)
    val focusManager = LocalFocusManager.current
    val holder = key(accounts.context) { rememberSaveableStateHolder() }
    val presentedOverlays = remember(accounts.context) { mutableSetOf<Long>() }
    val overlayId = nav.overlayIds.lastOrNull()
    val resumeOverlay = remember(accounts.context, overlayId) { overlayId?.let { !presentedOverlays.add(it) } ?: false }
    SideEffect { presentedOverlays.retainAll(nav.overlayIds.toSet()) }
    val destination = nav.destination
    val sidebarDestination = nav.stack.lastOrNull { it !is Destination.Player } ?: destination
    val sidebarFocusKey = "rail:${sidebarSelection(sidebarDestination) ?: "home"}"
    val playingPage = destination is Destination.Home || destination is Destination.Player
    val playbackActive = destination is Destination.Player || destination is Destination.Home &&
        !home.loading && !home.loginRequired && home.failure == null && home.items.isNotEmpty() &&
        home.selection?.let { selection ->
            player.context == home.context && player.recommendation && player.selectionRevision == selection.revision &&
                player.drama?.seriesId == selection.drama.seriesId
        } == true
    val fullscreen = playbackActive && player.fullscreen
    val drawer = usesDetailDrawer(destination, nav.overlay)
    val discussionOpen = playbackActive && player.panel == PlayerPanel.COMMENTS
    val discussionWidth = if (discussionOpen) playerDiscussionPanelWidth() else tvDp(0)
    val drawerWidth = if (!drawer) tvDp(0) else tvDp(
        if (LocalTvLayout.current.viewportWidth <= 800) LocalTvLayout.current.viewportWidth else 320,
    )
    var popupState by remember(accounts.context) { mutableStateOf(NotificationPopupState()) }
    var unreadUpdates by remember { mutableStateOf(false) }
    var railFocused by remember { mutableStateOf(false) }
    val library by container.library.state.collectAsStateWithLifecycle()
    val settingsState by models.settings.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationForeground by remember(lifecycleOwner) { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            notificationForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val localModal = when (destination) {
        Destination.Account -> {
            val state by models.account.state.collectAsStateWithLifecycle()
            state.editor != null || state.choosingCountry || state.confirmLogout || state.enlargedQr != null
        }
        is Destination.Search -> {
            val state by models.search.state.collectAsStateWithLifecycle()
            state.phoneDialog
        }
        is Destination.Library -> {
            val state by models.library.state.collectAsStateWithLifecycle()
            state.confirm != null
        }
        Destination.Statistics -> {
            val state by models.library.statistics.collectAsStateWithLifecycle()
            state.confirmReset
        }
        Destination.Settings -> settingsState.showLicenses || settingsState.selectedAnnouncement != null
        else -> false
    }
    val popup = popupState.current(canShowNotificationPopup(destination, nav.overlay, notificationForeground,
        nav.exitRequested, blockingModal || localModal))
    LaunchedEffect(accounts.context, popup?.id) {
        if (popup != null) {
            delay(7000)
            popupState = popupState.dismiss(popup.id)
        }
    }
    var capturedWatching by remember(accounts.context) { mutableStateOf<LibraryEntry?>(null) }
    val storedWatching = library.takeIf { it.context == accounts.context }?.entries
        ?.filter { it.lastPlayedAtMs > 0 && it.episode > 0 }?.maxByOrNull { it.lastPlayedAtMs }
    val watching = capturedWatching ?: storedWatching?.forResume()
    LaunchedEffect(accounts.context) {
        container.library.historyRemovals.collect { change ->
            val removedIds = change.seriesIds
            val capturedId = capturedWatching?.drama?.seriesId
            if (change.context == accounts.context && (removedIds == null || capturedId != null && capturedId in removedIds)) capturedWatching = null
        }
    }
    LaunchedEffect(Unit) { navigation.start(preferences.startupPage) }
    LaunchedEffect(destination, nav.playRequestId) {
        if (destination is Destination.Player && navigation.consumePlaybackRequest(nav.playRequestId)) models.player.open(destination.intent)
        val latest = models.player.state.value
        if (!playingPage && latest.context == accounts.context && latest.drama != null && latest.episode != null) {
            capturedWatching = LibraryEntry(latest.drama!!, latest.episode!!.index, latest.episode!!.videoId,
                latest.playback.positionMs, latest.playback.durationMs, completed = latest.playback.phase == PlaybackPhase.ENDED,
                lastPlayedAtMs = System.currentTimeMillis()).forResume()
        }
    }
    val imageContext = androidx.compose.ui.platform.LocalContext.current
    val upcoming = home.items.getOrNull(home.index + 1)
    val feedPresented = destination is Destination.Home && playbackActive &&
        player.presentationSource != null && player.presentationSource == player.playback.source
    LaunchedEffect(upcoming, feedPresented, preferences.playback.prefetch) {
        if (!feedPresented || preferences.playback.prefetch == rocks.aston.hongguotv.core.model.PrefetchMode.DISABLED) return@LaunchedEffect
        val cover = upcoming?.let { it.coverFallback ?: it.cover }?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val display = imageContext.resources.displayMetrics
        coil3.SingletonImageLoader.get(imageContext).execute(coil3.request.ImageRequest.Builder(imageContext)
            .data(cover).size(display.widthPixels, display.heightPixels).build())
    }
    val warmEntry = !playingPage && player.drama == null &&
        preferences.playback.prefetch != PrefetchMode.DISABLED
    LaunchedEffect(home.items, home.index, home.selection?.revision, feedPresented, warmEntry) {
        // Before the first visit, resolve the selected directory instead of the second card.
        models.player.setRecommendationCandidate(if (warmEntry) home.selection?.drama else upcoming, home.selection?.revision ?: 0,
            home.selection?.drama, if (feedPresented) home.items.getOrNull(home.index + 2) else null)
    }
    LaunchedEffect(home.context, home.channel, home.items) {
        if (home.items.isNotEmpty()) container.tvHome.syncRecommendations(home.context, home.channel, home.items)
    }
    LaunchedEffect(nav.restoreFocus) {
        nav.restoreFocus?.let { key ->
            key.actionKey?.let(models.search::restoreSuggestionFocus)
            focus.request(key.actionKey ?: "${key.destinationKey}:${key.itemKey}")
            navigation.focusRestored()
        }
    }
    LaunchedEffect(player.playback.phase, player.playback.source, player.selectionRevision) {
        if (player.recommendation && player.playback.phase == PlaybackPhase.PLAYING) models.home.onPlaybackStarted(player.selectionRevision)
    }
    LaunchedEffect(accounts.context, lifecycleOwner) {
        unreadUpdates = false
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
          if (!accounts.context.isGuest) while (true) {
            try {
                val inbox = container.library.notifications(accounts.context, forceRefresh = true)
                if (container.accounts.isCurrent(accounts.context)) unreadUpdates = inbox.unreadCount > 0
                if (inbox.failure == null && !inbox.stale && container.accounts.isCurrent(accounts.context)) {
                    val batch = popupState.receive(inbox.items)
                    if (batch.seenIds.isNotEmpty()) container.library.markNotificationPopupsSeen(accounts.context, batch.seenIds)
                    // Dismissal can happen while the durable seen update suspends.
                    if (container.accounts.isCurrent(accounts.context)) popupState = popupState.receive(inbox.items).state
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { /* The inbox retains a typed refresh failure for explicit inspection. */ }
            delay(90_000)
          }
        }
    }
    BackHandler {
        if (nav.overlay == null && destination == Destination.Statistics) navigation.back()
        else if (nav.overlay == null && destination !is Destination.Player && !railFocused) focus.request(sidebarFocusKey)
        else navigation.back()
    }
    Row(Modifier.fillMaxSize()) {
        if (!fullscreen) Box(Modifier.onFocusChanged { railFocused = it.hasFocus }) {
            AppSidebar(sidebarDestination, preferences.sidebar, unreadUpdates, settingsState.unreadAnnouncements.isNotEmpty(),
                watching = watching.takeUnless { playingPage }, onNavigate = { target ->
                    if (target is Destination.Home && destination is Destination.Home) {
                        models.player.revealControls()
                        focus.request("home-channel:${home.channel.name}")
                    } else navigation.selectSidebar(target)
                },
                onResume = { entry ->
                    navigation.play(PlayIntent(entry.drama.seriesId, entry.drama.contentType, episodeIndex = entry.episode,
                        videoId = entry.videoId.takeIf { it.isNotBlank() }, startPositionMs = entry.positionMs, drama = entry.drama))
                    models.player.setFullscreen(true)
                }, onPlayerFocus = {
                    if (destination is Destination.Home) {
                        models.player.revealControls()
                        focus.request("home-channel:${home.channel.name}")
                    } else if (playingPage) models.player.requestFeedFocus()
                    else if (!focus.enter(*destinationFocusZones(destination))) focusManager.moveFocus(FocusDirection.Right)
                })
        }
        Box(Modifier.weight(1f).fillMaxHeight().playerMenuKeys(models.player, playbackActive && nav.overlay == null && !nav.exitRequested)) {
            // This node remains at one composition position through all page and overlay changes.
            SharedPlayerStage(models.player,
                modifier = Modifier.fillMaxSize().padding(end = drawerWidth),
                active = playbackActive,
                feedHandoff = destination is Destination.Home && !home.loading && !home.loginRequired &&
                    home.failure == null && home.selection != null && player.context == home.context &&
                    player.recommendation && player.selectionRevision != home.selection?.revision,
                onOpenDetail = { id, type -> navigation.open(Destination.Detail(id, type)) },
                onOpenSeasons = { id, type -> navigation.open(Destination.Detail(id, type, DetailSection.SEASONS)) },
                onFeedStep = models.home::switch,
                feedIndex = if (destination is Destination.Home) home.index else -1,
                onAdvanceRecommendation = { revision ->
                    if (home.selection?.revision == revision) models.home.advanceAutomatically()
                },
                onDimensions = models.home::onVideoDimensions,
                onSidebarFocus = { focus.request(sidebarFocusKey) },
                onExportDiagnostics = onExportDiagnostics,
            )
            if (destination is Destination.Home) {
                HomeRoute(models.home, playerStage = {}, onSelection = { selection ->
                    if (!player.recommendation || player.selectionRevision != selection.revision || player.drama?.seriesId != selection.drama.seriesId) {
                        models.player.selectRecommendation(selection.drama, selection.revision, selection.automatic)
                    }
                }, onSidebarFocus = { focus.request(sidebarFocusKey) }, onLogin = { navigation.open(Destination.Account) }, onFeedFocus = models.player::requestFeedFocus,
                    modifier = Modifier.padding(end = discussionWidth),
                    showChrome = !fullscreen && (railFocused || !playbackActive || player.controlsVisible), showCounter = !discussionOpen, stageIsExternal = true)
            } else if (destination !is Destination.Player) {
                holder.SaveableStateProvider(destinationKey(destination)) {
                    Box(Modifier.fillMaxSize().background(HongguoColors.Surface).padding(top = tvDp(72))) {
                        when (destination) {
                            is Destination.Search -> SearchRoute(models.search, onSidebarFocus = { focus.request(sidebarFocusKey) }, active = nav.overlay == null && !nav.exitRequested)
                            Destination.Discover, is Destination.Category, is Destination.Ranks, is Destination.NewSeries, is Destination.Calendar, Destination.Radar ->
                                DiscoveryRoute(models.discovery, destination, onSidebarFocus = { focus.request(sidebarFocusKey) })
                            is Destination.Library -> LibraryRoute(models.library, destination.kind)
                            Destination.Notifications -> NotificationsRoute(models.library)
                            Destination.Statistics -> StatisticsRoute(models.library)
                            Destination.Account -> AccountRoute(models.account)
                            Destination.Settings -> SettingsRoute(models.settings)
                            else -> Unit
                        }
                    }
                }
            }
            popup?.let { item ->
                Row(Modifier.align(Alignment.BottomEnd).padding(tvDp(24)).widthIn(max = tvDp(420)).background(HongguoColors.Raised, RoundedCornerShape(tvDp(12))).padding(tvDp(18)), verticalAlignment = Alignment.CenterVertically) {
                    Text(tvContent(item.message.ifBlank { item.title }), Modifier.weight(1f), fontSize = tvSp(17), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TvButton(tvText("common.close"), { popupState = popupState.dismiss(item.id) }, focusKey = "notification-popup:close")
                }
            }
        }
    }
    nav.overlay?.let { overlay ->
        Dialog(onDismissRequest = navigation::back, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = !drawer)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect { window?.setDimAmount(0f) }
            BoxWithConstraints(Modifier.fillMaxSize().background(if (drawer) Color.Transparent else Color.Black.copy(alpha = .73f)), contentAlignment = if (drawer) Alignment.CenterEnd else Alignment.Center) {
                val size = if (drawer) {
                    if (LocalTvLayout.current.viewportWidth <= 800) Modifier.fillMaxSize()
                    else Modifier.width(tvDp(320)).fillMaxHeight()
                } else Modifier.width(minOf(maxWidth * .92f, tvDp(if (overlay is Destination.ActorDetail) 1000 else 1080))).heightIn(max = maxHeight * .88f)
                holder.SaveableStateProvider("overlay:$overlayId") {
                    when (overlay) {
                        is Destination.Detail -> DetailRoute(models.detail, overlay.seriesId, overlay.contentType, drawer, player.episode?.videoId, navigation::back, modifier = size, initialSection = overlay.initialSection, resumePresentation = resumeOverlay, presentationId = checkNotNull(overlayId), cached = models.player::cachedDetail,
                            onEpisodeFocus = if (playbackActive && player.drama?.seriesId == overlay.seriesId) models.player::focusEpisode else null)
                        is Destination.ActorDetail -> ActorRoute(models.actor, overlay.actorId, navigation::back, modifier = size)
                        else -> Unit
                    }
                }
            }
        }
    }
    if (nav.exitRequested) {
        ExitDialog(navigation::dismissExit, onExit)
    }
}

@Composable
private fun ExitDialog(onCancel: () -> Unit, onConfirm: () -> Unit) {
    val focus = checkNotNull(LocalTvFocusRegistry.current)
    var confirming by remember { mutableStateOf(false) }
    val cancel = { if (!confirming) onCancel() }
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        val scrim = Brush.verticalGradient(
            0f to Color(0xB3090A0F),
            .36f to Color(0xFF0E0F15),
            .63f to Color(0xFF0E0F15),
            1f to Color(0xCB090A0F),
        )
        Column(
            Modifier.fillMaxSize().background(scrim),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Balance the spare space after the full-width question mark.
            Text(
                tvText("app.exitTitle"),
                modifier = Modifier.padding(start = tvDp(16)),
                color = Color.White,
                fontSize = tvSp(33),
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(tvDp(30)))
            Row(horizontalArrangement = Arrangement.spacedBy(tvDp(16))) {
                ExitChoice(tvText("common.cancel"), "exit:cancel", !confirming, cancel)
                ExitChoice(tvText(if (confirming) "app.exiting" else "app.exitConfirm"), "exit:confirm", !confirming) {
                    if (!confirming) {
                        confirming = true
                        onConfirm()
                    }
                }
            }
        }
        LaunchedEffect(Unit) { focus.request("exit:cancel") }
    }
}

@Composable
private fun ExitChoice(label: String, key: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.width(tvDp(176)).height(tvDp(54)).tvFocus(key),
        contentPadding = PaddingValues(tvDp(0)),
        shape = ButtonDefaults.shape(RoundedCornerShape(50)),
        colors = ButtonDefaults.colors(
            containerColor = Color.White.copy(alpha = .12f),
            contentColor = HongguoColors.Text,
            focusedContainerColor = Color.White,
            focusedContentColor = HongguoColors.Background,
        ),
        scale = ButtonDefaults.scale(focusedScale = 1f),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, modifier = Modifier.offset(y = -tvDp(1)), fontSize = tvSp(19), fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun destinationFocusZones(destination: Destination): Array<String> = when (destination) {
    is Destination.Search -> arrayOf("search", "search-result", "search-guess", "search-history")
    Destination.Account -> arrayOf("account")
    Destination.Settings -> arrayOf("settings", "announcement")
    is Destination.Library -> arrayOf("library", "history-filter", "library-tab", "library-kind", "follow-tab", "reservation-tab")
    Destination.Notifications -> arrayOf("notification", "notification-detail", "follow-tab")
    Destination.Statistics -> arrayOf("statistics")
    is Destination.Ranks -> arrayOf("rank-view", "rank-kind", "rank-result", "discover")
    Destination.Radar -> arrayOf("radar-view", "radar-kind", "radar-result", "rank-view", "discover")
    is Destination.NewSeries -> arrayOf("release-view", "release-gender", "discover")
    is Destination.Calendar -> arrayOf("release-view", "calendar-date", "calendar-result", "discover")
    else -> arrayOf("discover", "category")
}

private fun destinationKey(destination: Destination): String = when (destination) {
    is Destination.Library -> "library:${destination.kind}"
    is Destination.Search -> "search"
    is Destination.Category -> "category"
    is Destination.Ranks -> "ranks"
    is Destination.NewSeries -> "new"
    is Destination.Calendar -> "calendar"
    else -> destination::class.java.simpleName
}


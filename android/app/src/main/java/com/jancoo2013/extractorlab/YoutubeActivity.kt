// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.os.Bundle
import android.os.IBinder
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import com.jancoo2013.videoplayer.VideoTheme
import com.jancoo2013.videoplayer.NavGlyph
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.jancoo2013.videoplayer.R
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.common.text.Cue

@androidx.annotation.OptIn(UnstableApi::class)
class YoutubeActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private var playbackService: YoutubePlaybackService? = null
    private var bound = false
    private var playerReady by mutableStateOf(false)
    private var connectionFailed by mutableStateOf(false)
    private var screenVisible by mutableStateOf(false)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val service = (binder as? YoutubePlaybackService.LocalBinder)?.service
            if (service == null) {
                connectionFailed = true
                return
            }
            if (::player.isInitialized && playerReady) player.removeListener(listener)
            playbackService = service
            player = service.player
            service.setPlayerVisible(screenVisible)
            player.addListener(listener)
            service.active?.let { active ->
                autoQuality = service.automaticQuality
                resumeReady = true
                selected = active.hit
                openingQueue = service.playbackQueue
                selectedRelated = service.queueRelated
                captionEnabled = service.captionsOn && active.captions.isNotEmpty()
                choices = active.choices
                preferredChoice = active.choice
                selectedQuality = active.choice.label()
                audioOnlyUrl = active.audioOnly
                publicationDate = active.date
                captions = active.captions
                captionTrack = preferredCaption(captions)
                summary = active.summary
                selectedChapters = active.chapters
                diagnostic = active.diagnostic
                hasMedia = player.mediaItemCount > 0
            }
            refreshPlayerState(player)
            playerReady = true
            connectionFailed = false
            startWhenReady()
            updateScreenAwake()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            playbackService = null
            playerReady = false
            connectionFailed = true
            updateScreenAwake()
        }
        override fun onNullBinding(name: ComponentName) {
            connectionFailed = true
            playerReady = false
            updateScreenAwake()
        }
    }
    private val library by lazy { Library.get(this) }
    private val appearanceStore by lazy { AppearanceStore(applicationContext) }
    private val onboarding by viewModels<OnboardingViewModel>()
    private val takeout by viewModels<TakeoutViewModel>()
    private val chooseTakeout = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) {
        takeout.select(it)
    }
    private val captionExport by viewModels<CaptionExportViewModel>()
    private val saveCaptionTxt = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) {
        captionExport.finish(this, it)
    }
    private val saveCaptionSrt = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/x-subrip")) {
        captionExport.finish(this, it)
    }

    private fun saveCaptionExport(extension: String, filename: String, text: String) {
        if (!captionExport.begin(text)) return
        try {
            if (extension == "srt") saveCaptionSrt.launch(filename) else saveCaptionTxt.launch(filename)
        } catch (_: RuntimeException) {
            captionExport.cancel()
            android.widget.Toast.makeText(this, "Не удалось открыть выбор файла", android.widget.Toast.LENGTH_LONG).show()
        }
    }
    private var appVersion = ""
    private var resumeMs by mutableLongStateOf(0)
    private var resumeReady by mutableStateOf(false)
    private var resumeLookup: Job? = null
    private var opening: WatchPlaybackOpening? = null
    private var openingQueue: PlaybackQueue? = null
    private var interruptedInspection = false
    private val worker = Executors.newSingleThreadExecutor()
    private val generation = AtomicLong()
    private var pending: Future<*>? = null
    private var stopped = false
    private var busy by mutableStateOf(false)
    private var selected by mutableStateOf<LabProvider.Hit?>(null)
    private var choices by mutableStateOf<List<LabProvider.Candidate>>(emptyList())
    private var selectedRelated by mutableStateOf(emptyList<LabProvider.Hit>())
    private var selectedChapters by mutableStateOf(emptyList<VideoChapters.Chapter>())
    private var selectedQuality by mutableStateOf<String?>(null)
    private var preferredChoice by mutableStateOf<LabProvider.Candidate?>(null)
    private var audioOnlyUrl: String? = null
    private var publicationDate by mutableStateOf<String?>(null)
    private var captions by mutableStateOf<List<LabProvider.Caption>>(emptyList())
    private var captionTrack by mutableStateOf<LabProvider.Caption?>(null)
    private var captionEnabled by mutableStateOf(false)
    private var captionLoading by mutableStateOf(false)
    private var captionError by mutableStateOf(false)
    private var captionCues by mutableStateOf<List<CuesWithTiming>>(emptyList())
    private val captionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val homeSearch by lazy {
        HomeSearch(captionScope,
            observeQuery = { term -> library.post { observe("query", term = term) } },
            openVideo = { id -> inspect(linkHit(id)) },
            openPlaylist = ::openPlaylist)
    }
    private val navigation by lazy { HomeNavigation(homeSearch) }
    private var captionJob: Job? = null
    private val channelBrowser by lazy {
        ChannelBrowser(captionScope, preferredLanguages = { library.recPolicy.value?.languages.orEmpty() })
    }
    private data class WatchReturn(val hit: LabProvider.Hit, val autoplay: Boolean, val queue: PlaybackQueue?)
    private var returnToWatch: WatchReturn? = null
    private var summary by mutableStateOf("")
    private var lastDiagnostic by mutableStateOf("")
    private var diagnostic by mutableStateOf("")
    private var error by mutableStateOf<String?>(null)
    private var hasMedia by mutableStateOf(false)
    private var pipSourceRect by mutableStateOf<android.graphics.Rect?>(null)
    private var pip by mutableStateOf(false)
    private var fullscreen by mutableStateOf(false)
    private var autoQuality by mutableStateOf(true)
    private var attachedPlayerView: PlayerView? = null
    private var firstFrame by mutableStateOf(false)
    private var videoSize by mutableStateOf("")
    private var audioReady by mutableStateOf(false)
    private var videoReady by mutableStateOf(false)
    private var speed by mutableFloatStateOf(1f)
    private var playing by mutableStateOf(false)
    private var buffering by mutableStateOf(false)
    private var ended by mutableStateOf(false)
    private var playbackError by mutableStateOf<String?>(null)

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() { firstFrame = true }
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            if (mediaItem?.mediaId != selected?.id()) firstFrame = false
        }
        override fun onEvents(p: Player, events: Player.Events) {
            refreshPlayerState(p)
            updateScreenAwake()
        }
    }

    private fun updateScreenAwake() {
        val p = if (::player.isInitialized && playerReady) player else null
        val keepAwake = VideoScreenAwakePolicy.shouldKeepScreenOn(
            foreground = screenVisible || isInPictureInPictureMode,
            watchingVideo = selected != null,
            hasMedia = hasMedia && (p?.mediaItemCount ?: 0) > 0,
            playWhenReady = p?.playWhenReady == true,
            playbackState = p?.playbackState ?: Player.STATE_IDLE,
            videoEnabled = playbackService?.visibleVideo == true &&
                p?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_VIDEO) == false
        )
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val alreadySet = (window.attributes.flags and flag) != 0
        if (keepAwake && !alreadySet) window.addFlags(flag)
        if (!keepAwake && alreadySet) window.clearFlags(flag)
    }

    private fun refreshPlayerState(p: Player) {
        if (hasMedia && p.mediaItemCount == 0 && playbackService?.active == null) {
            hasMedia = false
            opening = null
            updateFullscreen(false)
            selected?.id()?.let(::readResumePosition)
        }
        if (hasMedia) speed = p.playbackParameters.speed
        playing = p.isPlaying
        buffering = p.playbackState == Player.STATE_BUFFERING
        ended = p.playbackState == Player.STATE_ENDED
        audioReady = p.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
        videoReady = p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
        videoSize = if (p.videoSize.width > 0 && p.videoSize.height > 0)
            "${p.videoSize.width} × ${p.videoSize.height}" else ""
        playbackError = p.playerError?.errorCodeName
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        LabProvider.init()
        val startup = onboarding.prepare(applicationContext)
        val sharedTakeout = if (savedInstanceState == null) takeoutShare(intent) else null
        captionScope.launch {
            appVersion = startup.await()
            takeout.restore(sharedTakeout)
            bound = bindService(
                Intent(this@YoutubeActivity, YoutubePlaybackService::class.java)
                    .setAction(YoutubePlaybackService.ACTION_LOCAL_BIND),
                connection, Context.BIND_AUTO_CREATE
            )
            if (!bound) connectionFailed = true
        }
        setContent {
            val appearance = appearanceStore.current
            SideEffect {
                val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(
                    if (appearance.darkTheme) 0 else mask, mask
                )
            }
            val ready = playerReady && library.preferences.collectAsState().value != null
            val session = onboarding.navigation.session
            val screenState = rememberSaveableStateHolder()
            if (ready && session == null) screenState.SaveableStateProvider("main") { Screen(appearance) }
            else VideoTheme(darkTheme = appearance.darkTheme, accentRgb = appearance.accentRgb) {
                if (ready && session != null) key(session.id) {
                    OnboardingScreen(onExit = { closeOnboarding(session) })
                } else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding(),
                        contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (connectionFailed) Text(stringResource(R.string.youtube_service_error))
                        else Text(stringResource(R.string.youtube_connecting_player))
                    }
                }
            }
            VideoTheme(darkTheme = appearance.darkTheme, accentRgb = appearance.accentRgb) {
                TakeoutDialog(takeout, chooseFile = ::pickTakeout, showHome = {
                    session?.let(::closeOnboarding)
                    navigation.navigate(Destination.HOME)
                })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeoutShare(intent)?.let(takeout::offerShared)
    }

    private fun pickTakeout() {
        try {
            // Many OEM and cloud providers report ZIP/CSV as a generic document.
            chooseTakeout.launch(arrayOf("*/*"))
        } catch (_: RuntimeException) {
            android.widget.Toast.makeText(this, R.string.takeout_no_picker, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun closeOnboarding(session: OnboardingSession) {
        val destination = when (onboarding.navigation.close(session)) {
            OnboardingOrigin.AUTOMATIC -> Destination.HOME
            OnboardingOrigin.MANUAL -> Destination.SETTINGS
            null -> return
        }
        if (navigation.destination != destination) navigation.navigate(destination)
    }

    @Composable
    private fun Screen(appearance: AppearanceConfig) {
        val service = playbackService
        val current = service?.active
        val captionVisible = screenVisible && service?.visibleVideo == true
        // Recheck when the watch screen or playback selection changes without a player event.
        SideEffect { updateScreenAwake() }
        LaunchedEffect(current, captionVisible) {
            if (!captionVisible) { captionJob?.cancel(); captionLoading = false }

            if (current != null) {
                if (current.hit.id() != selected?.id()) {
                    // The service switched media in place, including in fullscreen and PiP.
                    clearCaptions()
                    captionEnabled = service.captionsOn && current.captions.isNotEmpty()
                    opening = null
                    openingQueue = service.playbackQueue
                    resumeLookup?.cancel()
                    resumeReady = true
                    resumeMs = 0
                    error = null
                    hasMedia = player.mediaItemCount > 0
                    autoQuality = service.automaticQuality
                    selected = current.hit
                }
                selectedRelated = service.queueRelated
                choices = current.choices; preferredChoice = current.choice; selectedQuality = current.choice.label()
                audioOnlyUrl = current.audioOnly
                publicationDate = current.date; summary = current.summary; diagnostic = current.diagnostic
                selectedChapters = current.chapters
                val previous = captionTrack
                captions = current.captions
                captionTrack = captions.firstOrNull { it.language() == service.captionLanguage && it.automatic() == service.captionAutomatic }
                    ?: preferredCaption(captions)
                if (service.captionsOn && captionVisible && (previous != captionTrack || captionCues.isEmpty())) {
                    captionTrack?.let(::chooseCaption)
                }
            }
        }
        val prefs by library.preferences.collectAsState()
        val allowPip = prefs?.pip == true && playing && hasMedia && selected != null && screenVisible && service?.visibleVideo == true
        LaunchedEffect(allowPip, videoSize, pipSourceRect) {
            if (pipAvailable()) setPictureInPictureParams(pipParams(allowPip))
        }
        val languagePolicy by library.recPolicy.collectAsState()
        var allLanguages by remember(languagePolicy?.languages) { mutableStateOf(false) }
        val homeList = rememberLazyListState()
        val searchList = rememberLazyListState()
        // Save refresh state while opening video, search or Library.
        val feedState = rememberSaveableStateHolder()
        val homeFeedSession = remember { HomeFeedSession() }
        val channelList = key(channelBrowser.id) { rememberLazyListState() }
        val destination = navigation.destination
        val focus = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val dismissSearch: () -> Unit = {
            keyboard?.hide()
            focus.clearFocus()
            if (busy) cancelRequest()
            error = null
            homeSearch.showRecommendations()
        }
        val backAction = navigation.backAction(fullscreen, selected != null, channelBrowser.id != null)
        androidx.activity.compose.BackHandler(enabled = backAction != null) {
            when (backAction) {
                HomeBackAction.LEAVE_FULLSCREEN -> updateFullscreen(false)
                HomeBackAction.CLOSE_VIDEO -> backToResults()
                HomeBackAction.CLOSE_CHANNEL -> closeChannel()
                HomeBackAction.SHOW_LIBRARY -> navigation.navigate(Destination.LIBRARY)
                HomeBackAction.SHOW_RECOMMENDATIONS -> {
                    if (destination == Destination.HOME) dismissSearch()
                    else navigation.navigate(Destination.HOME)
                }
                null -> Unit
            }
        }
        VideoTheme(darkTheme = appearance.darkTheme, accentRgb = appearance.accentRgb) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val hit = selected
                when {
                    hit != null -> WatchScreen(hit, allowPip)
                    channelBrowser.id != null -> Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        ChannelPage(channelBrowser, library, channelList, ::closeChannel, ::inspectFromList)
                    }
                    else -> Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Box(Modifier.weight(1f)) {
                            if (destination == Destination.HOME) UnifiedHomePage(homeList, searchList, languagePolicy, allLanguages, feedState, homeFeedSession, dismissSearch) {
                                allLanguages = !allLanguages
                            }
                            else if (destination == Destination.LIBRARY)
                                LibraryOverview(library, navigation::navigate)
                            else if (destination == Destination.SUBSCRIPTIONS)
                                SubscriptionsPage(library, ::openChannel, ::inspectFromList)
                            else if (destination == Destination.SETTINGS)
                                SettingsPage(library, appVersion, lastDiagnostic, pipAvailable(),
                                    onReplayOnboarding = { onboarding.navigation.open(OnboardingOrigin.MANUAL) },
                                    onImportYoutube = takeout::open, onRemoveImported = takeout::askRemoval,
                                    appearanceStore = appearanceStore)
                            else key(destination) { ShelfPage(library, destination, ::inspectFromList) }
                        }
                        LibraryNav(destination) { next ->
                            if (busy) cancelRequest()
                            error = null
                            navigation.navigate(next)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun UnifiedHomePage(homeList: LazyListState, searchList: LazyListState, languagePolicy: LearningPolicy?,
        allLanguages: Boolean, feedState: androidx.compose.runtime.saveable.SaveableStateHolder,
        homeFeedSession: HomeFeedSession,
        dismissSearch: () -> Unit,
        toggleLanguages: () -> Unit) {
        val search = homeSearch
        val showingResults = search.submittedQuery != null
        val focus = LocalFocusManager.current
        val scope = rememberCoroutineScope()
        val submit: () -> Unit = {
            focus.clearFocus()
            if (!stopped && search.submit()) scope.launch { searchList.scrollToItem(0) }
        }
        Column(Modifier.fillMaxSize().homeBackdrop(MaterialTheme.colorScheme).imePadding()) {
            HomeSearchBar(
                expanded = search.expanded,
                onOpen = search::open,
                onDismiss = dismissSearch,
                draft = search.draft,
                error = search.inputError,
                onEdit = {
                    if (!stopped) {
                        if (busy) cancelRequest()
                        error = null
                        if (search.edit(it)) focus.clearFocus()
                    }
                },
                onSubmit = submit,
                overflow = { LanguagePreferencesButton(library, languagePolicy, inOverflow = true) }
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
            Box(Modifier.weight(1f)) {
                if (showingResults) SearchResults(searchList, languagePolicy, allLanguages, toggleLanguages)
                else feedState.SaveableStateProvider("home-feed") {
                    HomeRecommendations(library, screenVisible && !playing, homeList, ::inspectFromList,
                        ::inspectFromRecommendation, playbackActive = playing, session = homeFeedSession)
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun SearchResults(list: LazyListState, languagePolicy: LearningPolicy?,
        allLanguages: Boolean, toggleLanguages: () -> Unit) {
        val search = homeSearch
        val searchPages = search.videos
        val searchChannel = search.channel
        val focus = LocalFocusManager.current
        val hits = searchPages.items
        val revision by library.revision.collectAsState()
        val audioEvidence by produceState(emptyMap<String,String>(), revision) {
            value = library.read { audioLanguageEvidence() }
        }
        val visibleHits = remember(hits,languagePolicy,allLanguages,audioEvidence) {
            val p=languagePolicy
            if(p==null || allLanguages || p.languages.isEmpty()) hits else {
                val classified=hits.map { it to (AudioChoices.best(audioEvidence[it.id()],p)
                    ?: ContentLanguages.infer(it.title(),null,it.shortDescription())) }
                classified.filter { ContentLanguages.allowed(it.second,p) }
                    .sortedBy { ContentLanguages.rank(it.second,p) }.map { it.first }
            }
        }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.End
            ) {
                HomeRefreshButton(enabled = !searchPages.loading && !searchChannel.loading,
                    onClick = { if (!stopped) search.refresh() })
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                maxItemsInEachRow = 2,
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                LanguagePreferencesButton(library, languagePolicy)
                if (languagePolicy?.languages?.isNotEmpty() == true) {
                    TextButton(onClick = toggleLanguages,
                        colors = ButtonDefaults.textButtonColors(contentColor = homeAccent(MaterialTheme.colorScheme))) {
                        Text(if (allLanguages) "Применить языки" else "Показать все языки")
                    }
                }
            }
            search.submittedQuery?.takeIf { it != search.draft.trim() }?.let { term ->
                Text("Результаты для «$term»", Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (searchPages.loading || searchChannel.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (searchChannel.failed) Text("Не удалось обновить результат поиска канала.", Modifier.padding(horizontal = 16.dp))
            if (searchPages.error != null) Text("Не удалось загрузить видео.", Modifier.padding(horizontal = 16.dp))
            else if (searchPages.partial) Text("Часть результатов поиска недоступна.", Modifier.padding(horizontal = 16.dp))
            if (!allLanguages && visibleHits.isEmpty() && hits.isNotEmpty()) {
                Text("В этой порции нет видео на выбранных языках.", Modifier.padding(horizontal = 16.dp))
            }
            if (hits.isEmpty() && searchChannel.match == null && !searchChannel.loading && !searchChannel.failed &&
                !searchPages.loading && searchPages.error == null && !searchPages.more) {
                Text(stringResource(R.string.search_empty), Modifier.padding(16.dp))
            }
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(top = 12.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                searchChannel.match?.let { channel ->
                    item(key = "channel:" + channel.id()) {
                        SearchChannelCard(channel) { id -> focus.clearFocus(); openChannel(id) }
                    }
                }
                if (visibleHits.isNotEmpty()) item {
                    Text(stringResource(R.string.youtube_results, visibleHits.size),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(visibleHits, key = { it.id() }) { item ->
                    VideoCard(item, true, ::openChannel) { focus.clearFocus(); inspectFromList(item, visibleHits) }
                }
                if(visibleHits.isEmpty() && hits.isNotEmpty() && searchPages.more && !searchPages.loading && searchPages.error==null) {
                    item { TextButton(onClick=searchPages::next) { Text("Искать дальше") } }
                } else pageFooter(searchPages)
            }
        }
    }

    @Composable
    private fun WatchScreen(hit: LabProvider.Hit, allowPip: Boolean) {
        var optionsOpen by remember(hit.id()) { mutableStateOf(false) }
        var chaptersOpen by remember(hit.id()) { mutableStateOf(false) }
        val chapterPlayer = if (hasMedia && playerReady && screenVisible && !pip) player else null
        val chapters = selectedChapters
        val chapterState = rememberChapterPlayback(chapterPlayer, hit.id(), chapters)
        val jumpChapter: (Long) -> Unit = { target -> seekChapter(chapterPlayer, hit.id(), target) }
        if (chaptersOpen && !pip && chapters.isNotEmpty()) {
            ChapterDialog(chapters, chapterState, jumpChapter) { chaptersOpen = false }
        }
        var exportOpen by androidx.compose.runtime.saveable.rememberSaveable(hit.id()) { mutableStateOf(false) }
        if (exportOpen && !pip) CaptionExportDialog(hit.id(), captions, captionTrack, captionExport.saving,
            onSave = ::saveCaptionExport, onClose = { exportOpen = false })
        val expanded = (fullscreen || pip) && hasMedia
        val externalTimeline = hasMedia && !expanded &&
            LocalConfiguration.current.orientation == Configuration.ORIENTATION_PORTRAIT
        var controllerVisible by remember(hit.id()) { mutableStateOf(false) }
        val showControls = hasMedia && controllerVisible && !pip
        val openOptions = {
            attachedPlayerView?.showController()
            optionsOpen = true
        }
        if (optionsOpen && !pip) PlaybackOptions { optionsOpen = false }
        // One composition location for the native video view, including rotation and PiP.
        // Only layout constraints change. Never reparent between Row/Column/fullscreen branches.
        Column(if (expanded) Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)
            else Modifier.fillMaxSize().safeDrawingPadding()) {
            if (!expanded) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    IconButton(onClick = { backToResults() }) { NavGlyph("back", "Назад") }
                    Spacer(Modifier.weight(1f))
                    if (showControls) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (allowPip && pipAvailable()) PlayerChrome.Button(onClick = {
                            if (player.isPlaying) runCatching { enterPictureInPictureMode(pipParams(true)) }
                        }) { NavGlyph("pip", "Мини-плеер") }
                        PlayerChrome.Button(onClick = {
                            attachedPlayerView?.showController()
                            updateFullscreen(true)
                        }) { NavGlyph("fullscreen", stringResource(R.string.youtube_fullscreen)) }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            // Measure and place the same native view directly; do not apply a
            // Compose translation to the Android surface. Details occupy a separate region.
            Layout(
                modifier = Modifier.fillMaxWidth().weight(1f),
                content = {
                    Box {
                        if (hasMedia) VideoSurface(Modifier.fillMaxSize(), externalTimeline) {
                            controllerVisible = it
                        } else VideoPreview(hit, Modifier.fillMaxSize())
                        if (showControls && (!externalTimeline || captions.isNotEmpty())) {
                            Surface(
                                modifier = Modifier.align(androidx.compose.ui.Alignment.TopEnd)
                                    .safeDrawingPadding().padding(8.dp),
                                shape = PlayerChrome.panelShape,
                                color = PlayerChrome.panel,
                                border = BorderStroke(.5.dp, PlayerChrome.rim.copy(alpha = .5f)),
                                shadowElevation = 2.dp
                            ) {
                                Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    if (captions.isNotEmpty()) CaptionIcon()
                                    if (!externalTimeline && chapters.isNotEmpty()) {
                                        TextButton(onClick = { chaptersOpen = true },
                                            colors = ButtonDefaults.textButtonColors(contentColor = PlayerChrome.text)) {
                                            Text("Главы")
                                        }
                                    }
                                    if (!externalTimeline) PlayerChrome.Button(onClick = openOptions) {
                                        NavGlyph("settings", "Настройки воспроизведения")
                                    }
                                    if (fullscreen) PlayerChrome.Button(onClick = {
                                        attachedPlayerView?.showController()
                                        updateFullscreen(false)
                                    }) { NavGlyph("fullscreen", stringResource(R.string.youtube_exit_fullscreen)) }
                                }
                            }
                        }
                    }
                    if (!expanded) Box {
                        WatchDetails(hit, Modifier.fillMaxSize(), onExportCaptions = { exportOpen = true },
                            chapterControls = {
                                ChapterNavigation(chapters, chapterState, jumpChapter, { chaptersOpen = true })
                            })
                    }
                    if (externalTimeline && showControls) {
                        PlayerTimeline(player.takeIf { screenVisible }, ::onTimelineScrub, openOptions,
                            chapters = chapters, chapterState = chapterState)
                    } else if (!hasMedia && !busy) {
                        WatchStartButton(hit)
                    }
                }
            ) { measurables, constraints ->
                val width = constraints.maxWidth
                val height = constraints.maxHeight
                val wideThreshold = 600.dp.roundToPx()
                val padding = 12.dp.roundToPx()
                val viewport = VideoViewport.compute(width, height, wideThreshold, padding, expanded)
                val timeline = measurables.getOrNull(2)?.measure(
                    Constraints.fixedWidth(viewport.videoWidth).copy(maxHeight = viewport.videoHeight)
                )
                val bounds = VideoViewport.compute(width, height, wideThreshold, padding, expanded,
                    timelineHeight = timeline?.height ?: 0)
                val video = measurables[0].measure(Constraints.fixed(bounds.videoWidth, bounds.videoHeight))
                val details = measurables.getOrNull(1)?.measure(Constraints.fixed(bounds.detailsWidth, bounds.detailsHeight))
                layout(width, height) {
                    video.placeRelative(bounds.videoX, bounds.videoY)
                    timeline?.placeRelative(bounds.videoX, bounds.videoY + bounds.videoHeight)
                    details?.placeRelative(bounds.detailsX, bounds.detailsY)
                }
            }
        }
    }

    @Composable
    private fun WatchStartButton(hit: LabProvider.Hit) {
        val position = ResumePosition.clamp(resumeMs, hit.durationMs(), completed = false)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.Center) {
            if (choices.isEmpty()) {
                TextButton(onClick = { inspect(hit, opening?.autoplay ?: true, openingQueue) }) {
                    Text(stringResource(R.string.retry))
                }
            } else if (resumeReady && opening?.pending != true) {
                FilledTonalButton(onClick = ::playSelected, modifier = Modifier.fillMaxWidth()) {
                    if (position > 0) {
                        Text(stringResource(R.string.youtube_resume, VideoDuration.format(position / 1000) ?: "0:00"))
                    } else Text(stringResource(R.string.youtube_play))
                }
            }
        }
    }

    @Composable
    private fun WatchDetails(hit: LabProvider.Hit, modifier: Modifier, onExportCaptions: () -> Unit,
        chapterControls: @Composable () -> Unit = {}) {
        val policy by library.recPolicy.collectAsState()
        val next = rememberNextVideos(library,hit,selectedRelated,!busy)
        val actionsOwner = rememberRecommendationActions(library)
        Box(modifier) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            item(key="controls:"+hit.id()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WatchMetadataHeader(library, hit, publicationDate, avatarReady = !busy, onChannel = ::openChannel)
                    preferredChoice?.let { track ->
                        val languages = policy?.languages.orEmpty()
                        if (track.audioLanguage().isNotBlank() && languages.isNotEmpty() && track.audioLanguage() !in languages) {
                            Text("Озвучка не на выбранном языке: " + AudioChoices.label(track),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    SaveControls(library, hit)
                    chapterControls()
                    if (captions.isNotEmpty()) CaptionExportButton(!busy && !captionExport.saving, onExportCaptions)
                    if (playbackService?.recovering == true || buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (playbackError != null || playbackService?.recoveryError != null) {
                        Text("Не удалось загрузить поток.", color = MaterialTheme.colorScheme.error)
                        if (hasMedia) TextButton(onClick = { playbackService?.refreshStreams(true) },
                            enabled = playbackService?.recovering == false) { Text(stringResource(R.string.retry)) }
                    }
                    if (playbackService?.canUndo == true) TextButton(onClick = { playbackService?.undoSkip() }) {
                        Text("Отменить пропуск SponsorBlock")
                    }
                    if (busy) TextButton(onClick = {
                        opening = null
                        cancelRequest()
                    }) { Text(stringResource(R.string.search_cancel)) }
                    else if (!hasMedia && choices.isEmpty()) Text(stringResource(R.string.youtube_no_formats))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    playbackService?.queueError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (next.isNotEmpty()) item { Text("Следующие видео",style=MaterialTheme.typography.titleMedium) }
            val source = next.map { it.hit }
            items(next,key={it.hit.id()}) { row ->
                RecCard(library, row, { hit ->
                    if (row.stamp?.current(library.recPolicy.value,library.revision.value) == true)
                        inspectFromRecommendation(hit, source)
                }, !busy, actionsOwner)
            }
        }
        SnackbarHost(actionsOwner.snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }

    @Composable
    private fun PlaybackOptions(close: () -> Unit) {
        val policy by library.recPolicy.collectAsState()
        val preferences by library.preferences.collectAsState()
        var qualityMenu by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Настройки воспроизведения") },
            text = {
                Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val currentTrack = preferredChoice ?: AudioChoices.initial(choices, policy?.languages.orEmpty(),
                        preferences?.quality ?: 1080)
                    Box {
                        FilledTonalButton(enabled = !busy && choices.isNotEmpty(), onClick = { qualityMenu = true }) {
                            Text(if (autoQuality) "Качество · Авто" + ((playbackService?.adaptiveHeight?.let { "${it}p" } ?: selectedQuality)?.let { " ($it)" } ?: "")
                                else selectedQuality?.let { stringResource(R.string.youtube_choose_quality, it) }
                                    ?: stringResource(R.string.youtube_pick_quality))
                        }
                        DropdownMenu(expanded = qualityMenu && !busy, onDismissRequest = { qualityMenu = false }) {
                            DropdownMenuItem(text = { Text("Авто · по скорости интернета") }, onClick = {
                                qualityMenu = false
                                autoQuality = true
                                if (hasMedia) playbackService?.resumeAutomaticQuality()
                                else currentTrack?.let { track ->
                                    AudioChoices.quality(choices, track.audioKey(), preferences?.quality ?: 1080)?.let(::selectQuality)
                                }
                            })
                            AudioChoices.forTrack(choices, currentTrack?.audioKey() ?: "").forEach { choice ->
                                DropdownMenuItem(text = { Text(choice.label()) }, onClick = {
                                    qualityMenu = false
                                    autoQuality = false
                                    if (hasMedia) play(choice) else selectQuality(choice)
                                })
                            }
                        }
                    }
                    ChoiceMenu("Скорость " + speedLabel(speed), Preferences.speeds, ::speedLabel) {
                        speed = it
                        if (hasMedia) player.setPlaybackSpeed(it)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Субтитры")
                        Switch(
                            checked = captionEnabled,
                            onCheckedChange = { toggleCaptions() },
                            enabled = canToggleCaptions(captions.size, busy),
                            modifier = Modifier.semantics { contentDescription = "Субтитры" }
                        )
                    }
                    Option("Автовоспроизведение следующего видео",
                        checked = preferences?.autoplayNext == true, enabled = preferences != null) { enabled ->
                        library.setPreference("autoplayNext", enabled.toString())
                    }
                    if (captionLoading) Text(stringResource(R.string.youtube_cc_loading), style = MaterialTheme.typography.bodySmall)
                    if (captionError) Text(stringResource(R.string.youtube_cc_error), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Готово") } }
        )
    }

    @Composable
    private fun CaptionIcon() {
        val captionState = stringResource(if (captionEnabled) R.string.youtube_cc_on else R.string.youtube_cc_off)
        PlayerChrome.Button(
            onClick = {
                attachedPlayerView?.showController()
                toggleCaptions()
            },
            enabled = canToggleCaptions(captions.size, busy),
            active = captionEnabled,
            modifier = Modifier.semantics { stateDescription = captionState }
        ) {
            Text("CC", style = MaterialTheme.typography.labelLarge)
        }
    }

    @Composable
    private fun VideoSurface(
        modifier: Modifier,
        externalTimeline: Boolean,
        onControllerVisibility: (Boolean) -> Unit
    ) {
        val accent = MaterialTheme.colorScheme.primary
        val visibilityCallback by rememberUpdatedState(onControllerVisibility)
        Box(modifier) {
        val visible = screenVisible && playbackService?.visibleVideo == true
        // One bounded rebind if a selected video track never delivers its first frame.
        LaunchedEffect(visible, selected?.id(), selectedQuality, fullscreen, pip) {
            if (visible && !pip && !firstFrame) {
                delay(4_000L)
                if (!firstFrame && videoReady && player.playbackState == Player.STATE_READY) restoreVideoOutput()
            }
        }
        AndroidView(
            factory = { context -> PlayerChrome.createView(context).apply {
                // The default SurfaceView is the rendering path used before Task 016A.
                setEnableComposeSurfaceSyncWorkaround(true)
                addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                    val rect = android.graphics.Rect()
                    if (!pip && view.getGlobalVisibleRect(rect)) pipSourceRect = rect
                }
                useController = !pip
                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                    visibilityCallback(visibility == View.VISIBLE)
                })
                PlayerChrome.setExternalTimeline(this, externalTimeline)
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                attachVideoView(this)
                if (!pip) showController()
            } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                view.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                if (attachedPlayerView === view) {
                    view.player = null
                    attachedPlayerView = null
                } else if (view.player != null) view.player = null
            },
            update = {
                it.useController = !pip
                PlayerChrome.setExternalTimeline(it, externalTimeline)
                PlayerChrome.applyAccent(it, accent)
                attachVideoView(it)
            }
        )
        if (captionEnabled && screenVisible && playbackService?.visibleVideo == true) {
            var cues by remember { mutableStateOf<List<Cue>>(emptyList()) }
            LaunchedEffect(captionCues) {
                while (true) {
                    val pos = player.currentPosition.coerceAtLeast(0L) * 1000L
                    cues = CaptionLoader.atPosition(captionCues, pos)
                    delay(150)
                }
            }
            AndroidView(factory = { context -> androidx.media3.ui.SubtitleView(context).apply {
                isClickable = false; isFocusable = false
                setBottomPaddingFraction(0.16f)
            } }, modifier = Modifier.matchParentSize(), update = { it.setCues(cues) })
        }
        }
    }

    private fun onTimelineScrub(scrubbing: Boolean) {
        val view = attachedPlayerView ?: return
        // Use the same timeout as the native overlay, starting at scrub release.
        PlayerChrome.setTimelineScrubbing(view, scrubbing)
    }

    private fun attachVideoView(view: PlayerView) {
        if (attachedPlayerView === view && view.player === player) return
        firstFrame = false
        val previous = attachedPlayerView
        if (previous != null && previous !== view) PlayerView.switchTargetView(player, previous, view)
        else if (view.player !== player) view.player = player
        attachedPlayerView = view
    }

    private fun restoreVideoOutput() {
        val view = attachedPlayerView ?: return
        if (!hasMedia || !screenVisible || !view.isAttachedToWindow) return
        playbackService?.setPlayerVisible(true)
        firstFrame = false
        // Rebind only the video UI, not the MediaSource or playback timeline.
        view.player = null
        view.player = player
        view.requestLayout()
    }

    private fun pipAvailable(): Boolean {
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        val ops = getSystemService(android.app.AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_PICTURE_IN_PICTURE, applicationInfo.uid, packageName)
        return mode == android.app.AppOpsManager.MODE_ALLOWED || mode == android.app.AppOpsManager.MODE_DEFAULT
    }

    private fun pipParams(auto: Boolean): android.app.PictureInPictureParams {
        val size = player.videoSize
        val ratio = if (size.height > 0 && size.width > 0)
            (size.width.toFloat() * size.pixelWidthHeightRatio / size.height).coerceIn(0.43f, 2.38f) else 16f / 9
        return android.app.PictureInPictureParams.Builder()
            .setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
            .setAutoEnterEnabled(auto)
            .apply { pipSourceRect?.let { setSourceRectHint(it) } }
            .build()
    }

    override fun onPictureInPictureModeChanged(inPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        pip = inPictureInPictureMode
        playbackService?.setPlayerVisible(screenVisible || inPictureInPictureMode)
        if (!inPictureInPictureMode) startWhenReady()
    }

    private fun updateFullscreen(value: Boolean) {
        if (value && !hasMedia) return
        if (fullscreen == value) return
        fullscreen = value
        val controller = window.insetsController
        if (value) {
            controller?.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(android.view.WindowInsets.Type.systemBars())
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            controller?.show(android.view.WindowInsets.Type.systemBars())
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun openChannel(id: String) {
        if (!NetworkPolicy.validChannelId(id)) return
        val hit = selected
        if (hit != null && channelBrowser.id == id) { backToResults(); return }
        if (hit != null) {
            val autoplay = if (hasMedia) player.playWhenReady else opening?.autoplay == true
            returnToWatch = WatchReturn(hit, autoplay, playbackService?.playbackQueue ?: openingQueue)
            backToResults()
        } else returnToWatch = null
        channelBrowser.open(id)
    }
    private fun closeChannel() {
        channelBrowser.close()
        val watch = returnToWatch
        returnToWatch = null
        if (watch != null) inspect(watch.hit, watch.autoplay, watch.queue)
    }

    private fun backToResults() {
        updateFullscreen(false)
        cancelRequest(); resetPlayback(); clearCaptions()
        resumeLookup?.cancel()
        publicationDate = null
        openingQueue = null
        selected = null; choices = emptyList(); summary = ""; diagnostic = ""; error = null
        selectedChapters = emptyList()
    }

    private fun <T : Any> request(action: Callable<T>, trace: PlaybackTrace.Session? = null, render: (T) -> Unit) {
        if (busy || stopped) return
        busy = true; error = null; diagnostic = ""
        val ticket = generation.incrementAndGet()
        trace?.add(PlaybackTrace.Event.EXTRACTION_QUEUED)
        pending = worker.submit {
            val result = LabProvider.runDiagnostic(action, { generation.get() != ticket }, trace)
            runOnUiThread {
                if (generation.get() != ticket || stopped || isDestroyed) return@runOnUiThread
                busy = false; pending = null
                diagnostic = result.diagnostic()
                lastDiagnostic = diagnostic
                val value = result.value()
                if (result.error() != null || value == null) {
                    val code = result.error() ?: "EMPTY"
                    error = when {
                        code == "HTTP_429" -> "YouTube временно ограничил частоту запросов. Попробуй позже."
                        code == "HTTP_403" || code == "HTTP_401" || code.contains("Restricted") ||
                            code.contains("NotAvailable") -> "YouTube ограничил доступ к этому видео."
                        RecoveryPolicy.retryExtraction(code) -> "Не удалось подключиться к YouTube. Проверь соединение и повтори."
                        else -> "Не удалось получить данные видео."
                    }
                    diagnostic = code + "\n" + diagnostic
                    lastDiagnostic = diagnostic
                } else render(value)
            }
        }
    }
    private fun cancelRequest() {
        interruptedInspection = false
        generation.incrementAndGet()
        pending?.cancel(true)
        pending = null; busy = false
    }
    private var startupTrace: PlaybackTrace.Session? = null

    private fun resetPlayback() {
        startupTrace?.close()
        startupTrace = null
        opening = null
        updateFullscreen(false)
        if (hasMedia) resumeMs = ResumePosition.clamp(player.currentPosition, player.duration, ended)
        hasMedia = false
        playbackService?.clearPlayback()
        firstFrame = false; selectedQuality = null; preferredChoice = null
        autoQuality = true
        playbackError = null; videoSize = ""; audioReady = false; videoReady = false
    }
    private fun readResumePosition(id: String) {
        resumeLookup?.cancel()
        resumeReady = false
        resumeMs = 0
        val trace = startupTrace
        trace?.add(PlaybackTrace.Event.RESUME_LOOKUP_START)
        resumeLookup = captionScope.launch {
            resumeMs = library.read { position(id) }
            trace?.add(PlaybackTrace.Event.RESUME_LOOKUP_END)
            resumeReady = true
            startWhenReady()
        }
    }

    private fun linkHit(id: String) = LabProvider.Hit(id, null, null, null, -1, -1, null, null, null)

    private fun openPlaylist(link: SearchInput.Playlist) {
        val video = link.videoId
        if (video != null) {
            val pages = PlaylistPages(video) { cursor -> extract { LabProvider.playlist(link.id, video, cursor) } }
            inspect(linkHit(video), queue = PlaybackQueue(video, playlist = pages))
            return
        }
        request(Callable { LabProvider.playlist(link.id, null, null) }) { firstPage ->
            val first = firstPage.hits().firstOrNull()
            if (first == null) {
                error = "В плейлисте нет доступных видео."
                return@request
            }
            val pages = PlaylistPages(null, firstPage) { cursor ->
                extract { LabProvider.playlist(link.id, null, cursor) }
            }
            inspect(first, queue = PlaybackQueue(first.id(), firstPage.hits(), pages))
        }
    }

    private fun inspectFromList(hit: LabProvider.Hit, source: List<LabProvider.Hit>) =
        inspect(hit, queue = PlaybackQueue(hit.id(), source))

    private fun inspectFromRecommendation(hit: LabProvider.Hit, source: List<LabProvider.Hit>) {
        if (!library.feedback.value.exclusions.allows(hit)) return
        val policy = library.recPolicy.value ?: return
        val stamp = RecommendationStamp(policy,library.revision.value)
        inspect(hit, queue = PlaybackQueue(hit.id(), source, recommendationSource = true,
            recommendationStamp = stamp))
    }

    private fun inspect(hit: LabProvider.Hit, autoplay: Boolean = true, queue: PlaybackQueue? = null) {
        if (busy || stopped) return
        val trace = PlaybackTrace.LOCAL.begin(PlaybackTrace.Event.VIDEO_OPENED)
        resetPlayback()
        startupTrace = trace
        clearCaptions(); publicationDate = hit.date()
        speed = library.preferences.value?.speed ?: 1f
        if (selected?.id() != hit.id()) library.post { observe("preview", hit) }
        selectedRelated = emptyList()
        selectedChapters = emptyList()
        selected = hit; choices = emptyList(); summary = ""
        opening = WatchPlaybackOpening(autoplay)
        openingQueue = queue ?: PlaybackQueue(hit.id())
        readResumePosition(hit.id())
        loadStreams(hit)
    }

    private fun loadStreams(hit: LabProvider.Hit) {
        val epoch = library.recPolicy.value?.epoch ?: -1L
        request(Callable { LabProvider.inspect(hit.id()) }, startupTrace) { result ->
            selectedRelated = result.related()
            selectedChapters = result.chapters()
            audioOnlyUrl = result.audioOnly()
            summary = result.summary()
            publicationDate = result.date() ?: hit.date()
            val enriched = hit.enrich(result.metadata())
            selected = enriched
            library.post(notify = true) {
                recordDetails(enriched,result,epoch,System.currentTimeMillis())
                if (rows("SELECT 1 FROM videos WHERE id=?", enriched.id()) { true }.isNotEmpty()) metadata(enriched)
            }
            captions = result.captions()
            captionTrack = preferredCaption(captions)
            choices = result.candidates().sortedByDescending { QualityOrder.height(it.label()) }
            if (choices.isEmpty()) error = "Для этого видео нет доступного потока. Подробности — в диагностике."
            else AudioChoices.initial(choices, library.recPolicy.value?.languages.orEmpty(),
                library.preferences.value?.quality ?: 1080)?.let { selectQuality(it) }
            startWhenReady()
        }
    }

    private fun preferredCaption(tracks: List<LabProvider.Caption>): LabProvider.Caption? {
        val language = java.util.Locale.getDefault().language
        return tracks.firstOrNull { it.language().substringBefore('-') == language && !it.automatic() }
            ?: tracks.firstOrNull { it.language().substringBefore('-') == language }
            ?: tracks.firstOrNull { !it.automatic() } ?: tracks.firstOrNull()
    }

    private fun clearCaptions() {
        captionJob?.cancel(); captionJob = null
        captionEnabled = false; captionLoading = false; captionError = false
        captionCues = emptyList(); captions = emptyList(); captionTrack = null
    }
    private fun toggleCaptions() {
        if (captionEnabled) {
            playbackService?.captionsOn = false
            captionEnabled = false; captionJob?.cancel(); captionJob = null
            captionLoading = false; captionError = false; captionCues = emptyList()
        } else captionTrack?.let { chooseCaption(it) }
    }
    private fun chooseCaption(track: LabProvider.Caption) {
        if (track !in captions || stopped) return
        captionJob?.cancel()
        playbackService?.apply { captionsOn = true; captionLanguage = track.language(); captionAutomatic = track.automatic() }
        captionTrack = track; captionEnabled = true; captionLoading = true
        captionError = false; captionCues = emptyList()
        captionJob = captionScope.launch {
            try {
                val parsed = CaptionLoader.load(track.url())
                captionCues = parsed
                captionError = parsed.isEmpty()
                if (captionError) captionEnabled = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                captionEnabled = false; captionError = true
            } finally {
                if (captionTrack == track && captionEnabled || captionTrack == track && captionError)
                    captionLoading = false
            }
        }
    }

    private fun selectQuality(choice: LabProvider.Candidate) {
        if (busy || stopped || choice !in choices) return
        preferredChoice = choice
        selectedQuality = choice.label()
    }

    private fun canStartPlayback() =
        screenVisible && !stopped && !pip && playbackService?.visibleVideo == true

    private fun startWhenReady() {
        val current = opening ?: return
        val hit = selected ?: return
        val choice = preferredChoice ?: return
        val position = current.takeStart(
            ready = !busy && !hasMedia && resumeReady && canStartPlayback(),
            savedPositionMs = resumeMs,
            durationMs = hit.durationMs()
        ) ?: return
        play(choice, position, current.autoplay)
    }

    private fun playSelected() {
        if (hasMedia || busy || !resumeReady || !canStartPlayback()) return
        val hit = selected ?: return
        val choice = preferredChoice ?: AudioChoices.initial(choices, library.recPolicy.value?.languages.orEmpty(),
            library.preferences.value?.quality ?: 1080) ?: return
        opening = null
        play(choice, ResumePosition.clamp(resumeMs, hit.durationMs(), completed = false), autoplay = true)
    }

    private fun play(
        choice: LabProvider.Candidate,
        position: Long = player.currentPosition.coerceAtLeast(0L),
        autoplay: Boolean = player.playWhenReady
    ) {
        if (busy || !canStartPlayback() || choice !in choices) return
        val audio = choice.audio()
        if (!NetworkPolicy.mediaUrl(choice.video()) || (audio != null && !NetworkPolicy.mediaUrl(audio))) {
            error = getString(R.string.youtube_request_error, "INVALID_MEDIA"); return
        }
        val service = playbackService ?: return
        val hit = selected ?: return
        if (!hasMedia && openingQueue?.recommendationSource == true &&
            !library.feedback.value.exclusions.allows(hit)) {
            error = "Видео больше не входит в рекомендации."
            return
        }
        error = null
        try {
            startupTrace?.add(PlaybackTrace.Event.PLAY_REQUESTED)
            firstFrame = false
            player.setPlaybackSpeed(speed)
            service.playSelection(YoutubePlaybackService.Active(hit, choices, choice, publicationDate,
                captions, summary, diagnostic, choice.audio(), selectedChapters), position, autoplay, autoQuality, startupTrace)
            startupTrace = null
            preferredChoice = choice
            selectedQuality = choice.label()
            service.captionsOn = captionEnabled
            service.captionLanguage = captionTrack?.language()
            service.captionAutomatic = captionTrack?.automatic() == true
            hasMedia = true
            service.setPlaybackQueue(openingQueue, selectedRelated)
            resumeMs = 0
        } catch (e: RuntimeException) {
            error = getString(R.string.youtube_background_error)
            // Stop partial preparation if starting or configuring the service failed.
            resetPlayback()
        }
    }
    override fun onStart() {
        super.onStart()
        stopped = false
        screenVisible = true
        playbackService?.setPlayerVisible(true)
        if (playerReady) refreshPlayerState(player)
        if (interruptedInspection) {
            interruptedInspection = false
            selected?.let(::loadStreams)
        }
        startWhenReady()
        updateScreenAwake()
    }
    override fun onResume() {
        super.onResume()
        playbackService?.setPlayerVisible(true)
        startWhenReady()
        updateScreenAwake()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && screenVisible) {
            playbackService?.setPlayerVisible(true)
            startWhenReady()
        }
    }
    override fun onStop() {
        playbackService?.checkpoint()
        screenVisible = false
        playbackService?.setPlayerVisible(isInPictureInPictureMode)
        updateScreenAwake()
        captionJob?.cancel()
        captionLoading = false
        stopped = true
        val retryInspection = busy && selected != null
        if (busy) cancelRequest()
        interruptedInspection = retryInspection
        // The service owns the player; neither screen lock nor Home stops audio.
        super.onStop()
    }
    override fun onDestroy() {
        // Release our wake flag even if destruction occurs while exiting PiP.
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        cancelRequest()
        worker.shutdownNow()
        captionScope.cancel()
        attachedPlayerView?.player = null
        attachedPlayerView = null
        if (::player.isInitialized && playerReady) player.removeListener(listener)
        if (bound) unbindService(connection)
        playbackService = null
        super.onDestroy()
    }
}

internal fun canToggleCaptions(captionCount: Int, busy: Boolean): Boolean = captionCount > 0 && !busy

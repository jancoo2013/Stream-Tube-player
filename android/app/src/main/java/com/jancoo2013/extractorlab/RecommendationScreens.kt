package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import com.jancoo2013.videoplayer.NavGlyph
import androidx.compose.ui.Alignment

private const val HOME_PAGING_LOG_TAG = "StreamTubeHomePaging"

internal fun homeRecommendationRows(snapshot: FeedSnapshot?, refresh: Int, previousFirst: String?): List<RecRow> {
    val rows = snapshot?.rows.orEmpty()
    if (refresh <= 0 || snapshot?.engine2Used == true) return rows
    return if (snapshot?.importedTopicsActive == true)
        rotateImportedRecommendationRows(rows) { it.hit.id() == previousFirst }
    else rotateRecommendationRows(rows, refresh) { it.hit.id() == previousFirst }
}

/** True for a new refresh or changed preferences; returning from video must not rerun discovery. */
internal fun shouldRunFeedRefresh(
    refresh: Int, completedRefresh: Int, policySignature: Int, completedPolicySignature: Int,
    online: Boolean
): Boolean = online && (refresh != completedRefresh || policySignature != completedPolicySignature)

internal enum class FeedStatus { LOADING, READY, EMPTY, PARTIAL, OFFLINE_EMPTY }
internal fun feedStatus(loaded: Boolean, size: Int, refreshing: Boolean, failed: Boolean) = when {
    !loaded || (refreshing && size==0) -> FeedStatus.LOADING
    failed && size==0 -> FeedStatus.OFFLINE_EMPTY
    failed -> FeedStatus.PARTIAL
    size==0 -> FeedStatus.EMPTY
    else -> FeedStatus.READY
}

/** Screen-owned scope survives removing the card that initiated the action. */
internal class RecommendationActions(private val library: Library, private val scope: CoroutineScope) {
    val snackbar = SnackbarHostState()

    fun exclude(hit: LabProvider.Hit, channel: Boolean) = scope.launch {
        try {
            var receipt: ExclusionUndo? = null
            library.change { receipt = excludeRecommendation(hit, channel) }
            val undo = receipt ?: return@launch
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                if (channel) "Канал исключён из рекомендаций" else "Видео скрыто",
                actionLabel = "Отменить", withDismissAction = true, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) library.change { undoRecommendation(undo) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { snackbar.showSnackbar("Не удалось изменить исключения") }
    }

    fun save(hit: LabProvider.Hit, shelf: Shelf, saved: Boolean) = scope.launch {
        try { library.change { setSaved(shelf, hit, saved) } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { snackbar.showSnackbar("Не удалось изменить библиотеку") }
    }
}

@Composable
internal fun rememberRecommendationActions(library: Library): RecommendationActions {
    val scope = rememberCoroutineScope()
    return remember(library, scope) { RecommendationActions(library, scope) }
}

@Composable
internal fun RecCard(library: Library, row: RecRow, open: (LabProvider.Hit) -> Unit, enabled: Boolean,
    actionsOwner: RecommendationActions, compact: Boolean = false, avatarReady: Boolean = false) {
    val hit = row.hit
    var menu by remember(hit.id()) { mutableStateOf(false) }
    val revision by library.revision.collectAsState()
    val saved by produceState<Set<String>?>(null, hit.id(), menu, revision) {
        value = if (menu) library.read { marked(hit.id()) } else null
    }
    val actions: @Composable () -> Unit = {
    Box {
        IconButton(onClick={ menu=true }) { NavGlyph("more", "Действия с видео") }
        DropdownMenu(expanded=menu,onDismissRequest={ menu=false }) {
            DropdownMenuItem(text={Text("Не интересно")},onClick={
                menu=false
                actionsOwner.exclude(hit, false)
            })
            val channel = hit.channelId()?.takeIf(NetworkPolicy::validChannelId)
            if(channel!=null) DropdownMenuItem(text={Text("Не рекомендовать этот канал")},onClick={
                menu=false
                actionsOwner.exclude(hit, true)
            })
            listOf(Shelf.LATER to "Смотреть позже",Shelf.FAVORITES to "В избранное").forEach { (s,label) ->
                val marked = saved?.contains(s.key) == true
                val caption = if (!marked) label else if (s == Shelf.LATER) "Убрать из «Смотреть позже»" else "Убрать из избранного"
                DropdownMenuItem(text={Text(caption)},enabled=saved!=null,onClick={
                    menu=false
                    actionsOwner.save(hit, s, !marked)
                })
            }
        }
    }
    }
    if (compact) {
        VideoCardLayout(hit, enabled, compact = true, actions = actions,
            channelAvatar = { WatchChannelAvatar(library, hit.channelId(), hit.channel().orEmpty(), avatarReady, 34.dp) }) { open(hit) }
    } else Column {
        VideoCard(hit,enabled) { open(hit) }
        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp),horizontalArrangement=Arrangement.SpaceBetween,
            verticalAlignment=Alignment.CenterVertically) {
            Text(row.reason,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            actions()
        }
    }
}

@Composable
internal fun HomeRecommendations(library: Library, online: Boolean, list: LazyListState,
    open: (LabProvider.Hit, List<LabProvider.Hit>) -> Unit,
    openRecommended: (LabProvider.Hit, List<LabProvider.Hit>) -> Unit = open,
    playbackActive: Boolean = false,
    session: HomeFeedSession) {
    val entered = remember(session) { SystemClock.elapsedRealtime() }
    fun trace(event: String) {
        if (Log.isLoggable(HOME_PAGING_LOG_TAG, Log.DEBUG))
            Log.d(HOME_PAGING_LOG_TAG, "$event elapsedMs=${SystemClock.elapsedRealtime() - entered}")
    }
    LaunchedEffect(session, list) {
        trace("entry")
        snapshotFlow { session.capture?.feed?.rows?.isNotEmpty() == true }.first { it }
        trace("first publication")
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { item ->
            (item.key as? String)?.let(NetworkPolicy::validId) == true
        } }.first { it }
        trace("first visible card")
    }
    val revision by library.revision.collectAsState()
    val invalidation by library.homeInvalidation.collectAsState()
    val viewingRevision by library.viewingRevision.collectAsState()
    val sessionRevision by library.sessionRevision.collectAsState()
    val sessionVisit by library.sessionVisitRevision.collectAsState()
    val feedback by library.feedback.collectAsState()
    val actionsOwner = rememberRecommendationActions(library)
    val policy by library.recPolicy.collectAsState()
    val impressionRevision by library.homeImpressionRevision.collectAsState()
    SubscriptionDiscoveryUpdates(library, online && policy?.personal == true)
    // Saved by the screen-level SaveableStateHolder across video/search/library navigation.
    var refresh by rememberSaveable { mutableIntStateOf(0) }
    var completedRefresh by rememberSaveable { mutableIntStateOf(-1) }
    var completedPolicySignature by rememberSaveable { mutableIntStateOf(Int.MIN_VALUE) }
    var completedTakeoutRevision by rememberSaveable { mutableLongStateOf(-1L) }
    var rotationTakeoutRevision by rememberSaveable { mutableLongStateOf(-1L) }
    // Keep explicit refresh rotation separate from qualified, actual impressions.
    var previousPage by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var recentRefreshIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var recentRefreshRevision by rememberSaveable { mutableLongStateOf(-1L) }
    val scope = rememberCoroutineScope()
    val returnToTop = remember(session) { HomeScrollToTop(session.impressions) }
    var loading by remember(refresh, online, policy) {
        mutableStateOf(policy?.let {
            shouldRunFeedRefresh(refresh, completedRefresh, it.hashCode(), completedPolicySignature, online)
        } == true)
    }
    var appending by remember(refresh, online, policy, playbackActive) { mutableStateOf(false) }
    var partial by remember { mutableStateOf(false) }
    var refreshMessage by rememberSaveable { mutableStateOf("") }
    var appendMessage by remember(refresh, policy) { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(HOME_REFRESH_PAGE) }

    fun displayedIds(): List<String> {
        if (returnToTop.active) return emptyList()
        return list.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.filter(NetworkPolicy::validId)
    }

    LaunchedEffect(list, refresh) {
        snapshotFlow {
            val current = session.capture
            if (current?.refresh != refresh || current.policy != policy ||
                (current.invalidation != invalidation && current.feedbackRevision == feedback.revision)) {
                emptyList<String>() to null
            } else {
                val index = list.firstVisibleItemIndex
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                val key = (item?.key as? String)?.takeIf(NetworkPolicy::validId)
                displayedIds() to key?.let { HomeScrollAnchor(refresh, it, index, list.firstVisibleItemScrollOffset) }
            }
        }.collect { (ids, anchor) ->
            session.exposed.addAll(ids)
            if (ids.isNotEmpty()) session.scrollAnchor = anchor
        }
    }

    fun currentImpressionScope(): Pair<LearningPolicy, Long>? =
        library.recPolicy.value?.let { it to library.homeImpressionRevision.value }

    suspend fun readFeed(retained: HomeFeedCapture? = null, append: Boolean = false, rerank: Boolean = false,
                         prepareTail: Boolean = false, refreshTail: Boolean = false): HomeFeedCapture {
        val requestedRefresh = refresh
        val rotation = rotationTakeoutRevision
        val previous = previousPage.toSet()
        val impressionScope = currentImpressionScope()
        val recent = if (recentRefreshRevision == impressionScope?.second) recentRefreshIds.toSet() else emptySet()
        val saturation = impressionScope?.takeIf { it.first.personal && it.first.learning }
            ?.let { session.impressions.saturationInput(it, SystemClock.elapsedRealtime()) }
        if (prepareTail && retained != null && retained.current(library) && saturation == null && !retained.saturationApplied &&
            !retained.needsSessionRerank(library.sessionRevision.value)) return retained
        val reorder = rerank || (prepareTail && (saturation != null || retained?.saturationApplied == true))
        val start = SystemClock.elapsedRealtime()
        return readWithHomeExposure(retained, exposed = {
            if (session.capture?.refresh == requestedRefresh) session.exposed.addAll(displayedIds())
            session.exposed.toSet()
        }, rerank = reorder) { exposed ->
            readHomeCapture(library, requestedRefresh, rotation, previous, recent, retained, append, exposed, reorder,
                impressionScope, saturation, refreshTail = refreshTail)
        }.also { trace("local ranking ms=${SystemClock.elapsedRealtime() - start}") }
    }

    fun restoreScroll(previous: HomeFeedCapture, next: HomeFeedCapture) {
        val anchor = session.scrollAnchor?.takeIf { it.refresh == next.refresh } ?: return
        val wasHidden = previous.policy != next.policy ||
            (previous.invalidation != next.invalidation && previous.feedbackRevision == next.feedbackRevision)
        if (!wasHidden) return
        val rows = next.feed.rows.take(limit)
        val index = rows.indexOfFirst { it.hit.id() == anchor.videoId }
        if (index >= 0) list.requestScrollToItem(index, anchor.offset)
        else if (rows.isNotEmpty()) list.requestScrollToItem(anchor.index.coerceAtMost(rows.lastIndex))
    }

    fun publish(expected: HomeFeedCapture?, result: HomeFeedCapture): Boolean {
        val accepted = session.publish(expected, result, refresh, result.current(library))
        if (!accepted) trace("rejected stale publication count=${session.rejectedPublications}")
        if (accepted && expected != null) restoreScroll(expected, result)
        return accepted
    }

    // Catalog writes are coalesced by the discovery owner. Hard changes must still
    // revalidate the displayed feed while a slow request is outstanding.
    LaunchedEffect(revision, invalidation, viewingRevision, sessionRevision, feedback.revision, policy, playbackActive, online, loading, appending, refresh) {
        if (policy == null || playbackActive) return@LaunchedEffect
        val old = session.capture
        if ((loading || appending) && (old == null || old.refresh != refresh || old.policy != policy ||
                (old.invalidation == invalidation && old.feedbackRevision == feedback.revision &&
                    old.sessionRevision == sessionRevision && old.viewing == viewingRevision))) return@LaunchedEffect
        if (session.reusable(library, refresh) != null) return@LaunchedEffect
        try {
            val result = readFeed(old)
            publish(old, result)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { partial = true; refreshMessage = "Не удалось прочитать сохранённые рекомендации." }
    }
    LaunchedEffect(refresh, online, policy) {
        val currentPolicy = policy ?: return@LaunchedEffect
        if (!shouldRunFeedRefresh(refresh, completedRefresh, currentPolicy.hashCode(),
                completedPolicySignature, online)) {
            loading = false
            return@LaunchedEffect
        }
        val importRevision = currentPolicy.takeoutRevision.takeIf { it > 0 && it != completedTakeoutRevision }
        val manual = importRevision == null && refresh > 0 && refresh != completedRefresh
        loading = true
        partial = false
        refreshMessage = ""
        try {
            val generation = refresh
            val before = if (manual) previousPage.toSet() else emptySet()
            val expected = session.capture
            val retained = expected?.takeIf { it.refresh == generation }
            val local = session.reusable(library, generation) ?: readFeed(retained)
            val replacements = homeRefreshNovelty(before, local.feed.rows).replacements
            var waiting = manual && replacements == 0 && expected != null && expected.current(library)
            // Keep the current page actionable until a genuinely different page wins.
            val initial = if (waiting) checkNotNull(expected).copy(refresh = generation) else local
            if (initial.policy != currentPolicy || !publish(expected, initial)) return@LaunchedEffect
            fun resetPage() {
                session.scrollAnchor = null
                session.exposed.clear()
                limit = HOME_REFRESH_PAGE
                list.requestScrollToItem(0)
            }
            if (manual && !waiting && retained == null) resetPage()
            val impressionScope = currentImpressionScope()
            val exposed = if (manual && recentRefreshRevision == impressionScope?.second)
                recentRefreshIds.toSet() else emptySet()
            var result = RefreshOutcome(0, 0)
            if (!manual || replacements < HOME_REFRESH_PAGE) {
                trace("discovery start")
                try {
                    for (attempt in 0 until (if (manual) 2 else 1)) {
                        val batch = refreshRecommendations(library, manual, importRevision = importRevision,
                            exposedIds = exposed, impressionScope = impressionScope, fetchPage = session.fetchPage)
                        result = RefreshOutcome(result.requests + batch.requests, result.failures + batch.failures)
                        if (generation != refresh || library.recPolicy.value != currentPolicy) {
                            trace("rejected obsolete discovery")
                            return@LaunchedEffect
                        }
                        if (batch.requests <= batch.failures) break
                        val latest = session.capture ?: break
                        val next = if (waiting) readFeed()
                            else readFeed(latest, rerank = true, refreshTail = manual)
                        val novelty = homeRefreshNovelty(before, next.feed.rows).replacements
                        if (!waiting || novelty > 0) {
                            if (!publish(latest, next)) break
                            if (waiting) resetPage()
                            waiting = false
                        }
                        if (!manual || novelty >= HOME_REFRESH_PAGE) break
                    }
                } finally { trace("discovery complete") }
            }
            partial = result.failures > 0
            refreshMessage = homeRefreshError(result.requests, result.failures).orEmpty()
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { partial = true; refreshMessage = "Не удалось обновить ленту. Сохранённые видео доступны." }
        finally { loading = false }
        completedRefresh = refresh
        completedPolicySignature = currentPolicy.hashCode()
        completedTakeoutRevision = currentPolicy.takeoutRevision
    }
    LaunchedEffect(sessionVisit, online, policy, playbackActive, loading, appending, refresh) {
        val currentPolicy = policy ?: return@LaunchedEffect
        if (!online || playbackActive || loading || appending || !currentPolicy.personal || !currentPolicy.learning)
            return@LaunchedEffect
        val requestedVisit = sessionVisit
        while (library.sessionVisitRevision.value == requestedVisit) {
            val now = System.currentTimeMillis()
            val next = session.discovery.readyAt(requestedVisit, now) ?: break
            delay((next - now).coerceAtLeast(0))
            if (library.sessionVisitRevision.value != requestedVisit || library.recPolicy.value != currentPolicy) break
            val result = try {
                val impressionScope = currentImpressionScope()
                refreshRecommendations(library, manual = false,
                    exposedIds = session.impressions.recentIds(impressionScope, SystemClock.elapsedRealtime()),
                    sessionVisit = requestedVisit, impressionScope = impressionScope)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                RefreshOutcome(0, 0, SessionDiscoveryResult.Failed(System.currentTimeMillis() + HOME_PAGE_RETRY_MS))
            }
            val outcome = checkNotNull(result.session)
            session.discovery.record(requestedVisit, outcome, System.currentTimeMillis())
            when (outcome) {
                SessionDiscoveryResult.Cancelled -> {
                    if (library.sessionVisitRevision.value != requestedVisit || library.recPolicy.value != currentPolicy) break
                    val time = System.currentTimeMillis()
                    session.discovery.record(requestedVisit, SessionDiscoveryResult.Deferred(time + HOME_PAGE_RETRY_MS), time)
                }
                SessionDiscoveryResult.Completed -> {
                    if (result.requests > result.failures) {
                        repeat(2) {
                            val old = session.capture ?: return@LaunchedEffect
                            val updated = try { readFeed(old, rerank = true) }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { return@LaunchedEffect }
                            if (publish(old, updated)) return@LaunchedEffect
                        }
                    }
                    break
                }
                is SessionDiscoveryResult.Deferred, is SessionDiscoveryResult.Failed -> Unit
            }
        }
    }
    val capture = session.capture
    // A committed feedback change can retain the admitted visible prefix while its tail is reranked.
    // Never show an excluded card during that interval, even with a stale capture.
    val home = capture?.takeIf { it.policy == policy &&
        (it.invalidation == invalidation || it.feedbackRevision != feedback.revision) }?.feed
    val visibleRows = remember(home, feedback) {
        home?.rows.orEmpty().filter { feedback.exclusions.allows(it.hit) }
    }
    val resume = home?.resume.orEmpty().filter { feedback.exclusions.allows(it) }
    val status = feedStatus(home != null, visibleRows.size, loading, partial || home?.recentFailure == true)
    val visible = remember(visibleRows, limit) { visibleRows.take(limit) }
    val visibleCount by rememberUpdatedState(visible.size)
    val preparedCount by rememberUpdatedState(visibleRows.size)
    LaunchedEffect(list, online, policy, refresh, playbackActive) {
        session.pagination.connectivity(online)
        if (policy == null || playbackActive) return@LaunchedEffect
        var localEnd: HomeFeedCapture? = null
        while (true) {
            snapshotFlow {
                val current = session.capture
                val rendered = visibleCount
                // Controls and status are outside the list. Only recommendation cards carry video IDs.
                val lastCard = list.layoutInfo.visibleItemsInfo.lastOrNull {
                    (it.key as? String)?.let(NetworkPolicy::validId) == true
                }?.index
                !returnToTop.active && current != null && current.refresh == refresh && current.policy == policy &&
                    ((online && !loading) || preparedCount > rendered ||
                        (current !== localEnd && rendered > 0 && current.feed.eligibleUnseen > 0)) &&
                    shouldAdvanceHome(lastCard, rendered, list.firstVisibleItemIndex >= rendered)
            }.first { it }
            if (returnToTop.active) continue
            if (loading || !online) {
                // Reveal the reserve without waiting for the network or starting another discovery.
                // Once exhausted, try the remaining local inventory once per distinct capture.
                val old = session.capture ?: continue
                if (preparedCount > visibleCount) {
                    limit = minOf(limit + HOME_REFRESH_PAGE, preparedCount)
                } else {
                    localEnd = old
                    try {
                        val next = readFeed(old, append = true)
                        if (next.feed.rows.size > old.feed.rows.size) publish(old, next)
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { partial = true }
                }
                withFrameNanos { }
                continue
            }
            appending = true
            appendMessage = ""
            val retry = try {
                session.pagination.advance(library, { refresh }, limit, online, fetchPage = session.fetchPage,
                    read = { old, mode ->
                        readFeed(old, append = mode == HomePageRead.APPEND, prepareTail = mode == HomePageRead.PREPARE)
                    }, reveal = { limit = it }, onPublished = ::restoreScroll)
            } finally {
                appending = false
            }
            val report = session.pagination.report
            if (Log.isLoggable(HOME_PAGING_LOG_TAG, Log.DEBUG)) {
                Log.d(HOME_PAGING_LOG_TAG, "$report, rejectedPublications=${session.rejectedPublications}")
            }
            if (report.state == "provider failure" || report.state == "load failure")
                appendMessage = "Не удалось загрузить ещё видео. Повторим автоматически."
            else if (report.state == "no eligible new rows" || report.state == "no source due")
                appendMessage = "Пока нет новых подходящих видео. Повторим загрузку автоматически."
            if (retry > 0) delay(retry) else withFrameNanos { }
        }
    }
    val source = remember(visibleRows) { visibleRows.map { it.hit } }
    val impressionRows by rememberUpdatedState(remember(visible) { visible.associateBy { it.hit.id() } })
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(list, refresh, policy, impressionRevision, playbackActive, view, lifecycle) {
        val currentPolicy = policy
        // REC-15A rotation can still collect qualified impressions with learning paused.
        val impressionScope = currentPolicy?.let { it to impressionRevision }
        if (session.impressions.setScope(impressionScope)) recentRefreshIds = arrayListOf()
        if (currentPolicy == null || playbackActive) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    if (!returnToTop.active && view.isShown && view.hasWindowFocus() &&
                        session.capture?.refresh == refresh && session.capture?.policy == currentPolicy &&
                        library.recPolicy.value == currentPolicy && library.homeImpressionRevision.value == impressionRevision) {
                        val layout = list.layoutInfo
                        val cards = layout.visibleItemsInfo.mapNotNull { item ->
                            val id = item.key as? String ?: return@mapNotNull null
                            val row = impressionRows[id] ?: return@mapNotNull null
                            if (!qualifiesHomeImpression(item.offset, item.size,
                                    layout.viewportStartOffset, layout.viewportEndOffset)) return@mapNotNull null
                            VisibleHomeCard(row.hit.id(), row.hit.channelId()?.takeIf(NetworkPolicy::validChannelId),
                                row.hit.title().orEmpty().take(240), row.saturationTopic)
                        }
                        session.impressions.sample(refresh, SystemClock.elapsedRealtime(), cards)
                    } else session.impressions.pause()
                    delay(HOME_IMPRESSION_SAMPLE_MS)
                }
            } finally { session.impressions.pause() }
        }
    }
    val canRefresh = online && policy != null && (!loading ||
        (visibleRows.isNotEmpty() && capture?.refresh == refresh && refresh == 0))
    Column(Modifier.fillMaxSize()) {
        HomeFeedControls(library, policy, refreshEnabled = canRefresh, onRefresh = refreshFeed@{
            val currentPolicy = policy ?: return@refreshFeed
            if (!canRefresh) return@refreshFeed

            previousPage = ArrayList(visibleRows.take(limit).map { it.hit.id() })
            val impressionScope = currentImpressionScope()
            recentRefreshRevision = impressionScope?.second ?: -1L
            recentRefreshIds = rememberRefreshedIds(emptyList(),
                session.impressions.recentIds(impressionScope, SystemClock.elapsedRealtime()).toList())
            rotationTakeoutRevision = currentPolicy.takeoutRevision
            session.impressions.pause()
            // Change generation synchronously, before a suspended pagination turn can publish.
            loading = true
            refresh++
        })
        if (status == FeedStatus.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (visibleRows.isEmpty() && refreshMessage.isNotEmpty()) Text(refreshMessage, style = MaterialTheme.typography.bodySmall)
        else if (status == FeedStatus.OFFLINE_EMPTY)
            Text("Источники недоступны. Повтори попытку позже.")
        if (home?.importedWatchIndexUnavailable == true)
            Text("Индекс просмотров YouTube недоступен. Повторно импортируй историю после удаления старого импорта.",
                style = MaterialTheme.typography.bodySmall)
        if (!online) Text("Обновление временно недоступно.", style = MaterialTheme.typography.bodySmall)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), state = list,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if(home!=null) {
                    if(status==FeedStatus.EMPTY || status==FeedStatus.OFFLINE_EMPTY) item {
                        Text(when {
                            appending -> "Ищем подходящие видео…"
                            online -> "Пока нет подходящих рекомендаций. Поиск продолжится автоматически."
                            policy?.personal == true && policy?.manualTopics?.any { it.weight == 100 } == true ->
                                "По выбранной теме пока нет видео. Можно изменить интересы."
                            else -> "Пока нет подходящих рекомендаций."
                        })
                    }
                    items(visible,key={it.hit.id()}) { row ->
                        RecCard(library, row, openCard@{ hit ->
                            if (capture.current(library)) openRecommended(hit, source)
                            else scope.launch {
                                // Revalidate a tap during catalog writes; never stamp a stale queue as current.
                                try {
                                    val old = session.capture ?: return@launch
                                    val checked = readFeed(old)
                                    if (session.capture === old && checked.current(library) && checked.refresh == refresh &&
                                        checked.feed.rows.any { it.hit.id() == hit.id() }) {
                                        val valid = checked.feed.rows.map { it.hit }
                                        openRecommended(valid.first { it.id() == hit.id() }, valid)
                                    }
                                } catch (cancel: CancellationException) { throw cancel }
                                catch (_: Exception) { refreshMessage = "Не удалось проверить актуальность видео." }
                            }
                        }, true, actionsOwner, compact = true, avatarReady = online && !loading && !appending)
                    }
                    if (appending || appendMessage.isNotEmpty()) item(key = "home:continuation") {
                        Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (appending) LinearProgressIndicator(Modifier.fillMaxWidth())
                            else Text(appendMessage, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    // Saved progress is not a recommendation and must not pin the top of the refreshed feed.
                    if(resume.isNotEmpty()) item {
                        Text("Продолжить просмотр",style=MaterialTheme.typography.titleMedium)
                    }
                    items(resume,key={"resume:"+it.id()}) { hit -> VideoCard(hit,true) { open(hit, resume) } }
                }
            }
            HomeScrollTopControl(list, returnToTop, Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 8.dp))
            SnackbarHost(actionsOwner.snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
internal fun rememberNextVideos(library: Library, current: LabProvider.Hit, related: List<LabProvider.Hit>,
                        ready: Boolean): List<RecRow> {
    val revision by library.revision.collectAsState()
    val policy by library.recPolicy.collectAsState()
    val feedback by library.feedback.collectAsState()
    var rows by remember(current,related,ready,policy,revision) { mutableStateOf(emptyList<RecRow>()) }
    LaunchedEffect(current,related,revision,policy,ready) {
        if(ready) {
            val (result, captured) = library.read { recommendations(current,related).rows to library.revision.value }
            if (library.revision.value == captured && library.recPolicy.value == policy && policy != null) {
                val stamp = RecommendationStamp(requireNotNull(policy),captured)
                rows = result.map { it.copy(stamp=stamp) }
            }
        }
    }
    return rows.takeIf { ready }.orEmpty().filter { feedback.exclusions.allows(it.hit) }
}

@Composable
internal fun PersonalizationSettings(library: Library, p: LearningPolicy, onChange: (LearningPolicy) -> Unit, showDiagnostics: Boolean) {
    val revision by library.revision.collectAsState()
    val scope=rememberCoroutineScope()
    var reset by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf("") }
    var diagnostics by remember { mutableStateOf(false) }
    val exclusions by produceState(emptyList<Triple<String,String,String>>(),revision,manage) {
        if(manage.isNotEmpty()) value=library.read { exclusions().filter { it.first==manage } }
    }
    Text("Персонализация",style=MaterialTheme.typography.titleMedium)
    Text("Темы и языки выбираются на главной странице.", style=MaterialTheme.typography.bodySmall)
    Text("Профиль хранится на устройстве. При обновлении персональной ленты YouTube получает запросы по отдельным темам и каналам из твоих интересов.")
    Option("Персональные рекомендации",p.personal) { onChange(p.copy(personal=it)) }
    Text("При выключении персонализации ручные и изученные интересы не влияют на рекомендации. Языки и исключения действуют всегда.")
    Option("Приостановить обучение",!p.learning) { onChange(p.copy(learning=!it)) }
    Text("На паузе новые просмотры, запросы и сохранения не пополняют профиль. История и библиотека работают отдельно.")
    ChoiceMenu("Доля новых каналов · "+(100*p.exploration).toInt()+"%",listOf(0,10,20,30,40),{ "$it%" }) {
        onChange(p.copy(exploration=it/100.0))
    }
    TextButton(onClick={reset=true}) {Text("Сбросить изученные интересы")}
    if(reset) AlertDialog(onDismissRequest={reset=false},title={Text("Сбросить интересы?")},
        text={Text("Будут удалены сигналы обучения и персональные подборки. Ручные интересы, история, подписки, избранное, «Смотреть позже» и исключения сохранятся.")},
        confirmButton={TextButton(onClick={reset=false; scope.launch { library.change { resetProfile() } }}) {Text("Сбросить")}},
        dismissButton={TextButton(onClick={reset=false}) {Text("Отмена")}})
    listOf("channel" to "Исключённые каналы","video" to "Скрытые видео").forEach { (type,label) ->
        TextButton(onClick={manage=if(manage==type) "" else type}) {Text(label)}
        if(manage==type) {
            var limit by remember(type) { mutableIntStateOf(12) }
            if(exclusions.isEmpty()) Text("Список пуст")
            exclusions.take(limit).forEach { (_,id,name) ->
                TextButton(onClick={scope.launch {library.change {
                    restoreRecommendation(type,id)
                }}}) { Text("Вернуть · $name") }
            }
            if(exclusions.size>limit) TextButton(onClick={limit+=12}) {Text("Показать ещё")}
        }
    }
    if(showDiagnostics) TextButton(onClick={diagnostics=!diagnostics}) {Text("Диагностика рекомендаций")}
    if(showDiagnostics && diagnostics) {
        val report by produceState<FeedSnapshot?>(null,revision) { value=library.read { recommendations(includeTopicAudit = true) } }
        report?.let {
            Text("Наблюдений: "+it.observations+" · в кеше: "+it.cached+" · источники: "+it.sources)
            Text("Темы (7 / 60 дней): "+it.topics.joinToString()+"\nКаналы: "+it.channels.joinToString())
            Text("Отфильтровано: "+it.filtered+" · повторы: "+it.duplicates+
                " · источников проверено за час: "+it.attempts)
            it.topicAudit?.let { a ->
                Text(if (a.skippedTopicBudget) "Тест классификатора: слишком много или некорректные ограничения."
                    else "Тест классификатора: выборка ${a.sampled}/${a.eligiblePool}, полные описания ${a.completeMetadata}, " +
                        "решения: внутри ${a.inside}, вне ${a.outside}, неизвестно ${a.uncertain}; " +
                        "условно подходят ${a.hypotheticalPass}. На выдачу не влияет.")
            }
            if(it.lastSuccess>0) Text("Последнее обновление: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.lastSuccess)))
            it.rows.take(3).forEach { row ->
                Text(row.hit.title().orEmpty()+" · "+row.score.parts().entries.joinToString {
                    e -> e.key+"="+"%.2f".format(java.util.Locale.ROOT,e.value)
                },style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}


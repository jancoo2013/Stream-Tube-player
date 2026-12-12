// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.runtime.*
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.jancoo2013.extractorlab.PlaybackTrace.Event.*
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import android.net.ConnectivityManager
import android.net.Network
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

@androidx.annotation.OptIn(UnstableApi::class)
class YoutubePlaybackService : MediaSessionService() {
    // Same-process, in-memory state only. Do not persist signed stream URLs.
    internal data class Active(
        val hit: LabProvider.Hit,
        val choices: List<LabProvider.Candidate>,
        val choice: LabProvider.Candidate,
        val date: String?,
        val captions: List<LabProvider.Caption>,
        val summary: String,
        val diagnostic: String,
        val audioOnly: String?,
        val chapters: List<VideoChapters.Chapter> = emptyList()
    )
    internal lateinit var player: ExoPlayer
        private set
    internal var active by mutableStateOf<Active?>(null)
        private set
    private val library by lazy { Library.get(this) }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val budget = RetryBudget()
    private var rejectedMedia = RejectedMedia()
    private fun resetRetries() {
        budget.reset()
        rejectedMedia = RejectedMedia()
    }
    private val advance = PlaybackAdvanceGate()
    private var advanceJob: Job? = null
    internal var playbackQueue: PlaybackQueue? = null
        private set
    internal var queueRelated: List<LabProvider.Hit> = emptyList()
        private set
    internal var queueError by mutableStateOf<String?>(null)
        private set
    private lateinit var bandwidthMeter: androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
    private lateinit var adaptiveMeter: InFlightBandwidthMeter
    private var indexedVideo = false
    internal var adaptiveHeight by mutableStateOf<Int?>(null)
        private set
    private var indexFailed = false
    private val reserve = NetworkLoadControl()
    private val bufferWindow = BufferWindow()
    private var measuredAt = -1L
    private var measuredBits = 0L
    private var sampleNetwork: Network? = null
    private var startupSampleAt = -1L
    private var startupSampleBits = 0L
    private var initialSourcePending = false
    private var allowFastFillUpgrade = false
    private var sourceIsUpgrade = false
    private var qualityChangedAt = 0L
    private var bufferingSince = -1L
    private var healthySince = -1L
    internal var automaticQuality by mutableStateOf(true)
        private set
    private var playbackTrace: PlaybackTrace.Session? = null
    private var sourceSequence = 0
    private var tracedPlaying = false
    private var tracedRebuffer = false
    private var tracedFirstFrame = false
    private var tracedAudioStart = false
    private var tracedWatchdogArmed = false
    private var traceSampleAt = -1L
    private var traceSampleBytes = 0L

    private fun activeTrace() = playbackTrace?.takeIf { it.recording() }

    private val bandwidthListener = androidx.media3.exoplayer.upstream.BandwidthMeter.EventListener { _, bytes, estimate ->
        if (bytes > 0 && estimate > 0) {
            measuredAt = clock(); measuredBits = estimate
            activeTrace()?.add(BANDWIDTH_ESTIMATE, estimate, bytes)
        }
    }
    private val qualityTick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, 2_000L)
            evaluateQuality()
        }
    }
    internal fun resumeAutomaticQuality() {
        if (automaticQuality) return
        enableAutomaticQuality(true)
        val item = active ?: return
        if (!indexFailed && !recovering && IndexedVideo.manifest(item.choice, item.choices) != null) {
            installSource(item, player.currentPosition.coerceAtLeast(0L), player.playWhenReady, cause = SourceCause.AUTO_MODE)
        }
    }

    internal fun enableAutomaticQuality(enabled: Boolean) {
        automaticQuality = enabled
        qualityChangedAt = clock()
        bufferingSince = -1L
        healthySince = -1L
    }
    private fun evaluateQuality() {
        val item = active ?: return
        val now = clock()
        val trace = activeTrace()
        if (trace != null) {
            val bytes = PlaybackTraffic.totals.totalBytes()
            val payloadBps = if (traceSampleAt >= 0 && now > traceSampleAt)
                (bytes - traceSampleBytes) * 8_000L / (now - traceSampleAt) else -1
            trace.add(BUFFER, player.totalBufferedDuration, payloadBps)
            traceSampleAt = now
            traceSampleBytes = bytes
        }
        if (indexedVideo) adaptiveHeight = player.videoFormat?.height?.takeIf { it > 0 }
        if (!automaticQuality || !player.playWhenReady || !visibleVideo || recovering ||
            recoveryError != null || player.playerError != null || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE ||
            player.playbackState !in setOf(Player.STATE_BUFFERING, Player.STATE_READY)) {
            reserve.extended = false
            bufferWindow.reset(); bufferingSince = -1L; healthySince = -1L; return
        }
        if (player.playbackState == Player.STATE_BUFFERING) {
            if (bufferingSince < 0L) bufferingSince = now
            healthySince = -1L
        } else {
            bufferingSince = -1L
            if (player.isPlaying && healthySince < 0L) healthySince = now
        }
        val buffer = player.totalBufferedDuration.coerceAtLeast(0L)
        val currentNetwork = network?.activeNetwork
        if (sampleNetwork != currentNetwork) {
            sampleNetwork = currentNetwork
            startupSampleAt = -1L
            bufferWindow.reset()
        }
        val window = bufferWindow.observe(now, PlaybackTraffic.totals.totalBytes(), buffer)
        if (window != null && currentNetwork != null) {
            // A short burst (or a fast initialization range) is insufficient evidence for a warm start.
            startupSampleAt = now
            startupSampleBits = window.upgradeBits
        }
        reserve.extended = window?.recentPressure == true
        if (trace != null && window != null) trace.add(QUALITY_WINDOW, window.bits, window.bufferGrowthMs,
            if (bufferingSince < 0L) 0L else now - bufferingSince)
        if (indexedVideo) {
            if (window != null && window.bits > 0 && (window.untilEmptyMs < 16_000 || bufferingSince >= 0)) {
                trace?.add(ADAPTIVE_LIMIT, window.bits, buffer, if (bufferingSince >= 0L) 1 else 0)
                adaptiveMeter.limit(window.bits, now)
            }
            return
        }
        val sameTrack = AudioChoices.forTrack(item.choices, item.choice.audioKey())
        val current = QualityOrder.height(item.choice.label())
        val audioRate = player.audioFormat?.bitrate?.takeIf { it > 0 } ?: 128_000
        val rates = sameTrack.mapNotNull { candidate ->
            val bits = candidate.mediaBitrate().takeIf { it > 0 } ?: candidate.index()?.let {
                it.bitrate().toLong() + audioRate
            }
            bits?.let { QualityOrder.height(candidate.label()) to it }
        }.toMap()
        val cap = library.preferences.value?.quality ?: 1080
        val recentEstimate = measuredBits.takeIf { measuredAt >= 0L && now - measuredAt <= 20_000L }
        val target = AdaptiveQuality.target(current, sameTrack.map { QualityOrder.height(it.label()) },
            cap, recentEstimate,
            if (bufferingSince < 0L) 0L else now - bufferingSince,
            buffer,
            if (healthySince < 0L) 0L else now - healthySince, now - qualityChangedAt,
            player.playbackParameters.speed, window, rates, allowFastFillUpgrade, sourceIsUpgrade)
        if (target == current || !connected.value) return
        val upgrading = target > current
        if (upgrading && player.duration > 0 &&
            player.duration - player.currentPosition < 15_000L * player.playbackParameters.speed) return
        val choice = sameTrack.firstOrNull { QualityOrder.height(it.label()) == target &&
            it.audioLanguage() == item.choice.audioLanguage() && it.audioType() == item.choice.audioType() &&
            (!upgrading || it.audio() == item.choice.audio()) } ?: return
        val nowSeconds = System.currentTimeMillis() / 1000
        if (RecoveryPolicy.expired(choice.video(), nowSeconds) || RecoveryPolicy.expired(choice.audio(), nowSeconds)) {
            if (!upgrading) refreshStreams(false)
            return
        }
        trace?.add(PROGRESSIVE_SWITCH, current.toLong(), target.toLong(), window?.bits ?: -1,
            buffer, if (bufferingSince < 0L) 0L else now - bufferingSince,
            cap.toLong(), recentEstimate ?: -1, window?.upgradeBits ?: -1,
            (player.playbackParameters.speed * 1_000).toLong())
        qualityChangedAt = now
        bufferingSince = -1L; healthySince = -1L
        sampleViewing()
        installSource(item.copy(choice = choice, audioOnly = choice.audio()),
            player.currentPosition.coerceAtLeast(0L), player.playWhenReady, afterQualityUpgrade = upgrading,
            cause = SourceCause.AUTOMATIC_QUALITY)
    }
    private val network by lazy { getSystemService(ConnectivityManager::class.java) }
    private fun initialBitrate(): Long =
        startupSampleBits.takeIf {
            it > 0L && startupSampleAt >= 0L && clock() - startupSampleAt <= 8_000L &&
                sampleNetwork == network?.activeNetwork
        } ?: AdaptiveQuality.COLD_START_BITS

    private fun initialProgressiveChoice(item: Active, bits: Long): LabProvider.Candidate {
        val track = AudioChoices.forTrack(item.choices, item.choice.audioKey())
            .filter {
                it.audio() == item.choice.audio() && it.audioLanguage() == item.choice.audioLanguage() &&
                    it.audioType() == item.choice.audioType() && NetworkPolicy.mediaUrl(it.video())
            }
        val rates = track.mapNotNull { candidate -> candidate.index()?.let {
            it.height() to it.bitrate().toLong() + 128_000L
        } }.toMap()
        val height = AdaptiveQuality.initialHeight(track.map { QualityOrder.height(it.label()) },
            library.preferences.value?.quality ?: 1080, bits, player.playbackParameters.speed, rates)
        return track.firstOrNull { QualityOrder.height(it.label()) == height } ?: item.choice
    }
    private val connected = MutableStateFlow(false)
    private val connectionEvents = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { connected.value = true }
        override fun onLost(network: Network) { connected.value = this@YoutubePlaybackService.network?.activeNetwork != null }
    }
    private val youtubeHttpFactory by lazy { MediaHttp.factory(true) }
    internal lateinit var sourceFactory: androidx.media3.datasource.DataSource.Factory
    internal var inspectStreams: (suspend (String) -> LabProvider.Inspection)? = null

    private suspend fun inspectForPlayback(id: String, trace: PlaybackTrace.Session?): LabProvider.Inspection {
        trace?.add(EXTRACTION_QUEUED)
        return inspectStreams?.invoke(id) ?: extract(trace) { LabProvider.inspect(id) }
    }
    private var recoveryGeneration = 0L
    private var recovery: Job? = null
    private var watchdogRecovery = false
    internal var recovering by mutableStateOf(false)
        private set
    internal var recoveryError by mutableStateOf<String?>(null)
        private set
    internal var captionLanguage: String? = null
    internal var captionAutomatic = false
    internal var captionsOn = false
    private var playerVisible = false
    private var interactive = true
    private var installedMode = OutputMode.VIDEO
    internal var visibleVideo by mutableStateOf(false)
        private set
    private val displayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            interactive = intent.action != Intent.ACTION_SCREEN_OFF && deviceInteractive()
            reconcileOutput()
        }
    }
    private fun deviceInteractive() = getSystemService(android.os.PowerManager::class.java)?.isInteractive == true &&
        getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != true
    internal fun setPlayerVisible(visible: Boolean) {
        playerVisible = visible
        interactive = deviceInteractive()
        reconcileOutput()
    }
    private fun mode(): OutputMode = PlaybackVisibility.mode(playerVisible, interactive,
        library.preferences.value ?: Preferences())
    private fun tracks(mode: OutputMode) {
        val disabled = mode == OutputMode.DISABLE_VIDEO
        val height = if (indexedVideo) library.preferences.value?.quality ?: 1080 else Int.MAX_VALUE
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, height)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, disabled).build()
    }
    private fun reconcileOutput() {
        sampleViewing()
        visibleVideo = playerVisible && interactive
        if (!visibleVideo || library.preferences.value?.autoplayNext != true) cancelAdvance()
        PlaybackTraffic.totals.setBackground(!visibleVideo)
        meter?.inBackground = !visibleVideo
        if (active == null) return
        val next = mode()
        if (next == OutputMode.PAUSE) { player.pause(); checkpoint(); return }
        val videoDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO)
        val capChanged = indexedVideo && player.trackSelectionParameters.maxVideoHeight != (library.preferences.value?.quality ?: 1080)
        if (!capChanged && next == installedMode && videoDisabled == (next == OutputMode.DISABLE_VIDEO)) return
        // Retain the media timeline and audio source when the display turns off.
        installedMode = next
        tracks(next)
    }
    private var segmentJob: Job? = null
    private var segmentVideo: String? = null
    private var segments: List<Segment> = emptyList()
    private var skipper = SegmentSkipper()
    internal var canUndo by mutableStateOf(false)
        private set
    private val segmentTimer = Runnable { checkSegment() }
    private fun resetSegments() {
        segmentJob?.cancel(); segmentJob = null; segmentVideo = null
        segments = emptyList(); skipper = SegmentSkipper(); canUndo = false
        handler.removeCallbacks(segmentTimer)
    }
    private fun syncSegments() {
        val id = active?.hit?.id()
        val settings = library.preferences.value
        if (id == null || settings?.sponsors != true || settings.categories.isEmpty()) {
            resetSegments()
            return
        }
        if (segmentVideo != id && player.isPlaying) {
            resetSegments()
            segmentVideo = id
            segmentJob = scope.launch {
                val fetched = try { SponsorBlock.segments(library, id) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { emptyList() }
                if (segmentVideo == id) { segments = fetched; scheduleSegments() }
            }
        }
        scheduleSegments()
    }
    private fun scheduleSegments() {
        handler.removeCallbacks(segmentTimer)
        if (player.isPlaying && segments.isNotEmpty()) handler.post(segmentTimer)
    }
    private fun checkSegment() {
        val prefs = library.preferences.value ?: return
        if (!player.isPlaying || !prefs.sponsors || segmentVideo != active?.hit?.id()) return
        val position = player.currentPosition
        val skip = skipper.next(segments, prefs.categories, position, player.duration)
        if (skip != null) {
            canUndo = true
            sponsorDestination = skip.end
            player.seekTo(skip.end)
        } else skipper.nextBoundary(segments, prefs.categories, position)?.let { boundary ->
            val delayMs = ((boundary - position) / player.playbackParameters.speed).toLong().coerceAtLeast(25)
            handler.postDelayed(segmentTimer, delayMs)
        }
    }
    internal fun undoSkip() {
        val position = skipper.undo() ?: return
        canUndo = false
        player.seekTo(position)
    }
    private val healthy = Runnable { if (player.isPlaying) resetRetries() }
    private var lastBuffered = 0L
    private val stall = object : Runnable {
        override fun run() {
            tracedWatchdogArmed = false
            if (!waitingForPlaybackData()) return
            val buffered = player.bufferedPosition
            val trace = activeTrace()
            trace?.add(WATCHDOG_CHECK, if (buffered > lastBuffered) 1 else 0, player.totalBufferedDuration)
            if (buffered <= lastBuffered) {
                trace?.add(WATCHDOG_TRIGGERED)
                refreshStreams(manual = false, fromWatchdog = true)
            } else armWatchdog()
        }
    }
    private fun waitingForPlaybackData() =
        player.playWhenReady && player.playbackState == Player.STATE_BUFFERING &&
            player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && player.playerError == null

    private fun cancelWatchdogRecovery() {
        if (watchdogRecovery) cancelRecovery()
    }

    private fun removeWatchdogCallback() {
        handler.removeCallbacks(stall)
        if (tracedWatchdogArmed) activeTrace()?.add(WATCHDOG_CANCELLED)
        tracedWatchdogArmed = false
    }

    private fun armWatchdog() {
        removeWatchdogCallback()
        if (waitingForPlaybackData()) {
            lastBuffered = player.bufferedPosition
            handler.postDelayed(stall, 25_000)
            activeTrace()?.let {
                tracedWatchdogArmed = true
                it.add(WATCHDOG_ARMED, 25_000, player.totalBufferedDuration)
            }
        } else {
            cancelWatchdogRecovery()
        }
    }
    private var meter: ViewingMeter? = null
    private var sessionKey = ""
    private var repeatVisitKey = java.util.UUID.randomUUID().toString()
    private var meterEpoch = -1L
    private var lastFlush = 0L
    private var publishedViewingLevel = RecommendationModel.ViewingLevel.NEUTRAL
    private var sponsorDestination: Long? = null
    private fun clock() = android.os.SystemClock.elapsedRealtime()
    private fun sampleViewing() {
        meter?.sample(clock(), player.currentPosition.coerceAtLeast(0))
    }
    private fun alignMeter() {
        val p = library.recPolicy.value
        if (p == null || !p.learning || meterEpoch != p.epoch) meter = null
        if (meter == null && p?.learning == true && player.isPlaying && active != null) {
            meterEpoch = p.epoch
            sessionKey = java.util.UUID.randomUUID().toString()
            lastFlush = 0
            publishedViewingLevel = RecommendationModel.ViewingLevel.NEUTRAL
            meter = ViewingMeter().also { it.anchor(clock(),player.currentPosition) }
        }
        meter?.apply {
            running = player.isPlaying
            inBackground = !visibleVideo
            speed = player.playbackParameters.speed
        }
    }
    private fun flushViewing(force: Boolean) {
        val hit = active?.hit ?: return
        val m = meter ?: return
        sampleViewing()
        val time = clock()
        val duration = player.duration
        val summary = ViewingSummary(sessionKey,meterEpoch,m.active,m.media,m.unique,m.background,
            m.seeks,m.skips,m.pauses,m.ended,duration,repeatVisitKey,m.foregroundActive,m.foregroundUnique)
        val level = summary.viewingSignal().level()
        if (level == RecommendationModel.ViewingLevel.NEUTRAL) return
        if (!force && lastFlush != 0L && time - lastFlush < 30_000 && level <= publishedViewingLevel) return
        publishedViewingLevel = maxOf(publishedViewingLevel, level)
        lastFlush = time
        val now = System.currentTimeMillis()
        library.recordViewing(hit,summary,now)
    }
    private var startedViewing = false
    private var completed = false
    private val tick = object : Runnable {
        override fun run() {
            checkpoint(false)
            if (player.isPlaying) handler.postDelayed(this, 5000)
        }
    }
    internal fun checkpoint(force: Boolean = true) {
        flushViewing(force)
        val id = active?.hit?.id() ?: return
        if (!startedViewing) return
        val position = ResumePosition.clamp(player.currentPosition, player.duration, completed)
        library.post { savePosition(id, position) }
    }
    private val watchListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            activeTrace()?.add(PLAYER_ERROR, error.errorCode.toLong())
            val http = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
            val item = active
            if (indexedVideo && item != null && (http?.responseCode == 416 || error.errorCode in setOf(
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE))) {
                indexFailed = true
                cancelRecovery()
                installSource(item, player.currentPosition.coerceAtLeast(0L), player.playWhenReady,
                    initialBits = if (initialSourcePending) initialBitrate() else null,
                    cause = SourceCause.DASH_FALLBACK)
                return
            }
            advance.error()
            cancelAdvance()
            val expired = RecoveryPolicy.expired(http?.dataSpec?.uri?.toString(), System.currentTimeMillis() / 1000)
            val retry = if (http != null) RecoveryPolicy.refreshMedia(http.responseCode, expired)
                else error.errorCode in setOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, PlaybackException.ERROR_CODE_TIMEOUT,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
            if (retry) {
                if (http != null && item != null && (http.responseCode == 403 || expired)) {
                    rejectedMedia.reject(http.dataSpec.uri.toString(), item.choices, item.choice)
                }
                // Reuse an in-flight watchdog request when the loader now needs the same recovery.
                watchdogRecovery = false
                refreshStreams(false)
            } else {
                cancelWatchdogRecovery()
                recoveryError = http?.let { "HTTP_" + it.responseCode } ?: error.errorCodeName
            }
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            activeTrace()?.add(PLAY_WHEN_READY, if (playWhenReady) 1 else 0, reason.toLong())
            if (playWhenReady && active != null && mode() == OutputMode.PAUSE) player.pause()
            armWatchdog()
            if (!playWhenReady) {
                cancelAdvance()
                meter?.let { it.pauses++ }
                checkpoint()
            }
        }
        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            activeTrace()?.add(SUPPRESSION, playbackSuppressionReason.toLong())
            if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) cancelAdvance()
            armWatchdog()
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            activeTrace()?.let { trace ->
                if (isPlaying) {
                    trace.playing()
                    if (tracedRebuffer) trace.add(RESUMED_AFTER_BUFFERING)
                    tracedPlaying = true
                    tracedRebuffer = false
                } else trace.add(PLAYING, 0)
            }
            sampleViewing()
            // A replay after natural completion is a distinct visit even when
            // Media3 restarts the same item without calling startSelection.
            if (isPlaying && meter?.ended == true) {
                meter = null
                repeatVisitKey = java.util.UUID.randomUUID().toString()
                startedViewing = false
            }
            alignMeter()
            if (isPlaying && lastFlush == 0L) flushViewing(true)
            syncSegments()
            handler.removeCallbacks(healthy)
            if (isPlaying) handler.postDelayed(healthy, 30_000)
            handler.removeCallbacks(tick)
            if (isPlaying) {
                if (healthySince < 0L) healthySince = clock()
                initialSourcePending = false
                adaptiveMeter.finishStartup()
                cancelAdvance()
                advance.playing()
                queueError = null
                completed = false
                val hit = active?.hit ?: return
                if (!startedViewing) {
                    startedViewing = true
                    val now = System.currentTimeMillis()
                    library.post(notify = true) { watched(hit, now) }
                }
                handler.postDelayed(tick, 5000)
            } else checkpoint()
        }
        override fun onPlaybackStateChanged(state: Int) {
            activeTrace()?.let {
                it.add(PLAYER_STATE, state.toLong(), player.totalBufferedDuration)
                if (state == Player.STATE_BUFFERING && tracedPlaying && player.playWhenReady) tracedRebuffer = true
            }
            armWatchdog()
            if (state == Player.STATE_ENDED) { completed = true; meter?.ended = true; checkpoint() }
            if (state == Player.STATE_IDLE) checkpoint()
        }
        override fun onEvents(p: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && p.playbackState == Player.STATE_ENDED)
                advanceAfterCompletion()
        }
        override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) { sampleViewing(); meter?.speed = playbackParameters.speed; scheduleSegments() }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            meter?.let {
                it.sample(clock(),oldPosition.positionMs)
                it.anchor(clock(),newPosition.positionMs)
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    if (newPosition.positionMs == sponsorDestination) it.skips++ else it.seeks++
                }
            }
            bufferWindow.reset()
            val sponsorSeek = newPosition.positionMs == sponsorDestination
            sponsorDestination = null
            scheduleSegments()
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                val duration = player.duration
                advance.seek(!sponsorSeek && duration > 0 && newPosition.positionMs >= duration)
                cancelAdvance()
                cancelWatchdogRecovery()
                armWatchdog()
                completed = false
                checkpoint()
            }
        }
    }
    private lateinit var session: MediaSession
    internal inner class LocalBinder : Binder() {
        val service: YoutubePlaybackService get() = this@YoutubePlaybackService
    }
    private val localBinder = LocalBinder()
    private val headsetStopGesture = HeadsetStopGesture()

    /**
     * Called only for hardware media-button events delivered to our MediaSession.
     * Leave regular play/pause events to Media3; a headset double press stops the
     * current single video without any screen access or microphone permission.
     */
    internal fun handleHeadsetMediaButton(key: KeyEvent, nowMs: Long): Boolean =
        when (headsetStopGesture.onKey(key.keyCode, key.action, key.repeatCount, nowMs)) {
            HeadsetStopGesture.Decision.DEFAULT -> false
            HeadsetStopGesture.Decision.CONSUME -> true
            HeadsetStopGesture.Decision.STOP -> {
                if (active == null) false else {
                    clearPlayback()
                    true
                }
            }
        }

    private val rendererTrace = object : AnalyticsListener {
        private fun forCurrentSource(event: AnalyticsListener.EventTime): PlaybackTrace.Session? {
            val trace = activeTrace() ?: return null
            return trace.takeIf { event.timeline == event.currentTimeline &&
                event.mediaPeriodId?.periodUid == event.currentMediaPeriodId?.periodUid }
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            if (tracedFirstFrame) return
            forCurrentSource(eventTime)?.let {
                tracedFirstFrame = true
                it.addAt(renderTimeMs, FIRST_VIDEO_FRAME, sourceSequence.toLong())
            }
        }

        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
            if (tracedAudioStart) return
            forCurrentSource(eventTime)?.let {
                tracedAudioStart = true
                it.add(AUDIO_POSITION_ADVANCING, sourceSequence.toLong())
            }
        }

        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?) {
            forCurrentSource(eventTime)?.add(VIDEO_FORMAT, sourceSequence.toLong(),
                format.height.toLong(), format.bitrate.toLong())
        }

        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?) {
            forCurrentSource(eventTime)?.add(AUDIO_FORMAT, sourceSequence.toLong(), format.bitrate.toLong())
        }
    }

    override fun onCreate() {
        super.onCreate()
        sourceFactory = youtubeHttpFactory
        bandwidthMeter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.Builder(this).build()
        bandwidthMeter.addEventListener(handler, bandwidthListener)
        adaptiveMeter = InFlightBandwidthMeter(bandwidthMeter)
        val adaptive = IndexedVideo.trackSelectionFactory()
        val selector = androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this, adaptive)
        player = ExoPlayer.Builder(this).setLoadControl(reserve).setTrackSelector(selector).setBandwidthMeter(adaptiveMeter).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
        }
        player.addListener(watchListener)
        handler.postDelayed(qualityTick, 2_000L)
        interactive = deviceInteractive()
        network?.registerDefaultNetworkCallback(connectionEvents)
        connected.value = network?.activeNetwork != null
        registerReceiver(displayReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }, Context.RECEIVER_NOT_EXPORTED)
        scope.launch { library.recPolicy.collect { sampleViewing(); alignMeter() } }
        scope.launch { library.preferences.collect { reconcileOutput(); syncSegments() } }
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, YoutubeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo,
                    intent: Intent): Boolean {
                    val key = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                        ?: return false
                    return handleHeadsetMediaButton(key, android.os.SystemClock.elapsedRealtime())
                }
                @Deprecated("Media3 compatibility callback")
                override fun onPlayerCommandRequest(session: MediaSession, controller: MediaSession.ControllerInfo,
                    playerCommand: Int): Int {
                    if (playerCommand == Player.COMMAND_STOP) clearPlayback()
                    return androidx.media3.session.SessionResult.RESULT_SUCCESS
                }
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                    if (controller.uid != android.os.Process.myUid() && !controller.isTrusted)
                        return MediaSession.ConnectionResult.reject()
                    // Trusted transport controls can operate the current item.
                    val commands = Player.Commands.Builder()
                        .add(Player.COMMAND_PLAY_PAUSE)
                        .add(Player.COMMAND_PREPARE)
                        .add(Player.COMMAND_STOP)
                        .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_BACK)
                        .add(Player.COMMAND_SEEK_FORWARD)
                        .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                        .add(Player.COMMAND_GET_TIMELINE)
                        .add(Player.COMMAND_GET_METADATA)
                        .add(Player.COMMAND_RELEASE)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailablePlayerCommands(commands).build()
                }
            }).build()
        // Local binder does not go through onGetSession, so register explicitly.
        addSession(session)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_LOCAL_BIND) localBinder else super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // No silent playback restart after process death.
        return START_NOT_STICKY
    }

    private fun cancelAdvance() {
        advance.cancel()
        advanceJob?.cancel()
        advanceJob = null
    }

    private fun canAdvanceFrom(item: Active): Boolean =
        active?.hit?.id() == item.hit.id() && player.currentMediaItem?.mediaId == item.hit.id() &&
            player.playbackState == Player.STATE_ENDED &&
            canAdvanceVideo(
                enabled = library.preferences.value?.autoplayNext == true,
                visible = visibleVideo && deviceInteractive(),
                playWhenReady = player.playWhenReady,
                suppressed = player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE,
                playbackFailed = player.playerError != null || recoveryError != null || recovering
            )

    private data class PreparedNext(
        val item: Active, val position: Long, val inspection: LabProvider.Inspection, val policyEpoch: Long,
        val recommendationPolicy: LearningPolicy? = null, val recommendationRevision: Long? = null
    )

    private fun advanceAfterCompletion() {
        val current = active ?: return
        val queue = playbackQueue ?: return
        val ticket = advance.complete(canAdvanceFrom(current)) ?: return
        val related = queueRelated
        advanceJob = scope.launch(start = CoroutineStart.LAZY) {
            var nextTrace: PlaybackTrace.Session? = null
            try {
                // Leave Media3's event dispatch before touching its timeline.
                yield()
                queue.discardStaleRecommendations(library.recPolicy.value,library.revision.value)
                var fallbackRevision: Long? = null
                var fallbackStamp: RecommendationStamp? = null
                val next = nextPlayableVideo(queue,
                    recommend = { seen ->
                        val (hit, stamp) = library.read {
                            recommendations(current.hit, related, excludeIds = seen).rows.firstOrNull()?.hit to
                                RecommendationStamp(policy(),library.revision.value)
                        }
                        fallbackRevision = stamp.revision
                        fallbackStamp = stamp
                        hit
                    },
                    admit = { library.feedback.value.exclusions.allows(it, requireKnownChannel = false) },
                    prepare = { hit ->
                        val epoch = library.recPolicy.value?.epoch ?: -1L
                        val recommended = queue.recommendationSource || fallbackRevision != null
                        val initialStamp = library.read {
                            val p = policy()
                            if (!admitsAutomaticVideo(hit, requireKnownChannel = false) ||
                                (recommended && fallbackStamp?.current(p,library.revision.value) == false))
                                throw ProviderFailure("QUEUE_FILTERED")
                            if (recommended) RecommendationStamp(p,library.revision.value) else null
                        }
                        nextTrace?.close()
                        nextTrace = PlaybackTrace.LOCAL.begin(AUTO_ADVANCE)
                        val result = inspectForPlayback(hit.id(), nextTrace)
                        ensureActive()
                        val choices = result.candidates().sortedByDescending { QualityOrder.height(it.label()) }
                        val choice = AudioChoices.initial(choices, library.recPolicy.value?.languages.orEmpty(),
                            library.preferences.value?.quality ?: 1080) ?: throw ProviderFailure("NO_STREAM")
                        val enriched = hit.enrich(result.metadata())
                        val (saved, guardedPolicy, guardedRevision) = library.read {
                            val p = policy()
                            if (!admitsAutomaticVideo(enriched) || initialStamp?.current(p,library.revision.value) == false)
                                throw ProviderFailure("QUEUE_FILTERED")
                            if (recommended && p.engine2Active()) {
                                val x = exclusions()
                                val blocked = x.filter { it.first == "channel" }.map { it.second }.toSet()
                                val hidden = x.filter { it.first == "video" }.map { it.second }.toSet() + queue.excludedIds
                                val s = Rec06AdmissionSnapshot.capture(p, library.revision.value, blocked, hidden)
                                val item = RecommendationModel.item(enriched.id(), enriched.channelId(), enriched.title(),
                                    result.featureText(), result.language(), enriched.duration(), enriched.publishedMs() ?: 0L, enriched.channel())
                                val language = AudioChoices.recommendationLanguage(enriched.title(), AudioChoices.evidence(result.candidates()), p)
                                if (!p.admitsRecommendationLanguage(language) || (blocked.isNotEmpty() && enriched.channelId().isNullOrBlank()) ||
                                    !Rec06Admission(s).metadataCandidateAllowed(s, item, language)) throw ProviderFailure("QUEUE_FILTERED")
                            }
                            val revision = fallbackRevision
                            if (revision != null) {
                                val language = choice.audioLanguage().takeIf(String::isNotBlank)
                                // Engine 2 already checked the title above; audio is playback-only.
                                val allowedLanguage = p.engine2Active() || language == null || ContentLanguages.allowed(language, p)
                                val stillRecommended = revision == library.revision.value ||
                                    recommendations(current.hit, related, excludeIds = queue.excludedIds)
                                        .rows.any { it.hit.id() == hit.id() }
                                if (!allowedLanguage || !stillRecommended) throw ProviderFailure("QUEUE_FILTERED")
                            }
                            Triple(position(hit.id()), if (recommended) p else null, if (recommended) library.revision.value else null)
                        }
                        PreparedNext(Active(enriched, choices, choice, result.date() ?: enriched.date(),
                            result.captions(), result.summary(), "", choice.audio(), result.chapters()),
                            ResumePosition.clamp(saved, enriched.durationMs(), completed = false), result, epoch, guardedPolicy, guardedRevision)
                    }
                ) ?: return@launch
                ensureActive()
                if (!advance.canCommit(ticket, canAdvanceFrom(current))) return@launch
                if (next.recommendationPolicy != null &&
                    !RecommendationStamp(next.recommendationPolicy,requireNotNull(next.recommendationRevision))
                        .current(library.recPolicy.value,library.revision.value)) return@launch
                // Recheck the latest committed hard exclusions immediately before auto-start,
                // including explicit-list queues. Direct user opening remains unrestricted.
                if (!library.feedback.value.exclusions.allows(next.item.hit)) return@launch
                queueRelated = next.inspection.related()
                startSelection(next.item, next.position, autoplay = true, automatic = true, trace = nextTrace)
                queue.consume(next.item.hit.id())
                library.post(notify = true) { recordDetails(next.item.hit, next.inspection, next.policyEpoch, System.currentTimeMillis()) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                if (advance.canCommit(ticket, canAdvanceFrom(current))) {
                    queueError = when {
                        failure is ProviderFailure && failure.code == "QUEUE_UNAVAILABLE_LIMIT" ->
                            "Следующие видео недоступны."
                        failure is ProviderFailure && RecoveryPolicy.retryExtraction(failure.code) ->
                            "Не удалось загрузить следующее видео. Проверь соединение."
                        else -> "Не удалось запустить следующее видео."
                    }
                }
            } finally {
                if (playbackTrace !== nextTrace) nextTrace?.close()
                advance.finish(ticket)
                if (advanceJob === coroutineContext[Job]) advanceJob = null
            }
        }.also { it.start() }
    }

    internal fun setPlaybackQueue(queue: PlaybackQueue?, related: List<LabProvider.Hit>) {
        if (queue != null) playbackQueue = queue
        queueRelated = related
    }

    internal fun playSelection(item: Active, position: Long, autoplay: Boolean, automatic: Boolean = true,
        trace: PlaybackTrace.Session? = null) {
        cancelAdvance()
        playbackQueue = PlaybackQueue(item.hit.id())
        queueRelated = emptyList()
        startService(Intent(this, YoutubePlaybackService::class.java))
        val continuedTrace = playbackTrace?.takeIf { active?.hit?.id() == item.hit.id() }
        startSelection(item, position, autoplay, automatic, trace ?: continuedTrace)
    }

    private fun startSelection(item: Active, position: Long, autoplay: Boolean, automatic: Boolean,
        trace: PlaybackTrace.Session?) {
        val cause = if (active?.hit?.id() == item.hit.id()) SourceCause.USER_SELECTION else SourceCause.INITIAL
        if (playbackTrace !== trace) {
            playbackTrace?.close()
            playbackTrace = trace
            tracedPlaying = false
            tracedRebuffer = false
            tracedWatchdogArmed = false
            traceSampleAt = clock()
            traceSampleBytes = PlaybackTraffic.totals.totalBytes()
            player.removeAnalyticsListener(rendererTrace)
            if (trace?.recording() == true) player.addAnalyticsListener(rendererTrace)
        }
        advance.newItem()
        indexFailed = false
        reserve.extended = false
        bufferWindow.newItem()
        queueError = null
        enableAutomaticQuality(automatic)
        if (active?.hit?.id() != item.hit.id() || completed) {
            checkpoint()
            resetSegments()
            repeatVisitKey = java.util.UUID.randomUUID().toString()
            meter = null
            startedViewing = false
            completed = false
        }
        cancelRecovery()
        resetRetries()
        installSource(item, position, autoplay, initialBits = if (automatic) initialBitrate() else null, cause = cause)
    }

    private enum class SourceCause { INITIAL, USER_SELECTION, AUTOMATIC_QUALITY, AUTO_MODE, DASH_FALLBACK, URL_REFRESH }

    private fun installSource(selection: Active, position: Long, autoplay: Boolean, initialBits: Long? = null,
        afterQualityUpgrade: Boolean = false, cause: SourceCause) {
        val trace = activeTrace()
        val source = if (trace != null) ++sourceSequence else 0
        trace?.add(SOURCE_CREATION_START, source.toLong(), cause.ordinal.toLong())
        tracedFirstFrame = false
        tracedAudioStart = false
        val selected = selection.choice
        val audio = selected.audio()
        require(selected in selection.choices && NetworkPolicy.mediaUrl(selected.video())
            && (audio == null || NetworkPolicy.mediaUrl(audio)))
        val manifest = if (automaticQuality && !indexFailed)
            IndexedVideo.manifest(selected, selection.choices) else null
        val choice = if (initialBits != null && manifest == null) initialProgressiveChoice(selection, initialBits)
            else selected
        val item = if (choice == selected) selection else selection.copy(choice = choice)
        trace?.add(STREAM_SELECTED, source.toLong(),
            if (manifest != null) 2 else if (audio != null) 1 else 0,
            if (manifest != null) -1 else QualityOrder.height(choice.label()).toLong().takeIf { it > 0 } ?: -1,
            if (manifest != null) -1 else choice.mediaBitrate().takeIf { it > 0 } ?: -1,
            initialBits ?: -1)
        val metadata = MediaMetadata.Builder()
            .setTitle(item.hit.title()).setArtist(item.hit.channel()).build()
        val retryPolicy = object : DefaultLoadErrorHandlingPolicy(2) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val bad = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
                val delay = if (bad != null && !RecoveryPolicy.retryHttp(bad.responseCode, false)) C.TIME_UNSET
                    else super.getRetryDelayMsFor(loadErrorInfo)
                if (trace?.recording() == true) trace.add(LOAD_RETRY_POLICY, source.toLong(),
                    loadErrorInfo.errorCount.toLong(), if (delay == C.TIME_UNSET) -1 else delay)
                return delay
            }
        }
        fun dataFactory(kind: StreamKind): androidx.media3.datasource.DataSource.Factory {
            val http = if (trace != null && sourceFactory === youtubeHttpFactory)
                MediaHttp.diagnosticFactory(trace, source, kind.ordinal) else sourceFactory
            return meteredSourceFactory(http, kind, PlaybackTraffic.totals, trace, source)
        }
        fun factory(kind: StreamKind): ProgressiveMediaSource.Factory =
            ProgressiveMediaSource.Factory(dataFactory(kind))
                .apply {
                    // Ask the loader to reconsider further video reads more frequently.
                    // Do not cancel/recreate the audio source on visibility transitions.
                    if (kind == StreamKind.VIDEO)
                        setContinueLoadingCheckIntervalBytes(PlaybackTraffic.VIDEO_LOAD_CHECK_BYTES)
                    else if (kind == StreamKind.AUDIO)
                        setContinueLoadingCheckIntervalBytes(16 * 1024)
                }
                .setLoadErrorHandlingPolicy(retryPolicy)
        val output = mode()
        val videoItem = MediaItem.Builder().setUri(choice.video())
            .setMediaId(item.hit.id()).setMediaMetadata(metadata).build()
        adaptiveHeight = null
        initialSourcePending = initialBits != null
        allowFastFillUpgrade = initialBits != null && manifest == null
        sourceIsUpgrade = afterQualityUpgrade
        adaptiveMeter.reset(initialBits.takeIf { manifest != null })
        qualityChangedAt = clock()
        indexedVideo = manifest != null
        bufferWindow.reset()
        measuredAt = -1L
        val video = if (manifest != null) {
            androidx.media3.exoplayer.dash.DashMediaSource.Factory(dataFactory(StreamKind.VIDEO))
                .setLoadErrorHandlingPolicy(retryPolicy).createMediaSource(manifest, videoItem)
                .traceLoads(handler, trace, source, StreamKind.VIDEO,
                    if (trace == null) emptyMap() else selection.choices.mapNotNull { it.index() }
                        .associateBy { it.height() })
        } else {
            val kind = if (audio == null) StreamKind.COMBINED else StreamKind.VIDEO
            factory(kind).createMediaSource(videoItem).traceLoads(handler, trace, source, kind)
        }
        active = item
        installedMode = if (output == OutputMode.PAUSE) OutputMode.VIDEO else output
        tracks(installedMode)
        val mediaSource = if (audio != null) MergingMediaSource(true, true, video,
            factory(StreamKind.AUDIO).createMediaSource(MediaItem.fromUri(audio))
                .traceLoads(handler, trace, source, StreamKind.AUDIO))
            else video
        trace?.add(SOURCE_CREATED, source.toLong())
        player.setMediaSource(mediaSource, position)
        val currentNetwork = network?.activeNetwork
        if (sampleNetwork != currentNetwork) {
            sampleNetwork = currentNetwork
            startupSampleAt = -1L
        }
        bufferWindow.observe(clock(), PlaybackTraffic.totals.totalBytes(), 0L)
        handler.removeCallbacks(qualityTick)
        handler.postDelayed(qualityTick, 2_000L)
        trace?.add(PREPARE_START, source.toLong())
        player.prepare()
        trace?.add(PREPARE_RETURN, source.toLong())
        player.playWhenReady = autoplay && output != OutputMode.PAUSE
    }

    private fun cancelRecovery() {
        recoveryGeneration++
        recovery?.cancel()
        recovery = null
        watchdogRecovery = false
        recovering = false
        recoveryError = null
        removeWatchdogCallback()
    }

    internal fun refreshStreams(manual: Boolean) {
        if (manual) cancelAdvance()
        refreshStreams(manual, fromWatchdog = false)
    }

    private fun refreshStreams(manual: Boolean, fromWatchdog: Boolean) {
        val original = active ?: return
        if (recovering) return
        val trace = activeTrace()
        trace?.add(REFRESH_START, if (manual) 1 else if (fromWatchdog) 2 else 0)
        if (manual) resetRetries()
        recovering = true
        watchdogRecovery = fromWatchdog
        recoveryError = null
        val ticket = ++recoveryGeneration
        recovery = scope.launch {
            var immediate = manual
            var refreshed = false
            try {
                while (isActive && active?.hit?.id() == original.hit.id()) {
                    if (!immediate) {
                        val wait = budget.nextDelayMs()
                        if (wait == null) { recoveryError = "RETRY_LIMIT"; return@launch }
                        if (!connected.value && withTimeoutOrNull(45_000) { connected.first { it } } != true) {
                            recoveryError = "NO_NETWORK"
                            return@launch
                        }
                        trace?.add(REFRESH_RETRY, wait)
                        delay(wait)
                        budget.recordAttempt()
                    }
                    immediate = false
                    val result = try { inspectForPlayback(original.hit.id(), trace) }
                    catch (e: ProviderFailure) {
                        ensureActive()
                        if (RecoveryPolicy.retryExtraction(e.code)) continue
                        recoveryError = e.code
                        return@launch
                    }
                    val current = active ?: return@launch
                    if (ticket != recoveryGeneration || current.hit.id() != original.hit.id()) return@launch
                    val choices = rejectedMedia.eligible(result.candidates()).sortedByDescending { QualityOrder.height(it.label()) }
                    val choice = AudioChoices.recover(choices, current.choice)
                    if (choice == null) {
                        recoveryError = "NO_STREAM"
                        return@launch
                    }
                    watchdogRecovery = false
                    installSource(current.copy(hit = current.hit.enrich(result.metadata()), choices = choices, choice = choice, date = result.date() ?: current.date,
                        captions = result.captions(), summary = result.summary(), diagnostic = "Потоки обновлены", audioOnly = choice.audio(),
                         chapters = result.chapters().ifEmpty { current.chapters }),
                        player.currentPosition.coerceAtLeast(0), player.playWhenReady, cause = SourceCause.URL_REFRESH)
                    refreshed = true
                    return@launch
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (ticket == recoveryGeneration) recoveryError = "PREPARE_FAILED"
            }
            finally {
                trace?.add(REFRESH_RESULT, if (refreshed) 1 else 0)
                if (ticket == recoveryGeneration) {
                    recovering = false
                    watchdogRecovery = false
                    qualityChangedAt = clock()
                    bufferingSince = -1L
                    healthySince = -1L
                }
            }
        }
    }

    internal fun clearPlayback() {
        playbackTrace?.close()
        playbackTrace = null
        if (::player.isInitialized) player.removeAnalyticsListener(rendererTrace)
        cancelAdvance()
        advance.newItem()
        playbackQueue = null
        queueRelated = emptyList()
        queueError = null
        cancelRecovery()
        resetSegments()
        captionsOn = false
        captionLanguage = null
        checkpoint()
        meter = null
        active = null
        startedViewing = false
        completed = false
        handler.removeCallbacks(tick)
        player.stop()
        player.clearMediaItems()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping away the task is an explicit termination, unlike Home or screen lock.
        clearPlayback()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        playbackTrace?.close()
        if (playbackTrace != null) player.removeAnalyticsListener(rendererTrace)
        checkpoint()
        network?.unregisterNetworkCallback(connectionEvents)
        unregisterReceiver(displayReceiver)
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        bandwidthMeter.removeEventListener(bandwidthListener)
        player.removeListener(watchListener)
        session.release()
        player.release()
        active = null
        super.onDestroy()
    }

    internal companion object {
        const val ACTION_LOCAL_BIND = "com.jancoo2013.videoplayer.BIND_PLAYBACK_LOCAL"
    }
}

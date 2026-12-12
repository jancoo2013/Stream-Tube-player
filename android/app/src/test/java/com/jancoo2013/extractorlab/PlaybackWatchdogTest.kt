// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.net.ConnectivityManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackWatchdogTest {
    @Test fun playbackStartsAtSavedPositionAndPauseSurvivesVisibilityChanges() =
        withStalledSource(positionMs = 3_000L) { fixture ->
            val player = fixture.service.player
            assertEquals(3_000L, player.currentPosition)
            fixture.unblockNativeSource()
            assertEquals(3_000L, player.currentPosition)

            player.pause()
            fixture.service.setPlayerVisible(false)
            fixture.service.setPlayerVisible(true)
            assertFalse(player.playWhenReady)
            assertEquals(3_000L, player.currentPosition)
        }

    @Test fun diagnosticsObserveTheSameWatchdogAndRecoveryTiming() {
        for (enabled in listOf(false, true)) {
            val trace = PlaybackTrace(SystemClock::elapsedRealtime, 1, 128)
            trace.setEnabled(enabled)
            withStalledSource(trace = trace.begin(PlaybackTrace.Event.VIDEO_OPENED)) { fixture ->
                fixture.advanceSeconds(24)
                assertFalse(fixture.service.recovering)
                fixture.advanceSeconds(1)
                assertTrue(fixture.service.recovering)
                assertEquals(0, fixture.extractions)
                fixture.unblockNativeSource()
                fixture.advanceSeconds(1)
                assertEquals(fixture.original, fixture.service.active?.choice)
                assertEquals(0, fixture.extractions)
            }
            var report = ""
            assertEquals(enabled, trace.copyTo { report = it })
            if (enabled) {
                assertTrue(report.contains("WATCHDOG_ARMED delay_ms=25000"))
                assertTrue(report.contains("WATCHDOG_TRIGGERED"))
                assertTrue(report.contains("REFRESH_START reason=2"))
                assertTrue(report.contains("PLAYER_CLOSED"))
            }
        }
    }

    @Test fun nativeRetryRecoversDuringWatchdogBackoff() = withStalledSource { fixture ->
        fixture.advanceToWatchdog()
        fixture.unblockNativeSource()
        fixture.advanceSeconds(1)

        fixture.report("ready_during_backoff")
        assertEquals(0, fixture.extractions)
        assertEquals(0, fixture.postReadyBufferings)
        assertEquals(fixture.original, fixture.service.active?.choice)
    }

    @Test fun nativeRetryRecoversWhileExtractorIsInFlight() = withStalledSource(split = true) { fixture ->
        withPendingExtraction(fixture) { fixture.unblockNativeSource() }

        fixture.report("ready_during_split_extraction")
        assertEquals(0, fixture.postReadyBufferings)
        assertEquals(fixture.original, fixture.service.active?.choice)
    }

    @Test fun persistentStallStillInstallsRefreshedSource() = withStalledSource { fixture ->
        fixture.advanceToWatchdog()
        fixture.advanceSeconds(1)

        fixture.report("persistent_stall")
        assertEquals(1, fixture.extractions)
        assertEquals(fixture.refreshed, fixture.service.active?.choice)
    }

    @Test fun pausingDiscardsPendingWatchdogRefresh() = withStalledSource { fixture ->
        fixture.advanceToWatchdog()
        fixture.service.player.pause()
        fixture.advanceSeconds(1)

        fixture.report("paused_during_backoff")
        assertEquals(0, fixture.extractions)
        assertEquals(fixture.original, fixture.service.active?.choice)
    }

    @Test fun seekStartsNewWatchdogIntervalWithoutChargingTheCancelledAttempt() = withStalledSource { fixture ->
        fixture.advanceToWatchdog()
        fixture.service.player.seekTo(1_500L)
        fixture.advanceSeconds(1)
        fixture.report("seek_during_backoff")
        assertEquals(0, fixture.extractions)

        fixture.advanceSeconds(24)
        assertTrue(fixture.service.recovering)
        fixture.advanceSeconds(1)
        fixture.report("seek_then_persistent_stall")
        assertEquals(1, fixture.extractions)
        assertEquals(1_500L, fixture.service.player.currentPosition)
    }

    @Test fun expiredUrlErrorReusesInFlightExtraction() = withStalledSource(expired = true) { fixture ->
        withPendingExtraction(fixture) { fixture.failNativeSource(403) }

        fixture.report("expired_url")
        assertEquals(1, fixture.extractions)
        assertEquals(fixture.refreshed, fixture.service.active?.choice)
    }

    @Test fun unexpired403RefreshesOnceAndResumes() = withStalledSource(positionMs = 2100L) { fixture ->
        val service = fixture.service
        service.player.setPlaybackSpeed(1.5f)
        fixture.failNativeSource(403)
        assertTrue(service.recovering)
        assertEquals(null, service.recoveryError)
        fixture.advanceSeconds(1)
        assertEquals(1, fixture.extractions)
        assertEquals(fixture.refreshed, service.active?.choice)
        assertTrue(service.player.playWhenReady)
        assertEquals(2100L, service.player.currentPosition)
        assertEquals(1.5f, service.player.playbackParameters.speed, 0f)
        fixture.unblockNativeSource()
    }

    @Test fun rateLimitStopsWithoutExtraction() = withStalledSource { fixture ->
        fixture.failNativeSource(429)
        fixture.advanceSeconds(45)
        assertEquals(0, fixture.extractions)
        assertEquals("HTTP_429", fixture.service.recoveryError)
    }

    @Test fun permanentHttpErrorRejectsAnInFlightWatchdogResult() = withStalledSource { fixture ->
        withPendingExtraction(fixture) { fixture.failNativeSource(401) }

        fixture.report("permanent_http_error")
        assertEquals(1, fixture.extractions)
        assertEquals(fixture.original, fixture.service.active?.choice)
        assertEquals("HTTP_401", fixture.service.recoveryError)
    }

    private fun withPendingExtraction(fixture: Fixture, test: () -> Unit) {
        val extraction = CompletableDeferred<Unit>()
        fixture.beforeExtractionReturns = { withContext(NonCancellable) { extraction.await() } }
        try {
            fixture.advanceToWatchdog()
            fixture.advanceSeconds(1)
            assertEquals(1, fixture.extractions)
            test()
        } finally {
            extraction.complete(Unit)
            fixture.advanceSeconds(0)
        }
    }

    private fun withStalledSource(
        split: Boolean = false,
        expired: Boolean = false,
        positionMs: Long = 0L,
        trace: PlaybackTrace.Session? = null,
        test: (Fixture) -> Unit
    ) {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val fixture = Fixture(controller.get(), split, expired)
        val library = Library.get(fixture.service)
        try {
            runBlocking { library.read { preferences() } }
            fixture.start(positionMs, trace)
            test(fixture)
        } finally {
            fixture.releaseSource.countDown()
            controller.destroy()
            runBlocking { library.read { Unit } }
        }
    }

    private class Fixture(val service: YoutubePlaybackService, split: Boolean, expired: Boolean) {
        private val audio = if (split) "https://r1.googlevideo.com/audio" else null
        private val stalledUrl = "https://r1.googlevideo.com/stalled" + if (expired) "?expire=1" else ""
        val original = LabProvider.Candidate("720p", stalledUrl, audio)
        val refreshed = LabProvider.Candidate("720p", "https://r1.googlevideo.com/refreshed", audio)
        private val hit = LabProvider.Hit("perfwatch01", "Fixture", null, null, 12, -1, null, null, null)
        val releaseSource = CountDownLatch(1)
        private val loadEntered = CountDownLatch(1)
        private val looper = shadowOf(Looper.getMainLooper())
        var extractions = 0
            private set
        var beforeExtractionReturns: suspend () -> Unit = {}
        private var startedAtMs = 0L
        private var readyMs: Long? = null
        private var firstFrameMs: Long? = null
        private var failureStatus: Int? = null
        var postReadyBufferings = 0
            private set

        fun start(positionMs: Long, trace: PlaybackTrace.Session?) {
            assertNotNull(service.getSystemService(ConnectivityManager::class.java).activeNetwork)
            val local = ResolvingDataSource.Factory(DefaultDataSource.Factory(service)) {
                val file = if (it.uri.path == "/audio") "audio.m4a" else "video.mp4"
                it.withUri(Uri.parse("asset:///stream-lab/$file"))
            }
            service.sourceFactory = DataSource.Factory {
                val delegate = local.createDataSource()
                object : DataSource by delegate {
                    override fun open(dataSpec: DataSpec): Long {
                        if (dataSpec.uri.path == "/stalled") {
                            loadEntered.countDown()
                            check(releaseSource.await(15, TimeUnit.SECONDS)) { "Fixture source gate timed out" }
                            failureStatus?.let {
                                throw HttpDataSource.InvalidResponseCodeException(it, "fixture", null,
                                    emptyMap(), dataSpec, byteArrayOf())
                            }
                        }
                        return delegate.open(dataSpec)
                    }
                }
            }
            service.inspectStreams = {
                extractions++
                beforeExtractionReturns()
                LabProvider.Inspection("fixture", listOf(refreshed), null, emptyList(), hit, audio)
            }
            service.player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && readyMs == null) {
                        readyMs = SystemClock.elapsedRealtime() - startedAtMs
                    }
                    if (playbackState == Player.STATE_BUFFERING && readyMs != null && service.player.playWhenReady) {
                        postReadyBufferings++
                    }
                }

                override fun onRenderedFirstFrame() {
                    if (firstFrameMs == null) firstFrameMs = SystemClock.elapsedRealtime() - startedAtMs
                }
            })
            service.setPlayerVisible(true)
            startedAtMs = SystemClock.elapsedRealtime()
            service.playSelection(YoutubePlaybackService.Active(hit, listOf(original), original,
                null, emptyList(), "", "", audio), positionMs, autoplay = true, automatic = false, trace = trace)
            await { loadEntered.count == 0L }
            assertTrue(service.player.playWhenReady)
            assertEquals(Player.STATE_BUFFERING, service.player.playbackState)
        }

        fun advanceToWatchdog() {
            advanceSeconds(25)
            assertTrue(service.recovering)
            assertEquals(0, extractions)
        }

        fun advanceSeconds(seconds: Long) = looper.idleFor(Duration.ofSeconds(seconds))

        fun report(case: String) {
            val replacements = if (service.active?.choice == refreshed) 1 else 0
            println("WATCHDOG,$case,$readyMs,$firstFrameMs,$extractions,$replacements,$postReadyBufferings")
        }

        fun unblockNativeSource() {
            releaseSource.countDown()
            await { service.player.playbackState == Player.STATE_READY }
        }

        fun failNativeSource(status: Int) {
            failureStatus = status
            releaseSource.countDown()
            await(advanceClock = true) { service.player.playerError != null }
        }

        private fun await(advanceClock: Boolean = false, condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!condition() && System.nanoTime() < deadline) {
                if (advanceClock) looper.idleFor(Duration.ofMillis(10)) else looper.idle()
                Thread.sleep(5)
            }
            assertTrue("Timed out waiting for fixture playback", condition())
        }
    }
}

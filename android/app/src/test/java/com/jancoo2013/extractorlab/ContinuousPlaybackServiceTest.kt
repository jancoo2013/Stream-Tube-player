// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.net.Uri
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class ContinuousPlaybackServiceTest {
    private val first = hit("queuefirst1")
    private val second = hit("queuesecond")
    private val choice = LabProvider.Candidate("720p", "https://r1.googlevideo.com/stream", null)
    private val firstChapters = listOf(VideoChapters.Chapter(0, "Old chapter"), VideoChapters.Chapter(6_000, "Old finale"))
    private val secondChapters = listOf(VideoChapters.Chapter(0, "New chapter"), VideoChapters.Chapter(4_000, "New finale"))

    @Test fun realMedia3CompletionStartsNextItemAndCheckpointsHistory() = withPlayback { service, library ->
        val requested = mutableListOf<String>()
        service.inspectStreams = { id -> requested += id; inspection() }
        startNearEnd(service)
        await { service.active?.hit?.id() == second.id() && service.player.isPlaying }
        assertEquals(listOf(second.id()), requested)
        assertEquals(second.id(), service.player.currentMediaItem?.mediaId)
        assertEquals("Chapters must belong to the new video", secondChapters, service.active?.chapters)
        assertFalse("A stale chapter cannot seek the new video", seekChapter(service.player, first.id(), 6_000))
        assertTrue(service.player.playWhenReady)
        assertEquals(2f, service.player.playbackParameters.speed, 0f)
        runBlocking {
            library.read {
                assertEquals(0L, position(first.id()))
                assertEquals(listOf(second, first).map { it.id() }, shelf(Shelf.HISTORY)
                    .map { it.id() }.filter { it == first.id() || it == second.id() })
            }
        }
    }

    @Test fun stopDuringExtractionCannotInstallNextVideo() = withPlayback { service, _ ->
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        service.inspectStreams = {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            inspection()
        }
        try {
            startNearEnd(service)
            await { entered.isCompleted }
            service.clearPlayback()
            release.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(service.active)
            assertEquals(0, service.player.mediaItemCount)
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun leavingVisiblePlaybackCancelsAdvanceEvenAfterReturning() = withPlayback { service, _ ->
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        service.inspectStreams = {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            inspection()
        }
        try {
            startNearEnd(service)
            await { entered.isCompleted }
            service.setPlayerVisible(false)
            service.setPlayerVisible(true)
            release.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(first.id(), service.player.currentMediaItem?.mediaId)
            assertEquals(Player.STATE_ENDED, service.player.playbackState)
        } finally {
            release.complete(Unit)
        }
    }

    private fun withPlayback(test: (YoutubePlaybackService, Library) -> Unit) {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        val library = Library.get(service)
        try {
            runBlocking {
                library.saveSettings(Preferences(autoplayNext = true, sponsors = false),
                    personal = false, learning = false, exploration = 0.0)
            }
            service.sourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(service)) { spec ->
                spec.withUri(Uri.parse("asset:///stream-lab/audio.m4a"))
            }
            service.setPlayerVisible(true)
            test(service, library)
        } finally {
            controller.destroy()
            runBlocking { library.read { Unit } }
        }
    }

    private fun startNearEnd(service: YoutubePlaybackService) {
        service.player.setPlaybackSpeed(2f)
        service.playSelection(YoutubePlaybackService.Active(first, listOf(choice), choice,
            null, emptyList(), "", "", null, firstChapters), 11_000L, autoplay = true, automatic = false)
        assertEquals(firstChapters, service.active?.chapters)
        service.setPlaybackQueue(PlaybackQueue(first.id(), listOf(first, second)), emptyList())
        await { service.player.playbackState == Player.STATE_READY && service.player.isPlaying }
    }

    private fun await(condition: () -> Boolean) {
        val looper = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition() && System.nanoTime() < deadline) {
            looper.idleFor(Duration.ofMillis(10))
            Thread.sleep(5)
        }
        assertTrue("Timed out waiting for Media3 playback", condition())
    }

    private fun inspection() = LabProvider.Inspection("fixture", listOf(choice), null, emptyList(), second, null,
        emptyList(), "", "", secondChapters)
    private fun hit(id: String) = LabProvider.Hit(id, "Fixture", null, null, 12, -1, null, null, null)
}

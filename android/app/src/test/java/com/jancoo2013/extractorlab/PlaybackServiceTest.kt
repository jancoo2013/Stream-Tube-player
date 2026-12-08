package com.jancoo2013.extractorlab

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackServiceTest {
    @Test fun coldProgressiveSelectionKeepsAudioAndResumeAndHonorsManualChoice() {
        for (enabled in listOf(false, true)) {
            val trace = PlaybackTrace({ 0L }, 1, 96)
            trace.setEnabled(enabled)
            checkColdProgressiveSelection(trace.begin(PlaybackTrace.Event.VIDEO_OPENED))
            var output = ""
            assertEquals(enabled, trace.copyTo { output = it })
            if (enabled) {
                assertTrue(output.contains("height=240 "))
                assertTrue(output.contains("height=1080 "))
            }
        }
    }

    private fun checkColdProgressiveSelection(trace: PlaybackTrace.Session?) {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.sourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(service)) { spec ->
                val name = if (spec.uri.lastPathSegment == "audio") "audio.m4a" else "video.mp4"
                spec.withUri(Uri.parse("asset:///stream-lab/$name"))
            }
            var extractions = 0
            service.inspectStreams = { extractions++; error("Startup must reuse extracted URLs") }
            service.setPlayerVisible(true)
            val audio = "https://r1.googlevideo.com/audio"
            val high = LabProvider.Candidate("1080p", "https://r1.googlevideo.com/high", audio, "en", "en", "", "ORIGINAL")
            val low = LabProvider.Candidate("240p", "https://r1.googlevideo.com/low", audio, "en", "en", "", "ORIGINAL")
            val other = LabProvider.Candidate("144p", "https://r1.googlevideo.com/other", "https://r1.googlevideo.com/fr",
                "fr", "fr", "", "DUBBED")
            val hit = LabProvider.Hit("faststart01", "Fixture", null, null, 12, -1, null, null, null)
            val selected = YoutubePlaybackService.Active(hit, listOf(high, low, other), high,
                null, emptyList(), "", "", audio)
            service.playSelection(selected, 2_300L, autoplay = false, trace = trace)
            assertEquals(low, service.active?.choice)
            assertEquals(audio, service.active?.audioOnly)
            assertEquals(2_300L, service.player.currentPosition)
            service.playSelection(selected, 2_300L, autoplay = false, automatic = false)
            assertEquals(high, service.active?.choice)
            assertEquals(2_300L, service.player.currentPosition)
            assertEquals(0, extractions)
        } finally { controller.destroy() }
    }

    @Test fun oneSessionPausedRestoreAudioSwitchAndTaskRemoval() {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.sourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(service)) { spec ->
                val file = if (spec.uri.path?.startsWith("/audio") == true) "audio.m4a" else "video.mp4"
                spec.withUri(Uri.parse("asset:///stream-lab/" + file))
            }
            val intent = Intent().setAction(YoutubePlaybackService.ACTION_LOCAL_BIND)
            val binder = service.onBind(intent) as YoutubePlaybackService.LocalBinder
            val player = binder.service.player
            assertSame(player,service.sessions.single().player)
            assertFalse(player.playWhenReady)
            val hit = LabProvider.Hit("abcdefghijk","Fixture",null,null,15,-1,null,null,null)
            val choice = LabProvider.Candidate("1080p","https://r1.googlevideo.com/video","https://r1.googlevideo.com/audio")
            val active = YoutubePlaybackService.Active(hit,listOf(choice),choice,null, emptyList(),"","",choice.audio())
            val fresh = LabProvider.Candidate("1080p","https://r1.googlevideo.com/video2","https://r1.googlevideo.com/audio2")
            service.inspectStreams = { id ->
                assertEquals(hit.id(), id)
                LabProvider.Inspection("fixture", listOf(fresh),null,emptyList(),hit,fresh.audio())
            }
            service.setPlayerVisible(true)
            player.setPlaybackSpeed(1.5f)
            service.playSelection(active, 2300, false)
            assertFalse(player.playWhenReady)
            val originalItem = player.currentMediaItem
            service.setPlayerVisible(false)
            assertEquals(originalItem, player.currentMediaItem)
            assertEquals("/video",player.currentMediaItem?.localConfiguration?.uri?.path)
            assertTrue(player.trackSelectionParameters.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_VIDEO))
            assertFalse(player.playWhenReady)
            assertEquals(2300L,player.currentPosition)
            assertEquals(1.5f,player.playbackParameters.speed,0f)
            assertSame(player,(service.onBind(intent) as YoutubePlaybackService.LocalBinder).service.player)
            assertTrue(runBlocking { Library.get(service).read { shelf(Shelf.HISTORY).none { it.id() == hit.id() } } })
            service.refreshStreams(true)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(fresh, service.active?.choice)
            assertTrue(player.trackSelectionParameters.disabledTrackTypes.contains(androidx.media3.common.C.TRACK_TYPE_VIDEO))
            assertEquals(hit.id(), player.currentMediaItem?.mediaId)
            assertEquals(2300L, player.currentPosition)
            assertEquals(1.5f, player.playbackParameters.speed, 0f)
            assertFalse(player.playWhenReady)
            // A manual quality choice supersedes a slow refresh of the same video.
            service.setPlayerVisible(true)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            service.inspectStreams = {
                entered.complete(Unit)
                withContext(NonCancellable) { release.await() }
                LabProvider.Inspection("stale", listOf(fresh), null, emptyList(), hit, fresh.audio())
            }
            service.refreshStreams(true)
            val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            looper.idle()
            assertTrue(entered.isCompleted)
            val lower = LabProvider.Candidate("720p", "https://r1.googlevideo.com/video3", fresh.audio())
            service.playSelection(active.copy(choices = listOf(fresh, lower), choice = lower, audioOnly = lower.audio()),
                player.currentPosition, player.playWhenReady, automatic = false)
            release.complete(Unit)
            looper.idle()
            assertEquals(lower, service.active?.choice)
            assertFalse(service.automaticQuality)
            assertFalse(service.recovering)
            assertFalse(player.playWhenReady)
            assertEquals(2300L, player.currentPosition)
            assertEquals(1.5f, player.playbackParameters.speed, 0f)
            service.setPlayerVisible(false)
            val library = Library.get(service)
            library.setPreference("background", "false")
            assertFalse(runBlocking { library.read { preferences().background } })
            player.play()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(player.playWhenReady)
            service.onTaskRemoved(null)
            assertNull(service.active)
            assertEquals(0,player.mediaItemCount)
        } finally { controller.destroy() }
    }

    @Test fun headsetDoublePressStopsActiveMediaWithoutChangingNativeSinglePress() {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.sourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(service)) { spec ->
                val file = if (spec.uri.path?.contains("audio") == true) "audio.m4a" else "video.mp4"
                spec.withUri(Uri.parse("asset:///stream-lab/$file"))
            }
            val hit = LabProvider.Hit("abcdefghijk","Headset fixture",null,null,15,-1,null,null,null)
            val choice = LabProvider.Candidate("720p","https://r1.googlevideo.com/video","https://r1.googlevideo.com/audio")
            service.playSelection(YoutubePlaybackService.Active(hit,listOf(choice),choice,
                null,emptyList(),"","",choice.audio()), 0L, false)
            assertNotNull(service.active)
            val firstDown = KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            val firstUp = KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            assertFalse(service.handleHeadsetMediaButton(firstDown, 1_000L))
            assertFalse(service.handleHeadsetMediaButton(firstUp, 1_030L))
            assertNotNull(service.active)
            assertTrue(service.handleHeadsetMediaButton(firstDown, 1_300L))
            assertNull(service.active)
            assertEquals(0,service.player.mediaItemCount)
            assertTrue(service.handleHeadsetMediaButton(firstUp, 1_330L))
        } finally { controller.destroy() }
    }
}

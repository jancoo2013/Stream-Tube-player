// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class ProgressiveLoadingIntervalTest {
    @Test fun onlySeparateProgressiveAudioUses16KiBInterval() {
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        val player = service.player
        val playerField = YoutubePlaybackService::class.java.getDeclaredField("player")
            .apply { isAccessible = true }
        lateinit var installedSource: MediaSource
        try {
            // Capture the actual source configured by the service without fetching media.
            playerField.set(service, object : ExoPlayer by player {
                override fun setMediaSource(mediaSource: MediaSource, startPositionMs: Long) {
                    installedSource = mediaSource
                }

                override fun prepare() = Unit
            })
            val hit = LabProvider.Hit("abcdefghijk", "Fixture", null, null, 12, -1, null, null, null)
            val video = "https://r1.googlevideo.com/video"
            val audio = "https://r1.googlevideo.com/audio"
            val separate = LabProvider.Candidate("240p", video, audio)
            val combined = LabProvider.Candidate("240p", video, null)
            fun select(choice: LabProvider.Candidate) {
                val selection = YoutubePlaybackService.Active(
                    hit, listOf(choice), choice, null, emptyList(), "", "", choice.audio()
                )
                service.playSelection(selection, 0L, autoplay = false, automatic = false)
            }

            select(separate)
            val sources = MergingMediaSource::class.java.getDeclaredField("mediaSources")
                .apply { isAccessible = true }.get(installedSource) as Array<*>
            val (videoSource, audioSource) = sources
            assertEquals(16 * 1024, loadingInterval(audioSource as ProgressiveMediaSource))
            assertEquals(256 * 1024, loadingInterval(videoSource as ProgressiveMediaSource))

            select(combined)
            assertEquals(ProgressiveMediaSource.DEFAULT_LOADING_CHECK_INTERVAL_BYTES,
                loadingInterval(installedSource as ProgressiveMediaSource))
        } finally {
            playerField.set(service, player)
            controller.destroy()
        }
    }

    private fun loadingInterval(source: ProgressiveMediaSource): Int =
        ProgressiveMediaSource::class.java.getDeclaredField("continueLoadingCheckIntervalBytes")
            .apply { isAccessible = true }.getInt(source)
}

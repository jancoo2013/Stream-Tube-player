// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.media3.common.Player
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoScreenAwakePolicyTest {
    private fun awake(
        foreground: Boolean = true,
        watchingVideo: Boolean = true,
        hasMedia: Boolean = true,
        playWhenReady: Boolean = true,
        playbackState: Int = Player.STATE_READY,
        videoEnabled: Boolean = true
    ) = VideoScreenAwakePolicy.shouldKeepScreenOn(
        foreground, watchingVideo, hasMedia, playWhenReady, playbackState, videoEnabled
    )

    @Test fun activeAndBufferingVideoPreventDisplayTimeout() {
        assertTrue(awake())
        assertTrue(awake(playbackState = Player.STATE_BUFFERING))
    }

    @Test fun pausedEndedOrIdlePlaybackAllowsDisplayTimeout() {
        assertFalse(awake(playWhenReady = false))
        assertFalse(awake(playbackState = Player.STATE_ENDED))
        assertFalse(awake(playbackState = Player.STATE_IDLE))
    }

    @Test fun backgroundAudioAndNonVideoPagesAllowDisplayTimeout() {
        assertFalse(awake(foreground = false))
        assertFalse(awake(videoEnabled = false))
        assertFalse(awake(watchingVideo = false))
        assertFalse(awake(hasMedia = false))
    }
}

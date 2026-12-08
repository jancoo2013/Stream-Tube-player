// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.media3.common.Player

/** Prevent the display timeout only while video is intentionally playing on screen. */
internal object VideoScreenAwakePolicy {
    fun shouldKeepScreenOn(
        foreground: Boolean,
        watchingVideo: Boolean,
        hasMedia: Boolean,
        playWhenReady: Boolean,
        playbackState: Int,
        videoEnabled: Boolean
    ): Boolean = foreground && watchingVideo && hasMedia && playWhenReady && videoEnabled &&
        playbackState in setOf(Player.STATE_BUFFERING, Player.STATE_READY)
}

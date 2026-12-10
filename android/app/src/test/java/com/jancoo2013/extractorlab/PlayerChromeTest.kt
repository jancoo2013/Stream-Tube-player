// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.app.Activity
import android.graphics.drawable.InsetDrawable
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.R as Media3R
import com.jancoo2013.videoplayer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerChromeTest {
    @Test fun compactSurfacesKeepFullSizeTouchTargetsAndEdgeTaps() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val player = ExoPlayer.Builder(activity.get()).build()
        val view = PlayerChrome.createView(activity.get())
        val density = activity.get().resources.displayMetrics.density
        try {
            activity.get().setContentView(view)
            player.setMediaItem(androidx.media3.common.MediaItem.fromUri("asset:///stream-lab/video.mp4"))
            view.player = player
            view.showController()
            view.measure(View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((240 * density).toInt(), View.MeasureSpec.EXACTLY))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            for (id in listOf(Media3R.id.exo_rew_with_amount, Media3R.id.exo_ffwd_with_amount,
                Media3R.id.exo_subtitle)) {
                assertEquals("removed control $id", View.GONE, view.findViewById<View>(id).visibility)
            }
            for (id in listOf(Media3R.id.exo_play_pause, Media3R.id.exo_prev,
                Media3R.id.exo_next, Media3R.id.exo_settings)) {
                val button = view.findViewById<View>(id)
                assertTrue("button $id width", button.width >= 48 * density)
                assertTrue("button $id height", button.height >= 48 * density)
                assertEquals(1f, button.scaleX, 0f)
                assertEquals(1f, button.scaleY, 0f)
                val inset = button.background as InsetDrawable
                inset.setBounds(0, 0, button.width, button.height)
                val visibleFraction = inset.drawable!!.bounds.width().toFloat() / button.width
                assertTrue("surface $id", visibleFraction in .70f.. .90f)
                assertTrue("oval surface $id", inset.drawable!!.bounds.width() > inset.drawable!!.bounds.height())
            }
            // An edge outside the painted play surface must still activate its original listener.
            val play = view.findViewById<View>(Media3R.id.exo_play_pause)
            assertTrue(play.isEnabled)
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 10, action, density, play.height / 2f, 0)
                try { assertTrue(play.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(player.playWhenReady)
        } finally {
            view.player = null
            player.release()
            activity.destroy()
        }
    }

    @Test fun accentHighlightPreservesIconContrastOverBrightAndDarkVideo() {
        val teal = Color(0xFF17BC99)
        assertNotEquals(PlayerChrome.controlHighlight(teal), PlayerChrome.controlHighlight(Color(0xFFFF8080)))
        for (accent in listOf(Color.Black, Color.White, teal, Color(0xFF414C55))) {
            val highlight = PlayerChrome.controlHighlight(accent)
            assertTrue(highlight.alpha < 1f)
            for (frame in listOf(Color.Black, Color.White)) {
                val surface = highlight.compositeOver(frame)
                val contrast = (PlayerChrome.text.luminance() + .05f) / (surface.luminance() + .05f)
                assertTrue("contrast $contrast for $accent on $frame", contrast >= 4.5f)
            }
        }
    }

    @Test fun externalModeHidesBothNativeBarsWithoutMovingVideoSurface() {
        val view = PlayerChrome.createView(RuntimeEnvironment.getApplication())
        val video = view.videoSurfaceView
        val videoParent = video?.parent
        val bottomBar = view.findViewById<View>(Media3R.id.exo_bottom_bar)
        val bars = bottomBar.parent as View
        val height = bottomBar.layoutParams.height
        assertTrue(video is android.view.SurfaceView)
        assertSame(bars, view.findViewById<View>(Media3R.id.exo_progress).parent)
        PlayerChrome.setExternalTimeline(view, true)
        assertEquals(View.INVISIBLE, bars.visibility)
        assertEquals(0, bottomBar.layoutParams.height)
        PlayerChrome.setExternalTimeline(view, false)
        assertEquals(View.VISIBLE, bars.visibility)
        assertEquals(height, bottomBar.layoutParams.height)
        assertSame(video, view.videoSurfaceView)
        assertSame(videoParent, video?.parent)
    }

    @Test fun pausedControllerHidesAndVideoTapReopensItUntilPipSuppressesIt() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val player = ExoPlayer.Builder(activity.get()).build()
        val view = PlayerChrome.createView(activity.get())
        val visibility = mutableListOf<Int>()
        val clock = shadowOf(Looper.getMainLooper())
        try {
            activity.get().setContentView(view)
            view.player = player
            view.setControllerVisibilityListener(androidx.media3.ui.PlayerView.ControllerVisibilityListener {
                visibility += it
            })

            view.showController()
            clock.idleFor(Duration.ofMillis(4_999))
            assertEquals(View.VISIBLE, visibility.last())
            clock.idleFor(Duration.ofSeconds(3)) // includes the native hide animation
            assertEquals(View.GONE, visibility.last())
            assertFalse(player.playWhenReady)

            view.performClick()
            clock.idleFor(Duration.ofMillis(500))
            assertEquals(View.VISIBLE, visibility.last())
            view.useController = false
            clock.idleFor(Duration.ofSeconds(3))
            assertEquals(View.GONE, visibility.last())
            view.performClick()
            assertEquals(View.GONE, visibility.last())
        } finally {
            view.player = null
            player.release()
            activity.destroy()
        }
    }

    @Test fun timelineScrubKeepsControlsVisibleAndRestartsTheirTimeout() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup()
        val player = ExoPlayer.Builder(activity.get()).build()
        val view = PlayerChrome.createView(activity.get())
        val clock = shadowOf(Looper.getMainLooper())
        try {
            activity.get().setContentView(view)
            view.player = player
            view.showController()
            clock.idleFor(Duration.ofSeconds(4))
            PlayerChrome.setTimelineScrubbing(view, true)
            clock.idleFor(Duration.ofSeconds(6))
            assertTrue(view.isControllerFullyVisible)
            PlayerChrome.setTimelineScrubbing(view, false)
            clock.idleFor(Duration.ofMillis(4_999))
            assertTrue(view.isControllerFullyVisible)
            clock.idleFor(Duration.ofSeconds(3))
            assertFalse(view.isControllerFullyVisible)
        } finally {
            view.player = null
            player.release()
            activity.destroy()
        }
    }

    @Test fun externalTimelineDisablesUnknownDurationAndSeeksOnDragRelease() {
        val context = RuntimeEnvironment.getApplication()
        val player = ExoPlayer.Builder(context).build()
        val stream = object : ForwardingPlayer(player) {
            var fixtureDurationMs = C.TIME_UNSET
            var position = 12_000L

            override fun getContentDuration() = fixtureDurationMs
            override fun getContentPosition() = position
            override fun getContentBufferedPosition() = 80_000L
            override fun isCommandAvailable(command: Int): Boolean =
                command == Player.COMMAND_GET_CURRENT_MEDIA_ITEM ||
                    command == Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM ||
                    super.isCommandAvailable(command)
            override fun seekTo(positionMs: Long) {
                position = positionMs
            }
        }
        val timeline = PlayerTimelineView(context)
        val scrubbing = mutableListOf<Boolean>()
        timeline.onScrub = { scrubbing.add(it) }
        try {
            timeline.bind(stream)
            assertFalse(timeline.timeBar.isEnabled)
            val label = timeline.findViewById<TextView>(R.id.player_timeline_time)
            assertTrue(label.text.endsWith(" / —"))

            stream.fixtureDurationMs = 100_000L
            timeline.bind(null)
            timeline.bind(stream)
            val bar = timeline.timeBar
            assertTrue(bar.isEnabled)
            assertTrue(label.text.endsWith(" / 01:40"))
            val density = context.resources.displayMetrics.density
            val width = (240 * density).toInt()
            val limit = (180 * density).toInt()
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, timeline.layoutParams.height)
            timeline.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            timeline.layout(0, 0, width, timeline.measuredHeight)
            val measurement = "timeline=${timeline.height}px, bar=${bar.height}px, " +
                "time label=${label.height}px, available=${limit}px"
            assertTrue(measurement, bar.height > 0 && label.height > 0)
            assertEquals(measurement, maxOf(bar.height, label.height), timeline.height)
            assertEquals(measurement, (48 * density).toInt(), bar.height)
            assertTrue(measurement, label.left >= bar.right && label.bottom <= timeline.height)

            fun dispatch(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(0, 0, action, bar.width * fraction, bar.height / 2f, 0)
                try {
                    assertTrue(bar.onTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            dispatch(MotionEvent.ACTION_DOWN, .25f)
            dispatch(MotionEvent.ACTION_MOVE, .75f)
            assertEquals(12_000L, stream.position)
            dispatch(MotionEvent.ACTION_UP, .75f)
            assertTrue(stream.position in 70_000L..82_000L)
            assertEquals(listOf(true, false), scrubbing)
        } finally {
            timeline.bind(null)
            player.release()
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as Media3R
import kotlin.math.abs
import kotlin.math.roundToInt

/** Observe gestures at the native player boundary; leave ordinary controls and taps intact. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SwipeSeekPlayerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : PlayerView(context, attrs, defStyleAttr) {
    private val threshold = maxOf(ViewConfiguration.get(context).scaledTouchSlop * 2f,
        16f * resources.displayMetrics.density)
    private var downX = 0f
    private var downY = 0f
    private var armed = false
    private var dragging = false
    private var swallow = false
    private var gesturePlayer: Player? = null
    private var gestureItem: MediaItem? = null
    private var gestureIndex = -1
    private var origin = 0L
    private var durationMs = 0L

    private val label = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 18f
        gravity = Gravity.CENTER
        val inset = (12 * resources.displayMetrics.density).roundToInt()
        setPadding(inset, inset / 2, inset, inset / 2)
        background = GradientDrawable().apply {
            setColor(0xD9000000.toInt())
            cornerRadius = inset.toFloat()
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }

    init {
        addView(label, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    private fun seekable(p: Player?): Boolean = useController && p != null &&
        p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
        p.isCurrentMediaItemSeekable && p.duration > 0 &&
        p.playbackState != Player.STATE_IDLE && p.playbackState != Player.STATE_ENDED

    private fun sameMedia(): Boolean {
        val p = gesturePlayer ?: return false
        return player === p && seekable(p) && p.currentMediaItem == gestureItem &&
            p.currentMediaItemIndex == gestureIndex && p.duration == durationMs
    }

    private fun controlAt(event: MotionEvent): Boolean {
        val ids = intArrayOf(Media3R.id.exo_center_controls, Media3R.id.exo_bottom_bar,
            Media3R.id.exo_progress, Media3R.id.exo_minimal_fullscreen)
        return ids.any { id ->
            val child = findViewById<View>(id) ?: return@any false
            if (!child.isShown || child.alpha <= 0f) return@any false
            val location = IntArray(2)
            child.getLocationOnScreen(location)
            event.rawX >= location[0] && event.rawX < location[0] + child.width &&
                event.rawY >= location[1] && event.rawY < location[1] + child.height
        }
    }

    private fun clear() {
        armed = false
        dragging = false
        swallow = false
        gesturePlayer = null
        gestureItem = null
        gestureIndex = -1
        label.visibility = View.GONE
    }

    private fun preview(event: MotionEvent): Long {
        val target = SwipeSeek.target(origin, durationMs, event.x - downX, width)
        val delta = target - origin
        val sign = if (delta < 0) "−" else "+"
        val time = VideoDuration.format(target / 1000) ?: "0:00"
        val offset = VideoDuration.format(abs(delta) / 1000) ?: "0:00"
        label.text = "$time  ($sign$offset)"
        label.visibility = View.VISIBLE
        return target
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clear()
                val p = player
                if (seekable(p) && !controlAt(event)) {
                    armed = true
                    downX = event.x
                    downY = event.y
                    gesturePlayer = p
                    gestureItem = p?.currentMediaItem
                    gestureIndex = p?.currentMediaItemIndex ?: -1
                }
                return super.dispatchTouchEvent(event) || armed
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                armed = false
                if (dragging) {
                    dragging = false
                    swallow = true
                    label.visibility = View.GONE
                }
                if (swallow) return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (swallow) return true
                if (dragging) {
                    if (sameMedia()) preview(event) else {
                        dragging = false
                        swallow = true
                        label.visibility = View.GONE
                    }
                    return true
                }
                if (armed) when (SwipeSeek.direction(event.x - downX, event.y - downY, threshold)) {
                    SwipeSeek.Direction.OTHER -> armed = false
                    SwipeSeek.Direction.UNDECIDED -> Unit
                    SwipeSeek.Direction.HORIZONTAL -> {
                        val p = gesturePlayer
                        if (p != null && player === p && seekable(p) &&
                            p.currentMediaItem == gestureItem && p.currentMediaItemIndex == gestureIndex) {
                            origin = p.currentPosition.coerceAtLeast(0L)
                            durationMs = p.duration
                            val cancel = MotionEvent.obtain(event)
                            try {
                                cancel.action = MotionEvent.ACTION_CANCEL
                                super.dispatchTouchEvent(cancel)
                            } finally { cancel.recycle() }
                            armed = false
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            preview(event)
                            return true
                        }
                        armed = false
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging || swallow) {
                    try {
                        if (dragging && sameMedia()) {
                            val target = preview(event)
                            if (target != origin) gesturePlayer?.seekTo(target)
                        }
                    } finally {
                        clear()
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    return true
                }
                clear()
            }
            MotionEvent.ACTION_CANCEL -> {
                val consumed = dragging || swallow
                clear()
                parent?.requestDisallowInterceptTouchEvent(false)
                if (consumed) return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.TimeBar
import com.jancoo2013.videoplayer.NavGlyph
import com.jancoo2013.videoplayer.R
import java.util.Formatter
import java.util.Locale
import kotlin.math.ceil

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
internal fun PlayerTimeline(player: Player?, onScrub: (Boolean) -> Unit, onSettings: () -> Unit,
    chapters: List<VideoChapters.Chapter> = emptyList()) {
    val accent = MaterialTheme.colorScheme.primary
    val colors = MaterialTheme.colorScheme
    val shape = PlayerChrome.panelShape
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(colors.surfaceContainerHigh, colors.surfaceContainer)))
            .padding(start = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AndroidView(
            factory = ::PlayerTimelineView,
            modifier = Modifier.weight(1f),
            onRelease = { it.bind(null) },
            update = {
                it.onScrub = onScrub
                it.bind(player)
                it.setChapters(chapters)
                it.setTimeColor(colors.onSurfaceVariant)
                PlayerChrome.applyTimeBarAccent(it.timeBar, accent)
                it.timeBar.setAdMarkerColor(colors.onSurface.toArgb())
                it.timeBar.setPlayedAdMarkerColor(colors.onSurfaceVariant.toArgb())
            }
        )
        PlayerChrome.Button(onClick = onSettings, overVideo = false) {
            NavGlyph("settings", "Настройки воспроизведения")
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlayerTimelineView(context: Context) : LinearLayout(context) {
    init {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        orientation = HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        // Media3 positions advance left to right regardless of the UI language.
        layoutDirection = LAYOUT_DIRECTION_LTR
        LayoutInflater.from(context).inflate(R.layout.stream_tube_timeline, this)
    }

    val timeBar: DefaultTimeBar = findViewById(R.id.player_timeline_progress)
    private val timeLabel: TextView = findViewById<TextView>(R.id.player_timeline_time).apply {
        setTextColor(PlayerChrome.text.toArgb())
    }

    fun setTimeColor(color: Color) { timeLabel.setTextColor(color.toArgb()) }
    private val formatBuffer = StringBuilder()
    private val formatter = Formatter(formatBuffer, Locale.getDefault())
    private var player: Player? = null
    private var scrubPosition: Long? = null
    private var chapters = emptyList<VideoChapters.Chapter>()
    private var markerDuration = Long.MIN_VALUE
    private var markerTimes = LongArray(0)
    private var playedMarkers = BooleanArray(0)
    private var playedMarkerCount = 0
    var onScrub: (Boolean) -> Unit = {}
    private var displayedSecond = -1L
    private var displayedDuration = Long.MIN_VALUE
    private var timeLabelWidth = 0
    private val updateProgress = Runnable { refresh() }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) timeBar.isEnabled = false
            refresh()
        }
    }

    init {
        timeBar.addListener(object : TimeBar.OnScrubListener {
            override fun onScrubStart(timeBar: TimeBar, position: Long) {
                updateScrubPosition(position)
                onScrub(true)
            }
            override fun onScrubMove(timeBar: TimeBar, position: Long) = updateScrubPosition(position)

            override fun onScrubStop(timeBar: TimeBar, position: Long, canceled: Boolean) {
                scrubPosition = null
                onScrub(false)
                val current = player?.takeIf { it.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) }
                val duration = current?.contentDuration?.takeIf { it > 0 } ?: C.TIME_UNSET
                if (!canceled && duration != C.TIME_UNSET &&
                    current?.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) == true
                ) {
                    current.seekTo(position.coerceIn(0, duration))
                    refresh()
                } else {
                    updateTimeLabel(current?.contentPosition?.coerceAtLeast(0) ?: 0L, duration)
                }
            }
        })
    }

    fun setChapters(newChapters: List<VideoChapters.Chapter>) {
        if (chapters == newChapters) return
        chapters = newChapters
        markerDuration = Long.MIN_VALUE
        refresh()
    }

    private fun updateChapterMarkers(duration: Long, position: Long) {
        val rebuilt = markerDuration != duration
        if (rebuilt) {
            markerDuration = duration
            markerTimes = chapters.map { it.startMs() }.filter { it > 0 && it < duration }
                .distinct().sorted().toLongArray()
            playedMarkers = BooleanArray(markerTimes.size)
        }
        val count = markerTimes.indexOfFirst { it > position }.let { if (it < 0) markerTimes.size else it }
        if (!rebuilt && count == playedMarkerCount) return
        playedMarkerCount = count
        for (index in playedMarkers.indices) playedMarkers[index] = index < count
        timeBar.setAdGroupTimesMs(markerTimes, playedMarkers, markerTimes.size)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Reserve at least half the row for seeking, including with large system text.
        val labelWidth = MeasureSpec.getSize(widthMeasureSpec) / 2
        if (timeLabel.maxWidth != labelWidth) timeLabel.maxWidth = labelWidth
        val minLabelWidth = minOf(timeLabelWidth, labelWidth)
        if (timeLabel.minWidth != minLabelWidth) timeLabel.minWidth = minLabelWidth
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun bind(newPlayer: Player?) {
        if (player === newPlayer) return
        timeBar.isEnabled = false
        if (isAttachedToWindow) player?.removeListener(playerListener)
        player = newPlayer
        if (isAttachedToWindow) player?.addListener(playerListener)
        refresh()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        player?.addListener(playerListener)
        refresh()
    }

    override fun onDetachedFromWindow() {
        player?.removeListener(playerListener)
        removeCallbacks(updateProgress)
        timeBar.isEnabled = false
        super.onDetachedFromWindow()
    }

    private fun refresh() {
        removeCallbacks(updateProgress)
        val current = player?.takeIf { it.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) }
        val duration = current?.contentDuration?.takeIf { it > 0 } ?: C.TIME_UNSET
        val position = current?.contentPosition?.coerceAtLeast(0) ?: 0L
        timeBar.setDuration(duration)
        updateChapterMarkers(duration, position)
        timeBar.isEnabled = duration != C.TIME_UNSET &&
            current?.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) == true
        timeBar.setPosition(position)
        timeBar.setBufferedPosition(current?.contentBufferedPosition?.coerceAtLeast(0) ?: 0L)
        updateTimeLabel(scrubPosition ?: position, duration)
        if (isAttachedToWindow && current != null) {
            // Match Media3's idle/ended behavior and keep paused buffer updates inexpensive.
            when {
                current.isPlaying -> postDelayed(updateProgress, 500)
                current.playbackState == Player.STATE_BUFFERING ||
                    current.playbackState == Player.STATE_READY -> postDelayed(updateProgress, 1_000)
            }
        }
    }

    private fun updateScrubPosition(position: Long) {
        scrubPosition = position
        updateTimeLabel(position, displayedDuration)
    }

    private fun updateTimeLabel(position: Long, duration: Long) {
        val second = (position + 500) / 1_000
        if (second == displayedSecond && duration == displayedDuration) return
        displayedSecond = second
        val durationChanged = displayedDuration != duration
        displayedDuration = duration
        val elapsed = Util.getStringForTime(formatBuffer, formatter, position)
        val total = if (duration == C.TIME_UNSET) "—" else Util.getStringForTime(formatBuffer, formatter, duration)
        if (durationChanged) {
            // Reserve room for the final elapsed timestamp so playback does not resize the seek bar.
            val longestElapsed = if (duration == C.TIME_UNSET) elapsed else total
            val widest = timeLabel.paint.measureText("$longestElapsed / $total")
            timeLabelWidth = ceil(widest).toInt() + timeLabel.paddingLeft + timeLabel.paddingRight
        }
        timeLabel.text = "$elapsed / $total"
    }
}

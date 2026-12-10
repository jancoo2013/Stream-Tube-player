// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import androidx.media3.ui.R as Media3R
import com.jancoo2013.videoplayer.R
import kotlin.math.roundToInt

@androidx.annotation.OptIn(UnstableApi::class)
internal object PlayerChrome {
    const val CONTROLS_TIMEOUT_MS = 5_000
    private const val TRACK_RIM_LAYER = 1

    private val overlayButtons = intArrayOf(
        Media3R.id.exo_prev, Media3R.id.exo_next, Media3R.id.exo_settings,
        Media3R.id.exo_play_pause,
        Media3R.id.exo_fullscreen, Media3R.id.exo_minimal_fullscreen,
        Media3R.id.exo_overflow_show, Media3R.id.exo_overflow_hide
    )

    private val panelBottom = Color(0xE61B1B1D)
    private val panelTop = Color(0xE6252527)
    val text = Color(0xFFFFFFFF)
    private val secondaryText = Color(0xFFE2E2E4)
    val panelShape = RoundedCornerShape(12.dp)

    private val buttonBase = Color(0xEB1C1C1E)
    private val buttonHighlight = Color(0xEB343436)
    private val track = Color(0xFF1D252D)
    private val bufferedTrack = Color(0xFF303841)
    private val trackRim = Color(0xFF64717C)
    private val lightTrack = Color(0xFFE0E6EB)
    private val lightBufferedTrack = Color(0xFFF4F7F9)

    private class OverlayBars(context: Context, private val bottomBar: View) : FrameLayout(context) {
        private val bottomParams = bottomBar.layoutParams as LayoutParams
        private val bottomHeight = bottomParams.height
        private val bottomTopMargin = bottomParams.topMargin

        fun setSuppressed(suppressed: Boolean) {
            // Keep laying out the invisible ancestor so Media3 sees a zero-height bottom bar
            // when it decides which center buttons fit on a short portrait video.
            bottomParams.height = if (suppressed) 0 else bottomHeight
            bottomParams.topMargin = if (suppressed) 0 else bottomTopMargin
            bottomBar.layoutParams = bottomParams
            visibility = if (suppressed) View.INVISIBLE else View.VISIBLE
        }
    }

    @SuppressLint("InflateParams") // AndroidView supplies the parent and layout parameters.
    fun createView(context: Context): PlayerView {
        // Keep Media3's controller hierarchy, listeners and compact layout intact.
        val view = LayoutInflater.from(context).inflate(R.layout.stream_tube_player_view, null) as PlayerView
        view.controllerAutoShow = false
        view.controllerShowTimeoutMs = CONTROLS_TIMEOUT_MS
        view.setShowRewindButton(false)
        view.setShowFastForwardButton(false)
        view.setShowSubtitleButton(false)
        val centerControls = view.findViewById<ViewGroup>(Media3R.id.exo_center_controls)
        centerControls?.clipChildren = false
        val bottomBar = view.findViewById<ViewGroup>(Media3R.id.exo_bottom_bar)?.apply {
            clipChildren = false
            applyPanel(insetX = 6, insetY = 3)
        }
        val timeBar = view.findViewById<DefaultTimeBar>(Media3R.id.exo_progress)
        timeBar?.apply {
            applyPanel(insetX = 6, insetY = 9)
            val topPadding = paddingTop
            val bottomPadding = paddingBottom
            val railRim = GradientDrawable().apply { cornerRadius = pixels(6).toFloat() }
            background = LayerDrawable(arrayOf(background, railRim)).apply {
                paddingMode = LayerDrawable.PADDING_MODE_STACK
                setLayerHeight(TRACK_RIM_LAYER, pixels(7))
                setLayerGravity(TRACK_RIM_LAYER, Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
                // The native seek bounds leave room for the scrubber at each end.
                setLayerInset(TRACK_RIM_LAYER, pixels(23), 0, pixels(23), 0)
            }
            val timelinePadding = pixels(14)
            setPadding(timelinePadding, topPadding, timelinePadding, bottomPadding)
        }
        if (centerControls != null && timeBar != null && bottomBar != null) {
            val controller = bottomBar.parent as ViewGroup
            val overlayBars = OverlayBars(context, bottomBar)
            // Media3 updates the children independently during controller animations and size
            // changes. Toggle their ancestor so neither bar draws or handles input in portrait.
            val bottomIndex = controller.indexOfChild(bottomBar)
            controller.removeView(bottomBar)
            controller.removeView(timeBar)
            controller.addView(overlayBars, bottomIndex, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ))
            overlayBars.addView(bottomBar)
            overlayBars.addView(timeBar)

            // Leave the full timeline touch target clear of the button row as the viewport resizes.
            val positionControls = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val space = if (overlayBars.visibility == View.VISIBLE) {
                    timeBar.top - centerControls.bottom
                } else 0
                val maxRise = centerControls.top.coerceAtLeast(0)
                centerControls.translationY = space.coerceIn(-maxRise, 0).toFloat()
            }
            timeBar.addOnLayoutChangeListener(positionControls)
            centerControls.addOnLayoutChangeListener(positionControls)
        }
        for (id in intArrayOf(Media3R.id.exo_position, Media3R.id.exo_duration)) {
            val color = if (id == Media3R.id.exo_position) text else secondaryText
            view.findViewById<TextView>(id)?.apply {
                setTextColor(color.toArgb())
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                fontFeatureSettings = "tnum"
            }
        }
        for (id in overlayButtons) {
            view.findViewById<View>(id)?.apply {
                val play = id == Media3R.id.exo_play_pause
                val capsule = GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    cornerRadius = pixels(24).toFloat()
                }
                val ripple = RippleDrawable(ColorStateList.valueOf(0x35FFFFFF), capsule, null)
                val horizontalInset = pixels(if (play) 4 else 6)
                val verticalInset = pixels(if (play) 7 else 8)
                background = InsetDrawable(ripple, horizontalInset, verticalInset, horizontalInset, verticalInset)
                minimumWidth = pixels(48)
                minimumHeight = pixels(48)
                val iconInset = pixels(if (play) 9 else 12)
                setPadding(iconInset, iconInset, iconInset, iconInset)
            }
        }
        tintOverlay(view, Color.Transparent)
        return view
    }

    fun setTimelineScrubbing(view: PlayerView, scrubbing: Boolean) {
        view.controllerShowTimeoutMs = if (scrubbing) 0 else CONTROLS_TIMEOUT_MS
    }

    fun setExternalTimeline(view: PlayerView, external: Boolean) {
        val bars = view.findViewById<View>(Media3R.id.exo_bottom_bar)?.parent as? OverlayBars ?: return
        val visibility = if (external) View.INVISIBLE else View.VISIBLE
        if (bars.visibility == visibility) return
        bars.setSuppressed(external)
        view.findViewById<View>(Media3R.id.exo_controls_background)?.visibility = visibility
        if (external) view.findViewById<View>(Media3R.id.exo_center_controls)?.translationY = 0f
    }

    fun applyAccent(view: PlayerView, accent: Color) {
        tintOverlay(view, accent)
        view.findViewById<DefaultTimeBar>(Media3R.id.exo_progress)?.let { applyTimeBarAccent(it, accent) }
    }

    private fun tintOverlay(view: PlayerView, accent: Color) {
        for (id in overlayButtons) {
            val button = view.findViewById<View>(id) ?: continue
            val ripple = (button.background as? InsetDrawable)?.drawable as? RippleDrawable ?: continue
            val surface = ripple.getDrawable(0) as? GradientDrawable ?: continue
            surface.colors = intArrayOf(controlHighlight(accent).toArgb(), buttonBase.toArgb())
        }
    }

    fun applyTimeBarAccent(bar: DefaultTimeBar, accent: Color) {
        // Keep the played and scrubber RGB exact. Pick the neutral rail with greater contrast,
        // including against the buffered portion, for black, white and mid-tone accents.
        val lightNeutral = minOf(contrast(accent, lightTrack), contrast(accent, lightBufferedTrack)) >
            minOf(contrast(accent, track), contrast(accent, bufferedTrack))
        val railRim = (bar.background as? LayerDrawable)?.getDrawable(TRACK_RIM_LAYER) as? GradientDrawable
        railRim?.setColor((if (lightNeutral) lightTrack else trackRim).toArgb())
        bar.setPlayedColor(accent.toArgb())
        bar.setScrubberColor(accent.toArgb())
        bar.setUnplayedColor((if (lightNeutral) lightTrack else track).toArgb())
        bar.setBufferedColor((if (lightNeutral) lightBufferedTrack else bufferedTrack).toArgb())
    }

    internal fun controlHighlight(accent: Color): Color =
        lerp(buttonHighlight, accent.copy(alpha = buttonHighlight.alpha), .16f * accent.alpha)

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance() + .05f
        val b = second.luminance() + .05f
        return maxOf(a, b) / minOf(a, b)
    }

    @Composable
    fun Button(
        onClick: () -> Unit,
        overVideo: Boolean = true,
        content: @Composable () -> Unit
    ) {
        val colors = MaterialTheme.colorScheme
        val top = if (overVideo) controlHighlight(colors.primary) else colors.surfaceContainerHigh
        val bottom = if (overVideo) buttonBase else colors.surfaceContainer
        Box(
            modifier = Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(width = 40.dp, height = 34.dp).clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(top, bottom))),
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(LocalContentColor provides if (overVideo) text else colors.onSurface) {
                    content()
                }
            }
        }
    }

    private fun View.applyPanel(insetX: Int, insetY: Int) {
        val start = paddingStart
        val top = paddingTop
        val end = paddingEnd
        val bottom = paddingBottom
        val surface = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(panelTop.toArgb(), panelBottom.toArgb())
        ).apply { cornerRadius = pixels(12).toFloat() }
        background = InsetDrawable(surface, pixels(insetX), pixels(insetY), pixels(insetX), pixels(insetY))
        setPaddingRelative(start, top, end, bottom)
    }

    private fun View.pixels(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()
}

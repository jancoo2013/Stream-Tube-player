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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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

    private val outlinedButtons = intArrayOf(
        Media3R.id.exo_prev, Media3R.id.exo_rew_with_amount, Media3R.id.exo_ffwd_with_amount,
        Media3R.id.exo_next, Media3R.id.exo_settings, Media3R.id.exo_subtitle,
        Media3R.id.exo_fullscreen, Media3R.id.exo_minimal_fullscreen,
        Media3R.id.exo_overflow_show, Media3R.id.exo_overflow_hide
    )

    val panel = Color(0xFF262D34)
    val panelBottom = Color(0xFF1C2228)
    val rim = Color(0xFF58656F)
    val text = Color(0xFFF3F6F8)
    val secondaryText = Color(0xFFC0CAD2)
    val panelShape = RoundedCornerShape(12.dp)

    val panelTop = Color(0xFF343D45)
    private val buttonTop = Color(0xFF45515B)
    private val buttonBottom = Color(0xFF343E48)
    private val playTop = Color(0xFF56636F)
    private val playBottom = Color(0xFF3E4954)
    private val playRim = Color(0xFF81909B)
    private val buttonShape = RoundedCornerShape(10.dp)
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
        val centerControls = view.findViewById<ViewGroup>(Media3R.id.exo_center_controls)
        centerControls?.clipChildren = false
        val bottomBar = view.findViewById<ViewGroup>(Media3R.id.exo_bottom_bar)?.apply {
            clipChildren = false
            applyDepth(panelTop, panelBottom, rim.copy(alpha = .5f), radiusDp = 10,
                elevationDp = 2, insetX = 6, insetY = 3)
        }
        val timeBar = view.findViewById<DefaultTimeBar>(Media3R.id.exo_progress)
        timeBar?.apply {
            applyDepth(panelTop, panelBottom, rim.copy(alpha = .5f), radiusDp = 10,
                elevationDp = 1, insetX = 6, insetY = 9)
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
        for (id in outlinedButtons) {
            val secondary = id == Media3R.id.exo_prev || id == Media3R.id.exo_next ||
                id == Media3R.id.exo_rew_with_amount || id == Media3R.id.exo_ffwd_with_amount
            view.findViewById<View>(id)?.apply {
                applyDepth(buttonTop, buttonBottom, rim, radiusDp = if (secondary) 10 else 8,
                    elevationDp = 1, insetX = 7, insetY = 7, interactive = true)
                compactIcon(if (secondary) 8 else 14)
            }
        }
        view.findViewById<View>(Media3R.id.exo_play_pause)?.apply {
            applyDepth(playTop, playBottom, playRim, radiusDp = 12, elevationDp = 2,
                insetX = 5, insetY = 5, interactive = true)
            compactIcon(7)
        }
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
        val edge = outline(accent)
        for (id in outlinedButtons) {
            val secondary = id == Media3R.id.exo_prev || id == Media3R.id.exo_next ||
                id == Media3R.id.exo_rew_with_amount || id == Media3R.id.exo_ffwd_with_amount
            view.findViewById<View>(id)?.applyOutline(edge.copy(alpha = if (secondary) .8f else .45f), .5f)
        }
        view.findViewById<View>(Media3R.id.exo_play_pause)?.applyOutline(outline(accent, prominent = true), 1f)
        view.findViewById<DefaultTimeBar>(Media3R.id.exo_progress)?.let { applyTimeBarAccent(it, accent) }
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

    fun outline(accent: Color, prominent: Boolean = false): Color {
        val graphite = if (prominent) playTop else buttonTop
        val neutral = if (prominent) playRim else rim
        val edge = lerp(neutral, accent, if (prominent) .82f else .65f)
        val minimumLuminance = (graphite.luminance() + .05f) * 2.1f - .05f
        val edgeLuminance = edge.luminance()
        if (edgeLuminance >= minimumLuminance) return edge
        // Raise dark outlines to a readable luminance with the graphite highlight.
        // Mixing linear RGB keeps the adjustment continuous as the accent changes.
        val amount = (minimumLuminance - edgeLuminance) / (text.luminance() - edgeLuminance)
        val linearEdge = edge.convert(ColorSpaces.LinearSrgb)
        val highlight = text.convert(ColorSpaces.LinearSrgb)
        return Color(
            red = linearEdge.red + (highlight.red - linearEdge.red) * amount,
            green = linearEdge.green + (highlight.green - linearEdge.green) * amount,
            blue = linearEdge.blue + (highlight.blue - linearEdge.blue) * amount,
            colorSpace = ColorSpaces.LinearSrgb
        ).convert(ColorSpaces.Srgb)
    }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance() + .05f
        val b = second.luminance() + .05f
        return maxOf(a, b) / minOf(a, b)
    }

    private fun View.applyOutline(color: Color, widthDp: Float) {
        val ripple = (background as? InsetDrawable)?.drawable as? RippleDrawable ?: return
        val surface = ripple.getDrawable(0) as? GradientDrawable ?: return
        val stroke = (widthDp * resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        surface.setStroke(stroke, color.toArgb())
    }

    @Composable
    fun Button(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        active: Boolean = false,
        overVideo: Boolean = true,
        content: @Composable () -> Unit
    ) {
        val colors = MaterialTheme.colorScheme
        val accent = colors.primary
        // Keep a 48 dp clickable/semantic node around the smaller 38 dp surface.
        // Only the painted content shrinks; hit testing and the existing callbacks do not.
        val bottom = if (overVideo) {
            if (active) playBottom else buttonBottom
        } else lerp(colors.surfaceContainer, accent, if (active) .12f else 0f)
        val top = if (overVideo) {
            if (active) playTop else buttonTop
        } else colors.surfaceContainerHigh
        val foreground = if (overVideo) text else colors.onSurface
        val edge = if (overVideo) outline(accent) else if (active) accent else colors.outline
        Box(
            modifier = modifier.size(48.dp).semantics { role = Role.Button }
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = buttonShape,
                color = bottom,
                contentColor = foreground.copy(alpha = if (enabled) 1f else .5f),
                border = BorderStroke(.5.dp, edge.copy(alpha = if (active) .9f else .45f)),
                shadowElevation = 1.dp
            ) {
                Box(
                    modifier = Modifier.background(Brush.verticalGradient(listOf(top, bottom))),
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.graphicsLayer { scaleX = .83f; scaleY = .83f }) { content() }
                }
            }
        }
    }

    private fun View.compactIcon(paddingDp: Int) {
        // Media3's center buttons remain 52 dp and bottom buttons 48 dp.
        minimumWidth = pixels(48)
        minimumHeight = pixels(48)
        if (this is TextView) {
            // The seek arrow is a foreground drawable; the amount is a separate text glyph.
            foreground = InsetDrawable(foreground, pixels(7))
            textSize = 8f
        } else {
            val inset = pixels(paddingDp)
            setPadding(inset, inset, inset, inset)
        }
    }

    private fun View.applyDepth(
        top: Color,
        bottom: Color,
        edge: Color,
        radiusDp: Int,
        elevationDp: Int,
        insetX: Int = 0,
        insetY: Int = 0,
        interactive: Boolean = false
    ) {
        val start = paddingStart
        val topPadding = paddingTop
        val end = paddingEnd
        val bottomPadding = paddingBottom
        val surface = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top.toArgb(), bottom.toArgb())
        ).apply {
            cornerRadius = pixels(radiusDp).toFloat()
            setStroke(pixels(1), edge.toArgb())
        }
        val drawable = if (interactive) RippleDrawable(ColorStateList.valueOf(0x35FFFFFF), surface, null) else surface
        background = InsetDrawable(drawable, pixels(insetX), pixels(insetY), pixels(insetX), pixels(insetY))
        // InsetDrawable supplies padding. Keep the Media3 icon bounds and touch layout.
        setPaddingRelative(start, topPadding, end, bottomPadding)
        elevation = pixels(elevationDp).toFloat()
    }

    private fun View.pixels(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()
}

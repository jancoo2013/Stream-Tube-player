// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Color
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

    private val overlayButtons = intArrayOf(
        Media3R.id.exo_settings,
        Media3R.id.exo_play_pause,
        Media3R.id.exo_fullscreen, Media3R.id.exo_minimal_fullscreen,
        Media3R.id.exo_overflow_show, Media3R.id.exo_overflow_hide
    )

    private val panelBottom = Color(0xE61B1B1D)
    private val panelTop = Color(0xE6252527)
    val text = Color(0xFFFFFFFF)
    private val secondaryText = Color(0xFFE2E2E4)
    val panelShape = RoundedCornerShape(12.dp)

    private val track = Color(0xFF3B3B3B)
    private val lightTrack = Color(0xFFDBDBDB)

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
        view.setShowPreviousButton(false)
        view.setShowNextButton(false)
        // Detach the touch targets too. Controller updates cannot make them visible again.
        for (id in intArrayOf(Media3R.id.exo_prev, Media3R.id.exo_next)) {
            view.findViewById<View>(id)?.let { (it.parent as ViewGroup).removeView(it) }
        }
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
        view.findViewById<View>(Media3R.id.exo_controls_background)?.background = null
        for (id in overlayButtons) {
            view.findViewById<ImageView>(id)?.apply {
                val play = id == Media3R.id.exo_play_pause
                background = IconShadow(this)
                imageTintList = ColorStateList.valueOf(text.toArgb())
                minimumWidth = pixels(48)
                minimumHeight = pixels(48)
                val iconInset = pixels(if (play) 9 else 12)
                setPadding(iconInset, iconInset, iconInset, iconInset)
            }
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
        view.findViewById<DefaultTimeBar>(Media3R.id.exo_progress)?.let { applyTimeBarAccent(it, accent) }
    }

    fun applyTimeBarAccent(bar: DefaultTimeBar, accent: Color) {
        val rail = if (contrast(accent, lightTrack) > contrast(accent, track)) lightTrack else track
        bar.setPlayedColor(accent.toArgb())
        bar.setScrubberColor(accent.toArgb())
        bar.setUnplayedColor(rail.toArgb())
        bar.setBufferedColor(rail.toArgb())
    }

    private fun contrast(first: Color, second: Color): Float {
        val a = first.luminance() + .05f
        val b = second.luminance() + .05f
        return maxOf(a, b) / minOf(a, b)
    }

    @Composable
    fun OverlayButton(onClick: () -> Unit, content: @Composable () -> Unit) {
        Box(
            modifier = Modifier.size(48.dp).clickable(
                interactionSource = null, indication = null, role = Role.Button, onClick = onClick
            ),
            contentAlignment = Alignment.Center
        ) {
            CompositionLocalProvider(LocalContentColor provides text, content = content)
        }
    }

    @Composable
    fun Button(onClick: () -> Unit, content: @Composable () -> Unit) {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier = Modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier.size(width = 40.dp, height = 34.dp).clip(CircleShape)
                    .background(colors.surfaceContainerHigh).border(1.dp, colors.outlineVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
                    content()
                }
            }
        }
    }

    // Draw only the blurred glyph silhouette underneath Media3's image. Reading the
    // current drawable also handles play/pause and fullscreen icon changes.
    internal class IconShadow(private val button: ImageView) : Drawable() {
        private val density = button.resources.displayMetrics.density
        private val blur = Paint().apply {
            maskFilter = BlurMaskFilter(1.2f * density, BlurMaskFilter.Blur.NORMAL)
        }
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = 220 }
        private val offset = IntArray(2)
        private var lastIcon: Drawable? = null
        private var lastIconWidth = 0
        private var lastIconHeight = 0
        private var mask: Bitmap? = null

        override fun draw(canvas: Canvas) {
            val icon = button.drawable ?: return
            val bounds = icon.bounds
            if (bounds.isEmpty) return
            if (lastIcon !== icon || lastIconWidth != bounds.width() || lastIconHeight != bounds.height()) {
                val glyph = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
                icon.draw(Canvas(glyph).apply { translate(-bounds.left.toFloat(), -bounds.top.toFloat()) })
                mask = glyph.extractAlpha(blur, offset).apply { density = Bitmap.DENSITY_NONE }
                lastIcon = icon
                lastIconWidth = bounds.width()
                lastIconHeight = bounds.height()
            }
            val bitmap = mask ?: return
            val save = canvas.save()
            canvas.translate(button.paddingLeft.toFloat(), button.paddingTop.toFloat())
            canvas.concat(button.imageMatrix)
            canvas.drawBitmap(bitmap, bounds.left + offset[0].toFloat(),
                bounds.top + offset[1] + .8f * density, shadow)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { shadow.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { shadow.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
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

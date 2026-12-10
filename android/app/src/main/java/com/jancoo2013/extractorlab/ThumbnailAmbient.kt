// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object ThumbnailAmbient {
    // Share the result for the decoded bitmap already held by ThumbnailLoader.
    // Weak keys avoid keeping decoded thumbnails alive beyond that cache and the UI.
    private const val MAX_CACHED_COLORS = 192
    private val colors = WeakHashMap<Bitmap, Color>()

    suspend fun colorFor(bitmap: Bitmap): Color = withContext(Dispatchers.Default) {
        synchronized(colors) {
            colors[bitmap] ?: extract(bitmap).also { color ->
                if (colors.size >= MAX_CACHED_COLORS) {
                    val entries = colors.entries.iterator()
                    if (entries.hasNext()) {
                        entries.next()
                        entries.remove()
                    }
                }
                colors[bitmap] = color
            }
        }
    }

    private fun extract(bitmap: Bitmap): Color {
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE) return Color.Unspecified
        val hueWeights = FloatArray(12)
        val reds = FloatArray(12)
        val greens = FloatArray(12)
        val blues = FloatArray(12)
        val hsv = FloatArray(3)
        // A bounded grid gives small saturated regions a voice without scanning the full bitmap.
        for (row in 1..16) {
            val y = (row * bitmap.height / 17).coerceAtMost(bitmap.height - 1)
            for (column in 1..24) {
                val x = (column * bitmap.width / 25).coerceAtMost(bitmap.width - 1)
                val pixel = bitmap.getPixel(x, y)
                if (android.graphics.Color.alpha(pixel) < 192) continue
                android.graphics.Color.colorToHSV(pixel, hsv)
                if (hsv[1] < .18f || hsv[2] < .19f) continue
                val weight = hsv[1] * hsv[2]
                val hue = ((hsv[0] + 15f) / 30f).toInt() % hueWeights.size
                hueWeights[hue] += weight
                reds[hue] += android.graphics.Color.red(pixel) * weight
                greens[hue] += android.graphics.Color.green(pixel) * weight
                blues[hue] += android.graphics.Color.blue(pixel) * weight
            }
        }
        val hue = hueWeights.indices.maxBy { hueWeights[it] }
        val weight = hueWeights[hue]
        if (weight < 2f) return Color.Unspecified
        android.graphics.Color.RGBToHSV(
            (reds[hue] / weight).toInt().coerceIn(0, 255),
            (greens[hue] / weight).toInt().coerceIn(0, 255),
            (blues[hue] / weight).toInt().coerceIn(0, 255),
            hsv
        )
        hsv[1] = (hsv[1] * 1.12f).coerceIn(.34f, .93f)
        hsv[2] = hsv[2].coerceIn(.66f, 1f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
}

/**
 * Software-rendered, reduced-resolution rounded alpha masks. The result is held by
 * drawWithCache for this visible layout node, not by a process-wide bitmap cache.
 * Only size, density or color changes rebuild it; scrolling does not decode images.
 * The opaque raised face is painted afterwards so only diffuse exterior light remains.
 */
internal fun Modifier.ambientDepthSurface(
    radius: Dp,
    top: Color,
    bottom: Color,
    tint: Color,
    dark: Boolean,
    illuminated: Boolean,
    spread: Dp = 8.dp,
    enabled: Boolean = true,
    video: Boolean = false
): Modifier {
    val shape = RoundedCornerShape(radius)
    val rim = Brush.verticalGradient(listOf(
        if (illuminated && enabled && !video) tint.copy(alpha = if (dark) .72f else .68f)
        else Color.White.copy(alpha = if (dark) .26f else .96f),
        if (illuminated && enabled && !video) tint.copy(alpha = if (dark) .52f else .54f)
        else if (dark) Color.White.copy(alpha = .06f) else Color(0xFFE9EDF1),
        if (illuminated && enabled && !video) tint.copy(alpha = if (dark) .30f else .37f)
        else if (dark) Color.Black.copy(alpha = .30f) else Color(0xFFDDE2E8)
    ))
    return drawWithCache {
        val pad = ceil(spread.toPx()).toInt().coerceAtLeast(1)
        val w = ceil(size.width).toInt().coerceAtLeast(1)
        val h = ceil(size.height).toInt().coerceAtLeast(1)
        val fullW = w + 2 * pad
        val fullH = h + 2 * pad
        // Limit even unusually large layouts to at most 512 x 512 mask pixels.
        val scale = minOf(.34f, 512f / maxOf(fullW, fullH))
        val mask = if (enabled && size.width > 0f && size.height > 0f) {
            val bitmap = Bitmap.createBitmap(
                ceil(fullW * scale).toInt().coerceAtLeast(1),
                ceil(fullH * scale).toInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(bitmap)
            canvas.scale(scale, scale)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            val corner = radius.toPx()
            val blur = (pad * .84f).coerceAtLeast(1f)
            paint.maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
            val shadowAlpha = when {
                video && illuminated -> if (dark) .25f else .09f
                video -> if (dark) .38f else .15f
                else -> if (dark) .37f else .17f
            }
            paint.color = Color.Black.copy(alpha = shadowAlpha).toArgb()
            canvas.drawRoundRect(pad.toFloat(), pad + pad * .24f,
                pad + size.width, pad + size.height + pad * .24f, corner, corner, paint)
            if (illuminated) {
                val glowAlpha = if (video) {
                    if (dark) .94f else .80f
                } else if (dark) .52f else .38f
                paint.color = tint.copy(alpha = glowAlpha).toArgb()
                canvas.drawRoundRect(pad.toFloat(), pad.toFloat(), pad + size.width,
                    pad + size.height, corner, corner, paint)
            }
            bitmap.asImageBitmap()
        } else null
        onDrawBehind {
            if (mask != null) {
                drawImage(mask, dstOffset = IntOffset(-pad, -pad), dstSize = IntSize(fullW, fullH))
            }
        }
    }.clip(shape).background(Brush.verticalGradient(listOf(top, bottom)))
        .then(if (video) Modifier else Modifier.border(1.dp, rim, shape))
}

internal fun Modifier.ambientVideoSurface(color: Color, scheme: ColorScheme): Modifier {
    val dark = scheme.background.luminance() < .5f
    val hasColor = color != Color.Unspecified
    return ambientDepthSurface(
        radius = 16.dp,
        top = if (dark) Color(0xFF2D2F32) else Color.White,
        bottom = if (dark) Color(0xFF222427) else Color(0xFFFAFBFC),
        tint = if (hasColor) color else scheme.outline,
        dark = dark, illuminated = hasColor, spread = 12.dp, video = true
    )
}

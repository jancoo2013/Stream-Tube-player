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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object ThumbnailAmbient {
    // Share the result for the decoded bitmap already held by ThumbnailLoader.
    // Weak keys avoid keeping decoded thumbnails alive beyond that cache and the UI.
    private val colors = WeakHashMap<Bitmap, Color>()

    suspend fun colorFor(bitmap: Bitmap): Color = withContext(Dispatchers.Default) {
        synchronized(colors) {
            colors[bitmap] ?: extract(bitmap).also { colors[bitmap] = it }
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
        hsv[1] = hsv[1].coerceAtMost(.64f)
        hsv[2] = hsv[2].coerceIn(.58f, .85f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
}

internal fun Modifier.ambientVideoSurface(color: Color, scheme: ColorScheme): Modifier {
    val radius = 14.dp
    val shape = RoundedCornerShape(radius)
    val dark = scheme.background.luminance() < .5f
    val hasColor = color != Color.Unspecified
    val tint = if (hasColor) color else scheme.outline
    val edge = if (dark && hasColor) tint.copy(alpha = .50f) else scheme.outlineVariant.copy(alpha = .75f)
    return drawWithCache {
        val corner = radius.toPx()
        val step = 1.dp.toPx()
        val strokes = List(4) { index -> Stroke((index + 1) * 2 * step) }
        val intensity = (if (dark) .10f else .13f) * (if (hasColor) 1f else .55f)
        val shadowColors = List(4) { index -> tint.copy(alpha = intensity / (index + 1)) }
        val shadowOffset = if (dark) Offset.Zero else Offset(0f, step)
        onDrawBehind {
            for (index in strokes.indices.reversed()) {
                drawRoundRect(
                    color = shadowColors[index],
                    topLeft = shadowOffset,
                    size = Size(size.width, size.height),
                    cornerRadius = CornerRadius(corner),
                    style = strokes[index]
                )
            }
        }
    }.clip(shape).background(scheme.surface).border(1.dp, edge, shape)
}

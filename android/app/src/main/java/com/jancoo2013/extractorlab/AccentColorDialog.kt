// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.DEFAULT_ACCENT_RGB
import java.util.Locale

/** The 2-D map selects hue and saturation; one brightness control covers the full RGB space. */
internal object AccentColorMath {
    fun hsv(rgb: Int): FloatArray = FloatArray(3).also {
        AndroidColor.colorToHSV(0xFF000000.toInt() or (rgb and 0xFFFFFF), it)
    }

    fun fromMap(x: Float, y: Float, brightness: Float): Int = AndroidColor.HSVToColor(
        floatArrayOf(
            (x.coerceIn(0f, 1f) * 359.999f),
            1f - y.coerceIn(0f, 1f),
            brightness.coerceIn(0f, 1f)
        )
    ) and 0xFFFFFF
}

@Composable
internal fun AccentColorDialog(
    initialRgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val initial = remember(initialRgb) { AccentColorMath.hsv(initialRgb) }
    var x by remember(initialRgb) { mutableFloatStateOf(initial[0] / 360f) }
    var saturation by remember(initialRgb) { mutableFloatStateOf(initial[1]) }
    var brightness by remember(initialRgb) { mutableFloatStateOf(initial[2]) }
    val rgb = AccentColorMath.fromMap(x, 1f - saturation, brightness)
    val sample = Color(0xFF000000.toInt() or rgb)
    val rainbow = remember {
        listOf(
            Color.Red, Color.Yellow, Color.Green, Color.Cyan,
            Color.Blue, Color.Magenta, Color.Red
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Цвет акцента") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Коснись нужного оттенка на палитре.",
                    style = MaterialTheme.typography.bodyMedium)
                Canvas(
                    Modifier.fillMaxWidth().height(216.dp)
                        .semantics { contentDescription = "Карта цветов: оттенок и насыщенность" }
                        .pointerInput(Unit) {
                            detectTapGestures { point ->
                                x = (point.x / size.width.toFloat()).coerceIn(0f, 1f)
                                saturation = (1f - point.y / size.height.toFloat())
                                    .coerceIn(0f, 1f)
                            }
                        }
                ) {
                    drawRect(brush = Brush.horizontalGradient(rainbow))
                    drawRect(brush = Brush.verticalGradient(
                        listOf(Color.Transparent, Color.White)
                    ))
                    if (brightness < 1f) drawRect(
                        Color.Black.copy(alpha = 1f - brightness)
                    )
                    val marker = Offset(size.width * x, size.height * (1f - saturation))
                    drawCircle(Color.Black, 10.dp.toPx(), marker, style = Stroke(4.dp.toPx()))
                    drawCircle(Color.White, 9.dp.toPx(), marker, style = Stroke(2.dp.toPx()))
                }
                Text("Яркость", style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = brightness,
                    onValueChange = { brightness = it },
                    valueRange = 0f..1f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(40.dp).height(28.dp)
                        .background(sample, RoundedCornerShape(6.dp)))
                    Text(String.format(Locale.ROOT, "#%06X", rgb),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(rgb) }) { Text("Применить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onConfirm(DEFAULT_ACCENT_RGB) }) {
                    Text("По умолчанию")
                }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        }
    )
}

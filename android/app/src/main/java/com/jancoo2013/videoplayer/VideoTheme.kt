package com.jancoo2013.videoplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal const val DEFAULT_ACCENT_RGB = 0x46D9CF
internal val BrandCoral = Color(0xFFFF806C)
internal val BrandAmber = Color(0xFFFFBD76)
private val ink = Color(0xFF111214)
private val panel = Color(0xFF1E2023)
private val text = Color(0xFFF2F3F4)
private val defaultAccent = Color(0xFF000000.toInt() or DEFAULT_ACCENT_RGB)

private val videoColors = darkColorScheme(
    primary = defaultAccent, onPrimary = ink,
    primaryContainer = Color(0xFF184744), onPrimaryContainer = text,
    secondary = defaultAccent, onSecondary = ink,
    secondaryContainer = Color(0xFF233C40), onSecondaryContainer = text,
    tertiary = BrandAmber, onTertiary = ink,
    background = ink, onBackground = text, surface = panel, onSurface = text,
    surfaceVariant = panel, onSurfaceVariant = Color(0xFFC0C3C8),
    surfaceContainerLowest = ink, surfaceContainerLow = panel, surfaceContainer = panel,
    surfaceContainerHigh = Color(0xFF27292D), surfaceContainerHighest = Color(0xFF303338),
    outline = Color(0xFF81858C), outlineVariant = Color(0xFF4B5058)
)

private val lightVideoColors = lightColorScheme(
    primary = defaultAccent, onPrimary = ink,
    primaryContainer = Color(0xFFD7F5F2), onPrimaryContainer = ink,
    secondary = defaultAccent, onSecondary = ink,
    secondaryContainer = Color(0xFFE0F3F1), onSecondaryContainer = ink,
    tertiary = Color(0xFF855400), onTertiary = Color.White,
    background = Color.White, onBackground = ink,
    surface = Color.White, onSurface = ink,
    surfaceVariant = Color(0xFFF1F2F4), onSurfaceVariant = Color(0xFF4B5058),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F8F9),
    surfaceContainer = Color(0xFFF2F3F5), surfaceContainerHigh = Color(0xFFEDEEF0),
    surfaceContainerHighest = Color(0xFFE6E8EB),
    outline = Color(0xFF6B727B), outlineVariant = Color(0xFFD2D6DC)
)

@Composable
internal fun VideoTheme(
    darkTheme: Boolean = true,
    accentRgb: Int = DEFAULT_ACCENT_RGB,
    content: @Composable () -> Unit
) {
    val scheme = remember(darkTheme, accentRgb) {
        val accent = Color(0xFF000000.toInt() or (accentRgb and 0xFFFFFF))
        val onAccent = if (accent.luminance() > 0.179f) Color.Black else Color.White
        val base = if (darkTheme) videoColors else lightVideoColors
        base.copy(
            primary = accent, onPrimary = onAccent,
            secondary = accent, onSecondary = onAccent,
            primaryContainer = lerp(accent, base.surface, if (darkTheme) .73f else .80f),
            secondaryContainer = lerp(accent, base.surface, if (darkTheme) .82f else .87f)
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(30.dp)
        ),
        content = content
    )
}

@Composable
internal fun BrandMark() {
    Image(painterResource(R.drawable.orbital_play), contentDescription = null, modifier = Modifier.size(36.dp))
}

@Composable
internal fun NavGlyph(
    kind: String, description: String?, iconSize: Dp = 24.dp, lineWeight: Float = .085f,
    onVideo: Boolean = false
) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(iconSize).then(if (description == null) Modifier
        else Modifier.semantics { contentDescription = description })) {
        val s = size.width
        val stroke = s * lineWeight
        fun drawGlyph(color: Color, stroke: Float) {
            if (kind == "search") {
                drawCircle(color, radius = s * .28f, center = Offset(s * .42f, s * .42f), style = Stroke(stroke))
                drawLine(color, Offset(s * .63f, s * .63f), Offset(s * .86f, s * .86f),
                    strokeWidth = stroke, cap = StrokeCap.Round)
            } else if (kind == "up" || kind == "clear" || kind == "home-refresh") {
                fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
                    drawLine(color, Offset(s * x1, s * y1), Offset(s * x2, s * y2), stroke, StrokeCap.Round)
                }
                when (kind) {
                    "up" -> {
                        line(.50f, .81f, .50f, .19f)
                        line(.50f, .19f, .23f, .46f)
                        line(.50f, .19f, .77f, .46f)
                    }
                    "clear" -> {
                        line(.25f, .25f, .75f, .75f)
                        line(.75f, .25f, .25f, .75f)
                    }
                    else -> {
                        drawArc(color, 4f, 311f, false, Offset(s * .17f, s * .17f),
                            Size(s * .66f, s * .66f), style = Stroke(stroke, cap = StrokeCap.Round))
                        line(.83f, .10f, .83f, .39f)
                        line(.83f, .39f, .55f, .39f)
                    }
                }
            } else if (kind == "refresh") {
                drawArc(color, 25f, 285f, false, Offset(s * .18f, s * .18f), Size(s * .64f, s * .64f), style = Stroke(stroke))
                val arrow = Path().apply {
                    moveTo(s * .82f, s * .10f); lineTo(s * .82f, s * .42f); lineTo(s * .51f, s * .42f); close()
                }
                drawPath(arrow, color)
            } else if (kind == "home") {
                val p = Path().apply {
                    moveTo(s * .12f, s * .46f); lineTo(s * .5f, s * .13f)
                    lineTo(s * .88f, s * .46f); lineTo(s * .88f, s * .87f)
                    lineTo(s * .61f, s * .87f); lineTo(s * .61f, s * .60f)
                    lineTo(s * .39f, s * .60f); lineTo(s * .39f, s * .87f)
                    lineTo(s * .12f, s * .87f); close()
                }
                drawPath(p, color, style = Stroke(stroke))
            } else if (kind == "settings") {
                drawCircle(color, radius = s * .31f, style = Stroke(stroke))
                drawCircle(color, radius = s * .105f, style = Stroke(stroke))
                for (i in 0 until 8) {
                    val a = i * kotlin.math.PI / 4
                    val x = kotlin.math.cos(a).toFloat(); val y = kotlin.math.sin(a).toFloat()
                    drawLine(color, Offset(s * (.5f + x * .32f), s * (.5f + y * .32f)),
                        Offset(s * (.5f + x * .44f), s * (.5f + y * .44f)), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            } else if (kind == "back" || kind == "forward") {
                val forward = kind == "forward"
                val tip = Offset(s * (if (forward) .81f else .19f), s * .50f)
                val shaft = Offset(s * (if (forward) .15f else .85f), s * .50f)
                val armX = s * (if (forward) .53f else .47f)
                drawLine(color, tip, shaft, strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color, tip, Offset(armX, s * .22f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color, tip, Offset(armX, s * .78f), strokeWidth = stroke, cap = StrokeCap.Round)
            } else if (kind == "fullscreen") {
                for (x in listOf(.16f, .84f)) for (y in listOf(.16f, .84f)) {
                    val dx = if (x < .5f) .23f else -.23f
                    val dy = if (y < .5f) .23f else -.23f
                    drawLine(color, Offset(s*x, s*y), Offset(s*(x+dx), s*y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(color, Offset(s*x, s*y), Offset(s*x, s*(y+dy)), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            } else if (kind == "pip") {
                drawRect(color, Offset(s*.12f,s*.19f), Size(s*.76f,s*.62f), style = Stroke(stroke))
                drawRect(color, Offset(s*.51f,s*.48f), Size(s*.30f,s*.24f))
            } else if (kind == "library") {
                for (i in 0..2) drawLine(color, Offset(s*.15f,s*(.25f+i*.22f)), Offset(s*.85f,s*(.25f+i*.22f)),
                    strokeWidth = stroke, cap = StrokeCap.Round)
            } else if (kind == "more") {
                for (i in 0..2) drawCircle(color, radius = s*.062f, center = Offset(s*.5f,s*(.25f+i*.25f)))
            } else {
                val p = Path().apply {
                    moveTo(s * .10f, s * .24f); lineTo(s * .41f, s * .24f)
                    lineTo(s * .51f, s * .35f); lineTo(s * .90f, s * .35f)
                    lineTo(s * .90f, s * .82f); lineTo(s * .10f, s * .82f); close()
                }
                drawPath(p, color, style = Stroke(stroke))
            }
        }
        if (onVideo) {
            translate(top = .8.dp.toPx()) {
                drawGlyph(Color.Black.copy(alpha = .25f), stroke + 2.4.dp.toPx())
                drawGlyph(Color.Black.copy(alpha = .56f), stroke + 1.dp.toPx())
            }
        }
        drawGlyph(color, stroke)
    }
}

package com.jancoo2013.videoplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal const val DEFAULT_ACCENT_RGB = 0x46D9CF
internal val BrandCoral = Color(0xFFFF806C)
internal val BrandAmber = Color(0xFFFFBD76)
private val ink = Color(0xFF101418)
private val panel = Color(0xFF1C242B)
private val text = Color(0xFFF1F4F5)
private val turquoise = Color(0xFF46D9CF)

private val videoColors = darkColorScheme(
    primary = turquoise, onPrimary = ink,
    primaryContainer = Color(0xFF184744), onPrimaryContainer = text,
    secondary = turquoise, onSecondary = ink,
    secondaryContainer = Color(0xFF233C40), onSecondaryContainer = text,
    tertiary = BrandAmber, onTertiary = ink,
    background = ink, onBackground = text, surface = panel, onSurface = text,
    surfaceVariant = panel, onSurfaceVariant = Color(0xFFBAC6CC),
    surfaceContainerLowest = ink, surfaceContainerLow = panel, surfaceContainer = panel,
    surfaceContainerHigh = Color(0xFF263139), surfaceContainerHighest = Color(0xFF303D45),
    outline = Color(0xFF798990), outlineVariant = Color(0xFF405058)
)

private val lightVideoColors = lightColorScheme(
    primary = turquoise, onPrimary = ink,
    primaryContainer = Color(0xFFD7F5F2), onPrimaryContainer = ink,
    secondary = turquoise, onSecondary = ink,
    secondaryContainer = Color(0xFFE0F3F1), onSecondaryContainer = ink,
    tertiary = Color(0xFF855400), onTertiary = Color.White,
    background = Color(0xFFF8FAFB), onBackground = ink,
    surface = Color.White, onSurface = ink,
    surfaceVariant = Color(0xFFEAF0F2), onSurfaceVariant = Color(0xFF405058),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF2F5F7),
    surfaceContainer = Color(0xFFEDF2F4), surfaceContainerHigh = Color(0xFFE5EBEE),
    surfaceContainerHighest = Color(0xFFDCE5E9),
    outline = Color(0xFF6B7D85), outlineVariant = Color(0xFFC4D0D5)
)

@Composable
internal fun VideoTheme(
    darkTheme: Boolean = true,
    accentRgb: Int = DEFAULT_ACCENT_RGB,
    content: @Composable () -> Unit
) {
    val accent = Color(0xFF000000.toInt() or (accentRgb and 0xFFFFFF))
    val onAccent = if (accent.luminance() > 0.179f) ink else Color.White
    val scheme = if (darkTheme && accentRgb == DEFAULT_ACCENT_RGB) videoColors
    else if (darkTheme) videoColors.copy(
        primary = accent, onPrimary = onAccent,
        secondary = accent, onSecondary = onAccent,
        primaryContainer = lerp(accent, panel, .73f),
        secondaryContainer = lerp(accent, panel, .82f)
    ) else lightVideoColors.copy(
        primary = accent, onPrimary = onAccent,
        secondary = accent, onSecondary = onAccent,
        primaryContainer = lerp(accent, Color.White, .80f),
        secondaryContainer = lerp(accent, Color.White, .87f)
    )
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
internal fun NavGlyph(kind: String, description: String?) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp).then(if (description == null) Modifier
        else Modifier.semantics { contentDescription = description })) {
        val s = size.width
        val stroke = s * .085f
        if (kind == "search") {
            drawCircle(color, radius = s * .28f, center = Offset(s * .42f, s * .42f), style = Stroke(stroke))
            drawLine(color, Offset(s * .63f, s * .63f), Offset(s * .86f, s * .86f),
                strokeWidth = stroke, cap = StrokeCap.Round)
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
        } else if (kind == "back") {
            drawLine(color, Offset(s * .19f, s * .50f), Offset(s * .85f, s * .50f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(color, Offset(s * .19f, s * .50f), Offset(s * .47f, s * .22f), strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(color, Offset(s * .19f, s * .50f), Offset(s * .47f, s * .78f), strokeWidth = stroke, cap = StrokeCap.Round)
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
}

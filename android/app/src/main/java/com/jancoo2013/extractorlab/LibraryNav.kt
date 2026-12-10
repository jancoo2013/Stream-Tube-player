// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

internal val Destination.bottomTab: Destination
    get() = if (this in Destination.libraryEntries) Destination.LIBRARY else this

@Composable
internal fun LibraryNav(current: Destination, navigate: (Destination) -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 5.dp, top = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        val selected = current.bottomTab
        Row(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().homeControlSurface(21.dp)
                .padding(horizontal = 4.dp, vertical = 2.dp).height(IntrinsicSize.Min).selectableGroup()
        ) {
            NavTab(Destination.HOME, selected, navigate, Modifier.weight(1f))
            NavTab(Destination.LIBRARY, selected, navigate, Modifier.weight(1f))
            NavTab(Destination.SETTINGS, selected, navigate, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavTab(
    destination: Destination,
    current: Destination,
    navigate: (Destination) -> Unit,
    modifier: Modifier
) {
    val selected = destination == current
    val colors = MaterialTheme.colorScheme
    val panel = if (colors.background.luminance() < .5f) Color(0xFF303337) else Color(0xFFF6F8FA)
    val accent = homeAccent(colors, panel)
    val emphasis = if (selected) accent else colors.onSurfaceVariant
    Column(
        modifier.fillMaxHeight().heightIn(min = 54.dp)
            .selectable(
                selected = selected, interactionSource = null, indication = ripple(color = accent),
                role = Role.Tab, onClick = { navigate(destination) }
            ).padding(horizontal = 3.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        val glow = if (selected) Modifier.drawWithCache {
            val light = Brush.radialGradient(
                listOf(colors.primary.copy(alpha = .34f), colors.primary.copy(alpha = .12f), Color.Transparent),
                center = Offset(size.width / 2, size.height / 2), radius = size.width * .45f
            )
            onDrawBehind { drawOval(light) }
        } else Modifier
        Box(Modifier.size(width = 52.dp, height = 31.dp).then(glow), contentAlignment = Alignment.Center) {
            BottomNavGlyph(destination, if (selected) colors.primary else Color(0xFF8B99AA), selected)
        }
        Text(destination.label, color = emphasis, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

private const val HOUSE = "M2.9,11.1 10.7,3.9 Q12,2.7 13.3,3.9 L21.1,11.1 Q22.1,12 21.2,12.9 Q20.8,13.3 20.1,13.1 V19.3 Q20.1,20.6 18.8,20.6 H15 V16.6 Q15,14.8 13.2,14.8 H10.8 Q9,14.8 9,16.6 V20.6 H5.2 Q3.9,20.6 3.9,19.3 V13.1 Q3.2,13.3 2.8,12.9 Q1.9,12 2.9,11.1 Z"
private const val LIBRARY_FRONT = "M8.2,8.1 H19 Q21.4,8.1 21.4,10.5 V17.8 Q21.4,20.2 19,20.2 H8.2 Q5.8,20.2 5.8,17.8 V10.5 Q5.8,8.1 8.2,8.1 Z"
private const val LIBRARY_BACK = "M5.1,4 H16.7 Q18.8,4 19.1,6.3 H8 Q4.1,6.3 4.1,10.4 V16.7 Q2.6,16.4 2.6,14.4 V6.6 Q2.6,4 5.1,4 Z"
private const val GEAR = "M8.8,4.9 Q9.0,4.8 9.2,4.7 L9.8,4.5 Q10.0,4.4 10.0,3.9 L10.2,2.4 Q10.2,1.9 10.9,1.9 L13.1,1.9 Q13.8,1.9 13.8,2.4 L14.0,3.9 Q14.0,4.4 14.2,4.5 L14.8,4.7 Q15.0,4.8 15.2,4.9 L15.7,5.1 Q15.9,5.2 16.3,4.9 L17.5,3.9 Q17.9,3.6 18.4,4.1 L19.9,5.6 Q20.4,6.1 20.1,6.5 L19.1,7.7 Q18.8,8.1 18.9,8.3" +
    " L19.1,8.8 Q19.2,9.0 19.3,9.2 L19.5,9.8 Q19.6,10.0 20.1,10.0 L21.6,10.2 Q22.1,10.2 22.1,10.9 L22.1,13.1 Q22.1,13.8 21.6,13.8 L20.1,14.0 Q19.6,14.0 19.5,14.2 L19.3,14.8 Q19.2,15.0 19.1,15.2 L18.9,15.7 Q18.8,15.9 19.1,16.3 L20.1,17.5 Q20.4,17.9 19.9,18.4 L18.4,19.9 Q17.9,20.4 17.5,20.1 L16.3,19.1 Q15.9,18.8 15.7,18.9" +
    " L15.2,19.1 Q15.0,19.2 14.8,19.3 L14.2,19.5 Q14.0,19.6 14.0,20.1 L13.8,21.6 Q13.8,22.1 13.1,22.1 L10.9,22.1 Q10.2,22.1 10.2,21.6 L10.0,20.1 Q10.0,19.6 9.8,19.5 L9.2,19.3 Q9.0,19.2 8.8,19.1 L8.3,18.9 Q8.1,18.8 7.7,19.1 L6.5,20.1 Q6.1,20.4 5.6,19.9 L4.1,18.4 Q3.6,17.9 3.9,17.5 L4.9,16.3 Q5.2,15.9 5.1,15.7" +
    " L4.9,15.2 Q4.8,15.0 4.7,14.8 L4.5,14.2 Q4.4,14.0 3.9,14.0 L2.4,13.8 Q1.9,13.8 1.9,13.1 L1.9,10.9 Q1.9,10.2 2.4,10.2 L3.9,10.0 Q4.4,10.0 4.5,9.8 L4.7,9.2 Q4.8,9.0 4.9,8.8 L5.1,8.3 Q5.2,8.1 4.9,7.7 L3.9,6.5 Q3.6,6.1 4.1,5.6 L5.6,4.1 Q6.1,3.6 6.5,3.9 L7.7,4.9 Q8.1,5.2 8.3,5.1 Z" +
    " M12,8.2 A3.8,3.8 0 1,0 12,15.8 A3.8,3.8 0 1,0 12,8.2 Z"

/** Gradients and a small offset give the scaled paths a beveled face. */
@Composable
private fun BottomNavGlyph(destination: Destination, metal: Color, selected: Boolean) {
    val bright = lerp(metal, Color.White, .64f)
    val mid = lerp(metal, Color.White, .17f)
    val shade = lerp(metal, Color.Black, .34f)
    val deep = lerp(metal, Color.Black, .65f)
    Spacer(Modifier.size(31.dp).drawWithCache {
        val path = PathParser().parsePathString(when (destination) {
            Destination.HOME -> HOUSE
            Destination.LIBRARY -> LIBRARY_FRONT
            else -> GEAR
        }).toPath().apply { fillType = PathFillType.EvenOdd }
        val inset = when (destination) {
            Destination.HOME -> "M9,20.6 V16.6 Q9,14.8 10.8,14.8 H13.2 Q15,14.8 15,16.6 V20.6 Z"
            Destination.LIBRARY -> "M11.3,11.3 Q11.3,10.7 11.9,11 L16.5,13.7 Q17.1,14.1 16.5,14.5 L11.9,17.3 Q11.3,17.6 11.3,17 Z"
            else -> null
        }?.let { PathParser().parsePathString(it).toPath() }
        val back = if (destination == Destination.LIBRARY) PathParser().parsePathString(LIBRARY_BACK).toPath() else null
        val face = Brush.verticalGradient(0f to bright, .38f to mid, .64f to metal, 1f to shade,
            startY = 2f, endY = 22f)
        val bevel = Brush.verticalGradient(0f to Color.White.copy(alpha = .82f),
            .56f to bright.copy(alpha = .55f), 1f to shade, startY = 2f, endY = 22f)
        val recess = Brush.verticalGradient(listOf(deep, shade, metal), startY = 11f, endY = 22f)
        val rim = Stroke(width = .54f, join = StrokeJoin.Round)
        val scale = size.width / 24f
        onDrawBehind {
            scale(scale, scale, pivot = Offset.Zero) {
                if (back != null) {
                    translate(left = .45f, top = .9f) { drawPath(back, deep) }
                    drawPath(back, shade)
                    drawPath(back, bevel, style = rim)
                }
                translate(left = .5f, top = 1.0f) { drawPath(path, deep) }
                drawPath(path, face)
                drawPath(path, bevel, style = rim)
                when (destination) {
                    Destination.HOME -> inset?.let { drawPath(it, recess) }
                    Destination.LIBRARY -> inset?.let {
                        translate(left = .24f, top = .36f) { drawPath(it, deep) }
                        drawPath(it, if (selected) Color.White else bright)
                    }
                    Destination.SETTINGS -> {
                        val hub = Offset(12f, 12f)
                        drawCircle(brush = recess, radius = 4.3f, center = hub, style = Stroke(1.15f))
                        drawCircle(brush = bevel, radius = 3.55f, center = hub, style = Stroke(.55f))
                    }
                    else -> Unit
                }
            }
        }
    })
}

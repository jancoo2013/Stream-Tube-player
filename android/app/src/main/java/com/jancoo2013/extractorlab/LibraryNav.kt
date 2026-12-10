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
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 8.dp, top = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        val selected = current.bottomTab
        Row(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().homeControlSurface(26.dp)
                .padding(5.dp).height(IntrinsicSize.Min).selectableGroup()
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
    val accent = homeAccent(colors, if (colors.background.luminance() < .5f) Color(0xFF383F49) else Color(0xFFE8EDF4))
    val emphasis = if (selected) accent else colors.onSurfaceVariant
    Column(
        modifier.fillMaxHeight().heightIn(min = 70.dp)
            .selectable(
                selected = selected, interactionSource = null, indication = ripple(color = accent),
                role = Role.Tab, onClick = { navigate(destination) }
            ).padding(horizontal = 3.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        val well = if (selected) Modifier.homeControlSurface(20.dp, highlighted = true) else Modifier
        Box(Modifier.size(width = 68.dp, height = 44.dp).then(well), contentAlignment = Alignment.Center) {
            BottomNavGlyph(destination, if (selected) colors.primary else Color(0xFF8B99AC), selected)
        }
        Text(destination.label, color = emphasis, style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

private const val HOUSE = "M2.7,10.4 10.6,3.4 Q12,2.2 13.4,3.4 L21.3,10.4 Q22,11 22,12 V20 Q22,21 21,21 H15.5 V16.4 Q15.5,14.3 13.4,14.3 H10.6 Q8.5,14.3 8.5,16.4 V21 H3 Q2,21 2,20 V12 Q2,11 2.7,10.4 Z"
private const val LIBRARY_FRONT = "M8,8 H20 Q22,8 22,10 V19 Q22,21 20,21 H8 Q6,21 6,19 V10 Q6,8 8,8 Z M12,11 V18 L17,14.5 Z"
private const val LIBRARY_BACK = "M5,3 H17 Q19,3 19,5 V6 H8 Q4,6 4,10 V17 Q2,17 2,15 V6 Q2,3 5,3 Z"
private const val GEAR = "M10,2 H14 L14.6,5.1 16.1,5.8 18.9,4.1 21.7,6.9 20,9.8 20.6,11.2 23,12 V15 L19.9,15.8 19.1,17.2 20.4,19.6 17.7,22 15.1,20.6 13.8,21 13.3,23 H10.7 L10.1,21 8.9,20.6 6.3,22 3.6,19.6 4.9,17.2 4.1,15.8 1,15 V12 L3.4,11.2 4,9.8 2.3,6.9 5.1,4.1 7.9,5.8 9.4,5.1 Z M12,9 A4,4 0 1,0 12,17 A4,4 0 1,0 12,9 Z"

/**
 * Original density-independent sculpted assets. All geometry is in a 24-unit
 * view box; front faces, extruded backs and recessed inserts are drawn separately.
 */
@Composable
private fun BottomNavGlyph(destination: Destination, color: Color, selected: Boolean) {
    val metal = if (selected) color else Color(0xFF8B99AC)
    val bright = lerp(metal, Color.White, .73f)
    val mid = lerp(metal, Color.White, .22f)
    val shade = lerp(metal, Color.Black, .48f)
    val deep = lerp(metal, Color.Black, .76f)
    Spacer(Modifier.size(40.dp).drawWithCache {
        val path = PathParser().parsePathString(when (destination) {
            Destination.HOME -> HOUSE
            Destination.LIBRARY -> LIBRARY_FRONT
            else -> GEAR
        }).toPath().apply { fillType = PathFillType.EvenOdd }
        val back = PathParser().parsePathString(LIBRARY_BACK).toPath()
        val triangle = PathParser().parsePathString("M12,11 L17,14.5 L12,18 Z").toPath()
        val door = PathParser().parsePathString("M8.5,21 V16.4 Q8.5,14.3 10.6,14.3 H13.4 Q15.5,14.3 15.5,16.4 V21 Z").toPath()
        val face = Brush.verticalGradient(0f to bright, .24f to mid, .50f to metal, 1f to shade,
            startY = 2f, endY = 23f)
        val bevel = Brush.verticalGradient(0f to Color.White.copy(alpha = .95f),
            .50f to bright.copy(alpha = .75f), 1f to deep, startY = 2f, endY = 23f)
        val recess = Brush.verticalGradient(listOf(deep, shade, metal), startY = 10f, endY = 22f)
        val contact = Brush.radialGradient(listOf(
            (if (selected) metal else Color.Black).copy(alpha = .66f), Color.Transparent),
            center = Offset(12f, 22f), radius = 11f)
        val rim = Stroke(width = .85f, join = StrokeJoin.Round)
        val scale = size.width / 24f
        onDrawBehind {
            scale(scale, scale, pivot = Offset.Zero) {
                drawOval(contact, topLeft = Offset(1f, 20f), size = androidx.compose.ui.geometry.Size(22f, 4f))
                if (destination == Destination.LIBRARY) {
                    translate(left = .5f, top = 1.2f) { drawPath(back, deep) }
                    drawPath(back, face)
                    drawPath(back, bevel, style = rim)
                }
                translate(left = .65f, top = 1.1f) { drawPath(path, deep) }
                translate(left = .3f, top = .55f) { drawPath(path, shade) }
                drawPath(path, face)
                drawPath(path, bevel, style = rim)
                when (destination) {
                    Destination.HOME -> {
                        drawPath(door, recess)
                        drawPath(door, deep.copy(alpha = .8f), style = Stroke(.45f))
                    }
                    Destination.LIBRARY -> {
                        drawPath(triangle, deep)
                        translate(left = -.2f, top = -.3f) { drawPath(triangle, bright) }
                    }
                    Destination.SETTINGS -> {
                        drawCircle(deep, radius = 4.25f, center = Offset(12f, 13f))
                        drawCircle(brush = bevel, radius = 3.6f, center = Offset(12f, 13f), style = Stroke(1.1f))
                        drawCircle(if (selected) metal else shade, radius = 2.35f, center = Offset(12f, 13f))
                        drawCircle(bright.copy(alpha = .65f), radius = 2.35f, center = Offset(12f, 13f), style = Stroke(.45f))
                    }
                    else -> Unit
                }
            }
        }
    })
}

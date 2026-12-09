// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 6.dp, top = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        val selected = current.bottomTab
        Row(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().homeControlSurface(20.dp)
                .padding(4.dp).height(IntrinsicSize.Min).selectableGroup()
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
    val accent = homeAccent(colors)
    val emphasis = if (selected) accent else colors.onSurfaceVariant
    Column(
        modifier.fillMaxHeight().heightIn(min = 58.dp).clip(RoundedCornerShape(14.dp))
            .selectable(
                selected = selected, interactionSource = null, indication = ripple(color = accent),
                role = Role.Tab, onClick = { navigate(destination) }
            ).padding(horizontal = 3.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        val well = if (selected) Modifier.homeControlSurface(10.dp, highlighted = true) else Modifier
        Box(Modifier.size(width = 52.dp, height = 32.dp).then(well), contentAlignment = Alignment.Center) {
            BottomNavGlyph(destination, emphasis)
        }
        Text(destination.label, color = emphasis, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

private const val HOUSE = "M2.7,10.4 10.6,3.4 Q12,2.2 13.4,3.4 L21.3,10.4 Q22,11 22,12 V20 Q22,21 21,21 H15.5 V16.4 Q15.5,14.3 13.4,14.3 H10.6 Q8.5,14.3 8.5,16.4 V21 H3 Q2,21 2,20 V12 Q2,11 2.7,10.4 Z"
private const val LIBRARY_FRONT = "M8,8 H20 Q22,8 22,10 V19 Q22,21 20,21 H8 Q6,21 6,19 V10 Q6,8 8,8 Z M12,11 V18 L17,14.5 Z"
private const val LIBRARY_BACK = "M5,3 H17 Q19,3 19,5 V6 H8 Q4,6 4,10 V17 Q2,17 2,15 V6 Q2,3 5,3 Z"
private const val GEAR = "M10,2 H14 L14.6,5.1 16.1,5.8 18.9,4.1 21.7,6.9 20,9.8 20.6,11.2 23,12 V15 L19.9,15.8 19.1,17.2 20.4,19.6 17.7,22 15.1,20.6 13.8,21 13.3,23 H10.7 L10.1,21 8.9,20.6 6.3,22 3.6,19.6 4.9,17.2 4.1,15.8 1,15 V12 L3.4,11.2 4,9.8 2.3,6.9 5.1,4.1 7.9,5.8 9.4,5.1 Z M12,9 A4,4 0 1,0 12,17 A4,4 0 1,0 12,9 Z"

@Composable
private fun BottomNavGlyph(destination: Destination, color: Color) {
    val shadow = lerp(color, Color.Black, .48f)
    val highlight = lerp(color, Color.White, .32f)
    Spacer(Modifier.size(23.dp).drawWithCache {
        val path = PathParser().parsePathString(when (destination) {
            Destination.HOME -> HOUSE
            Destination.LIBRARY -> LIBRARY_FRONT
            else -> GEAR
        }).toPath().apply { fillType = PathFillType.EvenOdd }
        val back = if (destination == Destination.LIBRARY) {
            PathParser().parsePathString(LIBRARY_BACK).toPath()
        } else null
        val finish = Brush.verticalGradient(
            listOf(highlight, color, lerp(color, shadow, .55f)), startY = 2f, endY = 23f
        )
        val rim = Stroke(width = .65f, join = StrokeJoin.Round)
        val scale = size.width / 24f
        onDrawBehind {
            scale(scale, scale, pivot = Offset.Zero) {
                if (back != null) {
                    drawPath(back, shadow)
                    drawPath(back, highlight.copy(alpha = .54f), style = rim)
                }
                translate(top = 1f) { drawPath(path, shadow) }
                drawPath(path, finish)
                drawPath(path, highlight.copy(alpha = .78f), style = rim)
            }
        }
    })
}

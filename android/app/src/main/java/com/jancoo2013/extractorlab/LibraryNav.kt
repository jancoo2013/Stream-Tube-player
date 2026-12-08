// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.R

internal val Destination.bottomTab: Destination
    get() = if (this in Destination.libraryEntries) Destination.LIBRARY else this

@Composable
internal fun LibraryNav(current: Destination, navigate: (Destination) -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        val selected = current.bottomTab
        Row(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().studioPanel(radius = 20.dp, elevation = 8.dp)
                .padding(4.dp).height(IntrinsicSize.Min).selectableGroup()
        ) {
            NavTab(Destination.HOME, R.drawable.ic_nav_home, selected, navigate, Modifier.weight(1f))
            NavTab(Destination.LIBRARY, R.drawable.ic_nav_library, selected, navigate, Modifier.weight(1f))
            NavTab(Destination.SETTINGS, R.drawable.ic_nav_settings, selected, navigate, Modifier.weight(1f))
        }
    }
}

@Composable
private fun NavTab(
    destination: Destination,
    @DrawableRes icon: Int,
    current: Destination,
    navigate: (Destination) -> Unit,
    modifier: Modifier
) {
    val selected = destination == current
    val colors = MaterialTheme.colorScheme
    val emphasis = if (selected) colors.onSurface else colors.onSurfaceVariant
    Column(
        modifier.fillMaxHeight().heightIn(min = 64.dp).clip(RoundedCornerShape(15.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = { navigate(destination) })
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        val shape = RoundedCornerShape(10.dp)
        val well = if (selected) {
            Modifier.shadow(3.dp, shape).clip(shape).background(Brush.verticalGradient(listOf(
                lerp(colors.surfaceContainerHighest, colors.primary, .28f),
                lerp(colors.surfaceContainerHigh, colors.primary, .18f)
            ))).border(1.dp, homeAccent(colors).copy(alpha = .56f), shape)
        } else Modifier
        Box(Modifier.size(width = 50.dp, height = 32.dp).then(well), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp), tint = emphasis)
        }
        Text(destination.label, color = emphasis, style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

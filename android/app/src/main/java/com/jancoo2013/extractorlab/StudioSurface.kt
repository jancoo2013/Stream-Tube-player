// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared graphite dimensional chrome for all Stream Tube pages.
 * The selected accent is never hard-coded: MaterialTheme provides it.
 * A visible rim separates dark panels even when shadow contrast is weak.
 */
@Composable
internal fun Modifier.studioPanel(
    radius: Dp = 20.dp,
    elevation: Dp = 9.dp
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val shape = RoundedCornerShape(radius)
    val top = if (dark) colors.surfaceContainerHighest else colors.surfaceContainerLowest
    val bottom = if (dark) colors.surfaceContainer else colors.surfaceContainerHigh
    val rim = if (dark) colors.outlineVariant.copy(alpha = .86f) else colors.outlineVariant
    return this
        .shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)))
        .border(BorderStroke(1.dp, rim), shape)
}

/** Consistent elevated panel used for settings, subscriptions and onboarding. */
@Composable
internal fun StudioSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth().studioPanel().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface)
        content()
    }
}

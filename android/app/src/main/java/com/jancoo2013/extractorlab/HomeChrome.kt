// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.BrandMark
import com.jancoo2013.videoplayer.NavGlyph
import com.jancoo2013.videoplayer.R

internal fun homeAccent(colors: ColorScheme, surface: Color = colors.surfaceContainerLow): Color {
    val background = surface.luminance()
    val anchor = if (background < .179f) Color.White else Color.Black
    var shade = colors.primary
    repeat(16) {
        val light = shade.luminance()
        if ((maxOf(light, background) + .05f) / (minOf(light, background) + .05f) >= 4.5f) {
            return shade
        }
        shade = lerp(shade, anchor, .16f)
    }
    return anchor
}

internal fun Modifier.homeBackdrop(colors: ColorScheme): Modifier = background(colors.background)

// The text must clear the contrast target over both stops of the tinted surface.
private fun highlightedControlAccent(colors: ColorScheme): Color {
    val dark = colors.background.luminance() < .5f
    val tint = homeAccent(colors)
    val surface = if (dark) lerp(colors.surfaceContainerHighest, tint, .10f)
        else lerp(colors.surfaceContainerLow, tint, .06f)
    return homeAccent(colors, surface)
}

@Composable
internal fun Modifier.homeControlSurface(
    radius: Dp,
    highlighted: Boolean = false,
    enabled: Boolean = true
): Modifier {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(radius)
    val dark = colors.background.luminance() < .5f
    val neutralTop = if (dark) colors.surfaceContainerHighest else colors.surface
    val neutralBottom = colors.surfaceContainerLow
    val accent = homeAccent(colors)
    val top = if (highlighted && enabled) lerp(neutralTop, accent, .10f) else neutralTop
    val bottom = if (highlighted && enabled) lerp(neutralBottom, accent, .06f) else neutralBottom
    val edge = if (highlighted && enabled) accent.copy(alpha = .55f) else colors.outlineVariant
    val depth = if (highlighted) accent.copy(alpha = .55f) else Color.Black
    val elevation = if (!enabled) 0.dp else if (highlighted) 4.dp else 2.dp
    return shadow(elevation, shape, clip = false, ambientColor = depth, spotColor = depth)
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, bottom)))
        .border(1.dp, edge, shape)
}

@Composable
internal fun HomeSearchBar(
    showBrand: Boolean,
    draft: String,
    error: String?,
    onEdit: (String) -> Unit,
    onSubmit: () -> Unit,
    overflow: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = homeAccent(colors)
    var searchOpen by rememberSaveable { mutableStateOf(draft.isNotEmpty()) }
    var requestSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val showField = !showBrand || searchOpen || draft.isNotEmpty() || error != null
    LaunchedEffect(showField, requestSearchFocus) {
        if (showField && requestSearchFocus) {
            searchFocus.requestFocus()
            keyboard?.show()
            requestSearchFocus = false
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showBrand) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BrandMark()
                Text(
                    stringResource(R.string.app_name),
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                HomeIconControl("search", stringResource(R.string.search_submit), highlighted = showField) {
                    searchOpen = true
                    requestSearchFocus = true
                }
                overflow()
            }
        }
        if (!showField) return@Column
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft, onValueChange = onEdit,
                modifier = Modifier.weight(1f).focusRequester(searchFocus), singleLine = true, shape = RoundedCornerShape(12.dp),
                isError = error != null,
                label = { Text("Поиск видео и каналов") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerLow,
                    unfocusedContainerColor = colors.surfaceContainerLow,
                    errorContainerColor = colors.surfaceContainerLow,
                    focusedLabelColor = accent,
                    focusedBorderColor = accent,
                    cursorColor = accent
                )
            )
            HomeIconControl("search", stringResource(R.string.search_submit),
                enabled = draft.isNotBlank(), highlighted = true, onClick = onSubmit)
        }
        if (error != null) {
            Text(error, color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun HomeIconControl(
    glyph: String,
    description: String,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = homeAccent(colors)
    val content = if (highlighted) highlightedControlAccent(colors) else colors.onSurfaceVariant
    Box(
        Modifier.size(48.dp).homeControlSurface(12.dp, highlighted, enabled)
            .clickable(
                interactionSource = null, indication = ripple(color = accent),
                enabled = enabled, role = Role.Button, onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides content.copy(alpha = if (enabled) 1f else .38f)) {
            NavGlyph(glyph, description)
        }
    }
}

@Composable
internal fun HomeActionButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
    icon: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = homeAccent(colors)
    val content = if (emphasized) highlightedControlAccent(colors) else colors.onSurface
    Row(
        modifier.heightIn(min = 48.dp).homeControlSurface(13.dp, emphasized, enabled)
            .clickable(
                interactionSource = null, indication = ripple(color = accent),
                enabled = enabled, role = Role.Button, onClick = onClick
            ).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides content.copy(alpha = if (enabled) 1f else .38f)) {
            icon()
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun HomePreferenceIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
}

@Composable
internal fun HomeRefreshButton(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    HomeActionButton("Обновить", enabled, onClick, modifier = modifier, emphasized = true) { NavGlyph("refresh", null) }
}

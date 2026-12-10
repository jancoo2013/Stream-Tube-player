// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@Composable
internal fun Modifier.homeControlSurface(
    radius: Dp,
    highlighted: Boolean = false,
    enabled: Boolean = true
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val top = if (dark) Color(0xFF303337) else Color.White
    val bottom = if (dark) Color(0xFF222427) else Color(0xFFF6F8FA)
    return ambientDepthSurface(radius, top, bottom, colors.primary, dark,
        illuminated = highlighted, spread = if (highlighted) 6.dp else 4.dp, enabled = enabled)
}

@Composable
internal fun HomeSearchBar(
    expanded: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    draft: String,
    error: String?,
    onEdit: (String) -> Unit,
    onSubmit: () -> Unit,
    overflow: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = homeAccent(colors)
    var requestSearchFocus by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded, requestSearchFocus) {
        if (expanded && requestSearchFocus) {
            searchFocus.requestFocus()
            keyboard?.show()
            requestSearchFocus = false
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = if (expanded) 6.dp else 10.dp)) {
        if (!expanded) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(R.drawable.home_play_mark), contentDescription = null,
                    modifier = Modifier.size(32.dp))
                Text(
                    stringResource(R.string.app_name),
                    Modifier.weight(1f).padding(start = 6.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                HomeIconControl("search", stringResource(R.string.search_submit)) {
                    requestSearchFocus = true
                    onOpen()
                }
                overflow()
            }
            return@Column
        }
        val interaction = remember { MutableInteractionSource() }
        val inputStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 19.sp)
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerLow,
            unfocusedContainerColor = colors.surfaceContainerLow,
            errorContainerColor = colors.surfaceContainerLow,
            focusedBorderColor = accent
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            HomeIconControl("back", stringResource(R.string.home_close_search), onClick = onDismiss)
            BasicTextField(
                value = draft, onValueChange = onEdit,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(searchFocus)
                    .semantics { if (error != null) error(error) },
                singleLine = true,
                textStyle = inputStyle.copy(color = colors.onSurface),
                interactionSource = interaction,
                cursorBrush = SolidColor(if (error == null) accent else colors.error),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                decorationBox = { innerTextField ->
                    OutlinedTextFieldDefaults.DecorationBox(
                        value = draft,
                        innerTextField = innerTextField,
                        enabled = true,
                        singleLine = true,
                        visualTransformation = VisualTransformation.None,
                        interactionSource = interaction,
                        isError = error != null,
                        placeholder = { Text(stringResource(R.string.home_search_placeholder), style = inputStyle) },
                        trailingIcon = if (draft.isNotEmpty()) {
                            { HomeIconControl("clear", stringResource(R.string.home_clear_query)) { onEdit("") } }
                        } else null,
                        colors = fieldColors,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        container = {
                            OutlinedTextFieldDefaults.Container(
                                enabled = true,
                                isError = error != null,
                                interactionSource = interaction,
                                colors = fieldColors,
                                shape = RoundedCornerShape(16.dp)
                            )
                        }
                    )
                }
            )
            HomeIconControl("search", stringResource(R.string.search_submit),
                enabled = draft.isNotBlank(), onClick = onSubmit)
            overflow()
        }
        if (error != null) {
            Text(error, modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun HomeIconControl(
    glyph: String,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        NavGlyph(glyph, description, iconSize = 21.dp, lineWeight = .068f)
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
    val content = if (emphasized) accent else colors.onSurface
    Box(
        modifier.heightIn(min = 48.dp).clickable(
            interactionSource = null, indication = ripple(color = accent),
            enabled = enabled, role = Role.Button, onClick = onClick
        ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp).heightIn(min = 36.dp)
                .homeControlSurface(18.dp, emphasized, enabled).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompositionLocalProvider(LocalContentColor provides content.copy(alpha = if (enabled) 1f else .38f)) {
                icon()
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun HomeScrollTopButton(modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(48.dp).clickable(
            interactionSource = null, indication = ripple(bounded = false, color = homeAccent(colors)),
            role = Role.Button, onClick = onClick
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(42.dp).homeControlSurface(21.dp, highlighted = true), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides homeAccent(colors)) {
                NavGlyph("up", stringResource(R.string.home_scroll_to_top), iconSize = 21.dp, lineWeight = .08f)
            }
        }
    }
}

@Composable
internal fun HomePreferenceIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
}

internal fun homeRefreshError(requests: Int, failures: Int): String? = when {
    failures == 0 -> null
    failures == requests -> "Не удалось получить новые видео. Показаны сохранённые рекомендации."
    else -> "Часть источников недоступна. Можно повторить обновление."
}

@Composable
internal fun HomeRefreshButton(enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    HomeActionButton("Обновить", enabled, onClick, modifier = modifier, emphasized = true) { NavGlyph("home-refresh", null, iconSize = 18.dp, lineWeight = .09f) }
}

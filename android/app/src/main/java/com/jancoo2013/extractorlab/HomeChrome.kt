// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.BrandMark
import com.jancoo2013.videoplayer.NavGlyph
import com.jancoo2013.videoplayer.R

internal fun homeAccent(colors: ColorScheme): Color = lerp(colors.onSurface, colors.primary, .32f)

internal fun Modifier.homeBackdrop(colors: ColorScheme): Modifier = background(
    Brush.verticalGradient(
        0f to lerp(colors.surfaceContainerHighest, colors.primary, .12f),
        .36f to colors.surfaceContainerLow,
        .75f to colors.background
    )
)

@Composable
internal fun HomeSearchBar(
    showBrand: Boolean,
    draft: String,
    error: String?,
    onEdit: (String) -> Unit,
    onSubmit: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val accent = homeAccent(colors)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .studioPanel(radius = 16.dp, elevation = 4.dp).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (showBrand) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                BrandMark()
                Text(
                    stringResource(R.string.app_name),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft, onValueChange = onEdit,
                modifier = Modifier.weight(1f), singleLine = true, shape = RoundedCornerShape(12.dp),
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
            val shape = RoundedCornerShape(14.dp)
            val enabled = draft.isNotBlank()
            FilledTonalIconButton(
                onClick = onSubmit, enabled = enabled, shape = shape,
                modifier = Modifier.size(48.dp).shadow(if (enabled) 4.dp else 0.dp, shape),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = lerp(colors.surfaceContainerHighest, colors.primary, .26f),
                    contentColor = colors.onSurface
                )
            ) {
                NavGlyph("search", stringResource(R.string.search_submit))
            }
        }
        if (error != null) {
            Text(error, color = colors.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomePreferences(library: Library, policy: LearningPolicy?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 280.dp * LocalDensity.current.fontScale
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (stacked) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ManualInterestsButton(library, policy, Modifier.weight(1.25f), featured = true)
            LanguagePreferencesButton(library, policy, Modifier.weight(1f), featured = true)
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
    val shape = RoundedCornerShape(12.dp)
    val fill = if (emphasized) lerp(colors.surfaceContainerHighest, colors.primary, .22f)
        else colors.surfaceContainerHigh
    Button(
        onClick = onClick, enabled = enabled, shape = shape,
        modifier = modifier.heightIn(min = 48.dp)
            .shadow(if (!enabled) 0.dp else if (emphasized) 5.dp else 2.dp, shape)
            .border(1.dp, colors.outlineVariant, shape),
        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = colors.onSurface),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        icon()
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun HomePreferenceIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
}

@Composable
internal fun HomeRefreshButton(enabled: Boolean, onClick: () -> Unit) {
    HomeActionButton("Обновить", enabled, onClick) { NavGlyph("refresh", null) }
}

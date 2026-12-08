package com.jancoo2013.videoplayer

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView

@Composable
internal fun VideoplayerScreen(
    player: Player,
    input: String,
    activeSource: PlaybackSource?,
    state: PlaybackState,
    playbackError: String?,
    inputError: Int?,
    accessNotice: Boolean,
    nativeStatus: Int,
    onSearch: () -> Unit,
    onLab: () -> Unit,
    onInput: (String) -> Unit,
    onOpenUrl: () -> Unit,
    onOpenFile: () -> Unit,
    onRetry: () -> Unit
) {
    VideoTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)
            ) {
                if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(
                            modifier = Modifier.weight(1.3f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            VideoPanel(player, activeSource, state, playbackError, onRetry)
                        }
                        Column(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Header(nativeStatus, onSearch, onLab)
                            SourcePanel(input, inputError, accessNotice, onInput, onOpenUrl, onOpenFile)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Header(nativeStatus, onSearch, onLab)
                        VideoPanel(player, activeSource, state, playbackError, onRetry)
                        SourcePanel(input, inputError, accessNotice, onInput, onOpenUrl, onOpenFile)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(nativeStatus: Int, onSearch: () -> Unit, onLab: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        BrandMark()
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
    }
    Text(
        stringResource(R.string.prototype),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(stringResource(nativeStatus), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = onSearch) { Text(stringResource(R.string.search_title)) }
    OutlinedButton(onClick = onLab) { Text(stringResource(R.string.lab_title)) }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPanel(
    player: Player,
    source: PlaybackSource?,
    state: PlaybackState,
    error: String?,
    onRetry: () -> Unit
) {
    AndroidView(
        factory = { context ->
            PlayerView(context).apply {
                setBackgroundColor(AndroidColor.BLACK)
                useController = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                this.player = player
            }
        },
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
        onRelease = { it.player = null },
        update = { if (it.player !== player) it.player = player }
    )
    val status = when (state) {
        PlaybackState.EMPTY -> stringResource(R.string.state_empty)
        PlaybackState.LOADING -> stringResource(R.string.state_loading)
        PlaybackState.PLAYING -> stringResource(R.string.state_playing)
        PlaybackState.PAUSED -> stringResource(R.string.state_paused)
        PlaybackState.ENDED -> stringResource(R.string.state_ended)
        PlaybackState.ERROR -> stringResource(R.string.state_error, error ?: "UNKNOWN")
    }
    Text(
        text = status,
        style = MaterialTheme.typography.bodyLarge,
        color = if (state == PlaybackState.ERROR) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
    )
    if (source != null) {
        Text(
            stringResource(if (source.kind == SourceKind.NETWORK) R.string.source_network else R.string.source_file),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    if (state == PlaybackState.ERROR && source != null) {
        OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
private fun SourcePanel(
    input: String,
    inputError: Int?,
    accessNotice: Boolean,
    onInput: (String) -> Unit,
    onOpenUrl: () -> Unit,
    onOpenFile: () -> Unit
) {
    val focus = LocalFocusManager.current
    val open = { focus.clearFocus(); onOpenUrl() }
    OutlinedTextField(
        value = input,
        onValueChange = onInput,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.direct_url)) },
        singleLine = true,
        isError = inputError != null,
        supportingText = {
            if (inputError != null) Text(stringResource(inputError))
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { open() })
    )
    Button(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.open_url))
    }
    OutlinedButton(onClick = { focus.clearFocus(); onOpenFile() }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.open_file))
    }
    if (accessNotice) {
        Text(stringResource(R.string.temporary_access), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        stringResource(R.string.source_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

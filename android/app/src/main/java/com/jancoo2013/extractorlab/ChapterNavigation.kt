// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import com.jancoo2013.videoplayer.NavGlyph
import kotlinx.coroutines.delay
import java.util.Locale

/** A chapter belongs to a single media ID, never to the playback queue. */
internal data class ChapterPlayback(val positionMs: Long = 0L, val durationMs: Long = 0L,
    val canSeek: Boolean = false)

@Composable
internal fun rememberChapterPlayback(player: Player?, videoId: String,
    chapters: List<VideoChapters.Chapter>): ChapterPlayback {
    var state by remember(player, videoId, chapters) { mutableStateOf(ChapterPlayback()) }
    LaunchedEffect(player, videoId, chapters) {
        if (player == null || chapters.isEmpty()) return@LaunchedEffect
        while (true) {
            val matches = player.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) &&
                player.currentMediaItem?.mediaId == videoId
            state = if (matches) ChapterPlayback(player.contentPosition.coerceAtLeast(0),
                player.contentDuration.coerceAtLeast(0),
                player.contentDuration > 0 && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            else ChapterPlayback()
            delay(if (player.isPlaying) 250 else 500)
        }
    }
    return state
}

internal fun seekChapter(player: Player?, videoId: String, startMs: Long): Boolean {
    if (player == null || !player.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM) ||
        player.currentMediaItem?.mediaId != videoId ||
        !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) ||
        startMs < 0 || startMs >= player.contentDuration) return false
    player.seekTo(startMs)
    return true
}

internal fun chapterTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600,
        seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

@Composable
internal fun ChapterNavigation(chapters: List<VideoChapters.Chapter>, state: ChapterPlayback,
    onSeek: (Long) -> Unit, onList: () -> Unit, modifier: Modifier = Modifier) {
    if (chapters.isEmpty()) return
    val previous = VideoChapters.adjacent(chapters, state.positionMs, false)
    val next = VideoChapters.adjacent(chapters, state.positionMs, true)
    val colors = MaterialTheme.colorScheme
    val actionColors = ButtonDefaults.textButtonColors(contentColor = homeAccent(colors, colors.background))
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { onSeek(previous) }, enabled = state.canSeek && previous >= 0,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            colors = actionColors, contentPadding = PaddingValues(4.dp)) {
            NavGlyph("back", "Предыдущая глава", iconSize = 20.dp)
        }
        TextButton(onClick = onList, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            .semantics { onClick(label = "Выбрать главу", action = null) },
            colors = actionColors, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            ChapterActionLabel("Оглавление")
        }
        TextButton(onClick = { onSeek(next) }, enabled = state.canSeek && next >= 0 && next < state.durationMs,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            colors = actionColors, contentPadding = PaddingValues(4.dp)) {
            NavGlyph("forward", "Следующая глава", iconSize = 20.dp)
        }
    }
}

@Composable
private fun ChapterActionLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
}

@Composable
internal fun ChapterDialog(chapters: List<VideoChapters.Chapter>, state: ChapterPlayback,
    onSeek: (Long) -> Unit, onClose: () -> Unit) {
    val index = VideoChapters.currentIndex(chapters, state.positionMs)
    AlertDialog(onDismissRequest = onClose, title = { Text("Главы видео") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val previous = VideoChapters.adjacent(chapters, state.positionMs, false)
                    val next = VideoChapters.adjacent(chapters, state.positionMs, true)
                    TextButton(onClick = { onSeek(previous) }, enabled = state.canSeek && previous >= 0) { Text("Предыдущая") }
                    TextButton(onClick = { onSeek(next) }, enabled = state.canSeek && next >= 0 && next < state.durationMs) { Text("Следующая") }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    itemsIndexed(chapters, key = { _, chapter -> chapter.startMs() }) { i, chapter ->
                        val selected = i == index
                        Surface(color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = selected, enabled = state.canSeek &&
                                    chapter.startMs() < state.durationMs, role = Role.Button,
                                    onClick = { onSeek(chapter.startMs()); onClose() })
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(chapterTime(chapter.startMs()), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text(chapter.title(), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onClose) { Text("Закрыть") } })
}

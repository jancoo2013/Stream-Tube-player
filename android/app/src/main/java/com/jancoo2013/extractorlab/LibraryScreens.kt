// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Snapshot counts for the four existing local collections; never loads every video. */
internal fun LibraryDb.libraryCounts(): Map<Destination, Int> = mapOf(
    Destination.HISTORY to rows("SELECT count(*) FROM history") { it.getInt(0) }.single(),
    Destination.FAVORITES to rows("SELECT count(*) FROM collections WHERE kind=?", Shelf.FAVORITES.key) { it.getInt(0) }.single(),
    Destination.LATER to rows("SELECT count(*) FROM collections WHERE kind=?", Shelf.LATER.key) { it.getInt(0) }.single(),
    Destination.SUBSCRIPTIONS to rows("SELECT count(*) FROM subscriptions") { it.getInt(0) }.single()
)

@Composable
internal fun LibraryOverview(library: Library, navigate: (Destination) -> Unit) {
    val revision by library.revision.collectAsState()
    val counts by produceState<Map<Destination, Int>?>(null, revision) {
        value = library.read { libraryCounts() }
    }
    val descriptions = mapOf(
        Destination.HISTORY to "Просмотренные видео",
        Destination.FAVORITES to "Видео, которые ты сохранил",
        Destination.LATER to "Отложенные для просмотра",
        Destination.SUBSCRIPTIONS to "Каналы, на которые ты подписался"
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("Библиотека", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(4.dp))
            Text("Все твои списки находятся здесь.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(Destination.libraryEntries, key = { it.name }) { destination ->
            Surface(onClick = { navigate(destination) },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(destination.label, style = MaterialTheme.typography.titleMedium)
                        Text(descriptions.getValue(destination),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(counts?.get(destination)?.toString() ?: "…",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
internal fun HistoryClear(library: Library) {
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    TextButton(onClick = { confirm = true }) { Text("Очистить историю") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Очистить историю?") },
        text = { Text("Будут удалены просмотры и сохранённые позиции всех видео. Изученные интересы сохранятся.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            scope.launch { library.change { clearHistory() } }
        }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
}

@Composable
internal fun ShelfPage(library: Library, page: Destination, open: (LabProvider.Hit, List<LabProvider.Hit>) -> Unit) {
    val shelf = requireNotNull(page.shelf)
    val revision by library.revision.collectAsState()
    val videos by produceState<List<LabProvider.Hit>?>(null, shelf, revision) { value = library.read { this.shelf(shelf) } }
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item { Text(page.label, style = MaterialTheme.typography.titleLarge) }
        if (shelf == Shelf.HISTORY && !videos.isNullOrEmpty()) item { HistoryClear(library) }
        if (videos == null) item { LinearProgressIndicator() }
        else if (videos.isNullOrEmpty()) item { Text("Пока нет видео", Modifier.padding(vertical = 16.dp)) }
        items(videos.orEmpty(), key = { it.id() }) { hit ->
            VideoCard(hit, true) { open(hit, videos.orEmpty()) }
            TextButton(onClick = { scope.launch { library.change { remove(shelf, hit.id()) } } }) { Text("Удалить") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaveControls(library: Library, hit: LabProvider.Hit, additional: @Composable () -> Unit) {
    val revision by library.revision.collectAsState()
    val marks by produceState<Set<String>>(emptySet(), hit.id(), revision) { value = library.read { marked(hit.id()) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        listOf(Destination.FAVORITES, Destination.LATER).forEach { page ->
            val shelf = requireNotNull(page.shelf)
            FilterChip(selected = shelf.key in marks, onClick = {
                library.toggleShelf(shelf, hit)
            }, label = { Text(page.label, style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)) })
        }
        additional()
    }
}

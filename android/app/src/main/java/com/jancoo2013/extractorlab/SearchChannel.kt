package com.jancoo2013.extractorlab

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.NavGlyph
import kotlinx.coroutines.*
import java.text.NumberFormat

internal class SearchChannel(private val scope: CoroutineScope,
    private val lookup: suspend (String) -> LabProvider.ChannelMatch? = { query ->
        extract { LabProvider.searchChannel(query) }.orElse(null)
    }) {
    var match by mutableStateOf<LabProvider.ChannelMatch?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var query = ""

    fun clear() {
        job?.cancel()
        job = null
        query = ""
        match = null
        loading = false
        failed = false
    }

    fun search(term: String) {
        if (term == query && loading) return
        job?.cancel()
        if (term != query) match = null
        query = term
        loading = true
        failed = false
        job = scope.launch {
            try {
                val result = lookup(term)
                ensureActive()
                match = result
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (isActive) failed = true }
            finally { if (isActive) loading = false }
        }
    }
}

@Composable
internal fun RefreshButton(enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(enabled = enabled, onClick = onClick,
        modifier = Modifier.shadow(6.dp, RoundedCornerShape(16.dp))) {
        NavGlyph("refresh", null)
        Spacer(Modifier.width(6.dp))
        Text("Обновить")
    }
}

@Composable
internal fun SearchChannelCard(channel: LabProvider.ChannelMatch, open: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).studioPanel()) {
        Row(Modifier.fillMaxWidth().clickable { open(channel.id()) }.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                ChannelInitial(channel.name())
                ChannelImage(channel.avatar(), Modifier.fillMaxSize().clip(CircleShape))
            }
            Column {
                Text(channel.name(), style = MaterialTheme.typography.titleMedium)
                val count = channel.subscribers()
                Text(if (count < 0) "Канал" else "Канал · Подписчики: " + NumberFormat.getIntegerInstance().format(count),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

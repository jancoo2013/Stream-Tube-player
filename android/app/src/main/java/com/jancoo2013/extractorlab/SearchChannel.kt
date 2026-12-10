package com.jancoo2013.extractorlab

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
internal fun SearchChannelCard(channel: LabProvider.ChannelMatch, open: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 11.dp).studioPanel()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open(channel.id()) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                ChannelInitial(channel.name())
                ChannelImage(channel.avatar(), Modifier.fillMaxSize().clip(CircleShape))
            }
            Column {
                Text(channel.name(), style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 19.sp))
                val count = channel.subscribers()
                Text(if (count < 0) "Канал" else "Канал · Подписчики: " + NumberFormat.getIntegerInstance().format(count),
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 15.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

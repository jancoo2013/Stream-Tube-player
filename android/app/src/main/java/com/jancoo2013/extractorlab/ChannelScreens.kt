// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.jancoo2013.videoplayer.R
import kotlinx.coroutines.*
import org.schabi.newpipe.extractor.Page

@Composable
internal fun ChannelImage(url: String?, modifier: Modifier) {
    if (url == null) return
    val bitmap by produceState<android.graphics.Bitmap?>(null, url) { value = null; value = ThumbnailLoader.load(url) }
    bitmap?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Fit) }
}

internal class ChannelBrowser(
    scope: CoroutineScope,
    private val preferredLanguages: () -> List<String>,
    private val loadChannel: suspend (String, List<String>) -> LabProvider.Channel = { id, languages ->
        extract { LabProvider.channel(id, languages) }
    },
    private val loadUploads: suspend (LabProvider.Channel, Page?) -> LabProvider.SearchResult = { channel, cursor ->
        extract { LabProvider.uploads(channel, cursor) }
    }
) {
    val videos = VideoPages(scope)
    var id by mutableStateOf<String?>(null)
        private set
    var profile by mutableStateOf<LabProvider.Channel?>(null)
        private set
    fun close() { videos.clear(); id = null; profile = null }

    fun open(channelId: String) {
        close()
        id = channelId
        videos.first { cursor ->
            // A continuation uses the channel and locale of the last accepted first page.
            val channel = if (cursor == null) loadChannel(channelId, preferredLanguages())
                else checkNotNull(profile)
            currentCoroutineContext().ensureActive()
            if (profile == null) profile = channel
            val page = loadUploads(channel, cursor)
            currentCoroutineContext().ensureActive()
            if (page.errors() == 0 || (videos.items.isEmpty() && page.hits().isNotEmpty())) profile = channel
            if (cursor == null) page.withMissingTitlesFrom(videos.items) else page
        }
    }
}

@Composable
internal fun ChannelPage(browser: ChannelBrowser, library: Library, list: LazyListState,
    back: () -> Unit, open: (LabProvider.Hit, List<LabProvider.Hit>) -> Unit) {
    val profile = browser.profile
    val revision by library.revision.collectAsState()
    val scope = rememberCoroutineScope()
    val uploads = remember(browser.videos.items) { ChannelVideoOrder.newestFirst(browser.videos.items) }
    var aboutExpanded by remember(profile?.id()) { mutableStateOf(false) }
    LazyColumn(state = list, contentPadding = PaddingValues(12.dp)) {
        item(key = "channel-controls") {
            TextButton(onClick = back) { Text("Назад") }
            if (browser.videos.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (browser.videos.error != null) Text("Не удалось загрузить страницу канала.")
        }
        if (profile != null) {
            item(key = "channel-header") {
                Column(Modifier.fillMaxWidth().studioPanel().padding(12.dp)) {
                ChannelImage(profile.banner(), Modifier.fillMaxWidth().heightIn(max = 120.dp))
                Row {
                    ChannelImage(profile.avatar(), Modifier.size(56.dp))
                    Text(profile.name().orEmpty(), style = MaterialTheme.typography.titleLarge)
                }
                if (profile.subscribers() >= 0) Text("Подписчики: " + java.text.NumberFormat.getIntegerInstance().format(profile.subscribers()))
                val subscribed by produceState<Boolean?>(null, profile.id(), revision) { value = library.read { this.subscribed(profile.id()) } }
                TextButton(enabled = subscribed != null, onClick = {
                    scope.launch { library.change { if (this.subscribed(profile.id())) unsubscribe(profile.id()) else subscribe(profile) } }
                }) { Text(if (subscribed == true) "Отписаться" else "Подписаться") }
                }
            }
            if (uploads.isNotEmpty()) item(key = "channel-videos-heading") {
                Text("Видео", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 8.dp))
            }
            items(uploads, key = { it.id() }) { VideoCard(it, true) { open(it, uploads) } }
            if (!browser.videos.loading && browser.videos.error == null && uploads.isEmpty())
                item(key = "channel-empty") { Text("Нет доступных видео") }
            // After the currently loaded videos, but before the next-page footer:
            // channel details remain reachable even on channels with years of uploads.
            profile.description()?.takeIf(String::isNotBlank)?.let { description ->
                item(key = "channel-about") {
                    var aboutTruncated by remember(profile.id(), description) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp).studioPanel().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider()
                        Text("Описание канала", style = MaterialTheme.typography.titleMedium)
                        Text(description, style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (aboutExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!aboutExpanded) aboutTruncated = it.hasVisualOverflow })
                        if (aboutTruncated || aboutExpanded) {
                            TextButton(onClick = { aboutExpanded = !aboutExpanded }) {
                                Text(if (aboutExpanded) "Свернуть" else "Показать полностью")
                            }
                        }
                    }
                }
            }
        }
        pageFooter(browser.videos)
    }
}

@Composable
internal fun SubscriptionsPage(library: Library, openChannel: (String) -> Unit, openVideo: (LabProvider.Hit, List<LabProvider.Hit>) -> Unit) {
    val revision by library.revision.collectAsState()
    val channels by produceState<List<Subscription>?>(null, revision) { value = library.read { subscriptions() } }
    val uploads by produceState<List<LabProvider.Hit>>(emptyList(), revision) { value = library.read { feed() } }
    var refreshRequest by remember { mutableIntStateOf(0) }
    var handledRefresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var failures by remember { mutableIntStateOf(0) }
    var showChannels by remember { mutableStateOf(false) }
    val ids = channels?.map { it.id }
    val scope = rememberCoroutineScope()
    LaunchedEffect(ids, refreshRequest) {
        val request = refreshRequest
        if (ids.isNullOrEmpty()) {
            handledRefresh = request
            return@LaunchedEffect
        }
        loading = true
        try {
            failures = refreshFeed(library, force = request != handledRefresh)
            handledRefresh = request
        } finally {
            loading = false
        }
    }
    LazyColumn(contentPadding = PaddingValues(12.dp)) {
        item {
            Text("Подписки", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showChannels = !showChannels }) {
                    Text(if (showChannels) "К ленте" else "Мои каналы")
                }
                if (!ids.isNullOrEmpty()) {
                    HomeIconControl("refresh", stringResource(R.string.subscriptions_refresh),
                        enabled = !loading && refreshRequest == handledRefresh) {
                        if (!loading && refreshRequest == handledRefresh) refreshRequest++
                    }
                }
            }
            if (loading) LinearProgressIndicator()
            if (failures > 0) Text("Не удалось обновить каналов: " + failures + ". Сохранённые видео доступны.")
            if (ids != null && ids.isEmpty()) Text("Подпишись на канал, чтобы видеть его видео здесь.")
        }
        if (showChannels) items(channels.orEmpty(), key = { it.id }) { channel ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).studioPanel().padding(10.dp)) {
                ChannelImage(channel.avatar, Modifier.size(42.dp))
                TextButton(modifier = Modifier.weight(1f), onClick = { openChannel(channel.id) }) { Text(channel.name ?: channel.id) }
                TextButton(onClick = { scope.launch { library.change { unsubscribe(channel.id) } } }) { Text("Отписаться") }
            }
        } else items(uploads, key = { it.id() }) { hit -> VideoCard(hit, true, openChannel) { openVideo(hit, uploads) } }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jancoo2013.videoplayer.R
import java.util.Locale
import java.util.concurrent.Callable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex

/**
 * In-memory, bounded cache for the actual YouTube channel avatar URL.
 * A single suspended lookup serves repeated requests; failures have a short retry window.
 * Nothing from these lookups is written to the imported Takeout preference profile.
 */
internal class ChannelAvatarResolver(
    private val lookup: suspend (String) -> String?,
    private val now: () -> Long = System::currentTimeMillis
) {
    private data class CacheEntry(val url: String?, val fetched: Long)
    private val mutex = Mutex()
    private val cache = LinkedHashMap<String, CacheEntry>(48, .75f, true)

    suspend fun resolve(channelId: String?, knownUrl: String? = null): String? {
        // A subscribed channel may already have its verified original avatar saved.
        knownUrl?.takeIf(NetworkPolicy::thumbnailUrl)?.let { return it }
        val id = channelId?.takeIf(NetworkPolicy::validChannelId) ?: return null
        mutex.lock()
        try {
            val time = now()
            cache[id]?.let { entry ->
                val lifetime = if (entry.url != null) 24 * 60 * 60_000L else 10 * 60_000L
                if (time - entry.fetched in 0 until lifetime) return entry.url
            }
            val candidate = try { lookup(id) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            val safe = candidate?.takeIf(NetworkPolicy::thumbnailUrl)
            cache[id] = CacheEntry(safe, time)
            if (cache.size > 48) cache.remove(cache.keys.first())
            return safe
        } finally {
            mutex.unlock()
        }
    }
}

private suspend fun extractChannelAvatar(channelId: String): String? {
    val job = currentCoroutineContext().job
    return runInterruptible(Dispatchers.IO) {
        LabProvider.runDiscovery(Callable { LabProvider.channel(channelId).avatar() }) {
            !job.isActive
        }.value()
    }
}

private val watchAvatarResolver = ChannelAvatarResolver(::extractChannelAvatar)

internal fun watchChannelLabel(name: String?): String = name?.trim()?.takeIf(String::isNotEmpty) ?: "Канал"

@Composable
internal fun WatchChannelAvatar(library: Library, channelId: String?, channelName: String, ready: Boolean, size: androidx.compose.ui.unit.Dp = 46.dp) {
    var bitmap by remember(channelId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(channelId, ready) {
        // Retain a loaded avatar while discovery/playback is busy. Cancel pending
        // work when not ready; never clear the already displayed image on paging.
        if (!ready || bitmap != null) return@LaunchedEffect
        val id = channelId?.takeIf(NetworkPolicy::validChannelId)
        val stored = id?.let { key ->
            library.read {
                rows("SELECT avatar FROM subscriptions WHERE id=?", key) { it.getString(0) }
                    .firstOrNull()
            }
        }
        val url = watchAvatarResolver.resolve(id, stored)
        if (url != null) bitmap = ThumbnailLoader.load(url)
    }
    val shape = CircleShape
    Box(Modifier.size(size).clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .45f), shape),
        contentAlignment = Alignment.Center) {
        val image = remember(bitmap) { bitmap?.asImageBitmap() }
        if (image != null) Image(image, contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(channelName.trim().take(1).uppercase(Locale.ROOT).ifEmpty { "?" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun WatchMetadataHeader(
    library: Library,
    hit: LabProvider.Hit,
    publicationDate: String?,
    description: String?,
    avatarReady: Boolean,
    onChannel: (String) -> Unit
) {
    val id = hit.channelId()?.takeIf(NetworkPolicy::validChannelId)
    val channelName = watchChannelLabel(hit.channel())
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < 360.dp
        val typography = MaterialTheme.typography
        // Keep base sizes bounded by panel width. Android applies its own font scaling to sp.
        val titleStyle = typography.titleLarge.copy(
            fontSize = if (compact) 17.sp else 19.sp,
            lineHeight = if (compact) 21.sp else 23.sp,
            fontWeight = FontWeight.SemiBold
        )
        val descriptionStyle = typography.bodyMedium.copy(
            fontSize = if (compact) 13.sp else 14.sp,
            lineHeight = if (compact) 17.sp else 18.sp
        )
        val channelStyle = typography.titleMedium.copy(
            fontSize = if (compact) 14.sp else 15.sp,
            lineHeight = if (compact) 18.sp else 19.sp
        )
        val metadataStyle = typography.bodySmall.copy(
            fontSize = if (compact) 11.sp else 12.sp,
            lineHeight = if (compact) 14.sp else 15.sp
        )
        val colors = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ExpandableWatchText(hit.title().orEmpty(), titleStyle, colors.onSurface, collapsedLines = 2)
            val published = publicationDate ?: hit.date()
            val dateLabel = published?.let { stringResource(R.string.youtube_published, it) }
                ?: stringResource(R.string.youtube_date_unknown)
            val viewsLabel = if (hit.views() >= 0) stringResource(R.string.youtube_views,
                java.text.NumberFormat.getIntegerInstance().format(hit.views())) else null
            Text(listOfNotNull(viewsLabel, dateLabel).joinToString(" · "),
                style = metadataStyle, color = colors.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth().studioPanel(radius = 14.dp, elevation = 4.dp)
                    .heightIn(min = 48.dp)
                    .then(if (id != null) Modifier.clickable { onChannel(id) } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WatchChannelAvatar(library, id, channelName, avatarReady, size = 36.dp)
                Text(channelName, modifier = Modifier.weight(1f), style = channelStyle,
                    color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (id != null) Text("›", style = titleStyle, color = colors.primary)
            }
            if (!description.isNullOrBlank()) {
                ExpandableWatchText(description, descriptionStyle, colors.onSurfaceVariant, collapsedLines = 2)
            }
        }
    }
}

@Composable
private fun ExpandableWatchText(text: String, style: TextStyle, color: androidx.compose.ui.graphics.Color,
    collapsedLines: Int) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    val actionLabel = stringResource(if (expanded) R.string.youtube_collapse_text else R.string.youtube_expand_text)
    Text(
        text = text,
        modifier = if (clipped || expanded) Modifier.clickable(role = Role.Button, onClickLabel = actionLabel) {
            expanded = !expanded
        } else Modifier,
        style = style,
        color = color,
        maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow }
    )
}

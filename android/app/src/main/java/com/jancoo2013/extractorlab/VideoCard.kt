// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.graphics.Bitmap

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jancoo2013.videoplayer.R
import java.util.Locale

internal object VideoDuration {
    fun format(seconds: Long): String? {
        if (seconds <= 0) return null
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}

@Composable
internal fun ChannelInitial(channel: String) {
    Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        Text(channel.trim().take(1).uppercase(Locale.ROOT).ifEmpty { "?" },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun videoThumbnail(hit: LabProvider.Hit): Bitmap? {
    val thumbnail = hit.thumbnail()
    return key(hit.id(), thumbnail) {
        val bitmap by produceState<Bitmap?>(null) {
            value = ThumbnailLoader.loadVideo(hit.id(), thumbnail)
        }
        bitmap
    }
}

@Composable
internal fun VideoPreview(hit: LabProvider.Hit, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    VideoPreview(hit, videoThumbnail(hit), modifier, contentScale)
}

@Composable
private fun VideoPreview(hit: LabProvider.Hit, bitmap: Bitmap?, modifier: Modifier, contentScale: ContentScale) {
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (image != null) Image(image, contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = contentScale)
        else Text(stringResource(R.string.youtube_preview), color = MaterialTheme.colorScheme.onSurfaceVariant)
        VideoDuration.format(hit.duration())?.let {
            Text(it, color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .86f))
                    .padding(horizontal = 7.dp, vertical = 3.dp))
        }
    }
}

@Composable
internal fun VideoCard(hit: LabProvider.Hit, enabled: Boolean, onChannel: ((String) -> Unit)? = null, onClick: () -> Unit) {
    VideoCardLayout(hit, enabled, onChannel = onChannel, onClick = onClick)
}

@Composable
internal fun VideoCardLayout(hit: LabProvider.Hit, enabled: Boolean, onChannel: ((String) -> Unit)? = null,
    compact: Boolean = false, reason: String = "", actions: (@Composable () -> Unit)? = null,
    channelAvatar: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bitmap = videoThumbnail(hit)
    val ambient = key(bitmap) {
        val tint by produceState(Color.Unspecified) {
            if (bitmap != null) value = ThumbnailAmbient.colorFor(bitmap)
        }
        tint
    }
    Column(Modifier.fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 8.dp)
        .ambientVideoSurface(ambient, colors)
        .clickable(enabled = enabled, onClick = onClick)) {
        VideoPreview(hit, bitmap,
            Modifier.fillMaxWidth().padding(1.dp).aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(15.dp)),
            contentScale = ContentScale.Crop)
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = if (actions == null) 10.dp else 4.dp,
            top = 7.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.then(if (enabled && hit.channelId() != null && onChannel != null)
                Modifier.clickable { hit.channelId()?.let { onChannel?.invoke(it) } } else Modifier)) {
                if (channelAvatar != null) channelAvatar() else ChannelInitial(hit.channel().orEmpty())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
                Text(hit.title().orEmpty(), style = if (compact) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val views = if (hit.views() >= 0) stringResource(R.string.youtube_views,
                    java.text.NumberFormat.getIntegerInstance().format(hit.views())) else null
                val channelId = hit.channelId()
                val channelLink = if (enabled && channelId != null && onChannel != null)
                    Modifier.clickable { onChannel(channelId) } else Modifier
                val date = hit.date()?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.youtube_published, it) }
                Text(listOfNotNull(hit.channel()?.takeIf { it.isNotBlank() }, views, date).joinToString(" · "),
                    modifier = channelLink, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (compact && reason.isNotBlank()) Text(reason, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (actions != null) actions()
        }
    }
}

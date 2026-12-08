// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MediaSourceEventListener
import com.jancoo2013.extractorlab.PlaybackTrace.Event.*
import java.io.IOException

@OptIn(UnstableApi::class)
internal fun MediaSource.traceLoads(
    handler: Handler,
    trace: PlaybackTrace.Session?,
    source: Int,
    kind: StreamKind,
    indices: Map<Int, LabProvider.VideoIndex> = emptyMap()
) = apply {
    if (trace == null) return@apply
    addEventListener(handler, object : MediaSourceEventListener {
        override fun onLoadStarted(
            windowIndex: Int, mediaPeriodId: MediaSource.MediaPeriodId?, info: LoadEventInfo,
            data: MediaLoadData, retryCount: Int
        ) {
            if (!trace.recording()) return
            trace.addAt(info.elapsedRealtimeMs, LOAD_START, source.toLong(), info.loadTaskId, kind.ordinal.toLong(),
                data.dataType.toLong(), data.trackSelectionReason.toLong(), retryCount.toLong())
            if (data.dataType != C.DATA_TYPE_MEDIA_INITIALIZATION) return
            val height = data.trackFormat?.height ?: -1
            val range = dashRange(indices[height], info.dataSpec.position, info.dataSpec.length)
            trace.addAt(info.elapsedRealtimeMs, DASH_RANGE, source.toLong(), info.loadTaskId, range.toLong(), height.toLong())
        }

        override fun onLoadCompleted(
            windowIndex: Int, mediaPeriodId: MediaSource.MediaPeriodId?, info: LoadEventInfo, data: MediaLoadData
        ) {
            trace.addAt(info.elapsedRealtimeMs, LOAD_COMPLETE, source.toLong(), info.loadTaskId, info.bytesLoaded, info.loadDurationMs)
        }

        override fun onLoadCanceled(
            windowIndex: Int, mediaPeriodId: MediaSource.MediaPeriodId?, info: LoadEventInfo, data: MediaLoadData
        ) {
            trace.addAt(info.elapsedRealtimeMs, LOAD_CANCELLED, source.toLong(), info.loadTaskId)
        }

        override fun onLoadError(
            windowIndex: Int, mediaPeriodId: MediaSource.MediaPeriodId?, info: LoadEventInfo,
            data: MediaLoadData, error: IOException, wasCanceled: Boolean
        ) {
            if (trace.recording()) trace.addAt(info.elapsedRealtimeMs, LOAD_ERROR, source.toLong(), info.loadTaskId,
                if (MediaRequestTrace.timeout(error)) 1 else 0, if (wasCanceled) 1 else 0)
        }

        override fun onDownstreamFormatChanged(
            windowIndex: Int, mediaPeriodId: MediaSource.MediaPeriodId?, data: MediaLoadData
        ) {
            if (!trace.recording() || kind != StreamKind.VIDEO) return
            val format = data.trackFormat ?: return
            trace.add(VIDEO_TRACK_SELECTED, source.toLong(), format.height.toLong(),
                format.bitrate.toLong(), data.trackSelectionReason.toLong())
        }
    })
}

internal fun dashRange(index: LabProvider.VideoIndex?, position: Long, length: Long): Int {
    if (index == null || length <= 0) return 0
    val end = position + length - 1
    return when {
        position == index.initStart().toLong() && end == index.indexEnd().toLong() -> 3
        position == index.initStart().toLong() && end == index.initEnd().toLong() -> 1
        position == index.indexStart().toLong() && end == index.indexEnd().toLong() -> 2
        else -> 0
    }
}

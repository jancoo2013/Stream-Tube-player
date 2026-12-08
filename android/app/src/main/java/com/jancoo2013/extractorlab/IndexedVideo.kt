// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.manifest.*
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection

@androidx.annotation.OptIn(UnstableApi::class)
internal object IndexedVideo {
    // Keep a playable video cushion while allowing Media3 to replace the queued
    // low-resolution tail. The separate audio source and its buffer stay in place.
    fun trackSelectionFactory() = AdaptiveTrackSelection.Factory(6_000, 45_000, 8_000, Int.MAX_VALUE, Int.MAX_VALUE, 0.70f)

    fun manifest(selected: LabProvider.Candidate, choices: List<LabProvider.Candidate>): DashManifest? {
        val reference = selected.index() ?: return null
        if (selected.audio() == null) return null
        val candidates = choices.filter {
            val index = it.index()
            index != null && index.durationMs() == reference.durationMs() &&
                it.audio() == selected.audio() && it.audioKey() == selected.audioKey() &&
                NetworkPolicy.mediaUrl(it.video())
        }.distinctBy { it.index().height() }
        if (candidates.size < 2) return null
        val representations = candidates.map {
            val index = it.index()
            val format = Format.Builder().setId(index.height().toString())
                .setContainerMimeType(MimeTypes.VIDEO_MP4).setSampleMimeType(MimeTypes.VIDEO_H264)
                .setCodecs(index.codec()).setWidth(index.width()).setHeight(index.height())
                .setAverageBitrate(index.bitrate()).build()
            val init = RangedUri(null, index.initStart().toLong(), index.initEnd().toLong() - index.initStart() + 1)
            val segment = SegmentBase.SingleSegmentBase(init, 1L, 0L, index.indexStart().toLong(),
                index.indexEnd().toLong() - index.indexStart() + 1)
            Representation.newInstance(0L, format, listOf(BaseUrl(it.video())), segment)
        }
        val video = AdaptationSet(0, C.TRACK_TYPE_VIDEO, representations, emptyList(), emptyList(), emptyList())
        return DashManifest(C.TIME_UNSET, reference.durationMs(), 0L, false, C.TIME_UNSET, C.TIME_UNSET,
            C.TIME_UNSET, C.TIME_UNSET, null, null, null, null, listOf(Period(null, 0L, listOf(video))))
    }
}

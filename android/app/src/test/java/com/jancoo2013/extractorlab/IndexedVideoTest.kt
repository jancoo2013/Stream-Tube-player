// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IndexedVideoTest {
    private fun choice(height: Int, audio: String = "en", duration: Long = 60_000) =
        LabProvider.Candidate("${height}p", "https://r.googlevideo.com/v$height",
            "https://r.googlevideo.com/$audio", audio, audio, "", "",
            LabProvider.VideoIndex(1280, height, height * 1000, "avc1.4d401f", duration, 0, 99, 100, 279))

    @Test fun adaptiveGroupPreservesAudioIdentityTimelineAndByteRanges() {
        val selected = choice(720)
        val manifest = IndexedVideo.manifest(selected,
            listOf(selected, choice(360), choice(1080), choice(480, "fr"), choice(240, duration = 61_000)))!!
        val reps = manifest.getPeriod(0).adaptationSets.single().representations
        assertEquals(setOf(360, 720, 1080), reps.map { it.format.height }.toSet())
        assertEquals(60_000L, manifest.durationMs)
        for (rep in reps) {
            assertEquals(100L, rep.initializationUri!!.length)
            assertEquals(100L, rep.indexUri!!.start)
            assertEquals(180L, rep.indexUri!!.length)
        }
    }

    @Test fun singleOrUnindexedVideoKeepsProgressivePath() {
        val one = choice(360)
        assertNull(IndexedVideo.manifest(one, listOf(one, one)))
        val mux = LabProvider.Candidate("360p", one.video(), null)
        assertNull(IndexedVideo.manifest(mux, listOf(mux, one)))
    }

    @Test fun media3CanSkipRungsAndRetainsPlayableVideoOnUpgrade() {
        val low = Format.Builder().setWidth(426).setHeight(240).setAverageBitrate(240_000).build()
        val middle = Format.Builder().setWidth(1280).setHeight(720).setAverageBitrate(2_200_000).build()
        val high = Format.Builder().setWidth(1920).setHeight(1080).setAverageBitrate(4_200_000).build()
        val meter = InFlightBandwidthMeter(DefaultBandwidthMeter.Builder(org.robolectric.RuntimeEnvironment.getApplication())
            .setInitialBitrateEstimate(12_000_000L).build())
        val definitions = arrayOf(ExoTrackSelection.Definition(TrackGroup(low, middle, high), 0, 1, 2))
        val selection = IndexedVideo.trackSelectionFactory()
            .createTrackSelections(definitions, meter, MediaSource.MediaPeriodId("fixture"), Timeline.EMPTY).single()!!
        val iterators = Array(3) { MediaChunkIterator.EMPTY }
        meter.reset(AdaptiveQuality.COLD_START_BITS)
        selection.updateSelectedTrack(0, 0, C.TIME_UNSET, emptyList(), iterators)
        assertEquals(240, selection.selectedFormat.height)
        meter.finishStartup()
        selection.updateSelectedTrack(0, 4_000_000L, C.TIME_UNSET, emptyList(), iterators)
        assertEquals(240, selection.selectedFormat.height)
        selection.updateSelectedTrack(0, 8_000_000L, C.TIME_UNSET, emptyList(), iterators)
        assertEquals(1080, selection.selectedFormat.height)
        val queue = List(10) { index ->
            object : MediaChunk(ByteArrayDataSource(byteArrayOf(0)), DataSpec(Uri.parse("https://r.googlevideo.com/v")),
                low, C.SELECTION_REASON_ADAPTIVE, null, index * 2_000_000L, (index + 1) * 2_000_000L, index.toLong()) {
                override fun isLoadCompleted() = true
                override fun cancelLoad() = Unit
                override fun load() = Unit
            }
        }
        assertEquals(4, selection.evaluateQueueSize(0, queue))
        meter.limit(500_000L, android.os.SystemClock.elapsedRealtime())
        selection.updateSelectedTrack(0, 8_000_000L, C.TIME_UNSET, emptyList(), iterators)
        assertEquals(240, selection.selectedFormat.height)
    }

    @Test fun media3PreparesIndexedVideoAndOriginalAudioFromRangeReads() {
        // Robolectric has no installed AVC decoder. Register a test decoder so that
        // ExoPlayer selects video and requests the actual SIDX and media byte ranges.
        val profile = android.media.MediaCodecInfo.CodecProfileLevel().apply {
            this.profile = android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
            level = android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel4
        }
        val capabilities = org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
            .setMediaFormat(android.media.MediaFormat.createVideoFormat("video/avc", 640, 360))
            .setColorFormats(intArrayOf(android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible))
            .setProfileLevels(arrayOf(profile)).build()
        org.robolectric.shadows.ShadowMediaCodecList.addCodec(org.robolectric.shadows.MediaCodecInfoBuilder.newBuilder()
            .setName("OMX.google.h264.decoder").setIsEncoder(false).setCapabilities(capabilities).build())
        androidx.media3.exoplayer.mediacodec.MediaCodecUtil.clearDecoderInfoCache()
        val controller = Robolectric.buildService(YoutubePlaybackService::class.java).create()
        val service = controller.get()
        val library = Library.get(service)
        try {
            runBlocking { library.read { preferences() } }
            val audio = "https://r.googlevideo.com/audio"
            val payloads = mutableMapOf(audio to service.assets.open("stream-lab/audio.m4a").use { it.readBytes() })
            val variants = listOf(180, 360).map { height ->
                val width = height * 16 / 9
                val bytes = File("build/generated/play03-tests/${width}x${height}.mp4").readBytes()
                val boxes = ByteBuffer.wrap(bytes)
                var pos = 0
                while (boxes.getInt(pos + 4) != 0x73696478) pos += boxes.getInt(pos) // sidx
                val url = "https://r.googlevideo.com/v$height"
                payloads[url] = bytes
                LabProvider.Candidate("${height}p", url, audio, "en", "en", "", "",
                    LabProvider.VideoIndex(width, height, height * 1000, "avc1.64001f", 12_000,
                        0, pos - 1, pos, pos + boxes.getInt(pos) - 1))
            }
            val requests = CopyOnWriteArrayList<DataSpec>()
            service.sourceFactory = DataSource.Factory {
                val data = ByteArrayDataSource { uri: Uri -> payloads.getValue(uri.toString()) }
                object : DataSource by data {
                    override fun open(dataSpec: DataSpec): Long {
                        requests += dataSpec
                        return data.open(dataSpec)
                    }
                }
            }
            val hit = LabProvider.Hit("play03test1", "Fixture", "", null, 12, -1, null, null, null)
            service.setPlayerVisible(true)
            service.playSelection(YoutubePlaybackService.Active(hit, variants, variants.last(),
                null, emptyList(), "", "", audio), 2_000, autoplay = false)
            fun awaitRead(predicate: (DataSpec) -> Boolean) {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (requests.none(predicate) && service.player.playerError == null && System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
                    Thread.sleep(5)
                }
                assertNull(service.player.playerError)
                assertTrue("Reads: $requests", requests.any(predicate))
            }
            awaitRead { it.uri.toString() != audio && it.position > 0 && it.length > 0 }
            assertEquals(2_000L, service.player.currentPosition)
            shadowOf(Looper.getMainLooper()).idle()
            val group = service.player.currentTracks.groups.single { it.type == C.TRACK_TYPE_VIDEO }
            assertEquals(2, group.length)
            assertTrue(requests.any { it.uri.toString() == audio })
            val first = requests.first { it.uri.toString() != audio && it.position > 0 }.uri.toString()
            assertEquals("Cold startup should request the low representation first", variants.first().video(), first)
            val other = variants.first { it.video() != first }
            val track = (0 until group.length).single { group.getTrackFormat(it).height == other.index().height() }
            val audioOpens = requests.count { it.uri.toString() == audio }
            service.player.trackSelectionParameters = service.player.trackSelectionParameters.buildUpon()
                .setOverrideForType(androidx.media3.common.TrackSelectionOverride(group.mediaTrackGroup, track)).build()
            awaitRead { it.uri.toString() == other.video() && it.position > 0 && it.length > 0 }
            assertEquals(audioOpens, requests.count { it.uri.toString() == audio })
            assertEquals(2_000L, service.player.currentPosition)
        } finally {
            controller.destroy()
            androidx.media3.exoplayer.mediacodec.MediaCodecUtil.clearDecoderInfoCache()
            runBlocking { library.read { Unit } }
        }
    }
}

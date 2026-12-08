// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.ttml.TtmlParser
import java.io.ByteArrayOutputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

@androidx.annotation.OptIn(UnstableApi::class)
internal object CaptionLoader {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val MAX_CUES = 20000

    suspend fun load(url: String): List<CuesWithTiming> = runInterruptible(Dispatchers.IO) {
        require(NetworkPolicy.captionUrl(url))
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.useCaches = false
            if (connection.responseCode != 200 || connection.contentLength > MAX_BYTES)
                return@runInterruptible emptyList()
            val data = ByteArrayOutputStream()
            val deadline = System.nanoTime() + 15_000_000_000L
            connection.inputStream.use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    if (System.nanoTime() > deadline || Thread.currentThread().isInterrupted)
                        return@runInterruptible emptyList()
                    val n = input.read(buf)
                    if (n < 0) break
                    if (data.size() + n > MAX_BYTES) return@runInterruptible emptyList()
                    data.write(buf, 0, n)
                }
            }
            if (Thread.currentThread().isInterrupted) return@runInterruptible emptyList()
            parse(data.toByteArray())
        } finally { connection.disconnect() }
    }

    // Timed text from YouTube needs no embedded bitmap, DTD or deeply nested layout.
    private fun textOnlyDocument(bytes: ByteArray): Boolean {
        val xml = Xml.newPullParser()
        xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        xml.setInput(bytes.inputStream(), null)
        var elements = 0
        while (true) {
            when (xml.nextToken()) {
                XmlPullParser.END_DOCUMENT -> return true
                XmlPullParser.DOCDECL -> return false
                XmlPullParser.START_TAG -> {
                    elements++
                    if (elements > 50_000 || xml.depth > 48 || xml.name == "image" ||
                        (0 until xml.attributeCount).any { xml.getAttributeName(it) == "backgroundImage" })
                        return false
                }
            }
        }
    }

    fun parse(bytes: ByteArray): List<CuesWithTiming> {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return emptyList()
        try {
            if (!textOnlyDocument(bytes)) return emptyList()
        } catch (_: org.xmlpull.v1.XmlPullParserException) { return emptyList() }
        val result = ArrayList<CuesWithTiming>()
        TtmlParser().parse(bytes, SubtitleParser.OutputOptions.allCues()) { cues ->
            check(result.size < MAX_CUES)
            if (cues.startTimeUs != C.TIME_UNSET && cues.startTimeUs >= 0) result.add(cues)
        }
        return result.sortedBy { it.startTimeUs }
    }

    fun atPosition(cues: List<CuesWithTiming>, positionUs: Long): List<Cue> {
        // TTML parser emits replacement cue groups at each timeline boundary.
        val group = cues.lastOrNull { it.startTimeUs <= positionUs } ?: return emptyList()
        return if (group.endTimeUs == C.TIME_UNSET || positionUs < group.endTimeUs) group.cues
            else emptyList()
    }
}

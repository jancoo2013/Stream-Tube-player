// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.util.Locale

internal data class ExportCueGroup(val startUs: Long, val endUs: Long?, val lines: List<String>)
internal data class ExportedCaptions(val text: String, val srt: String) {
    // Leave ample room for Android's shared Binder transaction buffer.
    val canSendText: Boolean get() = text.toByteArray(Charsets.UTF_8).size <= 128 * 1024 &&
        text.length <= 64 * 1024
}

internal object CaptionExport {
    private const val MAX_CHARS = 4_000_000
    private data class Interval(val startMs: Long, val endMs: Long, val text: String)

    fun format(groups: List<ExportCueGroup>): ExportedCaptions {
        val sorted = groups.filter { it.startUs >= 0 }.sortedBy { it.startUs }
        val text = StringBuilder()
        val intervals = mutableListOf<Interval>()
        var previous = emptyList<String>()
        var previousEnd: Long? = null
        var timedChars = 0L
        sorted.forEachIndexed { index, group ->
            val next = sorted.getOrNull(index + 1)?.startUs
            val end = listOfNotNull(group.endUs, next).minOrNull()
            val lines = group.lines.flatMap { it.replace("\r\n", "\n").replace('\r', '\n').split('\n') }
                .map { line -> line.filter { it == '\t' || !it.isISOControl() }.trim() }
                .filter { it.isNotEmpty() }
            if (previousEnd == null || previousEnd != group.startUs) previous = emptyList()
            // TTML replacement groups may repeat a previous visible line while adding another.
            val overlap = (minOf(previous.size, lines.size) downTo 1).firstOrNull { count ->
                previous.takeLast(count) == lines.take(count)
            } ?: 0
            lines.drop(overlap).forEach { line ->
                check(text.length.toLong() + line.length + 1 <= MAX_CHARS)
                if (text.isNotEmpty()) text.append('\n')
                text.append(line)
            }
            previous = lines
            previousEnd = end
            if (lines.isEmpty() || end == null || end <= group.startUs) return@forEachIndexed
            val startMs = group.startUs / 1000
            val endMs = end / 1000
            if (endMs <= startMs) return@forEachIndexed
            val body = lines.joinToString("\n")
            val last = intervals.lastOrNull()
            if (last != null && last.endMs == startMs && last.text == body) {
                intervals[intervals.lastIndex] = last.copy(endMs = endMs)
            } else {
                timedChars += body.length.toLong() + 80
                check(timedChars <= MAX_CHARS)
                intervals.add(Interval(startMs, endMs, body))
            }
        }
        val srt = buildString {
            intervals.forEachIndexed { index, cue ->
                append(index + 1).append('\n')
                append(timestamp(cue.startMs)).append(" --> ").append(timestamp(cue.endMs)).append('\n')
                append(cue.text).append("\n\n")
            }
        }
        return ExportedCaptions(text.toString(), srt)
    }

    private fun timestamp(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

    fun filename(videoId: String, language: String, automatic: Boolean, extension: String): String {
        require(extension == "txt" || extension == "srt")
        fun safe(s: String) = s.take(64).replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "unknown" }
        return "youtube-" + safe(videoId) + "-" + safe(language) +
            (if (automatic) "-auto" else "") + "." + extension
    }
}

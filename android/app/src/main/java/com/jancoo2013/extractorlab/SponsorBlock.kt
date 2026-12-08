// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.json.JSONArray

internal object SponsorBlock {
    private const val DAY = 86_400_000L
    private const val MAX_BYTES = 2 * 1024 * 1024
    internal fun prefix(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        .take(2).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

    internal fun parse(array: JSONArray): List<Segment> = buildList {
        for (index in 0 until minOf(array.length(), 4096)) {
            val obj = array.optJSONObject(index) ?: continue
            val interval = obj.optJSONArray("segment") ?: continue
            val category = obj.optString("category")
            if (obj.optString("actionType", "skip") != "skip" || category !in Preferences.supportedCategories) continue
            val start = interval.optDouble(0)
            val end = interval.optDouble(1)
            if (!start.isFinite() || !end.isFinite() || start < 0 || end <= start || end > Long.MAX_VALUE / 1000.0) continue
            val part = Segment((start * 1000).toLong(), (end * 1000).toLong(), category)
            if (part.end > part.start) add(part)
        }
    }.distinct().sortedBy { it.start }

    internal fun forVideo(id: String, response: JSONArray): JSONArray {
        for (i in 0 until response.length()) {
            val match = response.optJSONObject(i) ?: continue
            if (match.optString("videoID") == id) return match.optJSONArray("segments") ?: JSONArray()
        }
        return JSONArray()
    }
    suspend fun segments(library: Library, id: String, now: Long = System.currentTimeMillis(),
        fetch: suspend (String) -> JSONArray = ::request): List<Segment> = withContext(Dispatchers.Default) {
        require(NetworkPolicy.validId(id))
        val saved = library.read { rows("SELECT fetched_ms,segments FROM segment_cache WHERE video_id=?", id) {
            it.getLong(0) to it.getString(1)
        }.firstOrNull() }
        val cached = saved?.let { runCatching { parse(JSONArray(it.second)) }.getOrNull() }
        val age = saved?.let { now - it.first }
        if (age != null && age in 0 until DAY && cached != null) return@withContext cached
        try {
            val segments = parse(fetch(id))
            val sanitized = JSONArray()
            for (s in segments) sanitized.put(org.json.JSONObject().put("category", s.category)
                .put("segment", JSONArray().put(s.start / 1000.0).put(s.end / 1000.0)))
            library.read { transaction {
                execute("DELETE FROM segment_cache WHERE fetched_ms < ?", now - 7 * DAY)
                execute("INSERT OR REPLACE INTO segment_cache VALUES(?,?,?)", id, now, sanitized.toString())
            } }
            segments
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (age != null && age in 0 until 7 * DAY) cached.orEmpty() else emptyList() }
    }

    private suspend fun request(id: String): JSONArray = runInterruptible(Dispatchers.IO) {
        val categories = URLEncoder.encode(JSONArray(Preferences.supportedCategories.keys.toList()).toString(), "UTF-8")
        val url = URL("https://sponsor.ajay.app/api/skipSegments/" + prefix(id) +
            "?actionTypes=%5B%22skip%22%5D&categories=" + categories)
        val con = url.openConnection() as HttpsURLConnection
        try {
            con.instanceFollowRedirects = false
            con.useCaches = false
            con.connectTimeout = 5000; con.readTimeout = 5000
            if (con.responseCode == 404) return@runInterruptible JSONArray()
            check(con.responseCode == 200 && con.contentLength <= MAX_BYTES)
            val bytes = java.io.ByteArrayOutputStream()
            con.inputStream.use { input ->
                val buffer = ByteArray(8192)
                val deadline = System.nanoTime() + 10_000_000_000L
                while (true) {
                    check(System.nanoTime() <= deadline && !Thread.currentThread().isInterrupted)
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(bytes.size() + n <= MAX_BYTES)
                    bytes.write(buffer, 0, n)
                }
            }
            forVideo(id, JSONArray(bytes.toString("UTF-8")))
        } finally { con.disconnect() }
    }
}

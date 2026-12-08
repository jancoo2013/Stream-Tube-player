package com.jancoo2013.videoplayer

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.atomic.AtomicBoolean

internal data class SearchVideo(val id: String, val title: String, val channel: String)
internal data class SearchPage(val items: List<SearchVideo>, val next: String?)
internal class SearchFailure(val code: String) : Exception(code)

internal object SearchRequest {
    private const val ENDPOINT = "https://www.googleapis.com/youtube/v3/search"
    private const val FIELDS = "kind,nextPageToken,items(id/videoId,snippet(title,channelTitle,publishedAt,thumbnails(default/url,medium/url)))"

    fun url(query: String, page: String?): String {
        val q = query.trim()
        require(q.isNotEmpty() && q.length <= 200)
        require(page == null || page.length <= 2048)
        val params = linkedMapOf("part" to "snippet", "type" to "video", "maxResults" to "10",
            "fields" to FIELDS, "q" to q)
        if (page != null) params["pageToken"] = page
        return ENDPOINT + "?" + params.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
    }

    fun validKey(key: String): Boolean =
        key.length in 20..200 && key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }

    fun httpError(status: Int, reason: String?): String = when {
        reason in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded", "userRateLimitExceeded") || status == 429 -> "QUOTA"
        status == 401 || status == 403 || reason in setOf("keyInvalid", "accessNotConfigured", "API_KEY_INVALID") -> "AUTH"
        status in 500..599 -> "SERVER"
        else -> "HTTP"
    }
}

/** One request, no retained credentials, no redirects; bounded response and socket timeouts. */
internal class SearchCall {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
        // Interrupting the worker also prevents stale UI delivery. Socket has a bounded read timeout.
    }

    fun execute(query: String, key: String, page: String? = null): SearchPage =
        executeRequest(SearchRequest.url(query, page), key, "search_page", null) { value ->
            val items = value.getJSONArray("items")
            val videos = (0 until items.length()).map {
                val item = items.getJSONObject(it)
                SearchVideo(item.getString("id"), item.getString("title"), item.getString("channel"))
            }
            SearchPage(videos, if (value.isNull("next_page_token")) null else value.getString("next_page_token"))
        }

    fun metadata(id: String, key: String): VideoMetadata =
        executeRequest(MetadataRequest.url(id), key, "video_metadata", id) { value ->
            VideoMetadata.fromJson(value).also { if (it.id != id) throw SearchFailure("RESPONSE") }
        }

    private fun <T> executeRequest(url: String, key: String, operation: String, id: String?, decode: (JSONObject) -> T): T {
        if (!SearchRequest.validKey(key)) throw SearchFailure("AUTH")
        if (cancelled.get()) throw SearchFailure("CANCELLED")
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            if (cancelled.get()) throw SearchFailure("CANCELLED")
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.useCaches = false
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-Goog-Api-Key", key)
            val status = conn.responseCode
            if (status !in 200..299) {
                val reason = try {
                    conn.errorStream?.use {
                        JSONObject(readBounded(it)).optJSONObject("error")?.optJSONArray("errors")
                            ?.optJSONObject(0)?.optString("reason")
                    }
                } catch (_: Exception) { null }
                throw SearchFailure(SearchRequest.httpError(status, reason))
            }
            val body = conn.inputStream.use { readBounded(it) }
            if (cancelled.get()) throw SearchFailure("CANCELLED")
            val request = JSONObject().put("op", operation).put("value", JSONObject(body))
            if (id != null) request.put("id", id)
            val raw = NativeCore.exchange(request.toString()) ?: throw SearchFailure("NATIVE")
            val result = JSONObject(raw)
            if (!result.optBoolean("ok")) {
                throw SearchFailure(if (result.optString("error") == "VIDEO_UNAVAILABLE") "VIDEO_UNAVAILABLE" else "RESPONSE")
            }
            if (cancelled.get()) throw SearchFailure("CANCELLED")
            return decode(result.getJSONObject("value"))
        } catch (e: SearchFailure) {
            throw e
        } catch (_: IOException) {
            throw SearchFailure(if (cancelled.get()) "CANCELLED" else "NETWORK")
        } catch (_: org.json.JSONException) {
            throw SearchFailure("RESPONSE")
        } finally {
            conn.disconnect()
        }
    }

    private fun readBounded(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        val deadline = System.nanoTime() + 20_000_000_000L
        while (true) {
            if (cancelled.get() || Thread.currentThread().isInterrupted) throw SearchFailure("CANCELLED")
            if (System.nanoTime() > deadline) throw SearchFailure("NETWORK")
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > 48_000) throw SearchFailure("RESPONSE")
            out.write(buffer, 0, n)
        }
        // Strict decoding: reject malformed response bytes rather than replace them.
        return try {
            StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw SearchFailure("RESPONSE")
        }
    }
}

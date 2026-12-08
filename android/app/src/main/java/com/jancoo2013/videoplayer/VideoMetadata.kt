package com.jancoo2013.videoplayer

import org.json.JSONObject
import java.net.URLEncoder

internal data class VideoMetadata(
    val id: String, val title: String, val channel: String,
    val description: String?, val publishedAt: String?,
    val durationSeconds: Long?, val viewCount: String?, val likeCount: String?,
    val commentCount: String?, val broadcast: String?, val embeddable: Boolean?
) {
    companion object {
        fun fromJson(value: JSONObject): VideoMetadata {
            fun optional(name: String) = if (value.isNull(name)) null else value.getString(name)
            return VideoMetadata(
                value.getString("id"), value.getString("title"), value.getString("channel"),
                optional("description"), optional("published_at"),
                optional("duration_seconds")?.toLongOrNull()?.takeIf { it >= 0 },
                optional("view_count"), optional("like_count"), optional("comment_count"),
                optional("broadcast"), if (value.isNull("embeddable")) null else value.getBoolean("embeddable")
            )
        }
    }
}

internal object MetadataRequest {
    private const val ENDPOINT = "https://www.googleapis.com/youtube/v3/videos"
    private const val FIELDS = "kind,items(id,snippet(title,channelTitle,description,publishedAt,liveBroadcastContent),contentDetails(duration),statistics(viewCount,likeCount,commentCount),status(embeddable))"
    fun validId(id: String): Boolean = id.length == 11 && id.all {
        it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-'
    }
    fun url(id: String): String {
        require(validId(id))
        val params = linkedMapOf("part" to "snippet,contentDetails,statistics,status", "id" to id, "fields" to FIELDS)
        return ENDPOINT + "?" + params.entries.joinToString("&") {
            it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
    }
}

package com.jancoo2013.videoplayer

/** Two explicitly supplied, permitted progressive media resources, not watch pages. */
internal data class SplitStreamInput private constructor(val video: String, val audio: String) {
    companion object {
        fun fromHttps(video: String, audio: String): SplitStreamInput? {
            if (video.length > 8192 || audio.length > 8192) return null
            val v = PlaybackSource.network(video)?.value ?: return null
            val a = PlaybackSource.network(audio)?.value ?: return null
            if (v == a || java.net.URI(v).rawFragment != null || java.net.URI(a).rawFragment != null) return null
            return SplitStreamInput(v, a)
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Prefer supplied art; use only public, validated video-ID image URLs as fallback. */
internal object VideoThumbnailFallback {
    data class Candidate(val url: String, val minimumWidth: Int = 1)

    fun candidates(id: String, thumbnail: String?): List<Candidate> {
        val supplied = thumbnail?.takeIf(NetworkPolicy::thumbnailUrl)
        if (!NetworkPolicy.validId(id)) return listOfNotNull(supplied?.let { Candidate(it) })
        val base = "https://i.ytimg.com/vi/$id/"
        val fallback = listOf(Candidate(base + "hqdefault.jpg", 320),
            Candidate(base + "mqdefault.jpg", 320), Candidate(base + "0.jpg", 320),
            Candidate(base + "1.jpg"), Candidate(base + "2.jpg"), Candidate(base + "3.jpg"))
        // Standard high-quality endpoints sometimes return a small generic
        // placeholder instead of the requested image, even with HTTP 200.
        val preferred = supplied?.let { url ->
            fallback.firstOrNull { it.url == url } ?: Candidate(url)
        }
        return (listOfNotNull(preferred) + fallback).distinctBy { it.url }
    }

    suspend fun <T : Any> resolve(id: String, thumbnail: String?,
                                  fetch: suspend (Candidate) -> T?): T? {
        for (candidate in candidates(id, thumbnail)) {
            currentCoroutineContext().ensureActive()
            fetch(candidate)?.let { return it }
        }
        return null
    }
}

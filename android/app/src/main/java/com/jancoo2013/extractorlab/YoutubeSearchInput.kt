// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal sealed interface SearchInput {
    data class Query(val text: String) : SearchInput
    data class Video(val id: String) : SearchInput
    data class Playlist(val id: String, val videoId: String?) : SearchInput
    data object Empty : SearchInput
    data object UnsupportedUrl : SearchInput
    data object TooLong : SearchInput
}

internal object YoutubeSearchInput {
    private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
    private val urlSchemes = setOf("https", "http", "javascript", "file", "intent", "content", "data")
    private val whitespace = Regex("\\s+")

    fun classify(input: String): SearchInput {
        val text = input.trim()
        if (text.isEmpty()) return SearchInput.Empty
        if (text.length > 4096) return SearchInput.TooLong
        val links = text.split(whitespace).filter(::looksLikeUrl)
        if (links.isEmpty()) return if (text.length <= 200) SearchInput.Query(text) else SearchInput.TooLong
        return links.singleOrNull()?.let(::youtubeLink) ?: SearchInput.UnsupportedUrl
    }

    private fun looksLikeUrl(token: String): Boolean {
        if (token.contains("://") || token.startsWith("//")) return true
        if (token.substringBefore(':', "").lowercase(Locale.ROOT) in urlSchemes) return true
        if (uri(token)?.isAbsolute == true) return true
        // Recognize common bare links without treating every dotted search word as a URL.
        val bare = uri("https://$token") ?: return false
        val host = bare.host?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return false
        return host in youtubeHosts || host == "youtu.be" || host.startsWith("www.") ||
            ('.' in host && (!bare.rawPath.isNullOrEmpty() || bare.rawQuery != null || bare.rawFragment != null))
    }

    private fun youtubeLink(text: String): SearchInput? {
        val url = uri(text) ?: return null
        if (!NetworkPolicy.secure(url)) return null
        val host = url.host.lowercase(Locale.ROOT)
        if (!url.rawAuthority.equals(host, ignoreCase = true) &&
            !url.rawAuthority.equals("$host:443", ignoreCase = true)) return null
        val path = url.rawPath
        val id = when {
            host == "youtu.be" -> path.removePrefix("/")
            host !in youtubeHosts -> return null
            path == "/watch" -> parameter(url.rawQuery, "v")
            path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
            path.startsWith("/live/") -> path.removePrefix("/live/")
            path == "/playlist" -> null
            else -> null
        }
        val video = id?.takeIf(NetworkPolicy::validId) ?: if (host in youtubeHosts && path == "/playlist") null else return null
        val list = parameter(url.rawQuery, "list")?.takeIf(NetworkPolicy::validPlaylistId)
        return if (list != null) SearchInput.Playlist(list, video) else video?.let { SearchInput.Video(it) }
    }

    private fun parameter(query: String?, name: String): String? {
        val parameters = query?.split('&') ?: return null
        val value = parameters.singleOrNull {
            URLDecoder.decode(it.substringBefore('='), StandardCharsets.UTF_8) == name
        } ?: return null
        // Require an unambiguous, literal parameter name and an unescaped ID.
        return value.takeIf { it.startsWith("$name=") }?.substring(name.length + 1)
    }

    private fun uri(text: String): URI? = try {
        URI(text)
    } catch (_: URISyntaxException) {
        null
    }
}

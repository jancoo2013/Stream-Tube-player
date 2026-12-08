package com.jancoo2013.videoplayer

import java.net.URI

internal enum class SourceKind { NETWORK, LOCAL }

/** Pure validation shared by the input screen and saved-state restoration. */
internal data class PlaybackSource private constructor(val kind: SourceKind, val value: String) {
    fun permitsRead(uri: String): Boolean =
        network(uri) != null || (kind == SourceKind.LOCAL && uri == value)

    companion object {
        fun network(input: String): PlaybackSource? {
            val value = input.trim()
            val uri = parse(value) ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                uri.host.isNullOrBlank() || uri.rawUserInfo != null ||
                uri.port !in -1..65535
            ) return null
            // Preserve signed paths and queries byte-for-byte; only normalize the scheme.
            return PlaybackSource(SourceKind.NETWORK, "https" + value.substring(uri.scheme.length))
        }

        fun local(input: String): PlaybackSource? {
            val uri = parse(input) ?: return null
            if (uri.scheme != "content" || uri.rawAuthority.isNullOrBlank()) return null
            return PlaybackSource(SourceKind.LOCAL, input)
        }

        fun restore(kind: String?, value: String?): PlaybackSource? {
            if (value == null) return null
            return when (kind) {
                SourceKind.NETWORK.name -> network(value)
                SourceKind.LOCAL.name -> local(value)
                else -> null
            }
        }

        private fun parse(value: String): URI? =
            try {
                URI(value)
            } catch (_: java.net.URISyntaxException) {
                null
            }
    }
}

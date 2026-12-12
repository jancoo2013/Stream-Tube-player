// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.net.URI

internal class RetryBudget {
    private val delays = longArrayOf(1000, 3000, 8000)
    private var attempts = 0
    fun nextDelayMs(): Long? = delays.getOrNull(attempts)
    fun recordAttempt() { attempts++ }
    fun reset() { attempts = 0 }
}

internal object RecoveryPolicy {
    fun expired(url: String?, nowSeconds: Long): Boolean = try {
        val expiry = url?.let { URI(it).rawQuery }?.split('&')
            ?.firstOrNull { it.startsWith("expire=") }?.substringAfter('=')?.toLongOrNull()
        expiry != null && expiry <= nowSeconds + 30
    } catch (_: Exception) { false }
    // Only media requests get a new extraction. Never retry an access denial from the extractor.
    fun refreshMedia(status: Int, expired: Boolean) = status == 403 || retryHttp(status, expired)

    fun message(code: String?): String = when (code) {
        "HTTP_429" -> "Слишком много запросов. Повтори позже (HTTP_429)."
        "HTTP_401", "HTTP_403", "AgeRestrictedContentException", "GeographicRestrictionException",
        "LoginRequiredException", "ContentNotAvailableException" -> "Доступ к видео ограничен (ACCESS)."
        "NO_NETWORK", "NETWORK_IO", "TIMEOUT" -> "Проверь подключение к сети (NETWORK)."
        "NO_STREAM" -> "Нет подходящего потока (NO_STREAM)."
        "RETRY_LIMIT" -> "Не удалось восстановить поток (RETRY_LIMIT)."
        else -> "Не удалось загрузить поток (PLAYBACK)."
    }

    fun retryHttp(status: Int, expired: Boolean): Boolean =
        status == 408 || status in 500..599 || (expired && status in setOf(403, 404, 410))
    fun retryExtraction(code: String): Boolean = code in setOf("NETWORK_IO", "TIMEOUT", "DEADLINE",
        "IOException", "SocketTimeoutException", "UnknownHostException", "ConnectException") ||
        (code.removePrefix("HTTP_").toIntOrNull()?.let { retryHttp(it, false) } == true)
}

/** Per playback failure sequence. Never expose media addresses in diagnostics. */
internal class RejectedMedia {
    private val urls = mutableSetOf<String>()
    private val videoFailures = mutableMapOf<String, Int>()
    private val audioFailures = mutableMapOf<String, Int>()

    fun reject(url: String, choices: List<LabProvider.Candidate>, selected: LabProvider.Candidate) {
        urls.add(url)
        val audio = choices.firstOrNull { it.audio() == url }
        if (audio != null) {
            val key = audio.audioKey()
            audioFailures[key] = (audioFailures[key] ?: 0) + 1
        } else {
            val video = choices.firstOrNull { it.video() == url } ?: selected
            urls.add(video.video())
            val label = video.label()
            videoFailures[label] = (videoFailures[label] ?: 0) + 1
        }
    }

    fun eligible(choices: List<LabProvider.Candidate>) = choices.filter {
        it.video() !in urls && it.audio() !in urls &&
            (videoFailures[it.label()] ?: 0) < 2 && (audioFailures[it.audioKey()] ?: 0) < 2
    }
}

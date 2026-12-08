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
    fun retryHttp(status: Int, expired: Boolean): Boolean =
        status == 408 || status in 500..599 || (expired && status in setOf(403, 404, 410))
    fun retryExtraction(code: String): Boolean = code in setOf("NETWORK_IO", "TIMEOUT", "DEADLINE",
        "IOException", "SocketTimeoutException", "UnknownHostException", "ConnectException") ||
        (code.removePrefix("HTTP_").toIntOrNull()?.let { retryHttp(it, false) } == true)
}

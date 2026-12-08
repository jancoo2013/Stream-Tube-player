// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Home is visible and playback is idle. No service, background alarm or wake lock. */
@Composable
internal fun SubscriptionDiscoveryUpdates(library: Library, enabled: Boolean) {
    LaunchedEffect(library, enabled) {
        if (!enabled) return@LaunchedEffect
        while (true) {
            delay(60_000)
            try {
                refreshSubscriptions(library, false, System::currentTimeMillis) { id -> discover("channel:" + id) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Existing cached recommendations remain available. */ }
        }
    }
}

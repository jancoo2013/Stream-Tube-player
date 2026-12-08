// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID

internal data class InstallTimestamps(val firstInstall: Long, val lastUpdate: Long)

internal interface FirstRunStore {
    fun hasDecision(): Boolean
    fun recordDecision(): Boolean
}

internal object FirstInstallOnboarding {
    // The launcher and playback service share one process. Keep the entire
    // read/check/commit under one lock even when two Activity instances start.
    @Synchronized
    fun claim(
        store: FirstRunStore,
        timestamps: InstallTimestamps?,
        now: Long,
        hasExistingData: () -> Boolean
    ): Boolean {
        if (store.hasDecision()) return false
        val eligible = timestamps != null &&
            timestamps.firstInstall in 1..now &&
            timestamps.firstInstall == timestamps.lastUpdate &&
            !hasExistingData()
        val recorded = store.recordDecision()
        return eligible && recorded
    }
}

internal enum class OnboardingOrigin { AUTOMATIC, MANUAL }

internal class OnboardingSession(val origin: OnboardingOrigin) {
    val id = UUID.randomUUID().toString()
}

/** Used from the main thread and retained by the Activity's ViewModel. */
internal class OnboardingNavigation {
    var session by mutableStateOf<OnboardingSession?>(null)
        private set

    fun open(origin: OnboardingOrigin) {
        if (session == null) session = OnboardingSession(origin)
    }

    fun close(expected: OnboardingSession): OnboardingOrigin? {
        if (session !== expected) return null
        session = null
        return expected.origin
    }
}

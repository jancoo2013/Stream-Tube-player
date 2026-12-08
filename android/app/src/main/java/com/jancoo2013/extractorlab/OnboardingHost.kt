// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

internal class OnboardingViewModel : ViewModel() {
    val navigation = OnboardingNavigation()
    private var startup: Deferred<String>? = null

    fun prepare(context: Context): Deferred<String> = startup ?: viewModelScope.async {
        val launch = withContext(Dispatchers.IO) { readOnboardingLaunch(context) }
        if (launch.automatic) navigation.open(OnboardingOrigin.AUTOMATIC)
        launch.version
    }.also { startup = it }
}

private data class OnboardingLaunch(val version: String, val automatic: Boolean)

private fun readOnboardingLaunch(context: Context): OnboardingLaunch {
    val info = try {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: RuntimeException) {
        null
    }
    val timestamps = info?.let { InstallTimestamps(it.firstInstallTime, it.lastUpdateTime) }
    val automatic = claimOnboardingForInstall(context, timestamps, System.currentTimeMillis())
    return OnboardingLaunch(info?.versionName.orEmpty(), automatic)
}

internal fun claimOnboardingForInstall(context: Context, timestamps: InstallTimestamps?, now: Long): Boolean = try {
    FirstInstallOnboarding.claim(
        OnboardingPreferences(context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)),
        timestamps,
        now,
        hasExistingData = { hasPrivateAppData(context) }
    )
} catch (_: RuntimeException) {
    false
}

private class OnboardingPreferences(private val preferences: SharedPreferences) : FirstRunStore {
    override fun hasDecision() = preferences.contains("first_run_decided")
    override fun recordDecision() = preferences.edit().putBoolean("first_run_decided", true).commit()
}

// Called before the Activity binds the player service (which can create the
// Library database). Inspect durable storage without opening or modifying it.
private fun hasPrivateAppData(context: Context): Boolean {
    val root = context.dataDir.toPath()
    if (!Files.isDirectory(root)) return true
    return listOf("databases", "shared_prefs", "files", "no_backup").any { directory ->
        try {
            Files.newDirectoryStream(root.resolve(directory)).use { it.iterator().hasNext() }
        } catch (_: NoSuchFileException) {
            false
        } catch (_: IOException) {
            true // Unreadable storage cannot establish a fresh install.
        }
    }
}

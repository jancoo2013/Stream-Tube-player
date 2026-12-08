// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class OnboardingPersistenceTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val timestamps = InstallTimestamps(100, 100)

    @Test fun acceptedFirstRunWritesTheDecisionBeforeReturning() {
        val root = folder.newFolder()
        assertTrue(claimOnboardingForInstall(context(root), timestamps, 200))

        val decision = app.dataDir.resolve("shared_prefs/onboarding.xml")
        assertTrue(decision.isFile)
        assertTrue(decision.readText().contains("first_run_decided"))
        assertFalse(claimOnboardingForInstall(context(root), timestamps, 200))
    }

    @Test fun existingStorageSuppressesTheTourWithoutChangingTheFiles() {
        val root = folder.newFolder()
        val fixtures = mapOf(
            "databases/videoplayer-local.db" to "library fixture",
            "shared_prefs/playback.xml" to "settings fixture",
            "files/private-cache.json" to "cache fixture",
            "no_backup/local-state" to "private state fixture"
        )
        for ((path, text) in fixtures) {
            val file = root.resolve(path)
            file.parentFile!!.mkdirs()
            file.writeText(text)
            assertFalse(claimOnboardingForInstall(context(root), timestamps, 200))
            assertEquals(text, file.readText())
            assertTrue(file.delete())
            app.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test fun aStoragePathThatCannotBeReadAsADirectorySuppressesFirstRun() {
        val root = folder.newFolder()
        root.resolve("databases").writeText("unreadable as a directory")
        assertFalse(claimOnboardingForInstall(context(root), timestamps, 200))
    }

    @Test fun configurationRecreationRetainsTheSameSessionAndRejectsRepeatedExit() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val before = ViewModelProvider(controller.get())[OnboardingViewModel::class.java]
            before.navigation.open(OnboardingOrigin.MANUAL)
            val session = checkNotNull(before.navigation.session)

            controller.recreate()
            val after = ViewModelProvider(controller.get())[OnboardingViewModel::class.java]
            assertSame(before, after)
            assertSame(session, after.navigation.session)
            assertEquals(OnboardingOrigin.MANUAL, after.navigation.close(session))
            assertNull(before.navigation.close(session))
        }
    }

    private fun context(root: File): Context = object : ContextWrapper(app) {
        override fun getDataDir() = root
    }
}

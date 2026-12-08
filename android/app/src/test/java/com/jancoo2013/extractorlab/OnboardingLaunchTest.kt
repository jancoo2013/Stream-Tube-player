// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.*
import org.junit.Test

class OnboardingLaunchTest {
    private val fresh = InstallTimestamps(firstInstall = 100, lastUpdate = 100)
    private val updated = fresh.copy(lastUpdate = 200)
    private val now = 300L

    @Test fun freshInstallClaimsOnceEvenBeforeAnyStepIsCompleted() {
        val disk = Disk()
        assertTrue(claim(disk))
        assertTrue(disk.decided)
        assertFalse(claim(disk))
        assertEquals(1, disk.writes)
    }

    @Test fun completionOrSkipDoesNotRearmTheDecisionForRestartOrUpgrade() {
        val exits = listOf(OnboardingProgress().skip(), OnboardingProgress(OnboardingGuide.stages.lastIndex).next())
        assertEquals(listOf(OnboardingExit.SKIPPED, OnboardingExit.COMPLETED), exits.map { it.outcome })
        for (exit in exits) {
            val disk = Disk()
            val host = OnboardingNavigation()
            assertTrue(claim(disk))
            host.open(OnboardingOrigin.AUTOMATIC)
            assertNotNull(exit.outcome)
            assertEquals(OnboardingOrigin.AUTOMATIC, host.close(checkNotNull(host.session)))
            assertFalse(claim(disk))
            assertFalse(claim(disk, updated))
            assertEquals(1, disk.writes)
        }
    }

    @Test fun forceCloseLeavesAConsumedDecisionForTheNextProcess() {
        val disk = Disk()
        assertTrue(claim(disk))
        val interrupted = OnboardingNavigation()
        interrupted.open(OnboardingOrigin.AUTOMATIC)
        assertNotNull(interrupted.session)

        val restarted = OnboardingNavigation()
        assertFalse(claim(disk))
        assertNull(restarted.session)
    }

    @Test fun updateWithoutAMarkerIsSuppressedWithEitherAnEmptyOrPopulatedProfile() {
        for (existingData in listOf(false, true)) {
            val disk = Disk()
            assertFalse(claim(disk, updated, existingData))
            assertTrue(disk.decided)
        }
    }

    @Test fun preExistingDataSuppressesEvenWhenTimestampsLookNew() {
        val disk = Disk()
        assertFalse(claim(disk, fresh, existingData = true))
        assertTrue(disk.decided)
        assertFalse(claim(disk))
    }

    @Test fun missingInconsistentAndFutureMetadataSuppressAutomaticOnboarding() {
        val unreliable = listOf(null, InstallTimestamps(0, 0), InstallTimestamps(-1, -1),
            InstallTimestamps(200, 100), InstallTimestamps(301, 301), InstallTimestamps(100, 0))
        for (timestamps in unreliable) {
            val disk = Disk()
            assertFalse(claim(disk, timestamps))
            assertTrue(disk.decided)
        }
    }

    @Test fun appDataResetOnAnUpdatedPackageStillSuppressesTheTour() {
        assertFalse(claim(Disk(), updated, existingData = true))
        assertFalse(claim(Disk(), updated, existingData = false))
    }

    @Test fun aCleanReinstallGetsItsOwnOpportunity() {
        val removedInstall = Disk()
        assertTrue(claim(removedInstall))
        val reinstalled = Disk()
        assertTrue(claim(reinstalled, timestamps = InstallTimestamps(250, 250)))
        assertFalse(claim(reinstalled, timestamps = InstallTimestamps(250, 250)))
    }

    @Test fun failedPersistenceSuppressesPresentation() {
        val disk = Disk(canWrite = false)
        assertFalse(claim(disk))
        assertFalse(disk.decided)
        assertEquals(1, disk.writes)
    }

    @Test fun simultaneousChecksCanClaimAtMostOnePresentation() {
        val disk = Disk()
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val checks = List(2) {
                executor.submit<Boolean> {
                    check(start.await(5, SECONDS))
                    claim(disk)
                }
            }
            start.countDown()
            assertEquals(1, checks.count { it.get(5, SECONDS) })
            assertEquals(1, disk.writes)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun replayWorksAfterEitherAutomaticExitAndOnAnUpgradedInstall() {
        for (outcome in OnboardingExit.entries + listOf(null)) {
            val disk = Disk()
            val navigation = OnboardingNavigation()
            if (outcome == null) {
                assertFalse(claim(disk, updated))
            } else {
                assertTrue(claim(disk))
                navigation.open(OnboardingOrigin.AUTOMATIC)
                val progress = if (outcome == OnboardingExit.SKIPPED) OnboardingProgress().skip()
                    else OnboardingProgress(OnboardingGuide.stages.lastIndex).next()
                assertEquals(outcome, progress.outcome)
                navigation.close(checkNotNull(navigation.session))
            }
            navigation.open(OnboardingOrigin.MANUAL)
            assertEquals(OnboardingOrigin.MANUAL, navigation.close(checkNotNull(navigation.session)))
            assertNull(navigation.session)
            assertTrue(disk.decided)
            assertEquals(1, disk.writes)
            assertFalse(claim(disk))
        }
    }

    @Test fun repeatedManualReplaysUseDifferentSessionsAndIgnoreOldExitCallbacks() {
        val navigation = OnboardingNavigation()
        val sessions = List(3) {
            navigation.open(OnboardingOrigin.MANUAL)
            val session = checkNotNull(navigation.session)
            assertEquals(OnboardingOrigin.MANUAL, navigation.close(session))
            session
        }
        assertEquals(3, sessions.map { it.id }.toSet().size)
        navigation.open(OnboardingOrigin.MANUAL)
        for (session in sessions) assertNull(navigation.close(session))
        assertNotNull(navigation.session)
    }

    @Test fun rapidOpenAndExitEventsCanOnlyActOnceOnTheActiveSession() {
        val navigation = OnboardingNavigation()
        navigation.open(OnboardingOrigin.MANUAL)
        val first = checkNotNull(navigation.session)
        navigation.open(OnboardingOrigin.MANUAL)
        assertSame(first, navigation.session)
        assertEquals(OnboardingOrigin.MANUAL, navigation.close(first))
        assertNull(navigation.close(first))
        assertNull(navigation.session)
    }

    private fun claim(disk: Disk, timestamps: InstallTimestamps? = fresh, existingData: Boolean = false) =
        FirstInstallOnboarding.claim(disk.open(), timestamps, now) { existingData }

    private class Disk(private val canWrite: Boolean = true) {
        var decided = false
            private set
        var writes = 0
            private set

        fun open(): FirstRunStore = object : FirstRunStore {
            override fun hasDecision() = decided
            override fun recordDecision(): Boolean {
                writes++
                if (canWrite) decided = true
                return canWrite
            }
        }
    }
}

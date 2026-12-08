// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CurrentEngineDefaultTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = 300 * DAY_MS
    private fun hit() = LabProvider.Hit("00000000001", "The quantum physics lecture",
        "Channel", null, 300, -1, null, "UC" + "a".repeat(22), now)

    @Test fun freshShippingPolicyUsesCurrentEngineWithoutAnyPreference() {
        val name = "current-engine-fresh.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            assertTrue(db.policy().engine2Active())
            assertTrue(db.rows("SELECT value FROM settings WHERE name='rec.engine2'") { it.getString(0) }.isEmpty())
            db.writeCache("public:overview", listOf(hit()), now)
            assertTrue(db.recommendations(now = now).engine2Used)
            assertFalse(db.recommendations(now = now).rows.isEmpty())
        }
    }

    @Test fun upgradedProfileIgnoresOldFalseFlagAndRetainsData() = runBlocking {
        val name = "current-engine-upgrade.db"
        context.deleteDatabase(name)
        LibraryDb(context, name).use { db ->
            db.recSetting("engine2", "false")
            db.recSetting("manualTopics", ManualInterests.encode(listOf(ManualTopic("science","Science",85))))
            db.toggle(Shelf.FAVORITES, hit(), now)
            assertFalse(db.policy().engine2)
        }
        val lib = Library(context, name, requireCurrentEngine = true)
        val before = lib.read { policy() }
        assertTrue(before.engine2Active())
        assertEquals(85, before.manualTopics.single().weight)
        assertEquals(listOf(hit().id()), lib.read { shelf(Shelf.FAVORITES).map { it.id() } })
        lib.saveSettings(Preferences(), true, true, .2, engine2 = false)
        assertTrue(lib.read { policy().engine2Active() })
    }

    @Test fun privacySettingsRemainEffectiveWithRequiredCurrentEngine() {
        val name = "current-engine-privacy.db"
        context.deleteDatabase(name)
        LibraryDb(context, name, requireCurrentEngine = true).use { db ->
            db.recSetting("personal", "false")
            assertTrue(db.policy().engine2)
            assertFalse(db.policy().engine2Active())
            db.recSetting("personal", "true")
            db.recSetting("learning", "false")
            assertFalse(db.policy().engine2Active())
            db.recSetting("learning", "true")
            assertTrue(db.policy().engine2Active())
        }
    }
}

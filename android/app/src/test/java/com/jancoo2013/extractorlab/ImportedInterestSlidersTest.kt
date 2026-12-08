// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportedInterestSlidersTest {
    @Test fun thresholdUsesUnroundedRelativeEvidenceAndNeverInfersExclusivePriority() {
        val imported = ImportedSignals(mapOf("chess" to ImportedWeight(4.0, 0.0),
            "aviation" to ImportedWeight(2.0, 0.0), "military" to ImportedWeight(1.99, 0.0)))
        val auto = ManualInterests.importedSliders(imported)
        assertEquals(listOf("chess", "aviation"), auto.map { it.id })
        assertEquals(listOf(95, 50), auto.map { it.weight })
        assertTrue(ManualInterests.importedSliders(ImportedSignals()).isEmpty())
        assertEquals(imported, imported.withoutManualOverrides(emptyList()))
        assertTrue(ManualInterests.editorOverrides(auto, auto, emptyList(), emptySet()).isEmpty())
    }

    @Test fun allFortyDetectedTopicsCanAppearWithoutTruncationAndBeSaved() {
        val ids = ManualInterests.importTopicIds(-1L).toList()
        val imported = ImportedSignals(ids.associateWith { ImportedWeight(2.0, 1.0) })
        val automatic = ManualInterests.importedSliders(imported)
        assertEquals(40, automatic.size)
        assertEquals(ids.toSet(), automatic.map { it.id }.toSet())
        val edited = ManualInterests.withWeight(automatic, "aviation", 0)
        val overrides = ManualInterests.editorOverrides(edited, automatic, emptyList(), setOf("aviation"))
        assertEquals(listOf("aviation"), overrides.map { it.id })
        assertEquals(overrides, ManualInterests.parse(ManualInterests.encode(overrides)))
        assertFalse("aviation" in imported.withoutManualOverrides(overrides).topics)
        assertEquals(39, imported.withoutManualOverrides(overrides).topics.size)
        val all = ManualInterests.parse(ManualInterests.encode(automatic))
        assertEquals(ids.toSet(), all.map { it.id }.toSet())
    }

    @Test fun savedManualRulesSurviveImportAndExtendedCatalogControlsRankingAndDiscovery() {
        val imported = ImportedSignals(mapOf("aviation" to ImportedWeight(4.0, 0.0),
            "chess" to ImportedWeight(3.0, 0.0)))
        val auto = ManualInterests.importedSliders(imported)
        val blocked = auto.first { it.id == "aviation" }.copy(weight = 0)
        val saved = listOf(blocked)
        val editor = ManualInterests.editorTopics(saved, auto)
        assertEquals(2, editor.size)
        assertEquals(0, editor.first { it.id == "aviation" }.weight)
        assertEquals(saved, ManualInterests.editorOverrides(editor, auto.filter { it.id != "aviation" }, emptyList(), emptySet()))
        val aircraft = Model.item("", "", "Aircraft aerodynamics explained", null, null, 0, 0)
        assertFalse(ManualInterests.allowed(aircraft, saved))
        val favored = blocked.copy(weight = 95)
        assertTrue(ManualInterests.match(aircraft, listOf(favored)).adjustment > 0.0)
        val policy = LearningPolicy(true, true, .2, 0L, languages = listOf("en"), manualTopics = listOf(favored))
        assertTrue(ManualInterests.sources(policy).any { ManualInterests.sourceTopic(it) == "aviation" })
        assertEquals(setOf("chess"), imported.withoutManualOverrides(saved).topics.keys)
        val strict = ManualInterests.withWeight(editor, "aviation", 100)
        assertEquals(100, strict.first { it.id == "aviation" }.weight)
        assertEquals(95, ManualInterests.maxWeight(strict, "chess"))
    }
}

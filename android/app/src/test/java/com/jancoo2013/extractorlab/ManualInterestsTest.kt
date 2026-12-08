package com.jancoo2013.extractorlab

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ManualInterestsTest {
    private val defaults = ManualInterests.defaults
    private val firstCustom = ManualTopic(
        "custom-ffffffff-ffff-ffff-ffff-ffffffffffff", "Столярное дело", 75, "woodworking", true
    )
    private val secondCustom = ManualTopic(
        "custom-00000000-0000-0000-0000-000000000000", "Радио", 75, "radio", true
    )

    @Test fun newProfileHasNoPreinstalledTopics() {
        assertTrue(ManualInterests.parse(null).isEmpty())
        assertTrue(ManualInterests.parse("[]").isEmpty())
        assertNull(ManualInterests.exclusiveTopic(emptyList()))
        assertTrue(ManualInterests.suggested(emptyList(), 1L).isEmpty())
    }

    @Test fun suggestedTopicsUseCatalogNotIndividualWordsAndRemainNeutral() {
        val now = 1_800_000_000_000L
        fun evidence(title: String) = RecommendationModel.Evidence(
            RecommendationModel.item("", "", title, null, null, 0, 0), 1.0, now)
        val noise = listOf("enigma", "видео", "заснятые", "миллион", "моменты").map(::evidence)
        assertTrue(ManualInterests.suggested(noise, now).isEmpty())
        val actual = noise + listOf(evidence("Квантовая физика"), evidence("Aircraft aerodynamics explained"))
        val suggested = ManualInterests.suggested(actual, now)
        assertEquals(setOf("science", "aviation"), suggested.map { it.id }.toSet())
        assertTrue(suggested.all { !it.custom && it.weight == 50 })
        assertTrue(ManualInterests.active(suggested).isEmpty())
        assertEquals(suggested, ManualInterests.suggested(actual, now))
    }

    @Test fun legacyNeutralGeneratedWordsAreDroppedButUserRulesPreserved() {
        val word = "видео"
        val oldId = "custom-" + java.util.UUID.nameUUIDFromBytes(
            ("stream-tube-interest:" + word).toByteArray(Charsets.UTF_8))
        val generated = ManualTopic(oldId, word, 50, "", true)
        val explicit = firstCustom.copy(weight = 50)
        assertEquals(listOf(explicit), ManualInterests.parse(ManualInterests.encode(listOf(generated, explicit))))
        val edited = generated.copy(weight = 0)
        assertEquals(listOf(edited, explicit), ManualInterests.parse(ManualInterests.encode(listOf(edited, explicit))))
    }

    @Test fun oneExclusiveTopicCapsSecondAndThirdWithoutChangingOtherWeights() {
        val excluded = ManualInterests.withWeight(defaults, "politics", 0)
        val base = ManualInterests.withWeight(excluded, "economics", 70)
        val science = ManualInterests.withWeight(base, "science", 100)
        assertEquals("science", ManualInterests.exclusiveTopic(science)?.id)
        assertEquals(100, ManualInterests.maxWeight(science, "science"))
        assertEquals(95, ManualInterests.maxWeight(science, "history"))
        assertEquals(95, ManualInterests.maxWeight(science, "technology"))
        assertEquals(base.filterNot { it.id == "science" }, science.filterNot { it.id == "science" })

        val history = ManualInterests.withWeight(science, "history", 100)
        val technology = ManualInterests.withWeight(history, "technology", 100)
        assertEquals(mapOf("science" to 100, "history" to 95, "technology" to 95, "politics" to 0, "economics" to 70),
            technology.filter { it.weight != 50 }.associate { it.id to it.weight })
        assertEquals("science", ManualInterests.exclusiveTopic(technology)?.id)
    }

    @Test fun loweringTheExclusiveTopicUnlocksEverySliderAndAllowsAnExplicitSwitch() {
        val topics = ManualInterests.withWeight(defaults + firstCustom, "science", 100)
        val unlocked = ManualInterests.withWeight(topics, "science", 95)
        assertNull(ManualInterests.exclusiveTopic(unlocked))
        assertTrue(unlocked.all { ManualInterests.maxWeight(unlocked, it.id) == 100 })

        val history = ManualInterests.withWeight(unlocked, "history", 100)
        assertEquals("history", ManualInterests.exclusiveTopic(history)?.id)
        assertEquals(95, history.first { it.id == "science" }.weight)
        assertEquals(unlocked.filterNot { it.id == "history" }, history.filterNot { it.id == "history" })
    }

    @Test fun customTopicsCanOwnTheExclusivePriorityAndMustRespectOtherOwners() {
        val base = defaults + listOf(firstCustom, secondCustom)
        val science = ManualInterests.withWeight(base, "science", 100)
        val capped = ManualInterests.withWeight(science, firstCustom.id, 100)
        assertEquals(95, ManualInterests.maxWeight(science, firstCustom.id))
        assertEquals(firstCustom.copy(weight = 95), capped.first { it.id == firstCustom.id })

        val unlocked = ManualInterests.withWeight(capped, "science", 95)
        val custom = ManualInterests.withWeight(unlocked, firstCustom.id, 100)
        assertEquals(firstCustom.copy(weight = 100), ManualInterests.exclusiveTopic(custom))
        assertEquals(100, ManualInterests.maxWeight(custom, firstCustom.id))
        assertEquals(95, ManualInterests.maxWeight(custom, secondCustom.id))
        assertEquals(95, ManualInterests.maxWeight(custom, "science"))
        val otherCustom = ManualInterests.withWeight(custom, secondCustom.id, 100)
        val builtIn = ManualInterests.withWeight(otherCustom, "science", 100)
        assertEquals(95, builtIn.first { it.id == secondCustom.id }.weight)
        assertEquals(95, builtIn.first { it.id == "science" }.weight)
        assertEquals(firstCustom.copy(weight = 100), ManualInterests.exclusiveTopic(builtIn))
    }

    @Test fun roundTripPreservesAnExclusivePriorityAndOtherWeights() {
        val topics = ManualInterests.withWeight(defaults + firstCustom, firstCustom.id, 100)
        val withExclusion = ManualInterests.withWeight(topics, "politics", 0)
        val parsed = ManualInterests.parseProfile(ManualInterests.encode(withExclusion))
        assertEquals(withExclusion, parsed.topics)
        assertFalse(parsed.hadMultipleExclusiveTopics)
    }

    @Test fun conflictingLegacyWeightsUseEditorOrderAndPreserveOtherValues() {
        val legacy = """
            [
                {"id":"history","weight":100},
                {"id":"${firstCustom.id}","label":"${firstCustom.label}","english":"${firstCustom.english}","weight":100},
                {"id":"science","weight":100},
                {"id":"technology","weight":73},
                {"id":"politics","weight":0},
                {"id":"${secondCustom.id}","label":"${secondCustom.label}","english":"${secondCustom.english}","weight":75}
            ]
        """.trimIndent()
        val parsed = ManualInterests.parseProfile(legacy)
        val expected = defaults.map {
            when (it.id) {
                "science" -> it.copy(weight = 100)
                "history" -> it.copy(weight = 95)
                "technology" -> it.copy(weight = 73)
                "politics" -> it.copy(weight = 0)
                else -> it
            }
        }.filter { it.id in setOf("science", "history", "technology", "politics") } + listOf(firstCustom.copy(weight = 95), secondCustom)
        assertTrue(parsed.hadMultipleExclusiveTopics)
        assertEquals(expected, parsed.topics)
        assertEquals(expected, ManualInterests.parse(legacy))
    }

    @Test fun conflictingCustomTopicsKeepTheFirstInSavedOrder() {
        val raw = """
            [
                {"id":"${firstCustom.id}","label":"${firstCustom.label}","english":"${firstCustom.english}","weight":100},
                {"id":"${secondCustom.id}","label":"${secondCustom.label}","english":"${secondCustom.english}","weight":100}
            ]
        """.trimIndent()
        val parsed = ManualInterests.parseProfile(raw)
        assertTrue(parsed.hadMultipleExclusiveTopics)
        assertEquals(listOf(firstCustom.copy(weight = 100), secondCustom.copy(weight = 95)), parsed.topics)
    }

    @Test fun encodingConflictingTopicsWritesOnlyOneHundredPercentValue() {
        val conflicting = listOf(
            firstCustom.copy(weight = 100),
            defaults.first { it.id == "history" }.copy(weight = 100),
            defaults.first { it.id == "science" }.copy(weight = 120)
        )
        val encoded = ManualInterests.encode(conflicting)
        val entries = JSONArray(encoded)
        assertEquals(listOf(95, 95, 100), (0 until entries.length()).map { entries.getJSONObject(it).getInt("weight") })
        val parsed = ManualInterests.parseProfile(encoded)
        assertFalse(parsed.hadMultipleExclusiveTopics)
        assertEquals("science", ManualInterests.exclusiveTopic(parsed.topics)?.id)
    }

    @Test fun invalidPersistedInputIsHandledWithoutCrashing() {
        for (raw in listOf("", "[", "{}")) {
            assertEquals(ParsedManualInterests(emptyList()), ManualInterests.parseProfile(raw))
        }
        val partial = """
            [null,42,{"id":"science","weight":"bad"},{"id":"politics","weight":-10},
            {"id":"unknown","weight":100},{"id":"${firstCustom.id}","label":" ","weight":100}]
        """.trimIndent()
        val parsed = ManualInterests.parseProfile(partial)
        assertEquals(ParsedManualInterests(ManualInterests.withWeight(defaults, "politics", 0).filter { it.id in setOf("science", "politics") }), parsed)
    }
}

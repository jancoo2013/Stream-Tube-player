// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import org.junit.Assert.*
import org.junit.Test

class Rec06AdmissionTest {
    private val base = LearningPolicy(true, true, .20, 8, listOf("en", "ru"))
    private fun item(id: String = "video-1", channel: String = "channel-1",
                     title: String = "Quantum physics lecture") =
        RecommendationModel.item(id, channel, title, "", "en", 120, 0)
    private fun snapshot(policy: LearningPolicy = base, generation: Long = 1,
                         blocked: Set<String> = emptySet(), hidden: Set<String> = emptySet()) =
        Rec06AdmissionSnapshot.capture(policy, generation, blocked, hidden)

    @Test fun unrestrictedVerifiedLanguageAndExplicitUnknownPolicy() {
        val s = snapshot()
        val gate = Rec06Admission(s)
        assertTrue(gate.candidateAllowed(s, item(), "en-US"))
        assertTrue(gate.queryAllowed(s, "ru-RU"))
        for (language in listOf(null, "", "und", "fr")) {
            assertFalse(gate.candidateAllowed(s, item(), language))
            assertFalse(gate.queryAllowed(s, language))
        }
        val unknownAllowed = snapshot(base.copy(unknownLanguage = true))
        assertFalse(Rec06Admission(unknownAllowed).candidateAllowed(unknownAllowed, item(), null))
        val unrestricted = snapshot(base.copy(languages = emptyList()))
        assertTrue(Rec06Admission(unrestricted).candidateAllowed(unrestricted, item(), null))
    }

    @Test fun missingClassifierNeverPassesAbsoluteConstraints() {
        for (weight in listOf(0, 100)) {
            val s = snapshot(base.copy(manualTopics = listOf(ManualTopic("science", "Science", weight))))
            val gate = Rec06Admission(s)
            assertFalse(gate.candidateAllowed(s, item(), "en"))
            assertFalse(gate.queryAllowed(s, "en"))
        }
    }

    @Test fun existingManualVetoSurvivesContradictoryNewEvidence() {
        val excluded = snapshot(base.copy(manualTopics = listOf(ManualTopic("science", "Science", 0))))
        assertFalse(Rec06Admission(excluded).candidateAllowed(excluded, item(), "en") { TopicVerdict.OUTSIDE })
        val exclusive = snapshot(base.copy(manualTopics = listOf(ManualTopic("science", "Science", 100))))
        val gate = Rec06Admission(exclusive)
        assertFalse(gate.candidateAllowed(exclusive, item(title = "Cooking recipes"), "en") { TopicVerdict.INSIDE })
        assertTrue(gate.candidateAllowed(exclusive, item(), "en") { TopicVerdict.INSIDE })
    }

    @Test fun exclusionWinsAndOnlyPositiveOutsideEvidencePermits() {
        val s = snapshot(base.copy(manualTopics = listOf(
            ManualTopic("science", "Science", 100), ManualTopic("cooking", "Cooking", 0))))
        val gate = Rec06Admission(s)
        for (verdict in TopicVerdict.entries) {
            val classifier: (String) -> TopicVerdict = { if (it == "science") TopicVerdict.INSIDE else verdict }
            assertEquals(verdict == TopicVerdict.OUTSIDE, gate.queryAllowed(s, "en", classifier))
            assertEquals(verdict == TopicVerdict.OUTSIDE, gate.candidateAllowed(s, item(), "en", classifier))
        }
        assertFalse(gate.candidateAllowed(s, item(title = "Quantum physics cooking recipes"), "en") {
            if (it == "science") TopicVerdict.INSIDE else TopicVerdict.OUTSIDE
        })
    }

    @Test fun stalePolicyGenerationAndExclusionsRejectBothPaths() {
        val s = snapshot()
        val gate = Rec06Admission(s)
        val changes = listOf(snapshot(base.copy(epoch = 9)), snapshot(generation = 2),
            snapshot(base.copy(takeoutRevision = 1)), snapshot(base.copy(personal = false)),
            snapshot(base.copy(learning = false)), snapshot(base.copy(languages = listOf("ru"))),
            snapshot(base.copy(manualTopics = listOf(ManualTopic("science", "Science", 0)))),
            snapshot(blocked = setOf("channel-1")), snapshot(hidden = setOf("video-1")))
        for (current in changes) {
            assertFalse(gate.candidateAllowed(current, item(), "en"))
            assertFalse(gate.queryAllowed(current, "en"))
        }
    }

    @Test fun exclusionsAndDisabledModesApplyEvenWithCurrentSnapshot() {
        val blocked = snapshot(blocked = setOf("channel-1"), hidden = setOf("video-2"))
        val gate = Rec06Admission(blocked)
        assertFalse(gate.candidateAllowed(blocked, item(), "en"))
        assertFalse(gate.candidateAllowed(blocked, item("video-2", "channel-2"), "en"))
        assertTrue(gate.candidateAllowed(blocked, item("video-3", "channel-2"), "en"))
        for (policy in listOf(base.copy(personal = false), base.copy(learning = false))) {
            val s = snapshot(policy)
            assertFalse(Rec06Admission(s).candidateAllowed(s, item(), "en"))
            assertFalse(Rec06Admission(s).queryAllowed(s, "en"))
        }
    }

    @Test fun malformedManualPolicyFailsClosedAndSoftWeightsDoNotExclude() {
        val invalid = snapshot(base.copy(manualTopics = listOf(
            ManualTopic("science", "Science", 100), ManualTopic("cooking", "Cooking", 100))))
        assertFalse(Rec06Admission(invalid).queryAllowed(invalid, "en") { TopicVerdict.INSIDE })
        val ordinary = snapshot(base.copy(manualTopics = listOf(ManualTopic("science", "Science", 5))))
        assertTrue(Rec06Admission(ordinary).candidateAllowed(ordinary, item(), "en"))
    }

    @Test fun captureCopiesMutableInputs() {
        val languages = mutableListOf("en")
        val blocked = mutableSetOf("channel-2")
        val policy = base.copy(languages = languages)
        val s = snapshot(policy, blocked = blocked)
        languages.clear()
        blocked.clear()
        assertEquals(listOf("en"), s.policy.languages)
        assertEquals(setOf("channel-2"), s.blockedChannels)
    }

    @Test fun exhaustiveExclusiveAndTwoExclusionsTruthTable() {
        val s = snapshot(base.copy(manualTopics = listOf(
            ManualTopic("science", "Science", 100),
            ManualTopic("cooking", "Cooking", 0),
            ManualTopic("music", "Music", 0),
            ManualTopic("travel", "Travel", 70))))
        val gate = Rec06Admission(s)
        for (science in TopicVerdict.entries) {
            for (cooking in TopicVerdict.entries) {
                for (music in TopicVerdict.entries) {
                    val evidence: (String) -> TopicVerdict = { id ->
                        when (id) {
                            "science" -> science
                            "cooking" -> cooking
                            "music" -> music
                            else -> throw AssertionError("Unexpected classification request: " + id)
                        }
                    }
                    val expected = science == TopicVerdict.INSIDE &&
                        cooking == TopicVerdict.OUTSIDE && music == TopicVerdict.OUTSIDE
                    val label = "$science/$cooking/$music"
                    assertEquals(label, expected, gate.queryAllowed(s, "en", evidence))
                    assertEquals(label, expected, gate.candidateAllowed(s, item(), "en", evidence))
                }
            }
        }
    }

    @Test fun restoredSettingsCannotReviveOldResultsWhenGenerationChanges() {
        val initial = snapshot(generation = 7)
        val gate = Rec06Admission(initial)
        val changed = snapshot(base.copy(languages = listOf("ru")), generation = 8)
        val restored = snapshot(generation = 9)
        assertTrue(gate.candidateAllowed(initial, item(), "en"))
        for (current in listOf(changed, restored)) {
            assertFalse(gate.candidateAllowed(current, item(), "en"))
            assertFalse(gate.queryAllowed(current, "en"))
        }
        assertTrue(Rec06Admission(restored).candidateAllowed(restored, item(), "en"))
        assertTrue(Rec06Admission(restored).queryAllowed(restored, "en"))
    }

    @Test fun rejectionBeforeClassificationForStaleResultsAndExplicitVetoes() {
        val policy = base.copy(manualTopics = listOf(ManualTopic("science", "Science", 100)))
        val s = snapshot(policy, blocked = setOf("blocked"), hidden = setOf("hidden"))
        val gate = Rec06Admission(s)
        val mustNotClassify: (String) -> TopicVerdict = {
            throw AssertionError("Rejected input reached classifier: " + it)
        }
        assertFalse(gate.candidateAllowed(s, item(channel = "blocked"), "en", mustNotClassify))
        assertFalse(gate.candidateAllowed(s, item(id = "hidden"), "en", mustNotClassify))
        assertFalse(gate.candidateAllowed(s, item(), "fr", mustNotClassify))
        val stale = snapshot(policy, generation = 2, blocked = s.blockedChannels, hidden = s.hiddenVideos)
        assertFalse(gate.candidateAllowed(stale, item(), "en", mustNotClassify))
        assertFalse(gate.queryAllowed(stale, "en", mustNotClassify))
        assertFalse(gate.queryAllowed(s, "fr", mustNotClassify))
    }

    @Test fun duplicateTopicIdsFailClosedEvenWithAffirmativeEvidence() {
        val s = snapshot(base.copy(manualTopics = listOf(
            ManualTopic("science", "Science", 100),
            ManualTopic("science", "Science", 0))))
        val gate = Rec06Admission(s)
        assertFalse(gate.candidateAllowed(s, item(), "en") { TopicVerdict.INSIDE })
        assertFalse(gate.queryAllowed(s, "en") { TopicVerdict.OUTSIDE })
    }

    @Test fun languageVariantsAndUnknownCodesAgreeAcrossAdmissionPaths() {
        val s = snapshot()
        val gate = Rec06Admission(s)
        for (language in listOf("EN-us", " en_GB ", "ru-RU", "ru")) {
            assertTrue(language, gate.candidateAllowed(s, item(), language))
            assertTrue(language, gate.queryAllowed(s, language))
        }
        for (language in listOf("mul", "zxx", "und-US", " ", "fr-CA")) {
            assertFalse(language, gate.candidateAllowed(s, item(), language))
            assertFalse(language, gate.queryAllowed(s, language))
        }
    }
}

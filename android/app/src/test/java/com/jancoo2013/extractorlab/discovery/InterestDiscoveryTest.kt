// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import com.jancoo2013.extractorlab.discovery.DiscoveredInterest.Stage
import com.jancoo2013.extractorlab.discovery.InterestFixtures.event
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterestDiscoveryTest {
    @Test fun newUserAndSkipsHaveNoInterests() {
        val engine = InterestDiscovery()
        assertTrue(engine.snapshot(0).isEmpty())
        repeat(16) { index ->
            assertFalse(engine.record(event(index.toLong(), "skip-$index", "Bicycle repair").copy(
                activeWatchMs = 800, uniqueCoveredMs = 700,
            )))
        }
        assertTrue(engine.snapshot(event(17, "", "").occurredAtMs).isEmpty())
    }

    @Test fun repeatEngagementCannotInventIndependentEvidence() {
        val engine = InterestDiscovery()
        val same = event(0, "same", "Copper casting")
        assertTrue(engine.record(same))
        assertTrue(engine.record(same))
        assertFalse(engine.record(same))
        repeat(7) { engine.record(event(2L + it, "same", "Copper casting")) }
        assertTrue(engine.snapshot(event(10, "", "").occurredAtMs).isEmpty())
    }

    @Test fun evidenceSeparatesEmergingAndPersistentInterest() {
        val engine = InterestDiscovery()
        val first = event(0, "one", "Gnomonic projection")
        val second = event(1, "two", "Gnomonic projection")
        val third = event(5, "three", "Gnomonic projection")
        assertTrue(engine.record(first))
        assertTrue(engine.record(second))
        val emerging = engine.snapshot(second.occurredAtMs).single()
        assertEquals(Stage.EMERGING, emerging.stage)
        engine.record(third)
        val persistent = engine.snapshot(third.occurredAtMs).single()
        assertEquals(Stage.PERSISTENT, persistent.stage)
        assertEquals(emerging.id, persistent.id)
        assertEquals(emerging.label, persistent.label)
        assertTrue(persistent.confidence > emerging.confidence)
        assertTrue(persistent.evidenceStrength > emerging.evidenceStrength)
    }

    @Test fun actualWatchTimeAndCompletionInfluenceRelevance() {
        val short = InterestDiscovery()
        val long = InterestDiscovery()
        for (i in 0..5) {
            val input = event(i * 2L, "watch-$i", "Glass lampworking")
            short.record(input.copy(activeWatchMs = 18_000, uniqueCoveredMs = 16_000))
            long.record(input)
        }
        val now = event(10, "", "").occurredAtMs
        assertTrue(long.snapshot(now).single().relevance > short.snapshot(now).single().relevance)
    }

    @Test fun repeatViewingAddsWeightToAnIndependentlySupportedInterest() {
        val regular = InterestDiscovery()
        val repeated = InterestDiscovery()
        repeat(6) { index ->
            val input = event(2L * index, "repeat-$index", "Glass beadmaking")
            regular.record(input)
            repeated.record(input)
            repeated.record(input)
        }
        val now = event(10, "", "").occurredAtMs
        val withoutRepeat = regular.snapshot(now).single()
        val withRepeat = repeated.snapshot(now).single()
        assertEquals(withoutRepeat.sampledSubjects, withRepeat.sampledSubjects)
        assertTrue(withRepeat.evidenceStrength > withoutRepeat.evidenceStrength)
    }

    @Test fun oneDayBurstIsSuppressedAndDescriptionCanCorroborateAnInterest() {
        val fixtures = InterestFixtures.heldOut()
        val burst = fixtures.single { it.name == "short-lived-curiosity" }
        assertTrue(discover(burst).isEmpty())
        val description = fixtures.single { it.name == "description-entities" }
        assertEquals(listOf("Geodesic dome"), discover(description).map { it.label })
    }

    @Test fun normalizedInflectionsShareStableIdentity() {
        val engine = InterestDiscovery()
        listOf("Резьба по дереву", "Резьбой по дереву", "Резьбе по дереву", "Резьбу по дереву").forEachIndexed { i, text ->
            engine.record(event(i * 2L, "video-$i", text))
        }
        val result = engine.snapshot(event(6, "", "").occurredAtMs)
        assertEquals(listOf("Резьба по дереву"), result.map { it.label })
    }

    @Test fun learnsUnknownSubtopicsWithSharedContext() {
        val fixture = InterestFixtures.practice().first()
        val results = discover(fixture)
        val broad = results.single { it.label == "Fundamental physics" }
        val children = results.filter { it.parentId == broad.id }
        assertEquals(setOf("Quantum gravity", "Quantum information", "Nature of time"), children.map { it.label }.toSet())
        assertEquals(null, broad.parentId)
    }

    @Test fun distinctSharedTermsAndWordOrderDoNotCollapseUnrelatedInterests() {
        val fixture = InterestFixtures.heldOut().single { it.name == "ambiguity" }
        val topics = discover(fixture)
        val transit = topics.single { it.label == "Mercury transit" }
        val barometers = topics.single { it.label == "Mercury barometer" }
        assertNotEquals(transit.id, barometers.id)
        assertFalse(topics.any { it.label == "Mercury" })

        val engine = InterestDiscovery()
        repeat(8) {
            engine.record(event(it * 2L, "x-$it",
                if (it % 2 == 0) "Signal mirrors" else "Mirror signals"))
        }
        assertEquals(setOf("Signal mirrors", "Mirror signals"),
            engine.snapshot(event(14, "", "").occurredAtMs).map { it.label }.toSet())
    }

    @Test fun supportsMixedLanguagesSpellingAndExplicitLocalSignals() {
        val cases = InterestFixtures.heldOut().filter { it.name in setOf("mixed-script", "metalwork", "search-and-library") }
        cases.forEach { fixture ->
            val result = discover(fixture)
            assertEquals(fixture.name, 1, result.count { fixture.expected.single().matches(it.label) })
        }
        val engine = InterestDiscovery()
        listOf("Structural ceramics", "Structural ceramics", "Structrual ceramics", "Structrual ceramics")
            .forEachIndexed { i, title -> engine.record(event(i * 2L, "spelling-$i", title)) }
        val result = engine.snapshot(event(6, "", "").occurredAtMs)
        assertEquals(1, result.count { it.label.endsWith("ceramics") })
    }

    @Test fun unrelatedCommercialDescriptionAndWeakSubscriptionAloneAreSuppressed() {
        val engine = InterestDiscovery()
        repeat(8) { i ->
            val watch = event(i * 2L, "tutorial-$i", "Camera obscura",
                description = "Official channel. Click below for sponsored links and giveaways. https://example.invalid/coupons")
            engine.record(watch)
            engine.record(event(i * 2L, "one-channel", "", Kind.SUBSCRIBE, channel = "Gaming secrets"))
        }
        assertEquals(listOf("Camera obscura"), engine.snapshot(event(14, "", "").occurredAtMs).map { it.label })
    }

    @Test fun discoveryFadesAsSustainedActivityChanges() {
        val (before, after) = InterestFixtures.evolution()
        assertEquals("Gothic calligraphy", discover(before).first().label)
        assertEquals("Verge escapement", discover(after).first().label)
        assertFalse(discover(after).any { it.label == "Gothic calligraphy" })
    }

    @Test fun boundedUpdateIsDeterministicAcrossLargeAndNoisyHistories() {
        for (size in listOf(100, 1000, 10000)) {
            val fixture = InterestFixtures.large(size)
            val results = discover(fixture)
            assertEquals(results, discover(fixture))
            assertTrue(results.size <= 24)
            assertTrue(results.all { it.sampledSubjects <= 24 })
            assertTrue("History size $size", fixture.expected.all { expected -> results.any { expected.matches(it.label) } })
        }
    }

    @Test fun readOnlySnapshotsAndMalformedOrdering() {
        val engine = InterestDiscovery()
        val fixture = InterestFixtures.practice()[1]
        fixture.observations.forEach(engine::record)
        val snapshot = engine.snapshot(fixture.now)
        engine.snapshot(fixture.now + 90 * DISCOVERY_DAY_MS)
        assertEquals(snapshot, engine.snapshot(fixture.now))
        assertTrue(runCatching { engine.record(fixture.observations.first()) }.exceptionOrNull() is IllegalArgumentException)
    }

    private fun discover(fixture: InterestFixture): List<DiscoveredInterest> =
        InterestDiscovery().also { engine -> fixture.observations.forEach(engine::record) }.snapshot(fixture.now)
}

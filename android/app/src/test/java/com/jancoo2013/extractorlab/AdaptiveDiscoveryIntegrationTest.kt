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
class AdaptiveDiscoveryIntegrationTest {
    private val now = 300 * DAY_MS
    private val topics = linkedMapOf(
        "science" to "physics", "philosophy" to "philosophy",
        "technology" to "robotics", "history" to "archaeology",
        "economics" to "inflation", "politics" to "parliament",
        "entertainment" to "comedy", "sports" to "tennis",
        "cooking" to "baking", "travel" to "trekking",
        "gaming" to "minecraft", "motoring" to "motorcycle",
        "crafts" to "woodworking", "nature" to "wildlife",
        "languages" to "vocabulary", "chess" to "chess",
        "mathematics" to "algebra", "medicine" to "cardiology",
        "psychology" to "psychotherapy", "education" to "pedagogy",
        "law" to "jurisprudence", "business" to "marketing",
        "cybersecurity" to "cryptography", "electronics" to "soldering",
        "architecture" to "urbanism", "home_repair" to "plumbing",
        "photography" to "photography", "filmmaking" to "filmmaking",
        "art" to "watercolor", "design" to "typography"
    )
    private fun library(name: String): Library {
        val context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)
        return Library(context, name)
    }
    private fun hit(n: Int, title: String) = LabProvider.Hit(n.toString().padStart(11, '0'),
        title, "Channel", null, 300, -1, null, "UC" + n.toString().padStart(22, '0'), now)
    private fun page(hit: LabProvider.Hit) = LabProvider.SearchResult(listOf(hit), 1, 1, 0, null, null)

    @Test fun actualRefreshServicesAllThirtyConfiguredTopicsWithoutQueryingZero() = runBlocking {
        verifyAllTopics(true)
    }

    @Test fun legacyEngineAlsoServicesAllThirtyConfiguredTopics() = runBlocking {
        verifyAllTopics(false)
    }

    private suspend fun verifyAllTopics(engine2: Boolean) {
        val lib = library("adaptive-discovery-thirty-$engine2.db")
        val preferences = topics.keys.mapIndexed { index, id ->
            ManualTopic(id, id, when (index) { 0 -> 95; 1 -> 40; else -> 5 })
        } + ManualTopic("pets", "Pets", 0)
        lib.change {
            recSetting("engine2", engine2.toString())
            recSetting("languages", "en")
            recSetting("manualTopics", ManualInterests.encode(preferences))
        }
        val calls = mutableListOf<String>()
        repeat(20) { step ->
            val outcome = refreshRecommendations(lib, true, { now + step * 60_000L }, fetchPage = { source, _ ->
                calls.add(source)
                page(hit(calls.size, "The " + (topics[AdaptiveDiscovery.topic(source)] ?: "documentary") + " lesson"))
            })
            assertTrue(outcome.requests <= REFRESH_BUDGET)
        }
        val discovered = calls.mapNotNull(AdaptiveDiscovery::topic).toSet()
        assertEquals(topics.keys, discovered)
        val stored = lib.read { rows("SELECT DISTINCT source FROM rec_cache") { it.getString(0) } }
        assertEquals(topics.keys, stored.mapNotNull(AdaptiveDiscovery::topic).toSet())
    }

    @Test fun recentKnownTopicGeneratesPublicQueryWithoutChangingSliders() = runBlocking {
        val lib = library("adaptive-discovery-recent.db")
        val preferences = listOf(ManualTopic("science", "Science", 95), ManualTopic("pets", "Pets", 0))
        val cooking = hit(101, "The baking recipe")
        lib.change {
            recSetting("engine2", "true")
            recSetting("languages", "en")
            recSetting("manualTopics", ManualInterests.encode(preferences))
            toggle(Shelf.FAVORITES, cooking, now)
        }
        val before = lib.read { policy().manualTopics }
        val requests = mutableListOf<String>()
        refreshRecommendations(lib, true, { now }, fetchPage = { source, _ ->
            requests.add(source)
            page(if (AdaptiveDiscovery.topic(source) == "cooking") hit(102, "The baking recipe tutorial")
                else hit(103, "The physics lecture"))
        })
        assertTrue(requests.any { it.startsWith("recent-topic:en:") && it.endsWith(":cooking") })
        assertEquals(before, lib.read { policy().manualTopics })
        assertTrue(lib.read { rows("SELECT video_id FROM rec_cache WHERE source LIKE 'recent-topic:%'") {
            it.getString(0)
        } }.contains(hit(102, "").id()))
    }
}

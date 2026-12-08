// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking
import com.jancoo2013.extractorlab.RecommendationModel as Model

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportTopicCatalogTest {
    private fun mask(title: String) = ManualInterests.importTopicMask(Model.item("", "", title, null, null, 0, 0))
    private val samples = listOf(
        Triple("mathematics", "Линейная алгебра", "Calculus integrals"),
        Triple("medicine", "Основы кардиологии", "Introduction to cardiology"),
        Triple("psychology", "Когнитивная психология", "Cognitive psychology"),
        Triple("education", "Методика преподавания", "Classroom pedagogy"),
        Triple("law", "Судебная практика", "Jurisprudence explained"),
        Triple("business", "Предпринимательство и стартапы", "Startup marketing"),
        Triple("cybersecurity", "Практическая криптография", "Cryptography fundamentals"),
        Triple("electronics", "Работа транзистора", "Oscilloscope tutorial"),
        Triple("architecture", "Архитектура города", "Architecture and urbanism"),
        Triple("home_repair", "Укладка кафеля", "Drywall renovation"),
        Triple("photography", "Настройки фотокамеры", "Photography aperture"),
        Triple("filmmaking", "Основы видеомонтажа", "Cinematography techniques"),
        Triple("art", "Акварельная живопись", "Watercolor painting"),
        Triple("design", "Типографика в дизайне", "Typography fundamentals"),
        Triple("books", "Современная поэзия", "Literature and poetry"),
        Triple("music", "Уроки игры на гитаре", "Piano techniques"),
        Triple("cinema", "Кинокритика и кинематограф", "Cinema criticism"),
        Triple("fashion", "Как собрать гардероб", "Wardrobe fashion"),
        Triple("beauty", "Основы макияжа", "Skincare routine"),
        Triple("pets", "Воспитание щенка", "Puppy training"),
        Triple("gardening", "Выращивание рассады", "Greenhouse gardening"),
        Triple("geography", "Геология материков", "Geology and minerals"),
        Triple("aviation", "Авиация и аэродинамика", "Aircraft aerodynamics"),
        Triple("military", "История бронетехники", "Military history"),
    )

    @Test fun fortyUniqueTopicsHaveBilingualLabelsQueriesAndDistinctBits() {
        val ids = ManualInterests.importTopicIds(-1L).toList()
        assertEquals(40, ids.size)
        assertEquals(40, ids.toSet().size)
        assertEquals(listOf("science","philosophy","technology","history","economics","politics","entertainment",
            "sports","cooking","travel","gaming","motoring","crafts","nature","languages","chess"), ids.take(16))
        ids.forEachIndexed { index, id ->
            assertEquals(listOf(id), ManualInterests.importTopicIds(1L shl index).toList())
            for (language in listOf("ru", "en")) {
                assertFalse(ManualInterests.importLabel(id, language == "ru").isNullOrBlank())
                assertEquals(2, ManualInterests.importQueries(id, language).filter { it.isNotBlank() }.distinct().size)
            }
        }
    }

    @Test fun newTopicsRecognizeBothLanguages() {
        for ((id, ru, en) in samples) {
            assertTrue("$id / $ru", id in ManualInterests.importTopicIds(mask(ru)).toSet())
            assertTrue("$id / $en", id in ManualInterests.importTopicIds(mask(en)).toSet())
        }
    }

    @Test fun highBitsSurviveAggregationPersistenceAndDiscovery() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val name = "takeout-forty-topics.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val now = 1_800_000_000_000L
        val accumulator = ImportSignalAccumulator(now)
        accumulator.add(TakeoutEvent("sub:a", TakeoutKind.SUBSCRIPTION, null, null, null, mask("Aircraft aerodynamics")))
        accumulator.add(TakeoutEvent("sub:b", TakeoutKind.SUBSCRIPTION, null, null, null, mask("Military history")))
        val topics = accumulator.build().topics
        assertTrue("Aviation aggregate missing: ${topics.keys}", "aviation" in topics)
        assertTrue("Military aggregate missing: ${topics.keys}", "military" in topics)
        library.change {
            recSetting("languages", "en")
            applyTakeout(TakeoutPreview(mapOf(TakeoutKind.SUBSCRIPTION to 2), 0, 0, topics), TakeoutMode.MERGE)
        }
        LibraryDb(context, name).use { db ->
            assertEquals("Aggregate persistence", topics, db.learned(now, true).imported.topics)
        }
        // The English-only policy rejects ambiguous Latin-script titles without language evidence.
        // Use titles that the real language detector can identify, and keep a negative control.
        assertEquals("en", ContentLanguages.infer("Aircraft aerodynamics explained", null))
        assertEquals("en", ContentLanguages.infer("Military history explained", null))
        assertNull(ContentLanguages.infer("Aircraft aerodynamics", null))
        val sources = mutableListOf<String>()
        refreshRecommendations(library, false, { now }, fetch = { source ->
            sources += source
            val hits = listOf(
                LabProvider.Hit("aviation001", "Aircraft aerodynamics explained", "Editorial", null, 850, -1, null, null, now),
                LabProvider.Hit("military001", "Military history explained", "Editorial", null, 850, -1, null, null, now),
                LabProvider.Hit("unknown0001", "Aircraft aerodynamics", "Editorial", null, 850, -1, null, null, now)
            )
            LabProvider.SearchResult(hits, hits.size, hits.size, 0, null, null)
        }, importRevision = library.read { policy().takeoutRevision })
        assertTrue("Aviation discovery missing: $sources", sources.any { it.endsWith(":aviation") })
        assertTrue("Military discovery missing: $sources", sources.any { it.endsWith(":military") })
        val ids = library.read { recommendations(now = now).rows.map { it.hit.id() }.toSet() }
        assertTrue("Aviation recommendation missing: $ids", "aviation001" in ids)
        assertTrue("Military recommendation missing: $ids", "military001" in ids)
        assertFalse("Unknown language must remain excluded", "unknown0001" in ids)
    }
}

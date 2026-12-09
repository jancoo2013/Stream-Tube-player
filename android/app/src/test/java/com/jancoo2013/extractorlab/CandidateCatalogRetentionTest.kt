package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test

class CandidateCatalogRetentionTest {
    @Test fun rotatesFamiliesAndSourcesBeforeTakingMoreFromOneSource() {
        val rows = listOf(
            CatalogAssociation(1, "related:a"),
            CatalogAssociation(2, "related:a"),
            CatalogAssociation(3, "related:b"),
            CatalogAssociation(4, "related:b"),
            CatalogAssociation(5, "public:overview"),
            CatalogAssociation(6, "public:overview"),
            CatalogAssociation(7, "import-topic:en:science"),
            CatalogAssociation(8, "manual:en:science:q")
        )
        val removed = CandidateCatalogRetention.evictions(rows, 6)
        assertEquals(listOf(2L, 4L), removed)
    }

    @Test fun capIsDeterministicAndUnusedFamilyCapacityIsRedistributed() {
        val rows = (0 until 50).flatMap { source ->
            (0 until 40).map { index ->
                CatalogAssociation(source * 40L + index, "topic:$source")
            }
        } + listOf(CatalogAssociation(2001L, "public:overview"))
        val removed = CandidateCatalogRetention.evictions(rows)
        assertEquals(rows.size - REC_CATALOG_MAX_ROWS, removed.size)
        assertEquals(removed, CandidateCatalogRetention.evictions(rows))
        assertFalse(2001L in removed)
        val retained = rows.filterNot { it.rowId in removed.toSet() }
        assertEquals(51, retained.map { it.source }.distinct().size)
        val associationsPerTopic = (REC_CATALOG_MAX_ROWS - 1) / 50
        assertTrue(retained.filter { it.source.startsWith("topic:") }
            .groupingBy { it.source }.eachCount().values.all { it in associationsPerTopic..(associationsPerTopic + 1) })
    }

    @Test fun smallAndEmptyCatalogsDoNotLoseAssociations() {
        val row = CatalogAssociation(1L, "topic:science")
        assertTrue(CandidateCatalogRetention.evictions(emptyList()).isEmpty())
        assertTrue(CandidateCatalogRetention.evictions(listOf(row)).isEmpty())
        assertEquals(listOf(1L), CandidateCatalogRetention.evictions(listOf(row), 0))
    }
}

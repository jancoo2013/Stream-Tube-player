package com.jancoo2013.extractorlab

// Bounds apply to source-video associations, not to distinct videos. A video may
// legitimately belong to multiple sources; eligibility is checked before deduplication.
internal const val REC_CATALOG_MAX_ROWS = 1800
internal const val REC_CATALOG_SOURCE_LIMIT = 40
internal const val REC_CATALOG_PAGED_SOURCE_LIMIT = 160
internal const val REC_CATALOG_TTL_DAYS = 14L

internal data class CatalogAssociation(val rowId: Long, val source: String)

internal object CandidateCatalogRetention {
    // The caller supplies newest sources first, preserving page order within a source.
    // Round across sources within each family, then across families. A large number
    // of related-video seeds must not crowd out public, manual or imported discovery.
    fun evictions(
        ordered: List<CatalogAssociation>,
        limit: Int = REC_CATALOG_MAX_ROWS
    ): List<Long> {
        require(limit >= 0)
        val families = ordered.groupBy { family(it.source) }
        val queues = families.values.map { familyRows ->
            interleave(familyRows.groupBy { it.source }.values.toList())
        }
        val retained = interleave(queues).take(limit).mapTo(hashSetOf()) { it.rowId }
        return ordered.filterNot { it.rowId in retained }.map { it.rowId }
    }

    private fun family(source: String): String = when (val name = source.substringBefore(':')) {
        "public", "manual", "import-topic", "recent-topic", "topic", "channel", "related", "semantic-cache" -> name
        else -> "other"
    }

    private fun <T> interleave(groups: List<List<T>>): List<T> = buildList {
        val active = java.util.ArrayDeque(groups.map { it.iterator() }.filter { it.hasNext() })
        while (active.isNotEmpty()) {
            val iterator = active.removeFirst()
            add(iterator.next())
            if (iterator.hasNext()) active.addLast(iterator)
        }
    }
}

internal fun LibraryDb.trimCandidateCatalog(now: Long) {
    execute("DELETE FROM rec_cache WHERE fetched<?", now - REC_CATALOG_TTL_DAYS * DAY_MS)
    val count = rows("SELECT count(*) FROM rec_cache") { it.getInt(0) }.single()
    if (count <= REC_CATALOG_MAX_ROWS) return
    val associations = rows("SELECT rowid,source FROM rec_cache ORDER BY fetched DESC,rowid ASC") {
        CatalogAssociation(it.getLong(0), it.getString(1))
    }
    // Stay below SQLite's bind-variable limit even when upgrading an older cache.
    for (chunk in CandidateCatalogRetention.evictions(associations).chunked(200)) {
        val placeholders = chunk.joinToString(",") { "?" }
        execute("DELETE FROM rec_cache WHERE rowid IN ($placeholders)", *chunk.toTypedArray())
    }
}

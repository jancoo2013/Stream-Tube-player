// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal enum class TakeoutMode { MERGE, REPLACE_LEARNED }

/**
 * Store aggregate topic weights and, only with explicit consent, public channel
 * IDs and names in the ordinary subscription library. With separate opt-in, keep
 * keyed watch membership fingerprints, never raw watch/search records, video IDs,
 * credentials or historical timestamps.
 */
internal fun LibraryDb.hasTakeout() =
    rows("SELECT 1 FROM rec_import_topics LIMIT 1") { true }.isNotEmpty() ||
        rows("SELECT 1 FROM rec_import_watch LIMIT 1") { true }.isNotEmpty()

/** Runs inside the Library FIFO transaction; manual interest settings are untouched. */
internal fun LibraryDb.applyTakeout(preview: TakeoutPreview, mode: TakeoutMode,
    importSubscriptions: Boolean = false, excludeImportedWatches: Boolean = false): Int {
    val topics = preview.topics
    val channels = if (importSubscriptions) preview.subscriptions.filter { NetworkPolicy.validChannelId(it.id) } else emptyList()
    if (topics.isEmpty() && channels.isEmpty() && !(excludeImportedWatches && preview.watchIds.size > 0))
        throw TakeoutException(TakeoutIssue.EMPTY)
    val knownTopics = ManualInterests.importTopicIds(-1).toSet()
    val changesBefore = rows("SELECT total_changes()") { it.getLong(0) }.single()
    if (topics.isNotEmpty() && mode == TakeoutMode.REPLACE_LEARNED) {
        advanceEpoch()
        execute("DELETE FROM rec_import_topics")
        clearImportedWatchIndex()
        replaceLearnedEvidence()
    }
    for ((topic, weight) in topics) {
        require(topic in knownTopics)
        execute("""INSERT INTO rec_import_topics(topic,recent,long_term)
            VALUES(?,?,?) ON CONFLICT(topic) DO UPDATE SET
            recent=max(rec_import_topics.recent,excluded.recent),
            long_term=max(rec_import_topics.long_term,excluded.long_term)
            WHERE excluded.recent>rec_import_topics.recent OR excluded.long_term>rec_import_topics.long_term""",
            topic, weight.recent.coerceIn(0.0,4.0), weight.longTerm.coerceIn(0.0,6.0))
    }
    if (excludeImportedWatches) mergeImportedWatchIndex(preview.watchIds)
    if (rows("SELECT total_changes()") { it.getLong(0) }.single() != changesBefore) takeoutChanged()
    val before = rows("SELECT count(*) FROM subscriptions") { it.getInt(0) }.single()
    for (channel in channels.distinctBy { it.id }) {
        val name = channel.name?.filterNot { it.isISOControl() }?.trim()?.take(160)?.takeIf { it.isNotBlank() }
        execute("INSERT OR IGNORE INTO subscriptions(id,name,avatar) VALUES(?,?,NULL)", channel.id, name ?: channel.id)
    }
    return rows("SELECT count(*) FROM subscriptions") { it.getInt(0) }.single() - before
}

internal fun LibraryDb.removeTakeout() {
    execute("DELETE FROM rec_import_topics")
    clearImportedWatchIndex()
    takeoutChanged()
}

private fun LibraryDb.takeoutChanged() {
    invalidateImportedWatchIndex()
    execute("""INSERT INTO settings VALUES('rec.takeoutRevision','1')
        ON CONFLICT(name) DO UPDATE SET value=CAST(value AS INTEGER)+1""")
    execute("DELETE FROM rec_cache WHERE source GLOB 'import-*'")
    execute("DELETE FROM rec_requests WHERE source GLOB 'import-*'")
    pruneUnusedVideos()
}

/** No raw event-level Takeout data is available after import. */
internal fun LibraryDb.calculateImportedSignals(): ImportedSignals {
    val categories = rows("SELECT topic,recent,long_term FROM rec_import_topics ORDER BY topic") { c ->
        c.getString(0) to ImportedWeight(c.getDouble(1), c.getDouble(2))
    }.toMap().filterKeys { ManualInterests.importQueries(it, "en").isNotEmpty() }
    return ImportedSignals(categories)
}

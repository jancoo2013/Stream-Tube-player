// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

// Small local cache; no new requests and no retention for unreferenced videos.
internal const val REC_TOPIC_METADATA_LIMIT = 256
internal const val REC_TOPIC_METADATA_TTL = DAY_MS

internal fun LibraryDb.clearTopicMetadata() = execute("DELETE FROM rec_topic_metadata")

internal fun LibraryDb.pruneTopicMetadataReferences() {
    execute("""DELETE FROM rec_topic_metadata WHERE
        NOT EXISTS (SELECT 1 FROM videos v WHERE v.id=rec_topic_metadata.video_id AND v.title=rec_topic_metadata.title)
        OR (NOT EXISTS (SELECT 1 FROM rec_cache WHERE video_id=rec_topic_metadata.video_id)
        AND NOT EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=rec_topic_metadata.video_id)
        AND NOT EXISTS (SELECT 1 FROM feed WHERE video_id=rec_topic_metadata.video_id))""")
}

internal fun LibraryDb.storeTopicMetadata(hitId: String, evidence: Rec06FullMetadata?, epoch: Long, now: Long) {
    val p = policy()
    if (!p.engine2Active() || p.epoch != epoch || now < 0 || !NetworkPolicy.validId(hitId)) return
    // A newer inspection without valid evidence invalidates the older snapshot.
    execute("DELETE FROM rec_topic_metadata WHERE video_id=? AND fetched_ms<=?",hitId,now)
    if (evidence != null && evidence.videoId() == hitId) {
        execute("""INSERT OR IGNORE INTO rec_topic_metadata(video_id,title,description,fetched_ms,epoch)
            SELECT id,?,?,?,? FROM videos WHERE id=? AND title=?
            AND (EXISTS (SELECT 1 FROM rec_cache WHERE video_id=videos.id)
            OR EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=videos.id)
            OR EXISTS (SELECT 1 FROM feed WHERE video_id=videos.id))""",
            evidence.title(),evidence.description(),now,epoch,hitId,evidence.title())
    }
    execute("DELETE FROM rec_topic_metadata WHERE fetched_ms<? OR fetched_ms>? OR epoch<>?",
        (now-REC_TOPIC_METADATA_TTL).coerceAtLeast(0),now,epoch)
    pruneTopicMetadataReferences()
    execute("""DELETE FROM rec_topic_metadata WHERE video_id IN
        (SELECT video_id FROM rec_topic_metadata ORDER BY fetched_ms DESC,video_id LIMIT -1 OFFSET $REC_TOPIC_METADATA_LIMIT)""")
}

internal fun LibraryDb.topicMetadata(id: String, title: String?, now: Long): Rec06FullMetadata? {
    val p = policy()
    if (!p.engine2Active() || title.isNullOrBlank() || now < 0) return null
    return rows("""SELECT m.title,m.description FROM rec_topic_metadata m JOIN videos v ON v.id=m.video_id
        WHERE m.video_id=? AND m.title=? AND v.title=m.title AND m.epoch=?
        AND m.fetched_ms BETWEEN ? AND ?
        AND (EXISTS (SELECT 1 FROM rec_cache WHERE video_id=m.video_id)
        OR EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=m.video_id)
        OR EXISTS (SELECT 1 FROM feed WHERE video_id=m.video_id))""",
        id,title,p.epoch.toString(),(now-REC_TOPIC_METADATA_TTL).coerceAtLeast(0).toString(),now.toString()) {
        Rec06FullMetadata.capture(id,id,it.getString(0),it.getString(1),true)
    }.singleOrNull()
}

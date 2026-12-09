// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

/** Hard admission is independent of the ranking engine and learning switches. */
internal data class RecommendationExclusions(
    val videos: Set<String> = emptySet(), val channels: Set<String> = emptySet()
) {
    fun allows(id: String, channelIds: Iterable<String?>, requireKnownChannel: Boolean = true): Boolean {
        if (!NetworkPolicy.validId(id) || id in videos) return false
        val known = channelIds.filterNotNull().filter(NetworkPolicy::validChannelId)
        return known.none { it in channels } && (!requireKnownChannel || channels.isEmpty() || known.isNotEmpty())
    }
    fun allows(hit: LabProvider.Hit, requireKnownChannel: Boolean = true): Boolean =
        allows(hit.id(), listOf(hit.channelId()), requireKnownChannel)
    fun allowsSource(source: String): Boolean = when {
        source.startsWith("channel:") -> source.substringAfter(':') !in channels
        source.startsWith("related:") -> source.substringAfter(':') !in videos
        else -> true
    }
}

internal data class RecommendationFeedbackState(
    val revision: Long = 0, val exclusions: RecommendationExclusions = RecommendationExclusions()
)

internal data class ExclusionUndo(val kind: String, val id: String, val generation: Long)

internal fun LibraryDb.recommendationExclusions(): RecommendationExclusions {
    val rows = exclusions()
    return RecommendationExclusions(rows.filter { it.first == "video" }.map { it.second }.toSet(),
        rows.filter { it.first == "channel" }.map { it.second }.toSet())
}

internal fun LibraryDb.admitsAutomaticVideo(hit: LabProvider.Hit, requireKnownChannel: Boolean = true): Boolean {
    val known = rows("SELECT channel_id FROM videos WHERE id=?", hit.id()) { it.getString(0) }.firstOrNull()
    return recommendationExclusions().allows(hit.id(), listOf(hit.channelId(), known), requireKnownChannel)
}

/** A receipt refers only to the last exclusion mutation, never to an older re-created exclusion. */
internal fun LibraryDb.excludeRecommendation(hit: LabProvider.Hit, channel: Boolean): ExclusionUndo? {
    val id = if (channel) hit.channelId()?.takeIf(NetworkPolicy::validChannelId) ?: return null else hit.id()
    val kind = if (channel) "channel" else "video"
    val before = exclusionGeneration
    if (channel) exclude(kind, id, hit.channel() ?: id) else rejectVideo(hit)
    return if (exclusionGeneration != before) ExclusionUndo(kind, id, exclusionGeneration) else null
}

internal fun LibraryDb.undoRecommendation(receipt: ExclusionUndo): Boolean {
    if (receipt.generation != exclusionGeneration) return false
    return restoreRecommendation(receipt.kind, receipt.id)
}

internal fun LibraryDb.restoreRecommendation(kind: String, id: String): Boolean {
    require(kind == "video" || kind == "channel")
    if (rows("SELECT 1 FROM rec_exclusions WHERE kind=? AND id=?", kind, id) { true }.isEmpty()) return false
    execute("DELETE FROM rec_exclusions WHERE kind=? AND id=?", kind, id)
    markFeedbackChanged(exclusion = true)
    return true
}

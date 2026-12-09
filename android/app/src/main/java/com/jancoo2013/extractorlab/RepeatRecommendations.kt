// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal fun LibraryDb.confirmedWatchCounts(): Map<String, Int> =
    rows("SELECT video_id,count(*) FROM rec_watch_sessions WHERE viewing_calibrated=1 GROUP BY video_id") {
        it.getString(0) to it.getInt(1)
    }.toMap()

internal fun LibraryDb.legacyWatchedIds(): Set<String> =
    rows("SELECT DISTINCT video_id FROM rec_watch_sessions WHERE viewing_calibrated=0") { it.getString(0) }.toSet()

/** Restore the 5% prefix bound after combining independently ranked refresh tiers. */
internal fun mergeRepeatLimitedRows(input: List<RecRow>, limit: Int = 60): List<RecRow> {
    val unique = input.distinctBy { it.hit.id() }
    val fresh = ArrayDeque(unique.filterNot { it.repeatWatch })
    val repeat = ArrayDeque(unique.filter { it.repeatWatch })
    return buildList {
        while (size < limit) {
            if ((size + 1) % 20 == 0 && repeat.isNotEmpty()) add(repeat.removeFirst())
            else if (fresh.isNotEmpty()) add(fresh.removeFirst())
            else break
        }
    }
}

package com.jancoo2013.extractorlab

/**
 * Rotate eligible, already ranked recommendations without changing membership.
 * The previous leader refers to the actually displayed page, not a reconstruction
 * from a cache that may have changed during discovery.
 */
internal fun <T> rotateRecommendationRows(
    rows: List<T>, refresh: Int, pageSize: Int = 10,
    isPreviousFirst: (T) -> Boolean = { false }
): List<T> {
    if (rows.size <= 1 || refresh <= 0 || pageSize <= 0) return rows
    // A short feed still has alternatives even when it cannot fill a new page.
    val step = if (rows.size <= pageSize) 1 else pageSize
    val offset = ((refresh.toLong() * step) % rows.size).toInt()
    val rotated = rows.drop(offset) + rows.take(offset)
    // A changed ranking or wraparound can otherwise put the previous leader first.
    return if (isPreviousFirst(rotated.first())) rotated.drop(1) + rotated.take(1)
        else rotated
}

/** Change the first card within the leading results when discovery kept the same leader. */
internal fun <T> rotateImportedRecommendationRows(rows: List<T>, isPreviousFirst: (T) -> Boolean): List<T> =
    if (rows.size > 1 && isPreviousFirst(rows.first())) listOf(rows[1], rows[0]) + rows.drop(2) else rows

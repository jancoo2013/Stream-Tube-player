// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal fun LearningPolicy.engine2Active() = engine2 && personal && learning
internal fun LearningPolicy.hasAbsoluteRules() = manualTopics.any { it.weight == 0 || it.weight == 100 }

/** Resolved audio language when known, otherwise inferred title language; absolute topics are evaluated per video. */
internal fun LearningPolicy.admitsRecommendationLanguage(language: String?): Boolean =
    !engine2Active() || languages.isEmpty() || language in languages

/** Reject an old experimental recommendation plan even after an ABA preference change. */
internal fun recommendationScopeCurrent(planned: LearningPolicy, current: LearningPolicy,
                                        plannedRevision: Long, currentRevision: Long): Boolean =
    if (planned.engine2Active() || current.engine2Active())
        planned == current && plannedRevision == currentRevision
    else true

/** Immutable UI/queue capture; legacy revision churn does not invalidate explicit selections. */
internal data class RecommendationStamp(val policy: LearningPolicy, val revision: Long) {
    fun current(currentPolicy: LearningPolicy?, currentRevision: Long): Boolean =
        currentPolicy != null && policy == currentPolicy &&
            recommendationScopeCurrent(policy,currentPolicy,revision,currentRevision)
}

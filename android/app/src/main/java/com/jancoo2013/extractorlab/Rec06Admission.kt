// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.SemanticPolicy
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import com.jancoo2013.extractorlab.discovery.semantic.semanticLanguageCode

/**
 * REC-06 preflight: admission contract for NEW semantic/graph results only.
 * The production caller must capture policy, exclusions and source generation atomically
 * on its serialized owner, and re-read them before each emission or extractor call.
 * A generation change is required for source removals/replay even if rec.epoch is unchanged.
 */
internal data class Rec06AdmissionSnapshot private constructor(
    val policy: LearningPolicy,
    val sourceGeneration: Long,
    val blockedChannels: Set<String>,
    val hiddenVideos: Set<String>,
) {
    companion object {
        fun capture(policy: LearningPolicy, sourceGeneration: Long,
                    blockedChannels: Set<String> = emptySet(),
                    hiddenVideos: Set<String> = emptySet()) =
            Rec06AdmissionSnapshot(
                policy.copy(languages = policy.languages.toList(), manualTopics = policy.manualTopics.toList()),
                sourceGeneration, blockedChannels.toSet(), hiddenVideos.toSet())
    }
}

/**
 * Additional veto, not a classifier or replacement for the existing recommendation policy.
 * The supplied verdict must be independently established for the exact candidate/query,
 * never inferred from rank, source, alias, graph edge, or absence of a keyword match.
 */
internal class Rec06Admission(private val captured: Rec06AdmissionSnapshot) {
    private val policy = captured.policy
    private val preferences = policy.manualTopics.map { SemanticPreference(it.id, it.weight) }
    // Invalid manual settings fail closed instead of throwing during recommendation generation.
    private val semantic = runCatching { SemanticPolicy(policy.languages, preferences) }.getOrNull()

    private fun active(current: Rec06AdmissionSnapshot): Boolean =
        policy.personal && policy.learning && current == captured && semantic != null

    private fun languageAllowed(language: String?): Boolean {
        val code = language?.let(::semanticLanguageCode)?.takeIf { it.isNotBlank() && it !in setOf("und", "mul", "zxx") }
        // Candidate admission uses known spoken language first, then the title fallback.
        // A selected language still requires a matching code; unknown remains ineligible.
        return semantic?.languageAllowed(code) == true
    }

    fun candidateAllowed(
        current: Rec06AdmissionSnapshot,
        item: RecommendationModel.Item,
        verifiedLanguage: String?,
        verdict: (String) -> TopicVerdict = { TopicVerdict.UNCERTAIN },
    ): Boolean {
        return metadataCandidateAllowed(current,item,verifiedLanguage) && semantic?.permits(verdict) == true
    }

    /** Production compatibility: apply slider constraints to classified metadata per video.
     * No claim that absence of a match proves absence of a topic in the actual content. */
    fun metadataCandidateAllowed(current: Rec06AdmissionSnapshot, item: RecommendationModel.Item,
                                 titleLanguage: String?): Boolean =
        active(current) && item.id().isNotBlank() && item.id() !in captured.hiddenVideos &&
            item.channel() !in captured.blockedChannels &&
            (captured.blockedChannels.isEmpty() || item.channel().isNotBlank()) &&
            languageAllowed(titleLanguage) && ManualInterests.allowed(item,policy.manualTopics)

    /** Public query provenance is checked separately. Exclusive topics use explicit topic sources. */
    fun metadataQueryAllowed(current: Rec06AdmissionSnapshot, titleLanguage: String?): Boolean =
        active(current) && languageAllowed(titleLanguage) && policy.manualTopics.none { it.weight == 100 }


    // Public wording provenance and the existing request quota are separate required checks.
    // This gate alone never authorizes an outbound request.
    fun queryAllowed(
        current: Rec06AdmissionSnapshot,
        verifiedLanguage: String?,
        verdict: (String) -> TopicVerdict = { TopicVerdict.UNCERTAIN },
    ): Boolean = active(current) && languageAllowed(verifiedLanguage) &&
        semantic?.permits(verdict) == true
}

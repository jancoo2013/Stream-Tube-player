// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

internal object AudioChoices {
    fun tracks(choices: List<LabProvider.Candidate>) = choices.distinctBy { it.audioKey() }
        .sortedWith(compareBy({ it.audio() == null }, { it.audioType() == "DESCRIPTIVE" }, { it.audioType() != "ORIGINAL" }, { it.audioLanguage().isBlank() }))
    fun forTrack(choices: List<LabProvider.Candidate>, key: String) =
        choices.filter { it.audioKey() == key }.sortedByDescending { QualityOrder.height(it.label()) }
    fun defaultTrack(choices: List<LabProvider.Candidate>, languages: List<String>): LabProvider.Candidate? {
        val all = tracks(choices)
        val spoken = all.filter { it.audioType() != "DESCRIPTIVE" }
        for (language in languages) spoken.firstOrNull { it.audioLanguage() == language }?.let { return it }
        return spoken.firstOrNull { it.audioType() == "ORIGINAL" }
            ?: spoken.firstOrNull { it.audio() != null } ?: spoken.firstOrNull() ?: all.firstOrNull()
    }
    fun quality(choices: List<LabProvider.Candidate>, key: String, height: Int, label: String? = null): LabProvider.Candidate? {
        val options = forTrack(choices, key)
        return options.firstOrNull { it.label() == label }
            ?: options.getOrNull(QualityOrder.defaultIndex(options.map { it.label() }, height))
    }
    fun initial(choices: List<LabProvider.Candidate>, languages: List<String>, height: Int): LabProvider.Candidate? =
        defaultTrack(choices, languages)?.let { quality(choices, it.audioKey(), height) }
    fun recover(choices: List<LabProvider.Candidate>, old: LabProvider.Candidate): LabProvider.Candidate? {
        val height = QualityOrder.height(old.label()).takeIf { it > 0 } ?: 1080
        val compatible = choices.filter { it.audioLanguage() == old.audioLanguage() && it.audioType() == old.audioType() }
        quality(compatible, old.audioKey(), height, old.label())?.let { return it }
        if (old.audioLanguage().isBlank()) return null
        val replacement = tracks(compatible).firstOrNull() ?: return null
        return quality(compatible, replacement.audioKey(), height, old.label())
    }
    fun label(track: LabProvider.Candidate): String {
        val language = track.audioLanguage()
        val name = ContentLanguages.labels[language] ?: language.takeIf { it.isNotBlank() } ?: "Язык не указан"
        val kind = when (track.audioType()) {
            "ORIGINAL" -> "оригинал"
            "DUBBED" -> "дубляж"
            "DESCRIPTIVE" -> "аудиоописание"
            "SECONDARY" -> "дополнительная"
            else -> ""
        }
        return if (track.audio() == null) "Встроенная дорожка · язык не указан"
            else listOf(name, kind, track.audioName()).filter { it.isNotBlank() }.distinct().joinToString(" · ")
    }
    private fun languageCode(value: String): String? = value.trim().lowercase(java.util.Locale.ROOT)
        .substringBefore('-').substringBefore('_').let { if (it == "iw") "he" else it }
        .takeIf { it.matches(Regex("[a-z]{2,3}")) && it !in setOf("und", "mul", "zxx") }

    fun evidence(choices: List<LabProvider.Candidate>): String? {
        val known = tracks(choices).filter { it.audioType() != "DESCRIPTIVE" && it.audio() != null }
            .mapNotNull { languageCode(it.audioLanguage()) }.distinct()
        return if (known.isEmpty()) null else "audio:" + known.joinToString(",")
    }
    fun languages(evidence: String?): List<String> = if (evidence?.startsWith("audio:") == true)
        evidence.removePrefix("audio:").split(',').mapNotNull(::languageCode).distinct() else emptyList()

    // A known nonpreferred spoken language must not be overridden by a matching title.
    // Without track metadata, retain the existing conservative title heuristic.
    fun recommendationLanguage(title: String?, evidence: String?, policy: LearningPolicy): String? =
        best(evidence, policy) ?: ContentLanguages.recommendationTitle(title)
    fun best(evidence: String?, policy: LearningPolicy): String? {
        val known = languages(evidence)
        return policy.languages.firstOrNull { it in known } ?: known.firstOrNull()
    }
}

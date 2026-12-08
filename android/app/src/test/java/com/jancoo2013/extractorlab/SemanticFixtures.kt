// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.DISCOVERY_DAY_MS
import com.jancoo2013.extractorlab.discovery.DiscoveredInterest
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText
import com.jancoo2013.extractorlab.discovery.semantic.SemanticText

internal object SemanticFixtures {
    const val DAY = DISCOVERY_DAY_MS

    data class JudgedVideo(
        val case: String,
        val title: String,
        val grade: Int,
        val description: String = "",
        val language: String = "en",
    ) {
        fun text() = PublicVideoText(title, description, language = language)
    }

    data class Domain(
        val name: String,
        val seed: String,
        val narrower: String,
        val related: String,
        val secondary: String,
        val bridge: String,
        val contextA: String,
        val contextB: String,
        val neighborWrongSense: String,
        val unrelated: String,
        val channel: String,
        val russian: String? = null,
        val variant: String = seed,
    ) {
        fun observations(): List<LocalInterestObservation> {
            val titles = listOf(
                seed, seed, seed, seed,
                "$seed | $narrower", "$narrower | $seed", narrower, narrower,
                "$seed | $related", "$related | $seed", related, related, related,
                "$seed | $secondary", "$secondary | $seed", "$seed | $secondary",
                secondary, secondary, secondary, secondary, secondary, secondary,
                "$seed | $contextA | $contextB", "$contextB | $seed | $contextA",
                "$bridge | $contextA | $contextB", "$contextA | $bridge | $contextB",
                "$neighborWrongSense | $contextA", "$contextA | $neighborWrongSense", unrelated, unrelated,
            ) + (russian?.let { listOf("$seed = $it", "$it = $seed", "$seed = $it", "$it = $seed",
                "$seed = $it", "$it = $seed", "$seed = $it", "$it = $seed", "$seed = $it", "$it = $seed",
                "$seed = $it", "$it = $seed", "$seed = $it", "$it = $seed") }.orEmpty())
            return titles.mapIndexed { i, title ->
                favorite("$name-$i", (i + 1) * DAY, title,
                    channel = if (title == seed || title.contains(narrower)) channel else "")
            }
        }

        fun videos(): List<JudgedVideo> = listOf(
            JudgedVideo("exact", "$seed: calibration notes", 3),
            JudgedVideo("variation", "$variant | revised readings", 3),
            JudgedVideo("subtopic", "$narrower: intermediate techniques", 2),
            JudgedVideo("related", "$related: independent observations", 2),
            JudgedVideo("exploration", "$secondary: practical considerations", 1),
            JudgedVideo("shared-context", "$bridge: field measurements", 2),
            JudgedVideo("ambiguous-context", "$neighborWrongSense: field measurements", 0),
            JudgedVideo("generic", "Unbelievable secret revealed", 0),
            JudgedVideo("stuffed-description", unrelated, 0, "$seed $narrower $related $bridge"),
            JudgedVideo("unrelated", "$unrelated: workshop demonstration", 0),
        ) + russian?.let { listOf(JudgedVideo("translation", "$it: полевые измерения", 3, language = "ru")) }.orEmpty()

        // Human annotations. A bilingual pair has one concept. Related phrases are separate concepts.
        fun queryConcepts(): List<Set<String>> = listOf(
            setOfNotNull(seed, russian), setOf(narrower), setOf(related), setOf(secondary), setOf(channel),
            setOf(contextA), setOf(contextB), setOf(bridge),
        ).map { phrases -> phrases.mapTo(HashSet()) { key(it) } }
    }

    val development = listOf(
        Domain("clocks", "verge escapement", "foliot regulator", "crown wheel", "lantern pinion",
            "balance oscillator", "clockwork motion", "tooth engagement", "engine tooth repair",
            "mountain trail", "horology workshop", variant = "verge escapements"),
        Domain("physics", "quantum gravity", "loop quantization", "emergent spacetime", "quantum geometry",
            "holographic duality", "causal structure", "boundary degrees", "regional planning",
            "retirement funds", "theoretical physics", variant = "quantum gravities"),
    )

    // New domains, contexts, search expectations and bilingual pairs. No fixture is fit on these rows.
    val evaluation = listOf(
        Domain("stone", "shell limestone", "capillary absorption", "fossil aggregate", "lime render",
            "masonry porosity", "material testing", "water transfer", "fluid transfer pump",
            "desktop computing", "stone conservation", "ракушечный известняк", "shell limestones"),
        Domain("orchard", "apple grafting", "cambium alignment", "scion propagation", "orchard rootstock",
            "bud union", "bark contact", "callus growth", "contact dermatitis",
            "apple smartphone accessories", "heritage orchard"),
        Domain("navigation", "pulsar navigation", "arrival timing", "stellar positioning", "atomic clocks",
            "celestial localization", "phase drift", "signal geometry", "drift racing",
            "camping trailer", "space navigation", variant = "pulsar navigations"),
        Domain("ceramics", "kiln firing", "reduction atmosphere", "glaze maturation", "raku cooling",
            "ceramic sintering", "thermal gradient", "heat flux", "gradient descent",
            "employee firing", "pottery studio", "печной обжиг"),
        Domain("sound", "binaural recording", "dummy head", "spatial microphone", "pinna response",
            "acoustic imaging", "ear geometry", "phase delay", "construction ear protection",
            "piano sheet music", "field acoustics", variant = "binaural recordings"),
    )

    fun favorite(id: String, time: Long, title: String, description: String = "", channel: String = "") =
        LocalInterestObservation(LocalInterestObservation.Kind.FAVORITE, time, id, title, description, channel)

    fun interest(label: String, parent: String? = null, emerging: Boolean = false): DiscoveredInterest =
        DiscoveredInterest(label, label, parent, key(label).split(' '),
            if (emerging) DiscoveredInterest.Stage.EMERGING else DiscoveredInterest.Stage.PERSISTENT,
            0.8, 0.8, 2.0, 3, 3)

    fun key(label: String): String =
        SemanticText.extract(label).maxByOrNull { it.words.size }?.key.orEmpty()

    fun scale(count: Int): List<LocalInterestObservation> {
        val titles = evaluation.flatMap { it.observations() }
        return List(count) { i ->
            val source = titles[i % titles.size]
            source.copy(subjectKey = "scale-$i", occurredAtMs = (i / 40L + 1) * DAY)
        }
    }
}

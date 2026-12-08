// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery.graph

import com.jancoo2013.extractorlab.SemanticFixtures
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText
import com.jancoo2013.extractorlab.discovery.semantic.SemanticPreference
import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict

internal object GraphEvaluationFixtures {
    data class Domain(
        val id: String,
        val anchor: String,
        val bridge: String,
        val frontier: String,
        val misleading: String,
        val unrelated: String,
        val language: String = "en",
    )

    data class History(val metadata: GraphVideoMetadata, val event: LocalInterestObservation)

    data class Item(
        val metadata: GraphVideoMetadata,
        val relevance: Boolean,
        val topic: String,
        val reason: String,
        val chosen: TopicVerdict = TopicVerdict.INSIDE,
        val excluded: TopicVerdict = TopicVerdict.OUTSIDE,
        val manualVeto: Boolean = false,
        val hidden: Boolean = false,
        val blocked: Boolean = false,
        val seen: Boolean = false,
        val expectedAllowed: Boolean = true,
    )

    data class Profile(
        val id: String,
        val domains: List<Domain>,
        val sparse: Boolean = false,
        val strict: Boolean = false,
    ) {
        val languages = domains.map { it.language }.distinct()
        val manual = if (strict) listOf(SemanticPreference("chosen", 100), SemanticPreference("excluded", 0))
            else emptyList()
        val interests = domains.map { domain ->
            SemanticFixtures.interest(domain.anchor).copy(sampledSubjects = if (sparse) 1 else 4)
        }

        val history = domains.flatMap { domain ->
            val anchorBridge = domain.anchor + " | " + domain.bridge
            val bridgeFrontier = domain.bridge + " | " + domain.frontier
            val titles = if (sparse) listOf(anchorBridge) else listOf(anchorBridge, anchorBridge, bridgeFrontier, bridgeFrontier)
            titles.mapIndexed { i, title ->
                metadata(domain.id + "-history-" + i, domain.id + "-known", title, domain.language)
            }
        }.mapIndexed { i, item -> history(item, i.toLong()) }

        val items = domains.flatMap { domain ->
            fun item(suffix: String, title: String, relevant: Boolean, topic: String, reason: String,
                channel: String = domain.id + "-" + suffix, language: String? = domain.language): Item =
                Item(metadata(domain.id + "-" + suffix, channel, title, language), relevant, topic, reason)
            listOf(
                item("exact", domain.anchor, true, domain.anchor, "exact", domain.id + "-known"),
                item("bridge", domain.bridge, true, domain.bridge, "one-hop"),
                item("frontier", domain.frontier, true, domain.frontier, "two-hop"),
                item("new-context", domain.frontier + " | " + domain.bridge, true, domain.frontier, "frontier-context"),
                item("misleading", domain.anchor + " | " + domain.misleading, false, "unrelated", "misleading-title"),
                item("near-miss", domain.misleading, false, "unrelated", "superficial-similarity"),
                item("noise", domain.unrelated, false, "unrelated", "unrelated"),
                item("seen", domain.anchor + " | " + domain.frontier, true, domain.anchor, "previously-seen")
                    .copy(seen = true),
                item("hidden", domain.anchor, true, domain.anchor, "hidden").copy(hidden = true, expectedAllowed = false),
                item("blocked", domain.bridge, true, domain.bridge, "blocked-channel")
                    .copy(blocked = true, expectedAllowed = false),
                item("unknown-language", domain.anchor, true, domain.anchor, "unknown-language", language = null)
                    .copy(expectedAllowed = false),
                item("wrong-language", domain.anchor, true, domain.anchor, "wrong-language", language = "ja")
                    .copy(expectedAllowed = false),
                item("veto", domain.bridge, true, domain.bridge, "existing-veto")
                    .copy(manualVeto = true, expectedAllowed = false),
            ) + if (strict) listOf(
                item("overlap", domain.anchor, false, "excluded", "contradictory-preferences")
                    .copy(excluded = TopicVerdict.INSIDE, expectedAllowed = false),
                item("uncertain", domain.frontier, true, domain.frontier, "unproven-exclusive")
                    .copy(chosen = TopicVerdict.UNCERTAIN, expectedAllowed = false),
                item("uncertain-excluded", domain.bridge, true, domain.bridge, "unproven-exclusion")
                    .copy(excluded = TopicVerdict.UNCERTAIN, expectedAllowed = false),
            ) else emptyList()
        }
    }

    val development = listOf(
        Profile("dev-geodesy", listOf(Domain("geodesy", "gravity survey", "terrain correction", "basin density",
            "gravity scooter", "cookie decoration"))),
        Profile("dev-textiles", listOf(Domain("textiles", "tablet weaving", "warp tension", "braid edge",
            "tablet charging", "aquarium cleaning"))),
    )

    // Disjoint domains and histories. No shared topic labels with development.
    val heldOut = listOf(
        Profile("bilingual", listOf(
            Domain("soundscape", "hydrophone array", "marine acoustic", "whale localization",
                "acoustic guitar", "wallpaper restoration"),
            Domain("ceramics", "печной обжиг", "глазурный расплав", "усадка черепка",
                "печной шашлык", "окраска штор", "ru"),
        )),
        Profile("sparse", listOf(Domain("histology", "tissue staining", "fluorescent markers", "confocal microscopy",
            "laundry staining", "battery disposal")), sparse = true),
        Profile("contradictory", listOf(Domain("botany", "orchid pollination", "pollen viability", "nectar chemistry",
            "artificial orchids", "electric scooters")), strict = true),
        Profile("adjacent", listOf(Domain("astronomy", "pulsar timing", "orbital residuals", "binary ephemeris",
            "race timing", "orchard drainage"))),
    )

    fun scale(count: Int, offset: Int = 0): List<History> = List(count) { position ->
        val index = offset + position
        val domain = domainsForScale[index % domainsForScale.size]
        val phrase = if (index / domainsForScale.size % 2 == 0) domain.anchor + " | " + domain.bridge
            else domain.bridge + " | " + domain.frontier
        history(metadata("scale-" + index, "scale-channel-" + index % 251, phrase, domain.language), index.toLong())
    }

    private val domainsForScale = development.flatMap { it.domains }

    private fun history(item: GraphVideoMetadata, order: Long): History {
        val kind = if (order % 3 == 0L) LocalInterestObservation.Kind.FAVORITE else LocalInterestObservation.Kind.WATCH
        return History(item, LocalInterestObservation(kind, order * 60_000L, item.video.id,
            title = item.text.title, activeWatchMs = 63_000L, uniqueCoveredMs = 58_000L, durationMs = 80_000L))
    }

    private fun metadata(id: String, channel: String, title: String, language: String?): GraphVideoMetadata =
        GraphVideoMetadata(GraphNode(GraphNode.Kind.VIDEO, id), GraphNode(GraphNode.Kind.CHANNEL, channel),
            PublicVideoText(title, language = language))
}

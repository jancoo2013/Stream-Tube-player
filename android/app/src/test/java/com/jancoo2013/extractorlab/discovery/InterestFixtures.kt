// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import com.jancoo2013.extractorlab.discovery.LocalInterestObservation.Kind

internal data class ExpectedInterest(
    val name: String,
    val parent: String? = null,
    val aliases: Set<String> = emptySet(),
) {
    fun matches(label: String): Boolean = label.equals(name, ignoreCase = true) ||
        aliases.any { label.equals(it, ignoreCase = true) }
}

internal data class InterestFixture(
    val name: String,
    val observations: List<LocalInterestObservation>,
    val expected: List<ExpectedInterest>,
    val now: Long = observations.lastOrNull()?.occurredAtMs ?: 0,
)

internal object InterestFixtures {
    private const val START_DAY = 70L

    fun event(
        day: Long,
        key: String,
        title: String,
        kind: Kind = Kind.WATCH,
        description: String = "",
        channel: String = "",
    ) = LocalInterestObservation(kind, (START_DAY + day) * DISCOVERY_DAY_MS, key, title, description, channel,
        localQuery = if (kind == Kind.SEARCH) title else "",
        activeWatchMs = 190_000, uniqueCoveredMs = 175_000, durationMs = 220_000)

    fun practice() = listOf(
        tracks("practice-physics",
            listOf("Fundamental physics | Quantum gravity", "Quantum gravity — Fundamental physics",
                "Fundamental physics: Quantum information", "Quantum information | Fundamental physics",
                "Nature of time: Fundamental physics", "Fundamental physics | Nature of time"),
            listOf(ExpectedInterest("Fundamental physics"), ExpectedInterest("Quantum gravity", "Fundamental physics"),
                ExpectedInterest("Quantum information", "Fundamental physics"), ExpectedInterest("Nature of time", "Fundamental physics")),
        ),
        tracks("practice-craft",
            listOf("Hand weaving: Tablet weaving", "Tablet weaving | Hand weaving", "Hand weaving: Sprang braiding",
                "Sprang braiding | Hand weaving"),
            listOf(ExpectedInterest("Hand weaving"), ExpectedInterest("Tablet weaving", "Hand weaving"),
                ExpectedInterest("Sprang braiding", "Hand weaving")),
        ),
        tracks("practice-russian",
            listOf("Заточка резцов", "Заточке резцов", "Заточкой резцов", "Заточку резцов"),
            listOf(ExpectedInterest("Заточка резцов", aliases = setOf("Заточке резцов", "Заточкой резцов", "Заточку резцов"))),
        ),
        tracks("practice-music",
            listOf("Modular synthesis", "Modular synthesis: Ring modulation", "Ring modulation | Modular synthesis",
                "Modular synthesis | Granular synthesis", "Granular synthesis: Modular synthesis"),
            listOf(ExpectedInterest("Modular synthesis"), ExpectedInterest("Ring modulation", "Modular synthesis"),
                ExpectedInterest("Granular synthesis", "Modular synthesis")),
        ),
        tracks("practice-template-noise",
            listOf("Glass blowing | Studio dispatch 1", "Glass blowing — Heat sources 1",
                "Glass blowing | Studio dispatch 2", "Glass blowing: Forming a bowl"),
            listOf(ExpectedInterest("Glass blowing")),
        ),
    )

    /**
     * Evaluation domains and title patterns are separate from practice profiles. Successful
     * textual matches are specified here, independently of the discovery normalizer.
     */
    fun heldOut() = listOf(
        InterestFixture("cold-start", emptyList(), emptyList()),
        tracks("metalwork",
            listOf("Chasing repoussé | Raising a copper vessel", "Copper basins: Chasing repousse",
                "Chasing repoussé on a brass bowl", "Chasing repousse — Pitch bed construction"),
            listOf(ExpectedInterest("Chasing repoussé", aliases = setOf("Chasing repousse"))), 12,
        ),
        tracks("orbital",
            listOf("Orbital mechanics | Hohmann transfer", "Hohmann transfers: Orbital mechanics",
                "Orbital mechanics — Gravity assist", "Gravity assist | Orbital mechanics",
                "Orbital mechanics", "Orbital mechanics: inclination changes"),
            listOf(ExpectedInterest("Orbital mechanics"), ExpectedInterest("Hohmann transfer", "Orbital mechanics",
                setOf("Hohmann transfers")), ExpectedInterest("Gravity assist", "Orbital mechanics")), 24,
        ),
        tracks("wetlands",
            listOf("Сфагновые болота: разбор", "О сфагновых болотах", "Наблюдения за сфагновыми болотами",
                "Сфагновые болота | Полевые заметки"),
            listOf(ExpectedInterest("Сфагновые болота", aliases = setOf("Сфагновых болотах", "Сфагновыми болотами"))), 12,
        ),
        tracks("mixed-script",
            listOf("Полевой дневник: Lichen symbiosis", "Lichen symbiosis — лишайники и грибы",
                "Наблюдения Lichen symbiosis", "Lichen symbiosis: гифы"),
            listOf(ExpectedInterest("Lichen symbiosis")), 12,
        ),
        tracks("ambiguity",
            listOf("Mercury transit: silhouette measurements", "Mercury barometer: column leakage",
                "Mercury transit — observing the limb", "Mercury barometer — calibration in a lab",
                "Observatory: Mercury transit", "Mercury barometer at home"),
            listOf(ExpectedInterest("Mercury transit"), ExpectedInterest("Mercury barometer")), 12,
        ),
        tracks("overlap",
            listOf("Sourdough fermentation | Lactic acid bacteria", "Sourdough fermentations: lactic acid bacteria",
                "Starter care: Sourdough fermentation", "Lactic acid bacteria",
                "Sourdough fermentation — Starter care", "Sourdough fermentation"),
            listOf(ExpectedInterest("Sourdough fermentation", aliases = setOf("Sourdough fermentations")),
                ExpectedInterest("Lactic acid bacteria"), ExpectedInterest("Starter care", "Sourdough fermentation")), 18,
        ),
        tracks("catalog-present",
            listOf("Political analysis: election", "Political analysis about government", "Political analysis: diplomacy",
                "Political analysis during the election", "Political analysis | Parliament"),
            listOf(ExpectedInterest("Political analysis", aliases = setOf("Политика"))), 15,
        ),
        InterestFixture("accidental-and-clickbait", (0L..14).flatMap { day ->
            listOf(event(day, "skip-$day", "Quantum astronomy secrets | Shocking giveaway",
                description = "Official links: subscribe at https://example.invalid/finance").copy(
                activeWatchMs = 1000, uniqueCoveredMs = 500,
            ), event(day, "same-start", "Unbelievable secret | Click below | Watch now"))
        }, emptyList()),
        InterestFixture("short-lived-curiosity", (0..14).map { index ->
            event(3, "spontaneous-$index", if (index % 2 == 0) "Quantum astronomy" else "Stellar astronomy")
        }, emptyList()),
        InterestFixture("description-entities", (0..7).map { index ->
            event(index * 2L, "description-$index", "Chapter $index",
                description = "Geodesic dome | https://example.invalid/click")
        }, listOf(ExpectedInterest("Geodesic dome"))),
        InterestFixture("search-and-library", listOf(
            event(0, "", "Loom embroidery", Kind.SEARCH),
            event(2, "local-channel", "", Kind.SUBSCRIBE, channel = "Loom embroidery"),
            event(4, "starter-embroidery", "Loom embroidery", Kind.FAVORITE),
            event(6, "silk-embroidery", "Loom embroidery", Kind.WATCH_LATER),
        ), listOf(ExpectedInterest("Loom embroidery"))),
    )

    /** New evaluation profiles after introducing context diversity on the development data. */
    fun freshEvaluation() = listOf(
        tracks("fresh-underground-water",
            listOf("Karst hydrology | Conduit flow", "Karst hydrology | Dye tracing",
                "Conduit flow — Karst hydrology | Cave gauging", "Dye tracing in rivers | Karst hydrology",
                "Karst hydrology", "Karst hydrology: fieldwork"),
            listOf(ExpectedInterest("Karst hydrology"), ExpectedInterest("Conduit flow", "Karst hydrology"),
                ExpectedInterest("Dye tracing", "Karst hydrology")), 18,
        ),
        tracks("fresh-bilingual-alias",
            listOf("Ракушечный известняк | Shell limestone", "Shell limestone — Ракушечный известняк",
                "Ракушечный известняк: Shell limestone | месторождения", "Shell limestone | Ракушечный известняк: выветривание"),
            listOf(ExpectedInterest("Ракушечный известняк", aliases = setOf("Shell limestone"))), 12,
        ),
        tracks("fresh-homonym",
            listOf("Crane migration — Wetland survey", "Crane load chart: Crawler rig",
                "Crane migration | Wintering sites", "Crane load chart: Lift radius",
                "Field counts: Crane migration", "Crane load chart | Outrigger setup"),
            listOf(ExpectedInterest("Crane migration"), ExpectedInterest("Crane load chart")), 12,
        ),
        tracks("fresh-generic-secondary",
            listOf("Riso overprinting | Community bulletin", "Riso overprinting: Ink transparency",
                "Riso overprinting — Stencil registration", "Riso overprinting | Studio setup"),
            listOf(ExpectedInterest("Riso overprinting")), 12,
        ),
    )

    fun evolution(): Pair<InterestFixture, InterestFixture> {
        val first = (0..11).map { event(3L * it, "lettering-$it", "Gothic calligraphy | Part $it") }
        val next = (0..11).map { event(76 + 3L * it, "clock-$it", "Verge escapement | Part $it") }
        return InterestFixture("change-before", first, listOf(ExpectedInterest("Gothic calligraphy"))) to
            InterestFixture("change-after", first + next, listOf(ExpectedInterest("Verge escapement")))
    }

    fun large(size: Int): InterestFixture {
        val lanes = listOf("Kelp restoration", "Cutting tool geometry", "Спиральная галактика", "Spherical harmonics")
        val expected = lanes.map(::ExpectedInterest)
        val observations = List(size) { index ->
            val day = 45L * index / size
            val subject = "synthetic-$index"
            when {
                index % 11 == 0 -> event(day, subject, "Breaking miracle qzx$index",
                    description = "Sponsored giveaway | https://example.invalid/$index").copy(
                    activeWatchMs = 300, uniqueCoveredMs = 300,
                )
                index % 7 == 0 -> event(day, subject, "Unrelated quux$index: filler texel$index")
                else -> event(day, subject, "${lanes[index % lanes.size]} | clip $index",
                    description = "Subscribe | Updates at @sample_$index")
            }
        }
        return InterestFixture("scale-$size", observations, expected)
    }

    private fun tracks(
        name: String,
        titles: List<String>,
        expected: List<ExpectedInterest>,
        count: Int = 18,
    ) = InterestFixture(name, List(count) { index ->
        // Reuse the title patterns across unique subjects while keeping each input chronological.
        val title = titles[index % titles.size]
        event(index * 2L, "$name-$index", title, channel = "Independent media channel")
    }, expected)
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.SemanticFixtures.Domain
import com.jancoo2013.extractorlab.SemanticFixtures.JudgedVideo
import com.jancoo2013.extractorlab.SemanticFixtures.interest
import com.jancoo2013.extractorlab.SemanticFixtures.key
import com.jancoo2013.extractorlab.discovery.DiscoveredInterest
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation
import com.jancoo2013.extractorlab.discovery.semantic.*
import org.junit.Test
import java.io.File
import java.io.PrintWriter
import java.lang.ref.Reference
import kotlin.math.ln

class SemanticDiscoveryBenchmark {
    @Test fun writeBenchmarkWhenRequested() {
        val output = System.getenv("REC03B_BENCHMARK_DIR") ?: return
        main(arrayOf(output, System.getenv("REC03B_BENCHMARK_SPLIT") ?: "all"))
    }

    companion object {
        @JvmStatic fun main(args: Array<String>) {
            require(args.size == 2 && args[1] in setOf("all", "development", "evaluation"))
            val output = File(args[0]).apply { mkdirs() }
            val splits = listOf("development" to SemanticFixtures.development, "evaluation" to SemanticFixtures.evaluation)
                .filter { args[1] == "all" || it.first == args[1] }
            writeQuality(output, splits)
            writePolicy(output)
            if (args[1] != "development") writePerformance(output)
        }
    }
}

private enum class Engine { SEMANTIC, RELEASE_LEXICAL, FIXED_TAXONOMY }
private val languages = SemanticPolicy(listOf("en", "ru"))

private data class Fit(
    val semantic: SemanticLocalProfile?,
    val discovered: List<DiscoveredInterest>,
    val catalog: List<ManualTopic>,
    val terms: Model.Profile?,
)

private fun prepare(engine: Engine, rows: List<LocalInterestObservation>): Fit {
    val now = rows.lastOrNull()?.occurredAtMs ?: 0L
    if (engine == Engine.SEMANTIC) {
        val profile = SemanticLocalProfile()
        rows.forEach { profile.record(it, "en") }
        return Fit(profile, profile.interests(now), emptyList(), null)
    }
    // Fixtures are local favorites. Use the existing favorite weight and bounded projection;
    // the comparator exercises the real token scorer and catalog, without other feed signals.
    val evidence = rows.takeLast(768).map {
        Model.Evidence(Model.item(it.subjectKey, "", it.title, it.description, "", 0, 0, it.channelMetadata),
            3.3, it.occurredAtMs)
    }
    return if (engine == Engine.FIXED_TAXONOMY) Fit(null, emptyList(), ManualInterests.suggested(evidence, now), null)
    else Fit(null, emptyList(), emptyList(), Model.Profile(evidence, now))
}

private fun score(engine: Engine, fit: Fit, anchor: DiscoveredInterest, video: JudgedVideo): Pair<Double, String> =
    when (engine) {
        Engine.SEMANTIC -> {
            val result = checkNotNull(SemanticRelevance(checkNotNull(fit.semantic).evidence)
                .evaluate(video.text(), anchor, languages, true))
            result.score to result.evidence?.kind?.name.orEmpty()
        }
        Engine.RELEASE_LEXICAL -> {
            val seed = Model.item("anchor", "", anchor.label, "", "", 0, 0)
            val item = Model.item("candidate", "", video.title, video.description, video.language, 0, 0)
            Model.similarity(seed, item) to "WEIGHTED_JACCARD"
        }
        Engine.FIXED_TAXONOMY -> {
            val item = Model.item("candidate", "", video.title, video.description, video.language, 0, 0)
            val strengths = ManualInterests.importTopicStrengths(item)
            (fit.catalog.maxOfOrNull { strengths[it.id] ?: 0.0 } ?: 0.0) to "CATALOG"
        }
    }

private fun queries(engine: Engine, fit: Fit, interests: List<DiscoveredInterest>): List<Pair<String, String>> =
    when (engine) {
        Engine.SEMANTIC -> DynamicQueries(checkNotNull(fit.semantic).evidence).generate(interests, languages)
            .map { it.text to it.purpose.name }
        Engine.RELEASE_LEXICAL -> checkNotNull(fit.terms).top("t:", 8).map { it to "TERM_AFFINITY" }
        Engine.FIXED_TAXONOMY -> fit.catalog.flatMap { topic ->
            listOf("en", "ru").flatMap { language -> ManualInterests.importQueries(topic.id, language) }
        }.take(8).map { it to "FIXED_QUERY" }
    }

private fun writeQuality(output: File, splits: List<Pair<String, List<Domain>>>) {
    val cutoffs = mapOf(Engine.SEMANTIC to 0.52, Engine.RELEASE_LEXICAL to 0.30, Engine.FIXED_TAXONOMY to 0.65)
    BenchmarkCsv(output, "quality.csv", "split,domain,engine,tp,fp,fn,semantic_fp,ndcg_at_5,query_count,query_relevant,query_concepts,query_diversity,query_duplicates,query_bilingual_duplicates").use { summary ->
        BenchmarkCsv(output, "ranking.csv", "split,domain,engine,rank,case,title,grade,score,predicted,evidence").use { ranking ->
            BenchmarkCsv(output, "queries.csv", "split,domain,engine,rank,query,purpose,concept").use { rawQueries ->
                BenchmarkCsv(output, "bilingual.csv", "split,domain,raw_interests,grouped_interests,raw_bilingual_duplicates,grouped_bilingual_duplicates").use { bilingual ->
                    for ((split, domains) in splits) for (domain in domains) {
                        val rows = domain.observations()
                        val anchor = interest(domain.seed)
                        for (engine in Engine.entries) {
                            val fit = prepare(engine, rows)
                            val cutoff = cutoffs.getValue(engine)
                            // Relevance uses the same evaluated anchor for both lexical and semantic methods.
                            // End-to-end query and deduplication evaluation uses actual REC-03A discoveries.
                            val scores = domain.videos().map { video -> video to score(engine, fit, anchor, video) }
                                .sortedWith(compareByDescending<Pair<JudgedVideo, Pair<Double, String>>> {
                                    it.second.first
                                }.thenBy { it.first.title })
                            for ((rank, entry) in scores.withIndex()) {
                                val (video, result) = entry
                                ranking.row(split, domain.name, engine, rank + 1, video.case, video.title,
                                    video.grade, result.first, result.first >= cutoff, result.second)
                            }
                            val predictions = scores.filter { it.second.first >= cutoff }
                            val tp = predictions.count { it.first.grade > 0 }
                            val fp = predictions.size - tp
                            val semanticFp = predictions.count {
                                it.first.grade == 0 && it.second.second in setOf("RELATED", "SHARED_CONTEXT", "EQUIVALENT")
                            }
                            val out = queries(engine, fit, fit.discovered)
                            val concepts = domain.queryConcepts()
                            val annotated = out.map { (query) -> concepts.indexOfFirst { key(query) in it } }
                            for ((idx, row) in out.withIndex()) {
                                rawQueries.row(split, domain.name, engine, idx + 1, row.first, row.second, annotated[idx])
                            }
                            val queryKeys = out.map { key(it.first) }
                            val observed = annotated.filter { it >= 0 }
                            val crossLanguage = bilingualDuplicates(queryKeys, domain)
                            val normalizedDuplicates = queryKeys.size - queryKeys.distinct().size
                            summary.row(split, domain.name, engine, tp, fp,
                                domain.videos().count { it.grade > 0 } - tp, semanticFp,
                                dcg(scores.map { it.first.grade }) / dcg(scores.map { it.first.grade }.sortedDescending()),
                                out.size, observed.size, observed.distinct().size, diversity(queryKeys),
                                normalizedDuplicates + crossLanguage, crossLanguage)
                            if (engine == Engine.SEMANTIC && domain.russian != null) {
                                val groups = groupEquivalentInterests(fit.discovered, checkNotNull(fit.semantic).evidence)
                                bilingual.row(split, domain.name, fit.discovered.size, groups.size,
                                    bilingualDuplicates(fit.discovered.map { key(it.label) }, domain),
                                    bilingualDuplicates(groups.map { key(it.representative.label) }, domain))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun bilingualDuplicates(keys: List<String>, domain: Domain): Int {
    val alias = domain.russian ?: return 0
    return if (key(alias) in keys && key(domain.seed) in keys) 1 else 0
}

private fun dcg(grades: List<Int>): Double = grades.take(5).mapIndexed { rank, grade ->
    ((1 shl grade) - 1) / (ln(rank + 2.0) / ln(2.0))
}.sum()

private fun diversity(keys: List<String>): Double? {
    val words = keys.map { it.split(' ').toSet() }
    val distances = words.indices.flatMap { left ->
        (left + 1 until words.size).map { right ->
            1.0 - words[left].intersect(words[right]).size.toDouble() / words[left].union(words[right]).size
        }
    }
    return distances.takeIf { it.isNotEmpty() }?.average()
}

private fun writePolicy(output: File) {
    val domain = SemanticFixtures.development.first()
    val fit = prepare(Engine.SEMANTIC, domain.observations())
    val index = checkNotNull(fit.semantic).evidence
    val match = SemanticRelevance(index)
    val generator = DynamicQueries(index)
    val anchor = interest(domain.seed)
    val policy = SemanticPolicy(listOf("en"), listOf(SemanticPreference("exclusive", 100), SemanticPreference("blocked", 0)))
    var violations = 0
    BenchmarkCsv(output, "policy.csv", "surface,title,exclusive,excluded,legacy_allowed,language,expected,observed,violation").use { csv ->
        for (strict in TopicVerdict.entries) for (blocked in TopicVerdict.entries) {
            val expected = strict == TopicVerdict.INSIDE && blocked == TopicVerdict.OUTSIDE
            fun verdict(id: String) = if (id == "exclusive") strict else blocked
            for (legacy in listOf(true, false)) for (language in listOf("en", "ru", null)) {
                val allow = expected && legacy && language == "en"
                for (title in listOf(domain.seed, domain.related, domain.bridge)) {
                    val actual = match.evaluate(PublicVideoText(title, language = language),
                        anchor, policy, legacy, ::verdict) != null
                    if (actual != allow) violations++
                    csv.row("candidate", title, strict, blocked, legacy, language, allow, actual, actual != allow)
                }
            }
            val result = generator.generate(listOf(anchor), policy) { _, id -> verdict(id) }.isNotEmpty()
            if (result != expected) violations++
            csv.row("query", "", strict, blocked, "", "en", expected, result, result != expected)
        }
    }
    check(violations == 0) { "$violations hard policy violations" }
}

private fun writePerformance(output: File) {
    val runtime = Runtime.getRuntime()
    fun usedHeap() = runtime.totalMemory() - runtime.freeMemory()
    val domain = SemanticFixtures.evaluation.first()
    val anchor = interest(domain.seed)

    fun read(engine: Engine, state: Fit): Pair<Int, Double> {
        val out = queries(engine, state, state.discovered)
        val ranking = domain.videos().sumOf { score(engine, state, anchor, it).first }
        return out.size to ranking
    }

    val scales = listOf(100, 1000, 10_000).map(SemanticFixtures::scale)
    for (engine in Engine.entries) repeat(2) { read(engine, prepare(engine, scales.last())) }
    BenchmarkCsv(output, "performance.csv", "observations,engine,replicate,prepare_ns,read_ns,steady_read_ns,incremental_record_ns,incremental_read_ns,allocated_bytes,retained_heap_delta_bytes,indexed_videos,indexed_terms,queries,score_checksum").use { csv ->
        for (rows in scales) for (replicate in 1..5) for (engine in Engine.entries) {
            System.gc()
            val beforeHeap = usedHeap()
            val beforeAllocation = semanticThreadAllocations()
            val start = System.nanoTime()
            val fit = prepare(engine, rows)
            val prepared = System.nanoTime()
            val readResult = read(engine, fit)
            val readAt = System.nanoTime()
            read(engine, fit)
            val steadyAt = System.nanoTime()
            var updateNs: Long? = null
            var updateReadNs: Long? = null
            fit.semantic?.let { profile ->
                val sample = rows.first().copy(subjectKey = "incremental-tail", occurredAtMs = rows.last().occurredAtMs + 1)
                val updateStart = System.nanoTime()
                profile.record(sample, "en")
                val updateEnd = System.nanoTime()
                read(engine, fit.copy(discovered = profile.interests(sample.occurredAtMs)))
                val updateReadEnd = System.nanoTime()
                updateNs = updateEnd - updateStart
                updateReadNs = updateReadEnd - updateEnd
            }
            val afterAllocation = semanticThreadAllocations()
            System.gc()
            val afterHeap = usedHeap()
            csv.row(rows.size, engine, replicate, prepared - start, readAt - prepared, steadyAt - readAt,
                updateNs, updateReadNs, if (beforeAllocation >= 0 && afterAllocation >= beforeAllocation)
                    afterAllocation - beforeAllocation else null, afterHeap - beforeHeap, fit.semantic?.evidence?.indexedVideos,
                fit.semantic?.evidence?.indexedTerms, readResult.first, readResult.second)
            Reference.reachabilityFence(fit)
        }
    }
    File(output, "runtime.txt").writeText(
        listOf("java.version", "java.vm.name", "os.name", "os.arch").joinToString("\n", postfix = "\n") {
            "$it=${System.getProperty(it)}"
        } + "max_heap_bytes=${runtime.maxMemory()}\nprocessors=${runtime.availableProcessors()}\n",
    )
}

@Suppress("DEPRECATION") // JDK 17 exposes Thread.getId().
private val semanticAllocationReader: (() -> Long)? by lazy {
    runCatching {
        val beanType = Class.forName("com.sun.management.ThreadMXBean")
        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean").invoke(null)
        if (!beanType.isInstance(bean) || beanType.getMethod("isThreadAllocatedMemoryEnabled").invoke(bean) != true) {
            null
        } else {
            val getter = beanType.getMethod("getThreadAllocatedBytes", java.lang.Long.TYPE)
            val read: () -> Long = { getter.invoke(bean, Thread.currentThread().id) as Long }
            read
        }
    }.getOrNull()
}

private fun semanticThreadAllocations(): Long = semanticAllocationReader?.invoke() ?: -1

private class BenchmarkCsv(directory: File, name: String, columns: String) : AutoCloseable {
    private val out: PrintWriter = File(directory, name).printWriter(Charsets.UTF_8)
    init { out.println(columns) }

    fun row(vararg cells: Any?) {
        out.println(cells.joinToString(",") { cell ->
            val value = cell?.toString().orEmpty()
            if (value.any { it in ",\"\n\r" }) "\"${value.replace("\"", "\"\"")}\"" else value
        })
    }

    override fun close() {
        check(!out.checkError())
        out.close()
    }
}

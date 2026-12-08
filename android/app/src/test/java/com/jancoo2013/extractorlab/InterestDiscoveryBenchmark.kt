// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model
import com.jancoo2013.extractorlab.discovery.DISCOVERY_DAY_MS
import com.jancoo2013.extractorlab.discovery.InterestDiscovery
import com.jancoo2013.extractorlab.discovery.InterestFixture
import com.jancoo2013.extractorlab.discovery.InterestFixtures
import com.jancoo2013.extractorlab.discovery.LocalInterestObservation.Kind
import org.junit.Test
import java.io.File
import java.lang.ref.Reference
import java.util.Locale

class InterestDiscoveryBenchmark {
    @Test fun writeBenchmarkWhenRequested() {
        val output = System.getenv("REC03A_BENCHMARK_DIR") ?: return
        main(arrayOf(output))
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            require(args.size == 1) { "Supply a benchmark output directory" }
            val output = File(args.single()).apply { mkdirs() }
            val (before, after) = InterestFixtures.evolution()
            val scales = listOf(100, 1000, 10000).map(InterestFixtures::large)
            val data = InterestFixtures.practice().map { "development" to it } +
                (InterestFixtures.heldOut() + listOf(before, after) + scales).map { "held-out-retest" to it } +
                InterestFixtures.freshEvaluation().map { "held-out-fresh" to it }

            Csv(output, "quality.csv", listOf("split", "profile", "engine", "observations", "expected",
                "predicted", "tp", "fp", "fn", "expected_edges", "predicted_edges", "correct_edges", "duplicate_predictions",
                "next_second_jaccard", "tail_update_jaccard")).use { quality ->
                Csv(output, "predictions.csv", listOf("split", "profile", "engine", "rank", "id", "label",
                    "parent_label", "stage", "confidence", "relevance", "evidence_strength", "truth")).use { predictions ->
                    for ((split, fixture) in data) {
                        for (engine in Method.entries) {
                            evaluate(split, fixture, engine, quality, predictions)
                        }
                    }
                }
            }
            Csv(output, "adaptation.csv", listOf("day_since_prior_interest", "new_observations", "engine",
                "old_detected", "new_detected", "first_label")).use { csv ->
                for (count in 0..(after.observations.size - before.observations.size)) {
                    val prefix = after.observations.take(before.observations.size + count)
                    val now = prefix.last().occurredAtMs
                    val fixture = after.copy(observations = prefix, now = now)
                    for (engine in Method.entries) {
                        val out = prepare(engine, fixture).predict(now)
                        csv.row((now - before.now) / DISCOVERY_DAY_MS, count, engine,
                            out.any { before.expected.single().matches(it.label) },
                            out.any { after.expected.single().matches(it.label) }, out.firstOrNull()?.label)
                    }
                }
            }
            for (engine in Method.entries) {
                repeat(2) { prepare(engine, scales.last()).predict(scales.last().now) }
            }
            Csv(output, "performance.csv", listOf("observations", "engine", "sample", "ingest_ns",
                "snapshot_ns", "thread_allocated_bytes", "sampled_heap_growth_bytes",
                "retained_heap_delta_bytes", "predictions")).use { csv ->
                for (fixture in scales) {
                    for (sample in 1..5) {
                        for (engine in Method.entries) measure(fixture, engine, sample, csv)
                    }
                }
            }
            File(output, "runtime.txt").writeText(
                listOf("java.version", "java.vm.name", "os.name", "os.arch").joinToString("\n", postfix = "\n") {
                    "$it=${System.getProperty(it)}"
                } + "max_heap_bytes=${Runtime.getRuntime().maxMemory()}\n" +
                    "processors=${Runtime.getRuntime().availableProcessors()}\n",
            )
        }
    }
}

private enum class Method {
    DYNAMIC, CATALOG_VC27_CAP, CATALOG_FULL,
}

private data class Prediction(
    val id: String,
    val label: String,
    val parentId: String? = null,
    val stage: String? = null,
    val confidence: Double? = null,
    val relevance: Double? = null,
    val evidenceStrength: Double? = null,
)

private fun interface Prepared {
    fun predict(now: Long): List<Prediction>
}

private fun prepare(method: Method, fixture: InterestFixture): Prepared {
    if (method == Method.DYNAMIC) {
        val engine = InterestDiscovery()
        fixture.observations.forEach(engine::record)
        return Prepared { now ->
            engine.snapshot(now).map {
                Prediction(it.id, it.label, it.parentId, it.stage.name, it.confidence, it.relevance, it.evidenceStrength)
            }
        }
    }
    // Mirror vc27's LibraryDb.learned local projection for these synthetic event types.
    // Fixed vocabulary and suggestion thresholds are the app's actual code.
    val recentObservations = fixture.observations.filter { it.occurredAtMs >= fixture.now - 240 * DISCOVERY_DAY_MS }
    val watched = HashSet<String>()
    val daily = HashMap<Pair<String, Long>, Double>()
    val evidence = (if (method == Method.CATALOG_VC27_CAP) recentObservations.take(768) else recentObservations)
        .mapNotNull { observation ->
            val key = observation.subjectKey
            val kind = observation.kind
            val time = observation.occurredAtMs
            val strength = when (kind) {
                Kind.WATCH -> {
                    val amount = Model.watchStrength(observation.activeWatchMs, observation.uniqueCoveredMs,
                        observation.durationMs, key in watched)
                    if (amount == 0.0) return@mapNotNull null
                    watched.add(key)
                    val dayKey = key to (time / DISCOVERY_DAY_MS)
                    val used = daily[dayKey] ?: 0.0
                    amount.coerceAtMost(5.0 - used).also { daily[dayKey] = used + it }
                }
                Kind.FAVORITE -> 3.3
                Kind.WATCH_LATER -> 1.4
                Kind.SUBSCRIBE -> 3.8
                Kind.SEARCH -> 0.65
            }
            if (strength == 0.0) return@mapNotNull null
            val title = if (kind == Kind.SEARCH) observation.localQuery else observation.title
            val channel = if (kind == Kind.SUBSCRIBE) observation.channelMetadata else ""
            val item = Model.item(key, channel, title, observation.description, "", observation.durationMs,
                0, observation.channelMetadata)
            Model.Evidence(item, strength, time)
        }
    return Prepared { now -> ManualInterests.suggested(evidence, now).map { Prediction(it.id, it.label) } }
}

private fun evaluate(split: String, fixture: InterestFixture, engine: Method, quality: Csv, predictions: Csv) {
    val prepared = prepare(engine, fixture)
    val output = prepared.predict(fixture.now)
    val matches = output.map { prediction -> fixture.expected.firstOrNull { it.matches(prediction.label) } }
    val recognized = matches.filterNotNull().toSet()
    val byId = output.zip(matches).associate { (prediction, truth) -> prediction.id to truth?.name }
    val labels = output.associate { it.id to it.label }
    val edges = mutableSetOf<Pair<String, String>>()
    output.forEachIndexed { index, prediction ->
        val truth = matches[index]
        val predictedParent = byId[prediction.parentId]
        if (truth != null && predictedParent != null && truth.parent == predictedParent) {
            edges.add(truth.name to predictedParent)
        }
        predictions.row(split, fixture.name, engine, index + 1, prediction.id, prediction.label,
            labels[prediction.parentId], prediction.stage, prediction.confidence, prediction.relevance,
            prediction.evidenceStrength, truth?.name)
    }
    val prefix = fixture.observations.take(fixture.observations.size * 9 / 10)
    val tail = prepare(engine, fixture.copy(observations = prefix)).predict(fixture.now)
    quality.row(split, fixture.name, engine, fixture.observations.size, fixture.expected.size, output.size,
        recognized.size, output.size - recognized.size, fixture.expected.size - recognized.size,
        fixture.expected.count { it.parent != null }, output.count { it.parentId != null }, edges.size, matches.count { it != null } - recognized.size,
        jaccard(output, prepared.predict(fixture.now + 1000)), jaccard(tail, output))
}

private fun jaccard(a: List<Prediction>, b: List<Prediction>): Double {
    val first = a.map { it.id }.toSet()
    val second = b.map { it.id }.toSet()
    val union = first union second
    return if (union.isEmpty()) 1.0 else (first intersect second).size.toDouble() / union.size
}

private fun measure(fixture: InterestFixture, engine: Method, sample: Int, csv: Csv) {
    System.gc()
    val initialHeap = usedHeap()
    val allocationStart = threadAllocations()
    val start = System.nanoTime()
    val prepared = prepare(engine, fixture)
    val afterIngest = System.nanoTime()
    val ingestHeap = usedHeap()
    val predictions = prepared.predict(fixture.now)
    val afterSnapshot = System.nanoTime()
    val allocationEnd = threadAllocations()
    val maxSampledHeap = maxOf(ingestHeap, usedHeap()) - initialHeap
    System.gc()
    val retainedDelta = usedHeap() - initialHeap
    Reference.reachabilityFence(prepared)
    Reference.reachabilityFence(predictions)
    csv.row(fixture.observations.size, engine, sample, afterIngest - start, afterSnapshot - afterIngest,
        if (allocationStart >= 0 && allocationEnd >= allocationStart) allocationEnd - allocationStart else null,
        maxSampledHeap, retainedDelta, predictions.size)
}

private fun usedHeap(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }

// The app's Android compile classpath does not include java.management. This optional
// counter is resolved against the JVM that runs the benchmark.
@Suppress("DEPRECATION") // JDK 17 exposes Thread.getId(), which was deprecated in JDK 19.
private val allocationReader: (() -> Long)? by lazy {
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

private fun threadAllocations(): Long = allocationReader?.invoke() ?: -1

private class Csv(directory: File, name: String, columns: List<String>) : AutoCloseable {
    private val writer = File(directory, name).bufferedWriter()
    init {
        row(*columns.toTypedArray())
    }

    fun row(vararg cells: Any?) {
        writer.appendLine(cells.joinToString(",") { cell ->
            val value = when (cell) {
                null -> ""
                is Double -> String.format(Locale.ROOT, "%.6f", cell)
                else -> cell.toString()
            }
            if (value.any { it in ",\"\r\n" }) "\"${value.replace("\"", "\"\"")}\"" else value
        })
    }

    override fun close() = writer.close()
}

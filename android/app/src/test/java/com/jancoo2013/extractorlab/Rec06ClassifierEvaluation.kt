// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import kotlin.math.sqrt

/** Offline evaluation; the validity of human labels must be established independently. */
internal object Rec06ClassifierEvaluation {
    const val HEADER = "video_id\ttopic_id\tcustom\tverified_language\tgold\ttitle_b64\tdescription_b64\tevidence"
    data class Row(val id: String, val topic: String, val custom: Boolean, val language: String?,
                   val gold: TopicVerdict, val title: String, val description: String, val evidence: String)
    data class Decision(val row: Row, val predicted: TopicVerdict)

    private fun decode(value: String): String = StandardCharsets.UTF_8.newDecoder()
        .decode(ByteBuffer.wrap(Base64.getDecoder().decode(value))).toString()

    fun read(lines: List<String>): List<Row> {
        require(lines.firstOrNull() == HEADER) { "Expected reviewed TSV schema; pilot seed is not gold data" }
        val rows = lines.drop(1).mapIndexed { index, line ->
            val c = line.split('\t')
            require(c.size == 8) { "Invalid column count at line ${index + 2}" }
            require(c[0].matches(Regex("[A-Za-z0-9_-]{11}")) && c[1].matches(Regex("[a-zA-Z0-9_-]{1,100}")))
            require(c[2] in setOf("true", "false"))
            require(c[3].isEmpty() || c[3].matches(Regex("[a-z]{2,3}")))
            require(c[7].isNotBlank()) { "Review provenance required at line ${index + 2}" }
            Row(c[0], c[1], c[2].toBooleanStrict(), c[3].ifEmpty { null },
                TopicVerdict.valueOf(c[4]), decode(c[5]), decode(c[6]), c[7])
        }
        require(rows.isNotEmpty()) { "No reviewed rows supplied" }
        require(rows.map { it.id to it.topic }.distinct().size == rows.size) { "Duplicate video/topic pair" }
        return rows
    }

    fun predict(rows: List<Row>): List<Decision> = rows.map { row ->
        Decision(row, Rec06TopicClassifier.classify(
            ManualTopic(row.topic, row.topic, custom = row.custom), row.title, row.description, row.language))
    }

    data class Counts(val total: Int, val known: Int, val decisive: Int, val knownDecisive: Int,
                      val trueInside: Int, val trueOutside: Int, val falseInside: Int,
                      val falseOutside: Int, val unknownDecisive: Int, val goldInside: Int,
                      val goldOutside: Int, val missedInside: Int, val missedOutside: Int) {
        val abstained get() = total - decisive
        val unknownGold get() = total - known
        val knownAbstained get() = known - knownDecisive
    }

    fun count(rows: List<Decision>): Counts {
        val i = TopicVerdict.INSIDE
        val o = TopicVerdict.OUTSIDE
        val u = TopicVerdict.UNCERTAIN
        fun n(gold: TopicVerdict, predicted: TopicVerdict) =
            rows.count { it.row.gold == gold && it.predicted == predicted }
        val ti = n(i,i); val to = n(o,o); val fi = n(o,i); val fo = n(i,o)
        return Counts(rows.size, rows.count { it.row.gold != u }, rows.count { it.predicted != u },
            ti + to + fi + fo, ti, to, fi, fo, n(u,i) + n(u,o),
            rows.count { it.row.gold == i }, rows.count { it.row.gold == o }, n(i,u), n(o,u))
    }

    /** Wilson intervals are descriptive for correlated or nonrandom rows. */
    fun rate(n: Int, d: Int): String {
        require(n in 0..d)
        if (d == 0) return "NA (0/0)"
        val p = n.toDouble() / d
        val z = 1.95996398454
        val denominator = 1 + z*z/d
        val center = (p + z*z/(2.0*d))/denominator
        val half = z*sqrt(p*(1-p)/d + z*z/(4.0*d*d))/denominator
        return String.format(Locale.ROOT, "%d/%d %.2f%% [%.2f, %.2f]",
            n,d,100*p,100*(center-half).coerceAtLeast(0.0),100*(center+half).coerceAtMost(1.0))
    }

    fun report(decisions: List<Decision>): String = buildString {
        appendLine("Descriptive 95% Wilson intervals; video/topic rows may be correlated; no release verdict.")
        fun section(name: String, rows: List<Decision>) {
            val c = count(rows)
            appendLine("$name total=${c.total} gold_inside=${c.goldInside} gold_outside=${c.goldOutside} gold_unknown=${c.unknownGold}")
            appendLine("  coverage_all=${rate(c.decisive,c.total)} coverage_known=${rate(c.knownDecisive,c.known)}")
            appendLine("  abstained=${c.abstained} known_abstained=${c.knownAbstained} missed_inside=${c.missedInside} missed_outside=${c.missedOutside}")
            appendLine("  false_inside=${rate(c.falseInside,c.trueInside+c.falseInside)} false_outside=${rate(c.falseOutside,c.trueOutside+c.falseOutside)}")
            appendLine("  false_inside_among_gold_outside=${rate(c.falseInside,c.goldOutside)} false_outside_among_gold_inside=${rate(c.falseOutside,c.goldInside)}")
            appendLine("  accuracy_decisive_known=${rate(c.trueInside+c.trueOutside,c.knownDecisive)} decisive_unknown_gold=${c.unknownDecisive}")
        }
        section("ALL", decisions)
        decisions.groupBy { it.row.topic }.toSortedMap().forEach { (k,v) -> section("topic=$k",v) }
        decisions.groupBy { it.row.language ?: "unknown" }.toSortedMap().forEach { (k,v) -> section("language=$k",v) }
        decisions.groupBy { "${it.row.topic}/${it.row.language ?: "unknown"}" }.toSortedMap()
            .forEach { (k,v) -> section("topic/language=$k",v) }
        appendLine("video_id\ttopic\tlanguage\tgold\tpredicted")
        decisions.forEach { d ->
            appendLine("${d.row.id}\t${d.row.topic}\t${d.row.language ?: "unknown"}\t${d.row.gold}\t${d.predicted}")
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        require(args.size == 1) { "Usage: Rec06ClassifierEvaluation reviewed.tsv" }
        print(report(predict(read(File(args.single()).readLines(Charsets.UTF_8)))))
    }
}

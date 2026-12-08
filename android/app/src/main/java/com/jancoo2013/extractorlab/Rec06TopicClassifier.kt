// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.discovery.semantic.TopicVerdict
import java.text.Normalizer
import java.util.Locale

/**
 * Candidate classifier for independent validation only. NOT an authority for production
 * hard constraints until reviewed against real independently labelled public metadata.
 * Metadata cannot prove the absence of a topic in the actual spoken video.
 */
internal object Rec06TopicClassifier {
    private data class Rule(val anchors: List<String>, val warnings: List<String>)
    private fun rule(anchors: String, warnings: String) =
        Rule(anchors.split('|'), warnings.split('|'))

    // Explicit bounded bilingual vocabulary. Deliberately not derived from interest scores,
    // ranking, graph edges, import classification, source identity or user history.
    private val rules = linkedMapOf(
        "science" to rule("quantum gravity|quantum mechanics|black hole|particle physics|general relativity|квантов* гравитац*|квантов* механик*|черн* дыр*|физик* частиц*|теори* относительност*",
            "science|physics|quantum|astronom*|наук*|физик*|квант*|астроном*|космос*"),
        "cooking" to rule("bread baking|sourdough starter|cooking recipe|pasta recipe|cake baking|выпечк* хлеб*|хлебн* закваск*|рецепт* паст*|рецепт* пирог*|приготовлен* блюд*",
            "cook*|recipe*|baking|kitchen|food|рецепт*|кулинар*|выпечк*|ед*|кухн*"),
        "politics" to rule("parliamentary election|foreign policy|election campaign|political party|government coalition|парламентск* выбор*|внешн* политик*|избирательн* кампани*|политическ* парти*|правительственн* коалиц*",
            "politic*|election*|president*|government*|parliament*|политик*|выбор*|президент*|правительств*|парламент*"),
        "music" to rule("piano lesson|guitar chords|music theory|orchestral score|vocal technique|урок* фортепиан*|гитарн* аккорд*|теори* музык*|оркестров* партитур*|вокальн* техник*",
            "music*|piano|guitar*|song*|concert*|музык*|гитар*|пианин*|песн*|концерт*"),
        "crafts" to rule("cnc machining|lathe tooling|metal cutting|milling machine|welding technique|фрезерн* станок*|токарн* обработк*|резан* металл*|сварочн* технолог*|обработк* чпу",
            "cnc|machin*|lathe|milling|welding|чпу|токар*|фрезер*|свар*|металлообработ*"),
        "economics" to rule("stock market|bond yield|monetary policy|inflation rate|index fund|фондов* рынок*|доходност* облигац*|денежн* политик*|темп* инфляц*|индексн* фонд*",
            "econom*|financ*|invest*|stock*|inflation|эконом*|финанс*|инвест*|бирж*|инфляц*"),
        "chess" to rule("chess opening|sicilian defense|sicilian defence|rook endgame|chess tactics|шахматн* дебют*|сицилианск* защит*|ладейн* эндшпил*|шахматн* тактик*",
            "chess|checkmate|grandmaster|шахмат*|эндшпил*|гроссмейстер*"),
        "technology" to rule("neural network|machine learning|computer programming|software development|artificial intelligence|нейронн* сет*|машинн* обучен*|разработк* программ*|искусственн* интеллект*|программирован* компьютер*",
            "software|programming|computer*|technolog*|neural|ai|программ*|компьютер*|технолог*|нейросет*|интеллект*"),
        "aviation" to rule("aircraft aerodynamics|jet engine|flight simulator|aircraft maintenance|wing design|аэродинамик* самолет*|реактивн* двигател*|летн* симулятор*|обслуживан* самолет*|конструкц* крыл*",
            "aircraft|aviation|airplane*|flight|авиац*|самолет*|аэродинамик*"),
        "gardening" to rule("tomato seedlings|greenhouse growing|soil composting|vegetable garden|рассад* томат*|выращиван* теплиц*|компостирован* почв*|овощн* огород*",
            "garden*|greenhouse*|compost*|садов*|огород*|теплиц*|рассад*")
    )
    // Negative predictions require an explicitly scoped alternative AND a reviewed
    // contrast pair. Broad/adjacent categories are not considered mutually exclusive.
    private val contrasts = setOf(
        setOf("science","cooking"), setOf("science","music"), setOf("science","chess"),
        setOf("politics","cooking"), setOf("politics","chess"), setOf("politics","gardening"),
        setOf("music","crafts"), setOf("music","cooking"), setOf("music","gardening"),
        setOf("economics","cooking"), setOf("economics","chess"), setOf("chess","gardening"),
        setOf("aviation","cooking"), setOf("aviation","gardening"), setOf("crafts","cooking")
    )
    private val scopePhrases = listOf("only covers","solely about","dedicated exclusively to",
        "только о","посвящен исключительно","посвящена исключительно")
    private val ambiguity = listOf("not about","not a","unrelated to","versus","metaphor","parody",
        "not only","not solely","not exclusively","doesn t only","doesn t solely",
        "no longer","not actually","не о","не про","не только","не исключительно",
        "не является","пароди*","метафор*","сравнен*")
    private val word = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private const val MAX_TITLE_CHARS = 240
    private const val MAX_DESCRIPTION_CHARS = 10_000
    private const val MAX_TITLE_TOKENS = 160
    private const val MAX_DESCRIPTION_TOKENS = 2_048

    // Reject over-budget input; never return an incomplete token sequence as evidence.
    private fun tokens(text: String, maxChars: Int, maxTokens: Int): List<String>? {
        if (text.length > maxChars) return null
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).replace('ё','е')
        val words = word.findAll(normalized).map { it.value }.take(maxTokens + 1).toList()
        return words.takeIf { it.size <= maxTokens }
    }


    fun classify(topic: ManualTopic, title: String, description: String, language: String?): TopicVerdict {
        if (topic.custom || topic.id !in rules || language !in setOf("ru","en")) return TopicVerdict.UNCERTAIN
        val titleWords = tokens(title, MAX_TITLE_CHARS, MAX_TITLE_TOKENS) ?: return TopicVerdict.UNCERTAIN
        val descriptionWords = tokens(description, MAX_DESCRIPTION_CHARS, MAX_DESCRIPTION_TOKENS) ?: return TopicVerdict.UNCERTAIN
        if (titleWords.isEmpty() || descriptionWords.isEmpty()) return TopicVerdict.UNCERTAIN
        val t = Rec06PhraseIndex(titleWords)
        val d = Rec06PhraseIndex(descriptionWords)
        // All ambiguity, topic and scope checks see the full accepted metadata.
        if (ambiguity.any { t.has(it) || d.has(it) }) return TopicVerdict.UNCERTAIN
        val titleAnchors = rules.mapValues { (_,r) -> r.anchors.filter { t.has(it) }.toSet() }
        val descAnchors = rules.mapValues { (_,r) -> r.anchors.filter { d.has(it) }.toSet() }
        val supported = rules.keys.filter { id ->
            titleAnchors.getValue(id).isNotEmpty() && descAnchors.getValue(id).isNotEmpty() &&
                (titleAnchors.getValue(id) + descAnchors.getValue(id)).size >= 2
        }
        // Multi-topic content may be INSIDE more than one topic; exclusions remain dominant.
        if (topic.id in supported) return TopicVerdict.INSIDE
        val target = rules.getValue(topic.id)
        if ((target.anchors + target.warnings).any { t.has(it) || d.has(it) }) return TopicVerdict.UNCERTAIN
        val alternative = supported.singleOrNull() ?: return TopicVerdict.UNCERTAIN
        if (setOf(topic.id,alternative) !in contrasts) return TopicVerdict.UNCERTAIN
        // Bind the scope statement to the alternative itself, not a disconnected phrase.
        val alternateAnchors = rules.getValue(alternative).anchors
        if (!scopePhrases.any { scope -> alternateAnchors.any { anchor ->
                listOf("", "a ", "the ").any { article -> d.has("$scope $article$anchor") }
            } }) return TopicVerdict.UNCERTAIN
        // Extra domain evidence is a reason to abstain, not a reason to guess.
        if (rules.keys.any { it != alternative &&
                (titleAnchors.getValue(it).isNotEmpty() || descAnchors.getValue(it).isNotEmpty()) })
            return TopicVerdict.UNCERTAIN
        return TopicVerdict.OUTSIDE
    }

    fun supportedTopics(): Set<String> = rules.keys.toSet()
}

/** One local index per accepted text. No shared cache or retained video metadata. */
internal class Rec06PhraseIndex(private val words: List<String>) {
    private val positions = words.indices.groupBy { words[it] }
    private val prefixPositions = mutableMapOf<String, List<Int>>()
    private val results = mutableMapOf<String, Boolean>()

    fun has(pattern: String): Boolean = results.getOrPut(pattern) {
        val parts = pattern.split(' ')
        if (words.size < parts.size) return@getOrPut false
        val first = parts.first()
        val starts = if (first.endsWith("*")) {
            val prefix = first.dropLast(1)
            prefixPositions.getOrPut(prefix) {
                positions.entries.asSequence().filter { it.key.startsWith(prefix) }
                    .flatMap { it.value.asSequence() }.toList()
            }
        } else positions[first].orEmpty()
        starts.any { start ->
            start <= words.size - parts.size && (1 until parts.size).all { i ->
                val term = parts[i]
                if (term.endsWith("*")) words[start+i].startsWith(term.dropLast(1))
                else words[start+i] == term
            }
        }
    }
}

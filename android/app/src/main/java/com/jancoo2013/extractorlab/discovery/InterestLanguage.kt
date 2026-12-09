// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab.discovery

import java.text.Normalizer
import java.util.Locale

internal data class InterestFeature(
    val key: String,
    val label: String,
    val weight: Double,
    val foreground: Boolean,
    val content: Boolean,
    val standalone: Boolean,
)

internal data class InterestText(
    val features: Collection<InterestFeature>,
    val context: Long,
    val primaryKey: String?,
)

internal object InterestLanguage {
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val paragraphs = Regex("[.!?;,:|/\\[\\](){}…–—\\n\\r]+")
    private val links = Regex("(?i)(?:https?://|www\\.|[@#])[\\p{L}\\p{N}_.%+/?&=~:#@-]+")
    private val latinAccent = Regex("(?<=[a-z])\\p{M}+")
    private val standaloneFiller = """
        a about after all an and are as at be before but by can did do does for from had has have he her here
        how i if in into is it its just me more most my new no not of on one only or our out over part
        really see she so some than that the their them then there these they this those through to
        too up us very was we were what when where which who why will with would you your
        video videos watch viral official channel subscribe subscriber subscribers like share comment comments
        playlist download giveaway promo sponsored sponsor description link links click below episode episodes chapter chapters clip clips
        shorts tutorial tutorials explained beginner beginners introduction overview guide full complete live
        breaking unbelievable shocking secret secrets amazing insane ultimate must need never believe
        reveals revealed unlock update updated premium edition series episode recap deeper explore exploring
        и а но без бы был была были было вам вас весь во вот все вся вы где да даже для до его ее ей если
        еще же за здесь уже из или им их к как ко когда кто ли мы на над не него нее нет ни но ну о об от по
        под при про с со себя свой так там те тем то того тоже только тот тут ты у через что чтобы это я
        они оно она один еще теперь быть между чем этот эта эти здесь очень почему такой такая такое
        видео ролик канал подписка подписаться подписывайтесь лайк лайки описание ссылка ссылки обзор
        смотреть смотрите полный полная новое новый новая выпуск выпуски часть серия шортс эфир
        шок сенсация срочно невероятно секрет секреты реклама спонсор разбор урок уроки введение основы
    """.trim().split(Regex("\\s+")).toSet()
    private val connectors = setOf("of", "for", "in", "and", "и", "в", "во", "для", "со", "по")
    private val russianSuffixes = listOf(
        "иями", "ями", "ами", "ого", "ему", "ому", "ыми", "ими", "ией", "иях",
        "ая", "яя", "ое", "ее", "ые", "ие", "ый", "ий", "ой", "ую", "юю", "ых", "их",
        "ам", "ям", "ах", "ях", "ом", "ем", "им", "ов", "ев", "ию", "ия", "ии",
        "а", "я", "ы", "и", "е", "у", "ю", "о", "ь",
    )

    internal fun isContentWord(word: String): Boolean =
        word.length in 3..36 && word.any(Char::isLetter) && word !in standaloneFiller

    fun normalizedQuery(query: String): String =
        words.findAll(normalize(query.take(192))).map { it.value }.take(24).joinToString(" ")

    fun extract(observation: LocalInterestObservation): InterestText {
        val found = LinkedHashMap<String, InterestFeature>()
        var reading: TextContext? = null
        when (observation.kind) {
            LocalInterestObservation.Kind.SEARCH -> collect(observation.localQuery, 1.0, true, 192, 24, found)
            LocalInterestObservation.Kind.SUBSCRIBE -> {
                collect(observation.channelMetadata, 0.8, true, 180, 16, found)
            }
            else -> {
                collect(observation.title, 1.0, true, 240, 32, found)
                if (found.isNotEmpty()) reading = textContext(found)
                collect(observation.description, 0.42, false, 640, 36, found)
                if (reading == null && found.isNotEmpty()) reading = textContext(found)
                collect(observation.channelMetadata, 0.24, false, 160, 14, found)
            }
        }
        val context = reading ?: textContext(found)
        return InterestText(found.values, context.id, context.primaryKey)
    }

    private fun textContext(features: Map<String, InterestFeature>): TextContext {
        val words = features.keys.filterNot { ' ' in it }
        val centralPhrase = features.values.firstOrNull { item ->
            item.standalone && item.key.count { it == ' ' } + 1 == words.size
        }
        val canonical = features.keys.joinToString("|")
        return TextContext(interestHash(canonical), centralPhrase?.key)
    }

    private data class TextContext(val id: Long, val primaryKey: String?)

    private fun collect(
        raw: String,
        weight: Double,
        foreground: Boolean,
        maxChars: Int,
        maxFeatures: Int,
        out: MutableMap<String, InterestFeature>,
    ) {
        var remaining = maxFeatures
        for (part in paragraphs.split(links.replace(raw.take(maxChars), " | "))) {
            val run = ArrayList<Token>(8)
            var connector: String? = null
            fun flush() {
                if (run.isEmpty() || remaining == 0) return
                val maxLength = minOf(run.size, 4)
                for (length in maxLength downTo 1) {
                    for (start in 0..run.size - length) {
                        if (remaining == 0) break
                        val phrase = run.subList(start, start + length)
                        val unigrams = phrase.map { it.root }
                        if (unigrams.toSet().size != length) continue
                        val key = unigrams.joinToString(" ")
                        val label = phrase.first().surface + phrase.drop(1).joinToString("") {
                            if (it.connector == null) " ${it.surface}" else " ${it.connector} ${it.surface}"
                        }
                        val standalone = length == run.size
                        val feature = InterestFeature(key, label, weight, foreground, weight >= 0.4, standalone)
                        val previous = out[key]
                        if (previous == null || previous.weight < weight ||
                            (previous.weight == weight && standalone && !previous.standalone)
                        ) {
                            out[key] = feature
                            remaining--
                        }
                    }
                }
                run.clear()
            }

            for (match in words.findAll(part)) {
                if (remaining == 0) break
                val surface = match.value
                val normalized = normalize(surface)
                val root = if (normalized.length in 3..36) stem(normalized) else normalized
                val meaningful = isContentWord(normalized) && root !in standaloneFiller
                if (!meaningful) {
                    if (normalized in connectors && run.isNotEmpty() && connector == null) {
                        connector = normalized
                    } else {
                        flush()
                        connector = null
                    }
                    continue
                }
                if (run.size == 8) {
                    flush()
                    connector = null
                }
                // Language switches end a phrase, except for acronyms or technical tokens.
                val previous = run.lastOrNull()
                val acronym = surface.length in 3..6 && surface.all { !it.isLetter() || it.isUpperCase() }
                if (previous != null && !acronym && cyrillic(previous.root) != cyrillic(root)) {
                    flush()
                    connector = null
                }
                val caption = if (acronym) surface else surface.lowercase(Locale.ROOT)
                run.add(Token(root, caption, connector))
                connector = null
            }
            flush()
            if (remaining == 0) break
        }
    }

    private fun normalize(value: String): String {
        val folded = value.lowercase(Locale.ROOT).replace('ё', 'е')
        return Normalizer.normalize(
            latinAccent.replace(Normalizer.normalize(folded, Normalizer.Form.NFD), ""), Normalizer.Form.NFC,
        )
    }

    private fun cyrillic(word: String): Boolean = word[0] in 'а'..'я'

    private fun stem(word: String): String {
        if (word.all { it in 'а'..'я' }) {
            val suffix = russianSuffixes.firstOrNull { word.length - it.length >= 3 && word.endsWith(it) }
            return suffix?.let { word.dropLast(it.length) } ?: word
        }
        if (!word.all { it in 'a'..'z' }) return word
        return when {
            word.length > 5 && word.endsWith("ies") -> word.dropLast(3) + "y"
            word.length > 5 && word.endsWith("sses") -> word.dropLast(2)
            word.length > 4 && word.endsWith("s") &&
                listOf("ss", "us", "is", "ics", "ous", "ness").none(word::endsWith) -> word.dropLast(1)
            else -> word
        }
    }

    private data class Token(val root: String, val surface: String, val connector: String?)
}

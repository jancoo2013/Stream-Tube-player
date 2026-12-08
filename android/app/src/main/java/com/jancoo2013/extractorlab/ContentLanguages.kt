package com.jancoo2013.extractorlab

/** Explicit metadata wins; title-based evidence is a fallback, not speech recognition. */
internal object ContentLanguages {
    val labels = linkedMapOf("ru" to "Русский", "en" to "English", "he" to "עברית", "uk" to "Українська",
        "es" to "Español", "fr" to "Français", "de" to "Deutsch", "ar" to "العربية",
        "pt" to "Português", "it" to "Italiano", "ja" to "日本語", "ko" to "한국어", "zh" to "中文", "hi" to "हिन्दी")
    fun parse(value: String?): List<String> = value.orEmpty().split(',').filter { it in labels }.distinct()
    private val word = Regex("[\\p{L}]+")
    private val hints = mapOf(
        "en" to "the and with from what why how this that your you are for of is in to on new about science news history technology review documentary explained best world today interview guide lessons learning",
        "es" to "los las una que para con del por cómo qué español desde más",
        "fr" to "les des une dans avec pour est vous que comment pourquoi français",
        "de" to "der die das und mit für wie was ist ein eine deutsch",
        "pt" to "não você uma dos das como para português sobre são",
        "it" to "della delle degli una che come perché italiano gli nel con"
    ).mapValues { (_,v) -> v.split(' ').toSet() }
    fun infer(title: String?, explicit: String?, snippet: String? = null): String? {
        val declared = explicit.orEmpty().lowercase(java.util.Locale.ROOT).substringBefore('-').substringBefore('_')
        if (declared.matches(Regex("[a-z]{2,3}")) && declared !in setOf("und","mul","zxx")) return if(declared=="iw") "he" else declared
        val text = title.orEmpty().lowercase(java.util.Locale.ROOT)
        val letters = text.codePoints().filter { Character.isLetter(it) }.toArray()
        if (letters.size < 3) return if(snippet.isNullOrBlank()) null else infer(snippet.take(400),null)
        val counts = letters.groupBy { Character.UnicodeScript.of(it) }.mapValues { it.value.size }
        val script = counts.maxByOrNull { it.value } ?: return null
        if (script.value * 2 < letters.size) return null
        return when (script.key) {
            Character.UnicodeScript.CYRILLIC -> when {
                text.any { it in "іїєґ" } -> "uk"
                text.any { it in "ў" } -> "be"
                text.any { it in "ђјљњћџѓќѕ" } -> null
                else -> "ru" // Cyrillic titles without distinctive letters are ambiguous.
            }
            Character.UnicodeScript.HEBREW -> "he"
            Character.UnicodeScript.ARABIC -> if(text.any { it in "پچژگ" }) null else "ar"
            Character.UnicodeScript.HANGUL -> "ko"
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> "ja"
            Character.UnicodeScript.HAN -> if(counts.containsKey(Character.UnicodeScript.HIRAGANA) || counts.containsKey(Character.UnicodeScript.KATAKANA)) "ja" else "zh"
            Character.UnicodeScript.DEVANAGARI -> "hi"
            Character.UnicodeScript.LATIN -> {
                val tokens = word.findAll(text).map { it.value }.toSet()
                val scores = hints.mapValues { (_,v) -> tokens.count { it in v } }.entries.sortedByDescending { it.value }
                if (scores[0].value >= 1 && scores[0].value > scores[1].value) scores[0].key
                else if(!snippet.isNullOrBlank()) infer(snippet.take(400),null) else null
            }
            else -> null
        }
    }
    // Recommendation language is a title heuristic, not the language of spoken audio.
    fun recommendationTitle(title: String?): String? = infer(title, null)?.takeIf { it in labels }

    fun allowed(language: String?, policy: LearningPolicy): Boolean =
        policy.languages.isEmpty() || if(language == null) policy.unknownLanguage else language in policy.languages
    fun rank(language: String?, policy: LearningPolicy): Int = policy.languages.indexOf(language).takeIf { it>=0 } ?: Int.MAX_VALUE
    // General discovery first, then equally broad everyday categories. These are
    // public discovery queries, not user evidence or initialized manual interests.
    val starterQueries = mapOf(
        "ru" to listOf("популярные видео", "музыка", "спорт", "путешествия", "кулинария", "наука", "юмор", "новости"),
        "en" to listOf("popular videos", "music", "sports", "travel", "cooking", "science", "comedy", "news"),
        "he" to listOf("סרטונים פופולריים", "מוזיקה", "ספורט", "טיולים", "בישול", "מדע", "הומור", "חדשות"),
        "uk" to listOf("популярні відео", "музика", "спорт", "подорожі", "кулінарія", "наука", "гумор", "новини"),
        "es" to listOf("videos populares", "música", "deportes", "viajes", "cocina", "ciencia", "humor", "noticias"),
        "fr" to listOf("vidéos populaires", "musique", "sport", "voyages", "cuisine", "science", "humour", "actualités"),
        "de" to listOf("beliebte Videos", "Musik", "Sport", "Reisen", "Kochen", "Wissenschaft", "Comedy", "Nachrichten"),
        "ar" to listOf("فيديوهات رائجة", "موسيقى", "رياضة", "سفر", "طبخ", "علوم", "كوميديا", "أخبار"),
        "pt" to listOf("vídeos populares", "música", "esportes", "viagens", "culinária", "ciência", "humor", "notícias"),
        "it" to listOf("video popolari", "musica", "sport", "viaggi", "cucina", "scienza", "commedia", "notizie"),
        "ja" to listOf("人気動画", "音楽", "スポーツ", "旅行", "料理", "科学", "お笑い", "ニュース"),
        "ko" to listOf("인기 동영상", "음악", "스포츠", "여행", "요리", "과학", "코미디", "뉴스"),
        "zh" to listOf("热门视频", "音乐", "体育", "旅行", "美食", "科学", "喜剧", "新闻"),
        "hi" to listOf("लोकप्रिय वीडियो", "संगीत", "खेल", "यात्रा", "खाना बनाना", "विज्ञान", "कॉमेडी", "समाचार")
    )
    fun priority(language: String?, policy: LearningPolicy): Double {
        val index = policy.languages.indexOf(language)
        return if(index < 0) 0.0 else .24 / (index + 1)
    }
}

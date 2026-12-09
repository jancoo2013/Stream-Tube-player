package com.jancoo2013.extractorlab

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt
import com.jancoo2013.extractorlab.RecommendationModel as Model

internal data class ManualTopic(val id: String, val label: String, val weight: Int = 50,
    val english: String = "", val custom: Boolean = false)
internal data class TopicMatch(val adjustment: Double, val label: String)
internal data class ParsedManualInterests(val topics: List<ManualTopic>, val hadMultipleExclusiveTopics: Boolean = false)

internal object ManualInterests {
    private data class Definition(val topic: ManualTopic, val roots: List<String>, val ru: List<String>, val en: List<String>)
    private fun definition(id: String, label: String, roots: String, ru: String, en: String) =
        Definition(ManualTopic(id,label),roots.split(' '),ru.split('|'),en.split('|'))
    private val definitions = listOf(
        definition("science","Наука и физика","наук науч физик физич квант астроном космос вселен гравитац relativity physics quantum science astronomy astrophysics universe cosmology telescope",
            "физика и космология|научные открытия","physics and cosmology|science explained"),
        definition("philosophy","Философия","философ метафиз эпистемолог этик будд дзогчен адвайт даос сознани стоиц philosophy philosophical metaphysics epistemology ethics buddhism dzogchen advaita taoism consciousness stoicism",
            "философия сознания|философские лекции","philosophy of mind|philosophy lectures"),
        definition("technology","Технологии и ИИ","технолог нейросет нейрон программир робот искусствен интеллект вычисл computer software programming coding robotics artificial intelligence technology neural machine learning",
            "искусственный интеллект и технологии|программирование и робототехника","artificial intelligence technology|programming robotics"),
        definition("history","История","истори археолог древн средневек цивилизац импер history historical archaeology ancient medieval civilization empire",
            "исторические документальные фильмы|история цивилизаций","history documentaries|ancient civilizations"),
        definition("economics","Экономика и финансы","эконом финанс инвести акци фондов инфляц бюджет бирж econom finance financial investment investing stock inflation",
            "экономика и инвестиции|финансовые рынки","economics and investing|financial markets"),
        definition("politics","Политика","полит выбор государств парламент правительств дипломат президент геополит politic election government parliament diplomacy geopolit president",
            "политические новости и аналитика|международная политика","political analysis|international politics"),
        definition("entertainment","Развлечения","развлеч юмор комед анекдот стендап прикол концерт музыка сериал comedy entertainment funny humor humour music concert sitcom prank",
            "юмор и развлечения|музыка и концерты","comedy entertainment|music concerts")
    )
    val defaults: List<ManualTopic> = definitions.map { it.topic }
    private val byId = definitions.associateBy { it.topic.id }
    private val displayOrder = defaults.mapIndexed { index, topic -> topic.id to index }.toMap()
    const val MAX_CUSTOM = 16
    const val WEIGHT_STEP = 5
    private const val EXCLUSIVE_WEIGHT = 100

    // Built-ins follow the editor order. Custom topics share a rank and retain their saved order.
    private fun exclusiveTopicIndex(topics: List<ManualTopic>): Int? =
        topics.indices.asSequence()
            .filter { topics[it].weight == EXCLUSIVE_WEIGHT }
            .minByOrNull { displayOrder[topics[it].id] ?: defaults.size }

    fun exclusiveTopic(topics: List<ManualTopic>): ManualTopic? =
        exclusiveTopicIndex(topics)?.let { topics[it] }

    fun maxWeight(topics: List<ManualTopic>, topicId: String): Int {
        val exclusive = exclusiveTopic(topics)
        return if (exclusive == null || exclusive.id == topicId) EXCLUSIVE_WEIGHT
        else EXCLUSIVE_WEIGHT - WEIGHT_STEP
    }

    fun withWeight(topics: List<ManualTopic>, topicId: String, requestedWeight: Int): List<ManualTopic> {
        val normalized = normalizeExclusivePriority(topics).topics
        val exclusive = exclusiveTopicIndex(normalized)
        val changed = exclusive?.takeIf { normalized[it].id == topicId }
            ?: normalized.indexOfFirst { it.id == topicId }
        val weight = requestedWeight.coerceIn(0, maxWeight(normalized, topicId))
        return normalized.mapIndexed { index, topic -> if (index == changed) topic.copy(weight = weight) else topic }
    }

    private fun normalizeExclusivePriority(topics: List<ManualTopic>): ParsedManualInterests {
        if (topics.count { it.weight == EXCLUSIVE_WEIGHT } <= 1) return ParsedManualInterests(topics)
        val retainedIndex = exclusiveTopicIndex(topics)
        val normalized = topics.mapIndexed { index, topic ->
            if (topic.weight == EXCLUSIVE_WEIGHT && index != retainedIndex) {
                topic.copy(weight = EXCLUSIVE_WEIGHT - WEIGHT_STEP)
            } else topic
        }
        return ParsedManualInterests(normalized, hadMultipleExclusiveTopics = true)
    }

    fun parse(value: String?): List<ManualTopic> = parseProfile(value).topics

    fun parseProfile(value: String?): ParsedManualInterests {
        val saved = runCatching {
            val arr = JSONArray(value ?: "[]")
            (0 until minOf(arr.length(),64)).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val base = importsById[id]?.topic
                val weight = o.optInt("weight",50).coerceIn(0,EXCLUSIVE_WEIGHT)
                if(base!=null) base.copy(weight=weight)
                else if(id.matches(Regex("custom-[a-f0-9-]{36}")) && o.optString("label").trim().isNotEmpty()) {
                    val label = o.optString("label").trim().take(80)
                    val english = o.optString("english").trim().take(120)
                    // Old neutral auto-generated token suggestions had deterministic IDs.
                    // Preserve genuine custom topics and any explicitly non-neutral old rule.
                    if (weight == 50 && english.isEmpty() && id == legacySuggestedId(label)) null
                    else ManualTopic(id,label,weight,english,true)
                } else null
            }.distinctBy { it.id }
        }.getOrDefault(emptyList())
        val map = saved.associateBy { it.id }
        val ordered = importDefinitions.mapNotNull { map[it.topic.id] } + saved.filter { it.custom }.take(MAX_CUSTOM)
        return normalizeExclusivePriority(ordered)
    }
    fun encode(topics: List<ManualTopic>): String = JSONArray().apply {
        val clamped = topics.map { it.copy(weight = it.weight.coerceIn(0, EXCLUSIVE_WEIGHT)) }
        normalizeExclusivePriority(clamped).topics.forEach { t ->
            put(JSONObject().put("id",t.id).put("label",t.label)
                .put("weight",t.weight).put("english",t.english))
        }
    }.toString()
    fun custom(label: String, english: String): ManualTopic =
        ManualTopic("custom-"+UUID.randomUUID(),label.trim().take(80),75,english.trim().take(120),true)
    // Use the same fixed bilingual topic classifier for local evidence and Takeout.
    // Never expose individual title/search tokens as automatically created sliders.
    // Only compute this when the editor requests it, not on every feed refresh.
    fun suggested(evidence: List<Model.Evidence>, now: Long): List<ManualTopic> {
        val scores = mutableMapOf<String, ImportedWeight>()
        for (event in evidence) {
            if (!event.strength().isFinite() || event.strength() <= 0.0) continue
            val recent = event.strength() * Model.decay(now, event.time(), 35.0)
            val longTerm = event.strength() * Model.decay(now, event.time(), 150.0)
            for ((id, confidence) in importTopicStrengths(event.item())) {
                val weight = ImportedWeight(recent, longTerm) * confidence
                scores[id] = (scores[id] ?: ImportedWeight(0.0, 0.0)) + weight
            }
        }
        // Require substantive evidence and at least half the strongest topic's weight.
        // Local suggestions remain neutral until explicitly edited.
        return importedSliders(ImportedSignals(scores.filterValues { it.relevance >= .30 }))
            .map { it.copy(weight = 50) }
    }

    private fun legacySuggestedId(label: String): String =
        "custom-" + UUID.nameUUIDFromBytes(("stream-tube-interest:" +
            label.trim().lowercase(java.util.Locale.ROOT)).toByteArray(Charsets.UTF_8))
    fun active(topics: List<ManualTopic>) = topics.filter { it.weight != 50 }
    private fun matches(word: String, root: String): Boolean = word == root ||
        (root.length >= 4 && word.startsWith(root))
    private fun strength(item: Model.Item, topic: ManualTopic): Double {
        val words = item.words().filterKeys { !it.contains(' ') }
        val definition = byId[topic.id]
        if(definition!=null) return words.entries.filter { (word,_) -> definition.roots.any { matches(word,it) } }
            .maxOfOrNull { it.value }?.coerceIn(0.0,1.0) ?: 0.0
        if (!topic.custom) return 0.0 // Import-only catalog topics use the shared classifier.
        val variants = listOf(topic.label,topic.english).filter { it.isNotBlank() }.map { text ->
            Model.words(text,null).keys.filter { !it.contains(' ') }
        }.filter { it.isNotEmpty() }
        return variants.maxOfOrNull { variant ->
            val weights = variant.map { root -> words.entries.filter { matches(it.key,root) }.maxOfOrNull { it.value } ?: 0.0 }
            if(weights.count { it>0 } * 2 <= variant.size && variant.size>1) 0.0 else weights.average()
        }?.coerceIn(0.0,1.0) ?: 0.0
    }
    // Transient 64-bit mask order. Keep existing topic IDs stable; only aggregate IDs/weights persist.
    private val importDefinitions = definitions + listOf(
        definition("sports","Спорт","спорт футбол хоккей баскетбол теннис тренировки fitness sports football basketball tennis soccer cycling",
            "спорт и тренировки|техника бега и велоспорт","sports and fitness|running and cycling technique"),
        definition("cooking","Кулинария","рецепт кулинар выпеч готовим блюдо recipe cooking baking culinary kitchen",
            "рецепты и кулинария|домашняя выпечка","cooking recipes|bread baking tutorials"),
        definition("travel","Путешествия","путешеств туризм поход треккинг travel hiking tourism trekking",
            "путешествия и походы|маршруты для треккинга","travel and hiking|trekking routes"),
        definition("gaming","Видеоигры","видеоигр геймплей прохожд стриминг gameplay gaming walkthrough minecraft",
            "видеоигры и прохождения|геймплей и обзоры игр","video game gameplay|gaming walkthroughs and reviews"),
        definition("motoring","Автомобили","автомобил автосервис мотоцикл мотор motorcycle automotive motorsport car",
            "автомобили и автоспорт|автомобильные тест драйвы","cars and motorsport|automotive test drives"),
        definition("crafts","Мастерская","столяр сварка токар фрезер cnc machining woodworking welding metalworking",
            "ЧПУ и металлообработка|столярное дело и сварка","CNC machining and metalworking|woodworking and welding"),
        definition("nature","Природа","природ животн орнитолог wild wildlife nature gardening садов ботан",
            "природа и садоводство|наблюдение за птицами","wildlife and gardening|birdwatching and nature"),
        definition("languages","Изучение языков","граммат словар английск иврит grammar vocabulary hebrew pronunciation",
            "изучение языков и грамматика|произношение и лексика","language learning and grammar|pronunciation and vocabulary lessons"),
        definition("chess","Шахматы","шахмат chess chessboard шахматист",
            "шахматы разбор партий|шахматные дебюты и эндшпиль","chess game analysis|chess openings and endgames"),
        definition("mathematics","Математика","математ алгебр геометр тополог комбинатор calculus algebra topology combinatorics mathematics",
            "математика и алгебра|математический анализ","mathematics and algebra|calculus tutorials"),
        definition("medicine","Медицина","медицин хирург кардиолог невролог анатом pharmacology cardiology surgery neurology anatomy medicine",
            "медицина и анатомия|медицинские исследования","medicine and anatomy|medical science explained"),
        definition("psychology","Психология","психолог психотерап когнитив психичес psychology psychotherapy psychologist* cognitive behavioral",
            "психология и психотерапия|когнитивная психология","psychology and psychotherapy|cognitive psychology"),
        definition("education","Образование и педагогика","педагог дидактик преподаван учебник педагогичес pedagogy educator* teaching classroom curriculum",
            "педагогика и обучение|методика преподавания","pedagogy and teaching|classroom education methods"),
        definition("law","Право и законодательство","юриспруд юрист адвокат правовед судебн адвокатур jurisprudence lawyer* attorney* litigation legislation",
            "юриспруденция и право|судебная практика","law and jurisprudence|legal education"),
        definition("business","Бизнес и предпринимательство","предприниматель стартап франчайз маркетинг брендинг startup* entrepreneur* marketing franchise*",
            "бизнес и предпринимательство|маркетинг и стартапы","entrepreneurship and business|startup marketing"),
        definition("cybersecurity","Кибербезопасность","кибербезопас киберзащит криптограф пентест cybersecurity cryptography pentest* malware ransomware",
            "кибербезопасность и защита данных|криптография","cybersecurity and data protection|cryptography tutorials"),
        definition("electronics","Электроника","электроник микросхем транзистор осциллограф электротех схемотех electronics transistor* oscilloscope* circuitry soldering",
            "электроника и схемотехника|ремонт электроники","electronics and circuits|electronics repair"),
        definition("architecture","Архитектура","архитектур архитектор градостроитель урбанист architecture architect* urbanism",
            "архитектура и градостроительство|архитектурные стили","architecture and urbanism|architectural design"),
        definition("home_repair","Дом и ремонт","сантехник штукатур шпаклев кафел гипсокартон plumbing drywall tiling renovation*",
            "ремонт дома и сантехника|отделочные работы","home renovation and plumbing|drywall and tiling"),
        definition("photography","Фотография","фотограф фотосъем фотокамер photography photographer* aperture portraiture",
            "фотография и фотосъемка|обработка фотографий","photography techniques|photo editing tutorials"),
        definition("filmmaking","Видеопроизводство","видеомонтаж видеосъем кинопроизвод операторск cinematography filmmaking videography storyboard*",
            "видеомонтаж и видеосъемка|кинопроизводство","filmmaking and cinematography|video editing workflow"),
        definition("art","Изобразительное искусство","живопис акварел скульптур иллюстрац watercolor* watercolour* sculpture* painting illustrator*",
            "живопись и акварель|рисование и скульптура","painting and watercolor|drawing and sculpture"),
        definition("design","Дизайн","типограф дизайн дизайнер typography designer*",
            "графический дизайн и типографика|дизайн интерфейсов","graphic design typography|interface design"),
        definition("books","Книги и литература","литератур книгообзор писател стихотвор поэзи литературовед literature novelist* poetry audiobook*",
            "книги и литература|литературный анализ","books and literature|literary analysis"),
        definition("music","Музыка и инструменты","гитар пианин фортепиан вокал композитор оркестр guitar* piano* vocalist* orchestra* songwriting",
            "музыка и музыкальные инструменты|теория музыки","music instruments and performance|music theory lessons"),
        definition("cinema","Кино и сериалы","кинообзор кинокритик кинематограф кинофильм filmreview cinema cinematheque showrunner*",
            "обзоры кино и сериалов|история кинематографа","cinema and movie reviews|film criticism"),
        definition("fashion","Мода и одежда","гардероб подиум кутюр fashion wardrobe* couture streetwear",
            "мода и гардероб|стиль одежды","fashion and wardrobe|clothing style"),
        definition("beauty","Красота и уход","косметик макияж маникюр парикмахер косметолог skincare makeup manicure* hairstyl*",
            "косметика и уход за кожей|макияж и прически","skincare and makeup|hair styling tutorials"),
        definition("pets","Домашние животные","собаковод кинолог ветеринар аквариумист котен щенок щенк veterinarian* puppy puppies kitten* aquarium* dogtraining",
            "домашние животные и уход|дрессировка собак","pet care and training|dog training tips"),
        definition("gardening","Сад и огород","огород садов теплиц рассада рассад овощевод gardening greenhouse* horticulture composting",
            "садоводство и огород|выращивание растений","gardening and vegetables|greenhouse growing"),
        definition("geography","География и геология","географ геолог картограф минералог тектоник вулкан geography geology cartography mineralogy tectonic*",
            "география и геология|геологические процессы","geography and geology|geology and minerals"),
        definition("aviation","Авиация","авиаци авиастро самолет авиадвигател аэродинамик aircraft* aviation aerodynamics airliner*",
            "авиация и самолетостроение|аэродинамика самолета","aviation and aircraft engineering|flight aerodynamics"),
        definition("military","Военная история и техника","бронетех танков артиллери военнослуж military artillery armored armoured warship*",
            "военная история и техника|история вооруженных сил","military history documentaries|history of military technology"),
    )
    private val importsById = importDefinitions.associateBy { it.topic.id }.also {
        check(it.size == importDefinitions.size && it.size <= Long.SIZE_BITS)
    }
    /** Takeout contains evidence, not YouTube's internal interest percentages.
     * Normalize against the strongest detected topic, filter BEFORE rounding,
     * and never infer the exclusive 100% setting. Automatic ranking is unchanged. */
    fun importedSliders(signals: ImportedSignals): List<ManualTopic> {
        val known = signals.topics.filter { (id, weight) ->
            id in importsById && weight.relevance.isFinite() && weight.relevance > 0.0
        }
        val maximum = known.values.maxOfOrNull { it.relevance } ?: return emptyList()
        return known.entries.sortedWith(compareByDescending<Map.Entry<String, ImportedWeight>> { it.value.relevance }
            .thenBy { it.key }).mapNotNull { (id, weight) ->
            val relative = 100.0 * weight.relevance / maximum
            if (relative < 50.0) null else importsById.getValue(id).topic.copy(
                weight = (WEIGHT_STEP * (relative / WEIGHT_STEP).roundToInt()).coerceIn(50, 95))
        }
    }

    fun editorTopics(saved: List<ManualTopic>, automatic: List<ManualTopic>): List<ManualTopic> =
        saved + automatic.filter { inferred -> saved.none { it.id == inferred.id } }

    /** Untouched inferred sliders must not become manual constraints. */
    fun editorOverrides(topics: List<ManualTopic>, automatic: List<ManualTopic>,
        suggestions: List<ManualTopic>, editedIds: Set<String>): List<ManualTopic> {
        val inferred = automatic.map { it.id }.toSet()
        val suggested = suggestions.map { it.id }.toSet()
        return topics.filter { topic ->
            (topic.id !in inferred || topic.id in editedIds) &&
                (topic.id !in suggested || topic.weight != 50)
        }
    }

    fun importTopicMask(item: Model.Item): Long {
        val strengths = importTopicStrengths(item)
        return importDefinitions.foldIndexed(0L) { index, mask, definition ->
            if (definition.topic.id in strengths) mask or (1L shl index) else mask
        }
    }

    fun importTopicIds(mask: Long): Sequence<String> = importDefinitions.asSequence().mapIndexedNotNull { index, d ->
        d.topic.id.takeIf { mask and (1L shl index) != 0L }
    }

    fun importLabel(id: String, russian: Boolean): String? = importsById[id]?.let {
        if (russian) it.topic.label else when (id) {
            "science" -> "Science and physics"
            "technology" -> "Technology and AI"
            "economics" -> "Economics and finance"
            "crafts" -> "Machining and crafts"
            "nature" -> "Nature and gardening"
            "languages" -> "Language learning"
            "motoring" -> "Motoring"
            "mathematics" -> "Mathematics"
            "medicine" -> "Medicine"
            "psychology" -> "Psychology"
            "education" -> "Education"
            "law" -> "Law"
            "business" -> "Business"
            "cybersecurity" -> "Cybersecurity"
            "electronics" -> "Electronics"
            "architecture" -> "Architecture"
            "home_repair" -> "Home improvement"
            "photography" -> "Photography"
            "filmmaking" -> "Filmmaking"
            "art" -> "Visual arts"
            "design" -> "Design"
            "books" -> "Books and literature"
            "music" -> "Music"
            "cinema" -> "Cinema and TV"
            "fashion" -> "Fashion"
            "beauty" -> "Beauty and grooming"
            "pets" -> "Pets"
            "gardening" -> "Gardening"
            "geography" -> "Geography and geology"
            "aviation" -> "Aviation"
            "military" -> "Military history"
            else -> id.replaceFirstChar { letter -> letter.uppercaseChar() }
        }
    }

    fun importQueries(topic: String, language: String): List<String> = importsById[topic]?.let {
        if (language == "ru") it.ru else it.en
    }.orEmpty()

    // Import classification uses a precision-oriented vocabulary independent of manual
    // slider matching. Ambiguous roots require a phrase or another specific signal.
    private val ambiguous = setOf("истори", "history", "акци", "stock", "искусствен", "artificial", "machine", "learning",
        "прохожд", "стриминг", "мотор", "wild", "английск", "кухня", "kitchen", "поход", "выбор",
        "президент", "этик", "нейрон", "импер")
    private val importAliases = mapOf(
        "science" to "астрофизик термодинамик биологи генетик химия chemical genetics thermodynamics exoplanet*",
        "philosophy" to "феноменолог детерминизм онтолог этичес phenomenolog* determinis* ontolog*",
        "technology" to "кибербезопас микроконтроллер киберзащит cybersecurity microcontroller* semiconductor*",
        "history" to "историчес летопис палеолит историограф historiograph* paleolithic",
        "economics" to "облигац дивиденд макроэконом etf bonds dividend* stockmarket economic*",
        "politics" to "президентск избиратель legislation electoral political",
        "sports" to "волейбол биатлон лыжн volleyball triathlon running marathon",
        "cooking" to "ингредиент маринад закваск sourdough marinade*",
        "travel" to "турист кемпинг автопутешеств camping backpacking",
        "gaming" to "летсплей киберспорт плейтест esports speedrun* roguelike",
        "motoring" to "автоспорт автопром коробка передач motorcycles",
        "crafts" to "чпу шпиндел металлообработ токарн свароч фрезеров milling lathe* spindle*",
        "nature" to "птицевод орнитолог pollinator* birdwatching botanical",
        "languages" to "произношен аудирован лексик conjugation ",
        "chess" to "эндшпил гроссмейстер карлсен endgame* grandmaster* carlsen",
    ).mapValues { (_, terms) -> terms.split(' ').filter(String::isNotBlank) }
    private val importPhrases = mapOf(
        "science" to listOf("черн дыр", "black hole", "standard model"),
        "philosophy" to listOf("свобод вол", "free will", "moral responsibility"),
        "technology" to listOf("artificial intelligence", "machine learning", "искусствен интеллект", "операцион систем"),
        "history" to listOf("world history", "military history", "history documentary", "истори цивилизац", "истори войн"),
        "economics" to listOf("stock market", "stock exchange", "финансов рын", "рын акци", "ключев ставк"),
        "politics" to listOf("foreign policy", "политичес новост", "международ полит"),
        "travel" to listOf("walking tour", "турист маршрут"),
        "gaming" to listOf("video game", "прохожд игр"),
        "motoring" to listOf("test drive", "коробк передач"),
        "crafts" to listOf("режим резан", "tool offset", "metal cutting"),
        "languages" to listOf("english lesson", "language learning", "урок английск"),
        "chess" to listOf("сицилианск защит", "sicilian defense", "sicilian defence"),
    ).mapValues { (_, phrases) -> phrases.map { it.split(' ') } }

    private val importRoots = importDefinitions.associate { definition ->
        val id = definition.topic.id
        id to (definition.roots.filter { it !in ambiguous && ' ' !in it } + importAliases[id].orEmpty())
    }

    private fun importWord(word: String, root: String): Boolean = when {
        root.endsWith('*') -> word.startsWith(root.dropLast(1))
        root.all { it in 'a'..'z' } -> word == root || word == root + "s"
        else -> matches(word, root)
    }

    fun importTopicStrengths(item: Model.Item): Map<String, Double> {
        val words = item.words()
        val phrases = words.entries.filter { ' ' in it.key }.map { it.key.split(' ') to it.value }
        val titleOrDescription = mutableMapOf<String, Double>()
        val uploader = mutableMapOf<String, Double>()
        for ((id, roots) in importRoots) {
            val matchedWords = words.entries.filter { (word, _) ->
                ' ' !in word && roots.any { importWord(word, it) }
            }.map { it.value }
            val phraseWeight = phrases.filter { (words, _) ->
                importPhrases[id].orEmpty().any { (first, second) ->
                    importWord(words[0], first) && importWord(words[1], second)
                }
            }.maxOfOrNull { it.second } ?: 0.0
            when {
                matchedWords.any { it >= 1.0 } || phraseWeight >= .65 -> titleOrDescription[id] = 1.0
                matchedWords.count { it >= .38 } >= 2 || phraseWeight >= .24 -> titleOrDescription[id] = .65
                matchedWords.isNotEmpty() || phraseWeight > 0.0 -> {
                    if (matchedWords.any { it == .18 } || phraseWeight in 0.11..0.12) uploader[id] = .55
                }
            }
        }
        return titleOrDescription.ifEmpty { uploader }
    }

    fun match(item: Model.Item, topics: List<ManualTopic>): TopicMatch {
        val classified by lazy { importTopicStrengths(item) }
        val contributions = active(topics).map { t ->
            val evidence = if (!t.custom && t.id !in byId) classified[t.id] ?: 0.0 else strength(item,t)
            t to (1.6*(t.weight-50)/50.0 * evidence)
        }
        val positive = contributions.maxByOrNull { it.second }?.takeIf { it.second>0 }
        val negative = contributions.minOfOrNull { it.second }?.coerceAtMost(0.0) ?: 0.0
        val adjustment = ((positive?.second ?: 0.0)+negative).coerceIn(-1.6,1.6)
        return TopicMatch(adjustment,if(adjustment>0) positive?.first?.label.orEmpty() else "")
    }
    /**
     * Extreme slider values are selection constraints, not ranking weights:
     * 0% blocks all metadata-matching topics; 100% permits only videos with
     * title/description evidence for the exclusive topic. A 0% topic wins
     * if a video has overlapping topic evidence. Unknown topics fail closed
     * only when a 100% constraint is selected.
     */
    fun allowed(item: Model.Item, topics: List<ManualTopic>): Boolean {
        val classified by lazy { importTopicStrengths(item) }
        fun topicStrength(topic: ManualTopic): Double = maxOf(strength(item, topic),
            if (topic.custom) 0.0 else classified[topic.id] ?: 0.0)
        if (topics.any { it.weight == 0 && topicStrength(it) > 0.0 }) return false
        val required = exclusiveTopic(topics) ?: return true
        return strength(item, required) >= 0.38 || (!required.custom && (classified[required.id] ?: 0.0) >= .65)
    }

    /** One evidence-based bucket per video. Search provenance alone is insufficient. */
    fun diversityTopic(item: Model.Item, manual: List<ManualTopic>, imported: Set<String>): String? {
        return diversityMatches(item, manual, imported).entries
            .maxWithOrNull(compareBy<Map.Entry<String, Double>> { it.value }.thenBy { it.key })?.key
    }

    /** Require corroborated metadata and a single strongest topic for saturation. */
    fun saturationTopic(item: Model.Item, manual: List<ManualTopic> = emptyList(), scheduled: String? = null): String? {
        val evidence = diversityMatches(item, manual, emptySet()).ifEmpty { importTopicStrengths(item) }
        val strongest = evidence.values.maxOrNull() ?: return null
        if (strongest < HomeSaturation.MIN_TOPIC_CONFIDENCE) return null
        val resolved = evidence.entries.singleOrNull { it.value == strongest }?.key ?: return null
        return resolved.takeIf { scheduled == null || it == scheduled }
    }

    fun diversityMatches(item: Model.Item, manual: List<ManualTopic>, imported: Set<String>): Map<String, Double> {
        val classified by lazy { importTopicStrengths(item) }
        val matches = manual.mapNotNull { topic ->
            val direct = strength(item, topic)
            val inferred = if (topic.custom) 0.0 else classified[topic.id] ?: 0.0
            if (direct >= .38 || inferred >= .65) topic.id to maxOf(direct, inferred) else null
        } + if (imported.isEmpty()) emptyList() else classified.entries
            .filter { it.key in imported && it.value > 0 }.map { it.key to it.value }
        return matches.toMap()
    }

    fun sources(policy: LearningPolicy, onlyStrict: Boolean = false): List<String> {
        if(!policy.personal) return emptyList()
        val topics = if (onlyStrict) listOfNotNull(exclusiveTopic(policy.manualTopics))
        else policy.manualTopics.filter { it.weight > 0 }
            .sortedWith(compareByDescending<ManualTopic> { it.weight }.thenBy { it.id })
        if(topics.isEmpty()) return emptyList()
        val languages = policy.languages.ifEmpty { listOf("ru","en") }
        val buckets = topics.map { t ->
            (0..1).flatMap { variant -> languages.mapNotNull { lang ->
                val d = importsById[t.id]
                val query = if(d!=null) when(lang) {
                    "ru" -> d.ru.getOrNull(variant)
                    "en" -> d.en.getOrNull(variant)
                    else -> if(variant==0) d.en.first() else null
                } else if(variant==0) if(lang=="en" && t.english.isNotBlank()) t.english else t.label else null
                query?.let { "manual:$lang:${t.id}:$it" }
            } }
        }
        return (0 until (buckets.maxOfOrNull { it.size } ?: 0)).flatMap { i -> buckets.mapNotNull { it.getOrNull(i) } }.distinct()
    }
    fun sourceTopic(source: String): String? = if(source.startsWith("manual:")) source.split(':',limit=4).getOrNull(2) else null
}

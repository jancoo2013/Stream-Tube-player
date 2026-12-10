package com.jancoo2013.extractorlab

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.Callable
import org.schabi.newpipe.extractor.Page
import com.jancoo2013.extractorlab.RecommendationModel as Model

private const val DISCOVERY_REQUEST_TIMEOUT_MS = 18_000L
private const val PUBLIC = "public:overview"
internal const val REFRESH_BUDGET = 3
internal data class RecRow(val hit: LabProvider.Hit, val reason: String, val score: Model.Score,
    val stamp: RecommendationStamp? = null, val repeatWatch: Boolean = false,
    val catalogText: String? = null, val catalogLanguage: String? = null, val saturationTopic: String? = null)
internal data class FeedSnapshot(val rows: List<RecRow>, val resume: List<LabProvider.Hit>, val personalized: Boolean,
    val sources: Map<String,Int>, val cached: Int, val filtered: Int, val duplicates: Int, val lastSuccess: Long,
    val observations: Int, val topics: List<String>, val channels: List<String>, val attempts: Int, val recentFailure: Boolean,
    val importedTopicsActive: Boolean, val engine2Used: Boolean = false,
    val topicAudit: Rec06TopicAudit? = null, val importedWatchIndexUnavailable: Boolean = false,
    val eligibleUnseen: Int = 0)

private fun LabProvider.Hit.item(extra: String? = null, language: String? = null) =
    Model.item(id(),channelId(),title(),extra ?: shortDescription(),language,duration(),publishedMs() ?: 0L,channel())

private data class Cached(val hit: LabProvider.Hit, val source: String, val item: Model.Item, val snippet: String? = null)
private fun LibraryDb.catalog(now: Long) = rows("""SELECT v.id,v.title,v.channel_name,v.thumbnail,
    v.duration_s,v.views,v.published,v.channel_id,v.published_ms,v.rec_text,v.rec_language,c.source
    FROM rec_cache c JOIN videos v ON v.id=c.video_id WHERE c.fetched>=? ORDER BY c.fetched DESC,c.rowid LIMIT $REC_CATALOG_MAX_ROWS""",
    (now-REC_CATALOG_TTL_DAYS*DAY_MS).toString()) { c ->
    val hit = LabProvider.Hit(c.getString(0),c.getString(1),c.getString(2),c.getString(3),
        if(c.isNull(4)) -1 else c.getLong(4), if(c.isNull(5)) -1 else c.getLong(5),c.getString(6),
        c.getString(7),if(c.isNull(8)) null else c.getLong(8))
    Cached(hit,c.getString(11),hit.item(c.getString(9),c.getString(10)),c.getString(9))
}
// Round across each channel's newest upload before admitting a second or third upload.
// Retain description/language evidence so hard exclusions see the same metadata as search candidates.
private fun LibraryDb.subscriptionCatalog() = rows("""SELECT v.id,v.title,v.channel_name,v.thumbnail,
    v.duration_s,v.views,v.published,v.channel_id,v.published_ms,v.rec_text,v.rec_language
    FROM videos v JOIN feed f ON f.video_id=v.id JOIN subscriptions s ON s.id=f.channel_id
    GROUP BY v.id ORDER BY min(f.ordinal),v.published_ms DESC,v.id LIMIT 600""") { c ->
    val hit = LabProvider.Hit(c.getString(0),c.getString(1),c.getString(2),c.getString(3),
        if(c.isNull(4)) -1 else c.getLong(4), if(c.isNull(5)) -1 else c.getLong(5),c.getString(6),
        c.getString(7),if(c.isNull(8)) null else c.getLong(8),c.getString(9))
    Cached(hit,"feed",hit.item(c.getString(9),c.getString(10)),c.getString(9))
}
internal fun LibraryDb.recommendations(current: LabProvider.Hit? = null, related: List<LabProvider.Hit> = emptyList(),
                                       now: Long = System.currentTimeMillis(),
                                       excludeIds: Set<String> = emptySet(),
                                       previousPage: Set<String> = emptySet(),
                                       includeTopicAudit: Boolean = false,
                                       refreshExcludedIds: Set<String> = emptySet(),
                                       retainedHomeRows: List<RecRow> = emptyList(),
                                       homeSeenIds: Set<String> = emptySet(),
                                       homeAppendLimit: Int = 60,
                                       homeSeed: Long = 0,
                                       saturationInput: HomeSaturationInput? = null): FeedSnapshot {
    require(homeAppendLimit in 0..60)
    require(current == null || (retainedHomeRows.isEmpty() && homeSeenIds.isEmpty()))
    val settings = policy()
    val data = learned(now,settings.personal,settings.takeoutRevision,
        recentTopicPolicy = settings.takeIf { current == null && it.learning })
    val eligibleImports = data.imported.withoutManualOverrides(settings.manualTopics).eligibleTopics(settings)
    val localSubscriptions = if (settings.personal) subscriptions().map { it.id }.toSet() else emptySet()
    val hard = recommendationExclusions()
    val blocked = hard.channels
    val dismissed = hard.videos
    val resume = if (current != null) emptyList() else videos("""JOIN positions p ON p.video_id=v.id
        JOIN history h ON h.video_id=v.id WHERE p.position_ms>0 AND (v.duration_s IS NULL OR p.position_ms<v.duration_s*1000)
        AND NOT EXISTS (SELECT 1 FROM rec_exclusions x WHERE (x.kind='video' AND x.id=v.id)
        OR (x.kind='channel' AND x.id=v.channel_id)) ORDER BY h.watched_ms DESC LIMIT 10""").filter { hard.allows(it) }
    val hidden = dismissed + resume.map { it.id() } + excludeIds + listOfNotNull(current?.id())
    val useEngine2 = settings.engine2Active()
    val diversityManual = settings.manualTopics.filter { it.weight in 1..99 }
    val session = if (current == null) sessionEvidence(settings, now, blocked, dismissed) else SessionEvidence()
    val sessionChannels = session.channelWeights.keys
    val personalized = settings.personal && (session.topics.isNotEmpty() || localSubscriptions.isNotEmpty() ||
        data.hasInterests || (current == null && settings.manualTopics.any { it.weight > 0 }) ||
        ManualInterests.active(settings.manualTopics).isNotEmpty())
    val diversityWeights = if (current == null && personalized)
        effectiveDiscoveryWeights(data, settings, now, blocked, dismissed, session.topics) else emptyMap()
    val runtime = if (useEngine2) rec06Replay(settings, now, blocked, hidden) else null
    val semanticSources = runtime?.queries().orEmpty().map(::semanticCacheKey).toSet()
    val catalog = catalog(now)
    val entries = mutableListOf<Cached>()
    current?.let { hit -> related.take(30).forEach { entries += Cached(it,"related:"+hit.id(),it.item()) } }
    for (entry in catalog) {
        val source = entry.source
        val eligible = when (source.substringBefore(':')) {
            "public" -> true
            "semantic-cache" -> useEngine2 && source in semanticSources
            "manual" -> {
                val topicId = ManualInterests.sourceTopic(source)
                settings.personal && settings.manualTopics.any { it.id == topicId && it.weight > 0 }
            }
            "import-topic" -> source.substringAfterLast(':') in eligibleImports
            "recent-topic" -> settings.learning && source.substringAfterLast(':') in diversityWeights
            "related" -> source.substringAfter(':').let { it == current?.id() || it in data.seeds }
            "channel" -> data.hasInterests || source.substringAfter(':') in sessionChannels
            else -> data.hasInterests
        }
        if (eligible && hard.allowsSource(source)) entries += entry
    }
    if (localSubscriptions.isNotEmpty()) entries += subscriptionCatalog()
    // Cache retention is independent of the active feed. Keep enough metadata to
    // revalidate an on-screen card even if its catalog association was evicted.
    val availableIds = entries.mapTo(hashSetOf()) { it.hit.id() }
    for (row in retainedHomeRows) if (availableIds.add(row.hit.id())) {
        entries += Cached(row.hit, "retained", row.hit.item(row.catalogText, row.catalogLanguage), row.catalogText)
    }
    val groups = entries.groupBy { it.hit.id() }.filter { (id, matches) ->
        hard.allows(id, matches.map { it.hit.channelId() })
    }.mapValues { (_, matches) -> matches.sortedByDescending { NetworkPolicy.validChannelId(it.hit.channelId()) } }
    val storedAudio = audioLanguageEvidence()
    val audioEvidence = groups.mapNotNull { (id, matches) ->
        val evidence = storedAudio[id] ?: matches.firstOrNull {
            AudioChoices.languages(it.item.language()).isNotEmpty()
        }?.item?.language()
        evidence?.takeIf { AudioChoices.languages(it).isNotEmpty() }?.let { id to it }
    }.toMap()
    val languages = groups.mapValues { (id, matches) ->
        val explicit = matches.firstOrNull { it.item.language().isNotBlank() }?.item?.language()
        if (useEngine2) AudioChoices.recommendationLanguage(matches.first().hit.title(), audioEvidence[id], settings)
        else AudioChoices.best(audioEvidence[id], settings)
            ?: ContentLanguages.infer(matches.first().hit.title(), explicit, matches.firstNotNullOfOrNull { it.snippet ?: it.hit.shortDescription() })
    }
    // Diagnostics only: inspect the pool before per-video topic filtering.
    // Conflicting titles, hidden videos and blocked channels never become audit evidence.
    val topicAudit = if (includeTopicAudit && useEngine2 && settings.hasAbsoluteRules()) {
        val auditCandidates = groups.mapNotNull { (id, matches) ->
            val hit = matches.first().hit
            val language = languages[id]
            if (id in hidden || !NetworkPolicy.validId(id) ||
                matches.any { it.hit.title() != hit.title() || it.hit.channelId() != hit.channelId() } ||
                hit.channelId() in blocked || (blocked.isNotEmpty() && hit.channelId().isNullOrBlank()) ||
                (settings.languages.isNotEmpty() && language !in settings.languages)) null
            else Rec06AuditCandidate(id,hit.title(),language)
        }
        Rec06ShadowClassifier.audit(auditCandidates,settings.manualTopics) {
            topicMetadata(it.id,it.title,now)
        }
    } else null
    val allowedGroups = groups.filterKeys {
        // Presentation-only exclusion: do not discard the user's learning evidence.
        if (current == null && it in refreshExcludedIds) false
        else if (useEngine2) settings.admitsRecommendationLanguage(languages[it])
        else ContentLanguages.allowed(languages[it], settings)
    }
    // Apply the repeat rule only to personalized home recommendations.
    // Playback context and explicit searches/shelves remain unchanged.
    val watchCounts = if (current == null && settings.personal) confirmedWatchCounts() else emptyMap()
    val repeatIds = watchCounts.filterValues { it >= 2 }.keys
    val singleIds = watchCounts.filterValues { it == 1 }.keys
    val legacyWatched = if (current == null && settings.personal) legacyWatchedIds() else emptySet()
    val importedWatch = if (current == null && settings.personal)
        importedWatchIndex(settings.takeoutRevision) else ImportedWatchState.None
    val importedIndex = (importedWatch as? ImportedWatchState.Ready)?.index
    val subscribed = localSubscriptions
    val candidatesBeforeTopics = allowedGroups.values.map { matches ->
        val entry = matches.maxByOrNull { it.item.words().size } ?: matches.first()
        val item = if (eligibleImports.isEmpty()) entry.item else Model.withTopicTags(entry.item,
            ManualInterests.importTopicStrengths(entry.item).filterKeys { it in eligibleImports })
        Model.Candidate(item,entry.hit.channelId() in subscribed,entry.hit.id() in data.seen || entry.hit.id() in repeatIds,
            matches.any { it.source.startsWith("related:") && (current==null || it.source=="related:"+current.id()) })
    }
    // Apply hard topic constraints BEFORE scoring. A ranking penalty could still
    // leak excluded videos into the feed when fewer candidates are available.
    val candidates = if (settings.personal) candidatesBeforeTopics.filter {
        val id = it.item().id()
        id !in singleIds && !(current == null && id !in repeatIds &&
            (id in data.seen || id in legacyWatched || importedIndex?.contains(id) == true)) &&
            ManualInterests.allowed(it.item(),settings.manualTopics)
    } else candidatesBeforeTopics
    fun publicItem(candidate: Model.Candidate): Rec06PublicItem {
        val id = candidate.item().id()
        val entry = groups.getValue(id).maxByOrNull { it.item.words().size }!!
        return Rec06PublicItem(candidate, com.jancoo2013.extractorlab.discovery.semantic.PublicVideoText(
            entry.hit.title().orEmpty(), (entry.snippet ?: entry.hit.shortDescription()).orEmpty(),
            entry.hit.channel().orEmpty(), ContentLanguages.recommendationTitle(entry.hit.title())),
            if (candidate.subscription()) "feed" else entry.source.substringBefore(':'),
            recommendationLanguage = languages[id])
    }
    val candidateById = candidates.associateBy { it.item().id() }
    val revalidated = retainedHomeRows.mapNotNull { row ->
        val id = row.hit.id()
        val candidate = candidateById[id] ?: return@mapNotNull null
        if (id in hidden || candidate.item().channel() in blocked ||
            (runtime != null && !runtime.admits(publicItem(candidate)))) return@mapNotNull null
        val group = groups.getValue(id)
        val evidence = group.maxByOrNull { it.item.words().size }!!
        row.copy(hit = group.first().hit, repeatWatch = id in repeatIds, stamp = null,
            catalogText = evidence.snippet, catalogLanguage = audioEvidence[id] ?: evidence.item.language())
    }
    // Presentation-only exclusions: do not remove learning evidence or weaken admission.
    val alreadyShown = homeSeenIds + retainedHomeRows.map { it.hit.id() }
    val retained = appendHomeRows(revalidated, emptyList(), 0)
    val pageCandidates = candidates.filterNot { it.item().id() in alreadyShown }
    val manualMatches = if(settings.personal) candidates.associate { it.item().id() to ManualInterests.match(it.item(),settings.manualTopics) } else emptyMap()
    val diversityImports = diversityWeights.keys - diversityManual.map { it.id }.toSet()
    val topicByVideo = if (diversityWeights.isEmpty()) emptyMap() else candidates.mapNotNull {
        val item = it.item()
        ManualInterests.diversityTopic(item, diversityManual, diversityImports)?.let { topic -> item.id() to topic }
    }.toMap()
    val homeSaturationEnabled = current == null && settings.personal && settings.learning
    val exclusive = ManualInterests.exclusiveTopic(settings.manualTopics) != null
    fun saturationTopic(item: Model.Item): String? =
        if (homeSaturationEnabled && !exclusive)
            ManualInterests.saturationTopic(item, diversityManual, topicByVideo[item.id()])
        else null
    val saturation = saturationInput?.takeIf { homeSaturationEnabled && homeAppendLimit > 0 }?.let { input ->
        val impressions = input.impressions.filter { it.videoId !in dismissed && it.channelId !in blocked }
        val watchTopics = if (exclusive || impressions.none { it.broadTopic != null }) emptyMap()
            else session.topics.mapNotNull { watch ->
                saturationTopic(watch.item())?.let { watch.item().id() to it }
            }.toMap()
        HomeSaturation(input.copy(impressions = impressions), session, watchTopics)
    }
    val topicSchedule = Model.TopicSchedule(diversityWeights,
        settings.epoch xor homeSeed xor previousPage.hashCode().toLong() xor homeSeenIds.hashCode().toLong(),
        saturation?.broadMultipliers.orEmpty())
    val saturationMultiplier: ((Model.Item, String) -> Double)? = saturation?.let { snapshot ->
        { item: Model.Item, title: String ->
            val unscheduledTopic = if (snapshot.broadMultipliers.isNotEmpty() &&
                topicByVideo[item.id()] !in diversityWeights) saturationTopic(item) else null
            snapshot.multiplier(item, title, unscheduledTopic)
        }
    }
    if (topicSchedule.active()) for (row in retained.takeLast(256)) {
        topicSchedule.advance(topicByVideo[row.hit.id()].orEmpty())
    }
    val homeRank = if (current == null) Model.HomeRankContext(
        retained.takeLast(12).map { it.hit.channelId().orEmpty() }, retained.size, retained.count { it.repeatWatch }
    ) else null
    val selectionLimit = if (current == null) homeAppendLimit else 8
    val sessionBonuses = if (selectionLimit > 0) SessionPreferences.bonuses(
        pageCandidates, session, homeSeed xor homeSeenIds.hashCode().toLong(), topicByVideo) else emptyMap()
    val feedback = if (selectionLimit > 0) negativeFeedback(settings, now) else null
    val selection = if (current == null && homeAppendLimit == 0) Model.Selection(emptyList(), 0, 0)
    else if (runtime != null) {
        runtime.rank(pageCandidates.map(::publicItem), data.profile, personalized, selectionLimit,
            previousPage, topicByVideo, topicSchedule, repeatIds, homeRank, sessionBonuses, feedback, saturationMultiplier)
    } else Model.select(pageCandidates,data.profile,current?.item(),personalized,
        hidden,blocked,now,settings.exploration,selectionLimit, candidates.associate { it.item().id() to ContentLanguages.priority(languages[it.item().id()],settings) },
        if(settings.languages.isEmpty()) emptyMap() else candidates.associate { it.item().id() to ContentLanguages.rank(languages[it.item().id()],settings) },
        manualMatches.mapValues { it.value.adjustment },
        topicByVideo, topicSchedule, repeatIds, homeRank, sessionBonuses,
        if (feedback == null) emptyMap() else pageCandidates.associate { c ->
            val id = c.item().id()
            id to feedback.penalty(groups.getValue(id).maxByOrNull { it.item.words().size }!!.hit.title().orEmpty())
        }, if (saturationMultiplier == null) emptyMap() else buildMap {
            for (candidate in pageCandidates) {
                val item = candidate.item()
                val title = groups.getValue(item.id()).maxByOrNull { it.item.words().size }!!.hit.title().orEmpty()
                val adjustment = HomeSaturation.scoreAdjustment(saturationMultiplier(item, title))
                if (adjustment < 0.0) put(item.id(), adjustment)
            }
        })
    val rows = selection.rows().map {
        val hit = groups.getValue(it.candidate().item().id()).first().hit
        val reason = when(it.reason()) {
            "semantic" -> "По твоим интересам"
            "imported" -> "По интересам из YouTube"
            "recent", "session" -> "По недавним интересам"
            "established" -> "По устойчивым интересам"
            "subscription" -> "Из твоих подписок"
            "channel" -> "Знакомый канал"
            "related" -> if(current==null) "Похожее на видео из библиотеки" else "Похожее на это видео"
            "similar" -> "Похожая тема"
            "fresh" -> "Недавняя публикация"
            "manual" -> ""
            else -> ""
        }
        val languageLabel = if(settings.languages.isEmpty()) "" else {
            val name = ContentLanguages.labels[languages[hit.id()]] ?: languages[hit.id()]
            when {
                name == null -> "Язык не определён"
                hit.id() in audioEvidence -> "Озвучка: $name"
                useEngine2 -> "Язык названия: $name"
                else -> "Предположительно: $name"
            }
        }
        val manualLabel = manualMatches[hit.id()]?.takeIf { it.adjustment>0.05 }?.label?.let { "Мой интерес: $it" }.orEmpty()
        val evidence = groups.getValue(hit.id()).maxByOrNull { it.item.words().size }!!
        RecRow(hit,listOf(manualLabel,reason,languageLabel).filter { it.isNotBlank() }.joinToString(" · "),it,
            repeatWatch = hit.id() in repeatIds, catalogText = evidence.snippet,
            catalogLanguage = audioEvidence[hit.id()] ?: evidence.item.language(),
            saturationTopic = saturationTopic(it.candidate().item()))
    }
    val topics = data.localTerms.take(5).map { word ->
        val key = "t:"+word
        "%s %.2f / %.2f".format(java.util.Locale.ROOT,word,data.profile.recent[key] ?: 0.0,data.profile.longTerm[key] ?: 0.0)
    }
    val homeRows = if (current == null && (retainedHomeRows.isNotEmpty() || homeSeenIds.isNotEmpty() || homeAppendLimit != 60))
        appendHomeRows(retained, rows, homeAppendLimit) else rows
    return FeedSnapshot(homeRows,resume,personalized,
        entries.groupingBy { it.source.substringBefore(':') }.eachCount(),catalog.size,
        selection.excluded()+groups.size-allowedGroups.size+
            (candidatesBeforeTopics.size-candidates.size),selection.duplicates(),rows("SELECT max(success) FROM rec_requests") { it.getLong(0) }.first(),
        data.count,topics,data.profile.top("c:",4), recentSourcesAttempted(now), requestStates().any { (source,state) ->
            val eligibleSource = when {
                source.startsWith("import-topic:") -> source.substringAfterLast(':') in eligibleImports
                source.startsWith("recent-topic:") -> settings.learning && source.substringAfterLast(':') in diversityWeights
                else -> settings.personal || source.startsWith("public:")
            }
            eligibleSource && state.failures > 0 && !state.due(now, false)
        }, eligibleImports.isNotEmpty(), useEngine2, topicAudit,
        importedWatchIndexUnavailable = importedWatch == ImportedWatchState.Unavailable,
        eligibleUnseen = (pageCandidates.size - selection.excluded()).coerceAtLeast(0))
}

internal data class RequestState(val attempt: Long,val success: Long,val failures: Int) {
    fun retryAt(now: Long, manual: Boolean): Long? {
        val delay = if (failures > 0) (5 * 60_000L) * (1L shl (failures - 1).coerceIn(0, 4))
            else if (manual) 10_000L else 30 * 60_000L
        return (attempt + delay).takeIf { now - attempt in 0 until delay }
    }

    fun due(now: Long, manual: Boolean): Boolean = retryAt(now, manual) == null

    fun homeDue(now: Long, hasCursor: Boolean): Boolean {
        val delay = when {
            failures > 0 -> 2_000L shl (failures - 1).coerceIn(0, 4)
            hasCursor -> 750L
            else -> 30_000L
        }
        return now - attempt !in 0 until delay
    }
}
private fun LibraryDb.requestStates() = rows("SELECT source,attempt,success,failures FROM rec_requests") {
    it.getString(0) to RequestState(it.getLong(1),it.getLong(2),it.getInt(3))
}.toMap()
// This is telemetry only, not an hourly request quota. Each source is counted once.
private fun LibraryDb.recentSourcesAttempted(now: Long): Int =
    rows("SELECT count(*) FROM rec_requests WHERE attempt>=? AND attempt<=?",
        (now - 3_600_000L).toString(), now.toString()) { it.getInt(0) }.single()
private fun LibraryDb.claim(source: String, epoch: Long, manual: Boolean, now: Long): Boolean = transaction {
    if(policy().epoch != epoch || requestStates()[source]?.due(now,manual)==false) return@transaction false
    execute("""INSERT INTO rec_requests VALUES(?,?,0,0)
        ON CONFLICT(source) DO UPDATE SET attempt=excluded.attempt""",source,now)
    execute("DELETE FROM rec_requests WHERE source IN (SELECT source FROM rec_requests ORDER BY attempt DESC,source LIMIT -1 OFFSET 512)")
    true
}
private fun sources(data: Learned, policy: LearningPolicy): List<String> {
    val terms = data.localTerms.filter { it.length >= 3 && !it.contains(' ') }
    val channels = data.localChannels.filter(NetworkPolicy::validChannelId).filterNot { it in data.subscribed }
    val ordinary = if(policy.personal) (terms.take(1).map { "topic:"+it } + channels.take(1).map { "channel:"+it } + PUBLIC +
        terms.drop(1).take(2).map { "topic:"+it } +
        channels.drop(1).take(3).map { "channel:"+it }).distinct() else listOf(PUBLIC)
    if (policy.languages.isEmpty()) return ordinary
    val buckets = policy.languages.map { language ->
        val learned = if(policy.personal) terms.filter { ContentLanguages.infer(it,null)==language }.take(3) else emptyList()
        (learned + ContentLanguages.starterQueries[language].orEmpty()).distinct().map {
            "${if(it in learned) "topic" else "public"}:$language:$it"
        }
    }
    val localized = (0 until (buckets.maxOfOrNull { it.size } ?: 0)).flatMap { i -> buckets.mapNotNull { it.getOrNull(i) } }
    // First operation follows the primary language; include secondary languages early.
    return (localized + ordinary.filter { it.startsWith("channel:") }).distinct()
}

private fun importedSources(data: ImportedSignals, policy: LearningPolicy): List<String> {
    val languages = policy.languages.ifEmpty {
        listOf(if (java.util.Locale.getDefault().language == "ru") "ru" else "en")
    }.take(2)
    val eligible = data.eligibleTopics(policy)
    val topics = data.topics.entries.filter { it.key in eligible }
        .sortedWith(compareByDescending<Map.Entry<String, ImportedWeight>> { it.value.relevance }.thenBy { it.key })
    val sources = topics.mapIndexed { index, (id, _) ->
        val orderedLanguages = if (index % 3 == 1 && languages.size == 2) languages.reversed() else languages
        orderedLanguages.map { language ->
            ManualInterests.importQueries(id, language).indices.map { variant ->
                if (variant == 0) "import-topic:$language:$id" else "import-topic:$language:$variant:$id"
            }
        }
    }
    return (0..1).flatMap { variant ->
        languages.indices.flatMap { language -> sources.mapNotNull { it[language].getOrNull(variant) } }
    }
}

internal suspend fun discover(source: String): LabProvider.SearchResult = discover(source, null)

internal suspend fun discover(source: String, cursor: Page?): LabProvider.SearchResult {
    val job = currentCoroutineContext().job
    val result = runInterruptible(Dispatchers.IO) {
        LabProvider.runDiscovery(Callable {
            when(source.substringBefore(':')) {
                "manual" -> {
                    val parts=source.split(':',limit=4)
                    LabProvider.localizedSearch(parts[3],parts[1],cursor)
                }
                "channel" -> LabProvider.uploads(LabProvider.channel(source.substringAfter(':')),cursor)
                "related" -> LabProvider.relatedForDiscovery(source.substringAfter(':'))
                "import-topic", "recent-topic" -> {
                    val parts = source.split(':')
                    val language = parts[1]
                    val variant = if (parts.size == 4) parts[2].toInt() else 0
                    val query = ManualInterests.importQueries(parts.last(), language)[variant]
                    LabProvider.localizedSearch(query, language,cursor)
                }
                "semantic" -> {
                    val parts = source.split(':', limit = 3)
                    LabProvider.localizedSearch(parts[2], parts[1],cursor)
                }
                "topic" -> {
                    val query = source.substringAfter(':')
                    val lang = query.substringBefore(':')
                    if (query.contains(':') && lang in ContentLanguages.labels) LabProvider.localizedSearch(query.substringAfter(':'),lang,cursor)
                    else LabProvider.search(query,cursor)
                }
                else -> {
                    val query = source.substringAfter(':')
                    val language = query.substringBefore(':')
                    if(query.contains(':') && language in ContentLanguages.labels) LabProvider.localizedSearch(query.substringAfter(':'),language,cursor)
                    else {
                        val locale = java.util.Locale.getDefault().language
                        val starter = ContentLanguages.starterQueries[locale]?.firstOrNull()
                        if (starter != null) LabProvider.localizedSearch(starter, locale,cursor)
                        else LabProvider.search("popular videos",cursor)
                    }
                }
            }
        }) { !job.isActive }
    }
    return result.value() ?: throw ProviderFailure(result.error() ?: "EMPTY")
}
private fun recRequestKey(source: String) = if (source.startsWith("semantic:")) semanticCacheKey(source) else source
private fun LibraryDb.currentSemanticSources(p: LearningPolicy, now: Long): List<String> {
    val x = exclusions()
    return rec06Replay(p, now, x.filter { it.first == "channel" }.map { it.second }.toSet(),
        x.filter { it.first == "video" }.map { it.second }.toSet()).queries()
}
private fun LibraryDb.relatedSources(data: Learned, p: LearningPolicy, blocked: Set<String>,
                                     dismissed: Set<String>): List<String> {
    if (!p.personal || !p.learning || data.seeds.isEmpty()) return emptyList()
    val seedItems = rows("""SELECT v.id,v.channel_id,v.title,v.rec_text,v.rec_language,v.duration_s,
        v.published_ms,v.channel_name FROM videos v WHERE v.id IN (${data.seeds.joinToString(",") { "?" }})
        AND (EXISTS (SELECT 1 FROM rec_watch_sessions w WHERE w.video_id=v.id AND w.viewing_calibrated=1)
          OR EXISTS (SELECT 1 FROM collections c WHERE c.video_id=v.id AND c.kind IN ('favorite','later')))""",
        *data.seeds.toTypedArray()) { c ->
        Model.item(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
            c.getString(4), c.getLong(5), c.getLong(6), c.getString(7))
    }.associateBy { it.id() }
    val eligible = data.seeds.mapNotNull(seedItems::get).filter {
        NetworkPolicy.validId(it.id()) && it.id() !in dismissed && it.channel() !in blocked &&
            (blocked.isEmpty() || it.channel().isNotBlank()) && ManualInterests.allowed(it, p.manualTopics)
    }
    // Favor independently relevant channels over several closely related seeds.
    val first = eligible.distinctBy { it.channel().ifEmpty { it.id() } }
    return (first + eligible).distinctBy { it.id() }.map { "related:${it.id()}" }
}

internal data class RefreshOutcome(
    val requests: Int, val failures: Int, val session: SessionDiscoveryResult? = null
)
internal fun LibraryDb.refreshBlockedMessage(): String =
    "Доступные источники уже проверены или временно недоступны. Можно попробовать обновить снова немного позже."
internal suspend fun refreshRecommendations(library: Library, manual: Boolean, now: () -> Long = System::currentTimeMillis,
    fetch: (suspend (String) -> LabProvider.SearchResult)? = null,
    importRevision: Long? = null,
    continuation: Boolean = false,
    exposedIds: Set<String> = emptySet(),
    sessionVisit: Long? = null,
    impressionScope: Pair<LearningPolicy, Long>? = null,
    homeDiscovery: HomePageDiscovery? = null,
    fetchPage: suspend (String, Page?) -> LabProvider.SearchResult = ::discover): RefreshOutcome = library.recommendationRefresh.withLock {
    fun continuationCurrent() = homeDiscovery?.isCurrent?.invoke() != false
    if (!continuationCurrent()) return@withLock RefreshOutcome(0, 0)
    val sessionRefresh = sessionVisit != null
    fun sessionCurrent() = !sessionRefresh || library.sessionVisitRevision.value == sessionVisit
    val lastSessionRequest = library.lastSessionDiscoveryAt
    if (!sessionCurrent()) return@withLock RefreshOutcome(0, 0, SessionDiscoveryResult.Cancelled)
    if (sessionRefresh && lastSessionRequest != null && now() - lastSessionRequest in 0 until HOME_PAGE_RETRY_MS)
        return@withLock RefreshOutcome(0, 0, SessionDiscoveryResult.Deferred(lastSessionRequest + HOME_PAGE_RETRY_MS))
    if (importRevision != null && library.completedImportRefresh == importRevision)
        return@withLock RefreshOutcome(0, 0)

    val (invocationPolicy, admittedExposures) = library.read {
        val current = policy()
        val scopeMatches = impressionScope == (current to library.homeImpressionRevision.value)
        current to if (impressionScope == null || scopeMatches) exposedIds else emptySet()
    }
    val replenish = importRevision == null && (continuation || admittedExposures.isNotEmpty() || sessionRefresh)
    // A scrolling turn has its own bounded budget. Subscribed channels can be
    // paged in the regular plan, while the separate queue keeps its refresh budget.
    val subscriptionOutcome = if (!sessionRefresh && importRevision == null && !continuation)
        discoverSubscriptionsLocked(library, manual, 1, now, fetch = { id -> fetch?.invoke("channel:" + id) ?: fetchPage("channel:" + id, null) })
    else RefreshOutcome(0, 0) // Import and continuation have independent discovery budgets.
    var deferredUntil: Long? = null
    val (planned, invalidationAtPlan) = library.read {
        val p = policy()
        if (p != invocationPolicy || (importRevision != null && p.takeoutRevision != importRevision))
            return@read Triple(p, emptyList<String>(), library.revision.value) to library.homeInvalidation.value
        val time = now()
        library.discoveryCursors.setScope(p)
        val states = requestStates().toMutableMap()
        if (continuation) for ((key, state) in library.discoveryCursors.homeRequestStates()) {
            if (state.attempt >= (states[key]?.attempt ?: Long.MIN_VALUE)) states[key] = state
        }
        fun cursor(source: String) = fetch == null && !source.startsWith("related:") &&
            (!source.startsWith("channel:") || replenish) && library.discoveryCursors.cursor(source, time) != null
        val hard = recommendationExclusions()
        fun due(sources: List<String>) = sources.filter { source ->
            if (!hard.allowsSource(source)) return@filter false
            val hasCursor = cursor(source)
            states[recRequestKey(source)]?.let {
                if (continuation) it.homeDue(time, hasCursor) else it.due(time, manual)
            } != false
        }
            .sortedBy { states[recRequestKey(it)]?.attempt ?: Long.MIN_VALUE }
        val data = learned(time, p.personal, p.takeoutRevision, recentTopicPolicy = p.takeIf { it.learning })
        val strict = p.personal && ManualInterests.exclusiveTopic(p.manualTopics) != null
        val useEngine2 = p.engine2Active()
        val explicitSources = ManualInterests.sources(p, onlyStrict = strict).filter { source ->
            !useEngine2 || p.manualTopics.any { it.id == ManualInterests.sourceTopic(source) && (!it.custom || strict) }
        }
        val explicit = due(explicitSources)
        val importSources = importedSources(data.imported.withoutManualOverrides(p.manualTopics), p)
        val imported = due(importSources)
        val distinctTopics = imported.distinctBy { it.substringAfterLast(':') }
        val blocked = rows("SELECT id FROM rec_exclusions WHERE kind='channel'") { it.getString(0) }.toSet()
        val ordinary = due(sources(if (useEngine2) data.copy(localTerms = emptyList(), localChannels = emptyList()) else data, p).filterNot {
            it.startsWith("channel:") && (it.substringAfter(':') in blocked || subscribed(it.substringAfter(':')))
        })
        val semantic = if (useEngine2) due(currentSemanticSources(p, time)) else emptyList()
        val dismissed = exclusions().filter { it.first == "video" }.mapTo(hashSetOf()) { it.second }
        val session = sessionEvidence(p, time, blocked, dismissed)
        val latest = session.latestMeaningful
        if (sessionRefresh && latest == null)
            return@read Triple(p, emptyList<String>(), library.revision.value) to library.homeInvalidation.value
        val related = if (replenish && !strict) due(relatedSources(data, p, blocked, dismissed)) else emptyList()
        val channels = ordinary.filter { it.startsWith("channel:") } + if (replenish && p.personal && !strict) {
            val ids = data.localChannels.filterNot { it in data.subscribed } +
                if (continuation) data.subscribed else emptySet()
            due(ids.distinct().filter(NetworkPolicy::validChannelId).map { "channel:$it" })
        } else emptyList()
        val sessionTopics = latest?.let(ManualInterests::importTopicStrengths).orEmpty().keys
        var matchingSessionSources = emptyList<String>()
        val weighted = if (p.personal && !strict && importRevision == null) {
            val weights = effectiveDiscoveryWeights(data, p, time, blocked, dismissed, session.topics)
            val configured = p.manualTopics.map { it.id }.toSet()
            val importedIds = data.imported.withoutManualOverrides(p.manualTopics).eligibleTopics(p)
            // Only curated public search phrases for newly emerging known topics.
            val languages = p.languages.ifEmpty { listOf("ru", "en") }.take(2)
            val recentSources = (weights.keys - configured - importedIds).flatMap { id ->
                languages.flatMap { lang -> ManualInterests.importQueries(id, lang).indices.map { variant ->
                    "recent-topic:$lang:$variant:$id"
                } }
            }
            // Count unseen distinct candidates per topic rather than associations.
            // A watched or excluded video, or the same video in several queries,
            // must not make a depleted topic look sufficiently stocked.
            val priorWatches = (importedWatchIndex(p.takeoutRevision) as? ImportedWatchState.Ready)?.index
            val inventory = rows("""SELECT c.source,c.video_id,v.channel_id FROM rec_cache c
                JOIN videos v ON v.id=c.video_id
                WHERE c.fetched>=? AND NOT EXISTS (SELECT 1 FROM history h WHERE h.video_id=c.video_id)""",
                (time - REC_CATALOG_TTL_DAYS * DAY_MS).toString()) {
                Triple(it.getString(0), it.getString(1), it.getString(2))
            }.mapNotNull { (source, id, channel) ->
                val topic = AdaptiveDiscovery.topic(source)
                if (topic == null || id in dismissed || id in admittedExposures || priorWatches?.contains(id) == true || channel in blocked ||
                    (useEngine2 && blocked.isNotEmpty() && channel.isNullOrBlank())) null else topic to id
            }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet().size }
            if (sessionRefresh && sessionTopics.isNotEmpty())
                matchingSessionSources = (explicitSources + importSources + recentSources).distinct()
                    .filter { AdaptiveDiscovery.topic(it) in sessionTopics }
            AdaptiveDiscovery.order(due(explicit + imported + recentSources), weights,
                states.mapValues { it.value.attempt }, inventory, time)
        } else emptyList()
        val plan = when {
            strict -> explicit
            useEngine2 && importRevision == null -> {
                val topics = weighted.distinctBy(AdaptiveDiscovery::topic)
                topics.take(1) + semantic.take(1) + topics.drop(1).take(1) + ordinary.take(1) +
                    topics.drop(2) + semantic.drop(1) + weighted + ordinary.drop(1)
            }
            importRevision == null && weighted.isNotEmpty() -> {
                val topics = weighted.distinctBy(AdaptiveDiscovery::topic)
                topics.take(2) + ordinary.take(1) + topics.drop(2) + weighted + ordinary.drop(1)
            }
            distinctTopics.isEmpty() -> explicit.take(2) + ordinary.take(1) + explicit.drop(2) + ordinary.drop(1)
            importRevision != null -> distinctTopics + ordinary.take(1) + imported + ordinary.drop(1)
            else -> explicit.take(2) + distinctTopics.take(2) + ordinary.take(1) +
                distinctTopics.drop(2) + explicit.drop(2) + imported + ordinary.drop(1)
        }
        val budget = (if (continuation) 2 else REFRESH_BUDGET) - subscriptionOutcome.requests
        val chosen = if (sessionRefresh) {
            val targetChannel = latest?.channel()?.takeIf(NetworkPolicy::validChannelId)
            val sessionChannels = listOfNotNull(targetChannel?.let { "channel:$it" })
            val matchingTopics = weighted.filter { it in matchingSessionSources }
            val targets = if (strict) explicitSources else sessionChannels + matchingSessionSources
            val ready = if (strict) explicit else due(sessionChannels).take(1) + matchingTopics.take(1)
            if (ready.isEmpty()) deferredUntil = targets.mapNotNull { states[recRequestKey(it)]?.retryAt(time, manual) }.minOrNull()
            if (deferredUntil != null) emptyList()
            else (ready + plan + related + channels).distinct().take(2)
        } else if (replenish) {
            val preferred = if (strict) explicit else
                (plan.filterNot { it.startsWith("public:") } + semantic + related + channels +
                    plan.filter { it.startsWith("public:") }).distinct()
            AdaptiveDiscovery.replenish(preferred, preferred.filter(::cursor).toSet(),
                AdaptiveDiscovery.laneAttempts(states.mapValues { it.value.attempt }), budget)
        } else plan.distinct().take(budget)
        Triple(p, chosen, library.revision.value) to library.homeInvalidation.value
    }
    val (plannedPolicy, plan, revisionAtPlan) = planned
    library.discoveryCursors.setScope(plannedPolicy)
    val epoch = plannedPolicy.epoch
    var plannedRevision = revisionAtPlan
    var requests=subscriptionOutcome.requests
    var failures=subscriptionOutcome.failures
    var retryFailedAt: Long? = null
    fun planCurrent(): Boolean {
        val current = library.recPolicy.value ?: return false
        return sessionCurrent() && continuationCurrent() && invocationPolicy == plannedPolicy && current == plannedPolicy &&
            library.homeInvalidation.value == invalidationAtPlan &&
            recommendationScopeCurrent(plannedPolicy, current, plannedRevision, library.revision.value)
    }
    for(source in plan) {
        currentCoroutineContext().ensureActive()
        if ((sessionRefresh || continuation) && !planCurrent()) break
        val attempt=now()
        val key = recRequestKey(source)
        val paged = fetch == null && !source.startsWith("related:") && (!source.startsWith("channel:") || replenish)
        val cursor = if (paged) library.discoveryCursors.cursor(source, attempt) else null
        var previous: RequestState? = null
        var claimed = false
        var applied = false
        suspend fun releaseSessionClaim() {
            withContext(NonCancellable) {
                library.read {
                    transaction {
                        if (requestStates()[key]?.attempt != attempt) return@transaction
                        val old = previous
                        if (old == null) execute("DELETE FROM rec_requests WHERE source=?", key)
                        else execute("UPDATE rec_requests SET attempt=?,success=?,failures=? WHERE source=?",
                            old.attempt, old.success, old.failures, key)
                    }
                }
            }
        }
        try {
            if (!library.read {
                val current = policy()
                if (sessionRefresh) previous = requestStates()[key]
                recommendationExclusions().allowsSource(source) && sessionCurrent() && continuationCurrent() && current == plannedPolicy && library.homeInvalidation.value == invalidationAtPlan &&
                    recommendationScopeCurrent(plannedPolicy,current,plannedRevision,library.revision.value) &&
                    (!plannedPolicy.engine2Active() || !source.startsWith("semantic:") ||
                        source in currentSemanticSources(current, attempt)) &&
                    (continuation || claim(key, epoch, manual, attempt).also { claimed = it })
            }) continue
            requests++
            if (homeDiscovery != null) homeDiscovery.tried++
            if (sessionRefresh) library.lastSessionDiscoveryAt = attempt
            val page = try {
                withTimeoutOrNull(DISCOVERY_REQUEST_TIMEOUT_MS) { fetch?.invoke(source) ?: fetchPage(source, cursor) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            if ((sessionRefresh || continuation) && !planCurrent()) break
            currentCoroutineContext().ensureActive()
            val returned = page?.hits().orEmpty()
            homeDiscovery?.record(returned, admittedExposures)
            val topic = source.takeIf { it.startsWith("import-topic:") || it.startsWith("recent-topic:") }?.substringAfterLast(':')
            val hits = returned.filter { hit ->
                topic == null || topic in ManualInterests.importTopicStrengths(hit.item())
            }
            // A clean exhausted continuation is not a network failure. Preserve earlier pages.
            val failed = page == null || page.errors() > 0 ||
                (!sessionRefresh && hits.isEmpty() && cursor == null && page.next() == null)
            if (failed) failures++
            library.catalogChange {
                val current = policy()
                if (!sessionCurrent() || !continuationCurrent() || current != plannedPolicy || library.homeInvalidation.value != invalidationAtPlan ||
                    (!continuation && requestStates()[key]?.attempt != attempt)) return@catalogChange
                if (!recommendationScopeCurrent(plannedPolicy,current,plannedRevision,library.revision.value) ||
                    (plannedPolicy.engine2Active() && source.startsWith("semantic:") &&
                        source !in currentSemanticSources(current, now()))) return@catalogChange
                val time = now()
                if (homeDiscovery != null) {
                    val exclusions = recommendationExclusions()
                    homeDiscovery.filtered += returned.size - hits.size + hits.count { !exclusions.allows(it) }
                }
                if (hits.isNotEmpty()) {
                    val canReplace = !failed || rows("SELECT 1 FROM rec_cache WHERE source=? LIMIT 1", key) { true }.isEmpty()
                    if (canReplace) {
                        val deprioritized = if (replenish) admittedExposures + confirmedWatchCounts().keys else emptySet()
                        writeCache(key, hits, time, append = paged, deprioritizedIds = deprioritized)
                    }
                }
                if (continuation) {
                    val state = library.discoveryCursors.recordHomeRequest(key, time, failed)
                    if (paged && ((!failed && !library.discoveryCursors.accept(source, cursor, page?.next(), time, homePaging = true)) ||
                            (failed && cursor != null && state.failures >= 2))) {
                        library.discoveryCursors.discard(source)
                        if (homeDiscovery != null) homeDiscovery.exhausted++
                    }
                } else if (failed) {
                    execute("UPDATE rec_requests SET failures=min(failures+1,5) WHERE source=?",key)
                    // Retry once with the same cursor; a repeatedly rejected cursor
                    // must not pin a source to an unusable continuation indefinitely.
                    val state = requestStates()[key]
                    if (cursor != null && (state?.failures ?: 0) >= 2)
                        library.discoveryCursors.discard(source)
                    if (sessionRefresh) state?.retryAt(time, false)?.let {
                        retryFailedAt = minOf(retryFailedAt ?: it, it)
                    }
                } else {
                    execute("UPDATE rec_requests SET failures=0,success=? WHERE source=?",time,key)
                    if (paged) library.discoveryCursors.accept(source, cursor, page?.next(), time)
                }
                // This successful owner mutation increments the revision once; external changes invalidate the plan.
                plannedRevision = library.revision.value + 1
                applied = true
            }
        } finally {
            if (sessionRefresh && claimed && !applied) releaseSessionClaim()
        }
    }
    if (importRevision != null && requests > 0 && library.read { policy() } == plannedPolicy) {
        library.completedImportRefresh = importRevision
    }
    val sessionResult = if (!sessionRefresh) null else when {
        !planCurrent() -> SessionDiscoveryResult.Cancelled
        requests > 0 && requests == failures -> SessionDiscoveryResult.Failed(retryFailedAt ?: now() + HOME_PAGE_RETRY_MS)
        requests == 0 && deferredUntil != null -> SessionDiscoveryResult.Deferred(checkNotNull(deferredUntil))
        else -> SessionDiscoveryResult.Completed
    }
    RefreshOutcome(requests, failures, sessionResult)
}


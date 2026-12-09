package com.jancoo2013.extractorlab

import com.jancoo2013.extractorlab.RecommendationModel as Model

internal const val DAY_MS = 86_400_000L
internal data class LearningPolicy(
    val personal: Boolean,
    val learning: Boolean,
    val exploration: Double,
    val epoch: Long,
    val languages: List<String> = emptyList(),
    val unknownLanguage: Boolean = false,
    val manualTopics: List<ManualTopic> = emptyList(),
    val hadMultipleExclusiveTopics: Boolean = false,
    val takeoutRevision: Long = 0,
    val engine2: Boolean = false
)
internal fun LibraryDb.policy(): LearningPolicy {
    val s = rows("SELECT name,value FROM settings WHERE name LIKE 'rec.%'") { it.getString(0) to it.getString(1) }.toMap()
    val manual = ManualInterests.parseProfile(s["rec.manualTopics"])
    return LearningPolicy(s["rec.personal"] != "false", s["rec.learning"] != "false",
        s["rec.explore"]?.toDoubleOrNull()?.takeIf { it in 0.0..0.4 } ?: .20, s["rec.epoch"]?.toLongOrNull() ?: 0,
        ContentLanguages.parse(s["rec.languages"]), s["rec.unknownLanguage"] == "true" && s["rec.languagePolicyVersion"] == "2",
        manual.topics, manual.hadMultipleExclusiveTopics, s["rec.takeoutRevision"]?.toLongOrNull() ?: 0,
        requireCurrentEngine || s["rec.engine2"] == "true")
}
internal fun LibraryDb.recSetting(key: String, value: String) {
    // Only legacy comparison fixtures may change the engine selector.
    if (key == "engine2" && requireCurrentEngine) return
    execute("INSERT OR REPLACE INTO settings VALUES(?,?)", "rec.$key", value)
    if (key == "learning" || key == "personal" || key == "engine2" ||
        (policy().engine2 && key in setOf("manualTopics", "languages", "unknownLanguage"))) advanceEpoch()
    if (key == "engine2" && value != "true") {
        execute("DELETE FROM rec_cache WHERE source LIKE 'semantic-cache:%'")
        execute("DELETE FROM rec_requests WHERE source LIKE 'semantic-cache:%'")
        pruneUnusedVideos()
    }
}
internal fun LibraryDb.advanceEpoch() {
    execute("""INSERT INTO settings VALUES('rec.epoch','1')
        ON CONFLICT(name) DO UPDATE SET value=CAST(value AS INTEGER)+1""")
    clearTopicMetadata()
    sessionPreferences.clear()
}
internal fun LibraryDb.resetProfile() {
    advanceEpoch()
    removeTakeout()
    execute("DELETE FROM rec_evidence")
    clearNegativeFeedback()
    execute("DELETE FROM rec_watch_sessions")
    execute("DELETE FROM rec_cache WHERE source NOT LIKE 'public:%'")
    execute("DELETE FROM rec_requests WHERE source NOT LIKE 'public:%'")
    pruneUnusedVideos()
}
internal fun LibraryDb.replaceLearnedEvidence() {
    clearTopicMetadata()
    sessionPreferences.clear()
    execute("DELETE FROM rec_evidence WHERE kind NOT IN ('favorite','later','sub')")
    execute("DELETE FROM rec_watch_sessions")
    execute("DELETE FROM rec_cache WHERE source NOT LIKE 'public:%'")
    execute("DELETE FROM rec_requests WHERE source NOT LIKE 'public:%'")
}
internal fun LibraryDb.exclusions() = rows("SELECT kind,id,label FROM rec_exclusions ORDER BY kind,label,id") {
    Triple(it.getString(0),it.getString(1),it.getString(2))
}
internal fun LibraryDb.exclude(kind: String, id: String, label: String) {
    require(kind == "video" || kind == "channel")
    require(if (kind == "channel") NetworkPolicy.validChannelId(id) else NetworkPolicy.validId(id))
    val added = rows("SELECT 1 FROM rec_exclusions WHERE kind=? AND id=?", kind, id) { true }.isEmpty()
    execute("""INSERT INTO rec_exclusions VALUES(?,?,?)
        ON CONFLICT(kind,id) DO UPDATE SET label=excluded.label""", kind,id,label.take(160))
    if (added) markFeedbackChanged(exclusion = true)
}
/** REC-14A/14B entry point. Repeated attempts cannot add a second observation or refresh its timestamp. */
internal fun LibraryDb.rejectVideo(hit: LabProvider.Hit, now: Long = System.currentTimeMillis()) = transaction {
    require(NetworkPolicy.validId(hit.id()) && now >= 0)
    val id = hit.id()
    if (rows("SELECT 1 FROM rec_exclusions WHERE kind='video' AND id=?", id) { true }.isNotEmpty()) return@transaction
    exclude("video", id, hit.title() ?: id)
    val policy = policy()
    if (policy.personal && policy.learning && NegativeFeedback.item(id, hit.title()) != null) {
        execute("INSERT INTO rec_negative_feedback(video_id,title,stamp) VALUES(?,?,?)", id, hit.title().take(240), now)
        execute("DELETE FROM rec_negative_feedback WHERE stamp<?", now - NegativeFeedback.MAX_AGE_MS)
    }
}

internal fun LibraryDb.undoVideoRejection(id: String) {
    restoreRecommendation("video", id)
}

internal fun LibraryDb.clearNegativeFeedback() {
    execute("DELETE FROM rec_negative_feedback")
    markFeedbackChanged()
}

internal fun LibraryDb.negativeFeedback(policy: LearningPolicy, now: Long): NegativeFeedback? {
    if (!policy.personal || !policy.learning) return null
    val rejected = rows("""SELECT video_id,title,stamp FROM rec_negative_feedback
        WHERE stamp BETWEEN ? AND ? ORDER BY stamp DESC,video_id LIMIT 96""",
        (now - NegativeFeedback.MAX_AGE_MS).toString(), now.toString()) { c ->
        NegativeFeedback.item(c.getString(0), c.getString(1))?.let { SemanticRejection(it, c.getLong(2)) }
    }.filterNotNull()
    if (rejected.isEmpty()) return null
    val recoveries = rows("""SELECT e.video_id,v.title,e.stamp,e.active,e.covered,e.duration
        FROM rec_evidence e JOIN videos v ON v.id=e.video_id JOIN history h ON h.video_id=e.video_id
        WHERE e.kind='watch' AND e.viewing_calibrated=1 AND e.stamp>? AND e.stamp<=?
        AND NOT EXISTS (SELECT 1 FROM rec_exclusions x WHERE (x.kind='video' AND x.id=e.video_id)
            OR (x.kind='channel' AND x.id=v.channel_id))
        ORDER BY e.stamp DESC,e.key LIMIT 96""",
        rejected.minOf { it.stamp }.toString(), now.toString()) { c ->
        val signal = Model.viewingSignal(c.getLong(3), c.getLong(4), c.getLong(5))
        if (!signal.level().meaningful()) null else NegativeFeedback.item(c.getString(0), c.getString(1))?.let {
            Model.Evidence(it, signal.strength(), c.getLong(2))
        }
    }.filterNotNull()
    return NegativeFeedback(rejected, recoveries, now)
}

private fun LibraryDb.trimEvidence(now: Long) {
    execute("DELETE FROM rec_evidence WHERE stamp < ?", now - 240 * DAY_MS)
    execute("DELETE FROM rec_evidence WHERE key IN (SELECT key FROM rec_evidence ORDER BY stamp DESC,key LIMIT -1 OFFSET 768)")
    pruneUnusedVideos()
}
internal fun LibraryDb.contentMetadata(hit: LabProvider.Hit) {
    metadata(hit)
    hit.shortDescription()?.takeIf(String::isNotBlank)?.let {
        execute("UPDATE videos SET rec_text=coalesce(rec_text,?) WHERE id=?",it.take(400),hit.id())
    }
}
internal fun LibraryDb.observe(kind: String, hit: LabProvider.Hit? = null, term: String? = null,
                               now: Long = System.currentTimeMillis()) {
    if (!policy().learning) return
    val value = term?.take(160)
    val subject = hit?.id() ?: value ?: return
    hit?.let(::contentMetadata)
    execute("INSERT OR REPLACE INTO rec_evidence(key,kind,video_id,term,stamp) VALUES(?,?,?,?,?)",
        "$kind:$subject",kind,hit?.id(),value,now)
    trimEvidence(now)
}
internal data class ViewingSummary(val key: String, val epoch: Long, val active: Long, val media: Long,
    val covered: Long, val background: Long, val seeks: Int, val skips: Int, val pauses: Int, val ended: Boolean, val duration: Long,
    val visitKey: String = key, val foregroundActive: Long = 0, val foregroundCovered: Long = 0) {
    fun viewingSignal(): Model.ViewingSignal = Model.viewingSignal(foregroundActive, foregroundCovered, duration)
}

internal fun LibraryDb.saveViewing(hit: LabProvider.Hit, s: ViewingSummary, now: Long): Boolean {
    if (!s.viewingSignal().level().meaningful()) return false
    val policy = policy()
    if (!policy.learning || policy.epoch != s.epoch) return false
    val previous = rows("""SELECT active,covered FROM rec_evidence
        WHERE key=? AND kind='watch' AND video_id=? AND viewing_calibrated=1""",
        s.visitKey, hit.id()) { it.getLong(0) to it.getLong(1) }.firstOrNull()
    contentMetadata(hit)
    // One cumulative row per intentional visit, including across meter resets.
    // For calibrated rows, active and covered are foreground wall time and unique media time.
    execute("""INSERT INTO rec_evidence(key,kind,video_id,stamp,active,media,covered,background,seeks,skips,pauses,ended,duration,viewing_calibrated)
        VALUES(?,'watch',?,?,?,?,?,?,?,?,?,?,?,1)
        ON CONFLICT(key) DO UPDATE SET
            stamp=CASE WHEN excluded.covered>covered THEN max(stamp,excluded.stamp) ELSE stamp END,
            active=excluded.active,media=max(media,excluded.media),covered=excluded.covered,
            background=max(background,excluded.background),seeks=max(seeks,excluded.seeks),
            skips=max(skips,excluded.skips),pauses=max(pauses,excluded.pauses),ended=max(ended,excluded.ended),
            duration=CASE WHEN excluded.covered>covered THEN excluded.duration ELSE duration END
        WHERE rec_evidence.kind='watch' AND rec_evidence.video_id=excluded.video_id
            AND viewing_calibrated=1 AND excluded.active>=active AND excluded.covered>=covered""",
        s.visitKey,hit.id(),now,s.foregroundActive,s.media,s.foregroundCovered,s.background,s.seeks,s.skips,s.pauses,
        if (s.ended) 1 else 0,s.duration)
    // Unverified historical visits remain stored, but only two independently
    // calibrated visits can qualify this video for the repeat allowance.
    execute("""INSERT OR IGNORE INTO rec_watch_sessions(video_id,visit_key,viewing_calibrated)
        SELECT ?,?,1 WHERE EXISTS (SELECT 1 FROM history WHERE video_id=?)
        AND EXISTS (SELECT 1 FROM rec_evidence WHERE key=? AND kind='watch' AND video_id=? AND viewing_calibrated=1)
        AND (SELECT count(*) FROM rec_watch_sessions WHERE video_id=? AND viewing_calibrated=1)<2""",
        hit.id(),s.visitKey,hit.id(),s.visitKey,hit.id(),hit.id())
    trimEvidence(now)
    return previous == null || (s.foregroundActive >= previous.first && s.foregroundCovered > previous.second)
}

internal data class Learned(val profile: Model.Profile, val seen: Set<String>, val seeds: List<String>,
    val subscribed: Set<String>, val count: Int, val hasInterests: Boolean,
    val localTerms: List<String> = emptyList(), val localChannels: List<String> = emptyList(),
    val imported: ImportedSignals = ImportedSignals(),
    val localTopicSuggestions: List<ManualTopic> = emptyList(),
    val recentTopicEvidence: List<Model.Evidence> = emptyList())
internal fun LibraryDb.learned(now: Long, enabled: Boolean, takeoutRevision: Long = policy().takeoutRevision,
    includeTopicSuggestions: Boolean = false, recentTopicPolicy: LearningPolicy? = null): Learned {
    val evidence = mutableListOf<Model.Evidence>()
    val recentTopicEvidence = mutableListOf<Model.Evidence>()
    val seen = linkedSetOf<String>()
    val seeds = linkedMapOf<String,Double>()
    if (!enabled) return Learned(Model.Profile(evidence,now),seen,emptyList(),emptySet(),0,false)
    // Subscription membership is independent of expiring learning evidence.
    val subscriptions = rows("SELECT id FROM subscriptions") { it.getString(0) }.toSet()
    val daily = mutableMapOf<Pair<String,Long>,Double>()
    val watched = mutableSetOf<String>()
    rows("""SELECT e.kind,e.video_id,e.term,e.stamp,e.active,e.covered,e.duration,
        v.title,v.channel_id,v.rec_text,v.rec_language,v.duration_s,v.published_ms,v.channel_name,
        EXISTS (SELECT 1 FROM history h WHERE h.video_id=e.video_id),e.viewing_calibrated
        FROM rec_evidence e LEFT JOIN videos v ON v.id=e.video_id
        WHERE e.stamp>=? ORDER BY e.stamp,e.key LIMIT 768""", (now-240*DAY_MS).toString()) { c ->
        val kind = c.getString(0)
        if (kind == "preview") return@rows Unit
        val id = c.getString(1).orEmpty()
        val term = c.getString(2).orEmpty()
        val time = c.getLong(3)
        val strength = when (kind) {
            "watch" -> {
                if (c.getInt(15) == 0) {
                    // Retain existing watched exclusions without replaying unverified learning.
                    if (c.getLong(4) >= 5_000 && c.getLong(5) >= 5_000) seen += id
                    return@rows Unit
                }
                val strength = Model.watchStrength(c.getLong(4),c.getLong(5),c.getLong(6),id in watched)
                if (strength == 0.0) return@rows Unit
                watched += id
                val key = id to time / DAY_MS
                val available = (5.0 - daily.getOrDefault(key,0.0)).coerceAtLeast(0.0)
                strength.coerceAtMost(available).also { daily[key] = daily.getOrDefault(key,0.0) + it }
            }
            "favorite" -> 3.3
            "later" -> 1.4
            "sub" -> if (term in subscriptions) 3.8 else 0.0
            "query" -> .65
            else -> .12
        }
        if (id.isNotEmpty() && (kind == "legacy" || kind == "watch")) {
            seen.remove(id)
            seen.add(id)
        }
        if (strength == 0.0) return@rows Unit
        val item = Model.item(id, if (kind=="sub") term else c.getString(8),
            if (kind=="query") term else c.getString(7), c.getString(9), c.getString(10), c.getLong(11), c.getLong(12), c.getString(13))
        val observation = Model.Evidence(item,strength,time)
        evidence += observation
        if (recentTopicPolicy != null && time in (now - RecentTopicPreferences.WINDOW_MS)..now && when (kind) {
                "watch" -> c.getInt(14) != 0
                "favorite", "later" -> true
                else -> false
            }) {
            val languageAllowed = if (recentTopicPolicy.engine2Active())
                recentTopicPolicy.admitsRecommendationLanguage(
                    AudioChoices.recommendationLanguage(c.getString(7), c.getString(10), recentTopicPolicy))
            else ContentLanguages.allowed(AudioChoices.best(c.getString(10), recentTopicPolicy)
                ?: ContentLanguages.infer(c.getString(7),c.getString(10),c.getString(9)), recentTopicPolicy)
            if (languageAllowed) recentTopicEvidence += observation
        }
        if (id.isNotEmpty()) {
            seeds[id] = seeds.getOrDefault(id,0.0) + strength * Model.decay(now,time,14.0)
        }
    }
    val preferred = seeds.entries.sortedByDescending { it.value }.map { it.key }
    val profile = Model.Profile(evidence,now)
    // Raw search/title terms from an archive never become discovery queries.
    val localTerms = profile.top("t:",24)
    val localChannels = profile.top("c:",8)
    val imported = importedSignals(takeoutRevision)
    imported.withoutManualOverrides(policy().manualTopics).enrich(profile)
    return Learned(profile,seen,(seen.toList().takeLast(3).reversed()+preferred).distinct().take(12),subscriptions,
        evidence.size + imported.records,evidence.isNotEmpty() || imported.hasInterests,localTerms,localChannels,imported,
        if (includeTopicSuggestions) ManualInterests.suggested(evidence, now) else emptyList(), recentTopicEvidence)
}

internal fun LibraryDb.writeCache(source: String, hits: List<LabProvider.Hit>, now: Long,
                                  append: Boolean = false, deprioritizedIds: Set<String> = emptySet()) {
    val exclusions = recommendationExclusions()
    if (!exclusions.allowsSource(source)) return
    val admitted = hits.groupBy { it.id() }.values.filter { matches ->
        exclusions.allows(matches.first().id(), matches.map { it.channelId() })
    }.map { matches -> matches.firstOrNull { NetworkPolicy.validChannelId(it.channelId()) } ?: matches.first() }
    if (admitted.isEmpty()) return
    if (!append) execute("DELETE FROM rec_cache WHERE source=?",source)
    // When replenishing a feed, give the bounded catalog room for new IDs.
    // Older exposures remain eligible on a later session or as refresh fallback.
    val unique = admitted
    val ordered = if (deprioritizedIds.isEmpty()) unique else unique.sortedBy { it.id() in deprioritizedIds }
    ordered.take(REC_CATALOG_SOURCE_LIMIT).forEach {
        contentMetadata(it)
        if (append && it.id() in deprioritizedIds)
            execute("INSERT OR IGNORE INTO rec_cache VALUES(?,?,?)", source, it.id(), now)
        else execute("INSERT OR REPLACE INTO rec_cache VALUES(?,?,?)", source, it.id(), now)
    }
    if (append) execute("""DELETE FROM rec_cache WHERE source=? AND rowid IN
        (SELECT rowid FROM rec_cache WHERE source=? ORDER BY fetched DESC,rowid DESC LIMIT -1 OFFSET $REC_CATALOG_PAGED_SOURCE_LIMIT)""",source,source)
    trimCandidateCatalog(now)
    pruneUnusedVideos()
}
internal fun LibraryDb.audioLanguageEvidence(): Map<String,String> =
    rows("SELECT id,rec_language FROM videos WHERE rec_language LIKE 'audio:%'") {
        it.getString(0) to it.getString(1)
    }.toMap()

internal fun LibraryDb.recordDetails(hit: LabProvider.Hit, result: LabProvider.Inspection, epoch: Long, now: Long) {
    val p = policy()
    val evidence = AudioChoices.evidence(result.candidates())
    if (evidence != null) execute("UPDATE videos SET rec_language=? WHERE id=?",evidence,hit.id())
    if (!p.learning || !p.personal || p.epoch != epoch) return
    if (admitsAutomaticVideo(hit)) writeCache("related:"+hit.id(),result.related(),now)
    metadata(hit)
    execute("UPDATE videos SET rec_text=?,rec_language=CASE WHEN ? IS NOT NULL THEN ? WHEN rec_language LIKE 'audio:%' THEN rec_language ELSE ? END WHERE id=?",
        result.featureText(),evidence,evidence,result.language(),hit.id())
    storeTopicMetadata(hit.id(), result.topicMetadata(), epoch, now)
}


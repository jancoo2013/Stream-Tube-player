// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex

internal enum class Shelf(val key: String) { HISTORY("history"), FAVORITES("favorite"), LATER("later") }

internal data class Preferences(
    val quality: Int = 1080, val speed: Float = 1f, val background: Boolean = true,
    val audioOnly: Boolean = true, val pip: Boolean = true, val sponsors: Boolean = true,
    val categories: Set<String> = setOf("sponsor"), val autoplayNext: Boolean = false
) {
    companion object {
        val speeds = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
        val qualities = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160)
        val supportedCategories = linkedMapOf("sponsor" to "Спонсор", "selfpromo" to "Самореклама",
            "intro" to "Вступление", "outro" to "Концовка", "interaction" to "Просьбы о подписке",
            "preview" to "Анонс", "music_offtopic" to "Разговор в музыкальном видео",
            "filler" to "Отступление")
        fun parse(values: Map<String, String>) = Preferences(
            values["quality"]?.toIntOrNull()?.takeIf { it in qualities } ?: 1080,
            values["speed"]?.toFloatOrNull()?.takeIf { it in speeds } ?: 1f,
            values["background"]?.toBooleanStrictOrNull() ?: true,
            values["audioOnly"]?.toBooleanStrictOrNull() ?: true,
            values["pip"]?.toBooleanStrictOrNull() ?: true,
            values["sponsors"]?.toBooleanStrictOrNull() ?: true,
            values["categories"]?.split(',')?.filter { it in supportedCategories }?.toSet() ?: setOf("sponsor"),
            values["autoplayNext"]?.toBooleanStrictOrNull() ?: false)
    }
}

internal class LibraryDb(private val context: Context, name: String = "videoplayer-local.db",
                         internal val requireCurrentEngine: Boolean = false,
                         internal val importedWatchKeyCipher: ImportedWatchKeyCipher = AndroidImportedWatchKeyCipher) :
    SQLiteOpenHelper(context, name, null, SCHEMA_VERSION) {
    private companion object { const val SCHEMA_VERSION = 11 }
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        // Erase deleted SQLite records from reusable pages.
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }
    override fun onCreate(db: SQLiteDatabase) = onUpgrade(db, 0, SCHEMA_VERSION)
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (version in oldVersion + 1..newVersion) {
            val path = "library/" + version.toString().padStart(3, '0') + ".sql"
            context.assets.open(path).bufferedReader().use { reader ->
                reader.readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
            }
        }
    }
    fun <T> transaction(action: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        return try { action().also { db.setTransactionSuccessful() } } finally { db.endTransaction() }
    }
    fun execute(sql: String, vararg args: Any?) = writableDatabase.execSQL(sql, args)
    fun <T> rows(sql: String, vararg args: String, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(map(cursor)) }
        }
    fun metadata(hit: LabProvider.Hit) {
        require(NetworkPolicy.validId(hit.id()))
        execute("""INSERT INTO videos(id,title,channel_name,channel_id,thumbnail,duration_s,views,published,published_ms)
            VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET title=coalesce(excluded.title,title),
            channel_name=coalesce(excluded.channel_name,channel_name),channel_id=coalesce(excluded.channel_id,channel_id),
            thumbnail=coalesce(excluded.thumbnail,thumbnail),duration_s=coalesce(excluded.duration_s,duration_s),
            views=coalesce(excluded.views,views),published=coalesce(excluded.published,published),
            published_ms=coalesce(excluded.published_ms,published_ms)""", hit.id(), hit.title()?.takeIf(String::isNotBlank),
            hit.channel()?.takeIf(String::isNotBlank), hit.channelId()?.takeIf(NetworkPolicy::validChannelId),
            hit.thumbnail()?.takeIf(NetworkPolicy::thumbnailUrl), hit.duration().takeIf { it > 0 },
            hit.views().takeIf { it >= 0 }, hit.date()?.takeIf(String::isNotBlank), hit.publishedMs())
        execute("DELETE FROM rec_topic_metadata WHERE video_id=? AND title<>(SELECT title FROM videos WHERE id=?)",hit.id(),hit.id())
    }
    fun videos(join: String, vararg args: String) = rows(
        "SELECT v.id,v.title,v.channel_name,v.thumbnail,v.duration_s,v.views,v.published,v.channel_id,v.published_ms FROM videos v " + join,
        *args) { c -> LabProvider.Hit(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
            if (c.isNull(4)) -1 else c.getLong(4), if (c.isNull(5)) -1 else c.getLong(5), c.getString(6),
            c.getString(7), if (c.isNull(8)) null else c.getLong(8)) }
    fun pruneUnusedVideos() {
        pruneTopicMetadataReferences()
        execute("""UPDATE videos SET rec_text=NULL,rec_language=NULL WHERE (rec_text IS NOT NULL OR rec_language IS NOT NULL)
            AND NOT EXISTS (SELECT 1 FROM rec_cache WHERE video_id=videos.id)
            AND NOT EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=videos.id)
            AND NOT EXISTS (SELECT 1 FROM feed WHERE video_id=videos.id)""")
        execute("""DELETE FROM videos WHERE
        NOT EXISTS (SELECT 1 FROM history WHERE video_id=videos.id)
        AND NOT EXISTS (SELECT 1 FROM collections WHERE video_id=videos.id)
        AND NOT EXISTS (SELECT 1 FROM feed WHERE video_id=videos.id)
        AND NOT EXISTS (SELECT 1 FROM rec_cache WHERE video_id=videos.id)
        AND NOT EXISTS (SELECT 1 FROM rec_evidence WHERE video_id=videos.id)""")
    }
    val sessionPreferences = SessionPreferences()
    var feedbackGeneration = 0L
        private set
    var exclusionGeneration = 0L
        private set
    fun markFeedbackChanged(exclusion: Boolean = false) {
        feedbackGeneration++
        if (exclusion) exclusionGeneration++
    }
    private var takeoutCache: Pair<Long, ImportedSignals>? = null
    private var watchIndexCache: Pair<Long, ImportedWatchState>? = null

    fun importedWatchIndex(revision: Long): ImportedWatchState {
        watchIndexCache?.takeIf { it.first == revision }?.let { return it.second }
        return loadImportedWatchIndex().also { watchIndexCache = revision to it }
    }

    fun invalidateImportedWatchIndex() { watchIndexCache = null }

    fun importedSignals(revision: Long): ImportedSignals {
        takeoutCache?.takeIf { it.first == revision }?.let { return it.second }
        return calculateImportedSignals().also { takeoutCache = revision to it }
    }

    fun preferences() = Preferences.parse(rows("SELECT name,value FROM settings") {
        it.getString(0) to it.getString(1)
    }.toMap())
}

// One application-scoped FIFO for reads and writes, including final service checkpoints.
internal class Library(context: Context, name: String = "videoplayer-local.db",
                       requireCurrentEngine: Boolean = false) {
    private val executor = Executors.newSingleThreadExecutor()
    private val dispatcher = executor.asCoroutineDispatcher()
    private val db = LibraryDb(context,name,requireCurrentEngine)
    val recommendationRefresh = Mutex()
    // Access only while recommendationRefresh is held. Never persist provider cursors.
    val discoveryCursors = DiscoveryCursors()
    var completedImportRefresh: Long? = null // Guarded by recommendationRefresh.
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    // Catalog-only discovery changes the revision without clearing admitted home cards.
    private val homeInvalidations = MutableStateFlow(0L)
    val homeInvalidation = homeInvalidations.asStateFlow()
    private val viewingChanges = MutableStateFlow(0L)
    val viewingRevision = viewingChanges.asStateFlow()
    private val sessionChanges = MutableStateFlow(0L)
    val sessionRevision = sessionChanges.asStateFlow()
    private val sessionVisits = MutableStateFlow(0L)
    val sessionVisitRevision = sessionVisits.asStateFlow()
    var lastSessionDiscoveryAt: Long? = null // Guarded by recommendationRefresh.
    private val prefs = MutableStateFlow<Preferences?>(null)
    val preferences = prefs.asStateFlow()
    private val policyState = MutableStateFlow<LearningPolicy?>(null)
    val recPolicy = policyState.asStateFlow()
    private val impressionScopeChanges = MutableStateFlow(0L)
    val homeImpressionRevision = impressionScopeChanges.asStateFlow()
    private fun publishPolicy() {
        val next = db.policy()
        if (next != policyState.value) impressionScopeChanges.value++
        policyState.value = next
    }
    private val feedbackState = MutableStateFlow(RecommendationFeedbackState())
    val feedback = feedbackState.asStateFlow()
    private fun publishFeedback(force: Boolean = false) {
        if (force || feedbackState.value.revision != db.feedbackGeneration)
            feedbackState.value = RecommendationFeedbackState(db.feedbackGeneration, db.recommendationExclusions())
    }
    init { executor.execute { publishFeedback(true); publishPolicy(); prefs.value = db.preferences() } }

    suspend fun <T> read(action: LibraryDb.() -> T): T = withContext(dispatcher) { db.action() }
    suspend fun change(action: LibraryDb.() -> Unit) = withContext(dispatcher) { applyChange(action) }

    suspend fun catalogChange(action: LibraryDb.() -> Unit) = withContext(dispatcher) {
        applyChange(action, catalogOnly = true)
    }

    private fun applyChange(action: LibraryDb.() -> Unit, catalogOnly: Boolean = false) {
        db.transaction { db.action() }
        publishFeedback()
        publishPolicy()
        if (!catalogOnly) homeInvalidations.value++
        changes.value++
    }
    fun post(notify: Boolean = false, action: LibraryDb.() -> Unit) = executor.execute {
        db.transaction { db.action() }
        publishFeedback()
        if (notify) {
            homeInvalidations.value++
            changes.value++
        }
    }
    fun recordViewing(hit: LabProvider.Hit, summary: ViewingSummary, now: Long) = executor.execute {
        // A still-playing item can acquire a new meter after history was erased.
        // Only an active history entry can receive checkpoints from playback.
        if (db.rows("SELECT 1 FROM history WHERE video_id=?", hit.id()) { true }.isEmpty()) return@execute
        val changed = db.transaction { db.saveViewing(hit,summary,now) }
        if (summary.viewingSignal().level() != RecommendationModel.ViewingLevel.NEUTRAL) {
            val policy = db.policy()
            if (policy.personal && policy.learning && policy.epoch == summary.epoch) {
                db.sessionPreferences.record(hit, summary, now)?.let { first ->
                    sessionChanges.value++
                    if (first) sessionVisits.value++
                }
            }
        }
        if (changed) viewingChanges.value++
    }

    fun toggleShelf(shelf: Shelf, hit: LabProvider.Hit) = executor.execute {
        applyChange({ toggle(shelf, hit) })
    }

    suspend fun saveSettings(preferences: Preferences, personal: Boolean, learning: Boolean, exploration: Double,
                             engine2: Boolean? = null) =
        withContext(dispatcher) {
            require(preferences.quality in Preferences.qualities && preferences.speed in Preferences.speeds)
            require(preferences.categories.all { it in Preferences.supportedCategories })
            require(exploration in 0.0..0.4)
            db.transaction {
                val values = mapOf(
                    "quality" to preferences.quality.toString(), "speed" to preferences.speed.toString(),
                    "background" to preferences.background.toString(), "audioOnly" to preferences.audioOnly.toString(),
                    "pip" to preferences.pip.toString(), "sponsors" to preferences.sponsors.toString(),
                    "categories" to preferences.categories.sorted().joinToString(","),
                    "autoplayNext" to preferences.autoplayNext.toString()
                )
                for ((key, value) in values) db.execute("INSERT OR REPLACE INTO settings(name,value) VALUES(?,?)", key, value)
                val current = db.policy()
                if (current.personal != personal) db.recSetting("personal", personal.toString())
                if (current.learning != learning) db.recSetting("learning", learning.toString())
                if (current.exploration != exploration) db.recSetting("explore", exploration.toString())
                if (engine2 != null && current.engine2 != engine2) db.recSetting("engine2", engine2.toString())
            }
            prefs.value = db.preferences()
            publishPolicy()
            homeInvalidations.value++
            changes.value++
        }

    fun setPreference(key: String, value: String) = executor.execute {
        db.execute("INSERT OR REPLACE INTO settings(name,value) VALUES(?,?)", key, value)
        prefs.value = db.preferences()
    }
    fun setCategory(category: String, enabled: Boolean) = executor.execute {
        require(category in Preferences.supportedCategories)
        val current = db.preferences().categories
        val updated = if (enabled) current + category else current - category
        db.execute("INSERT OR REPLACE INTO settings(name,value) VALUES('categories',?)", updated.sorted().joinToString(","))
        prefs.value = db.preferences()
    }
    companion object {
        @Volatile private var instance: Library? = null
        fun get(context: Context): Library = instance ?: synchronized(this) {
            // The shipping application always uses the current engine. Named
            // fixtures may still exercise the old implementation for regression tests.
            instance ?: Library(context.applicationContext, requireCurrentEngine = true).also { instance = it }
        }
    }
}


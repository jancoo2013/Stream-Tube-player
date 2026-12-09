// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpgradePersistenceTest {
    @Test fun openingSchemasSixThroughElevenPreservesSavedPreferencesAndLibrary() {
        val context = RuntimeEnvironment.getApplication()
        val settings = mapOf(
            "quality" to "480", "speed" to "1.5", "background" to "false",
            "audioOnly" to "false", "pip" to "false", "sponsors" to "false",
            "categories" to "intro,outro", "autoplayNext" to "true",
            "rec.personal" to "true", "rec.learning" to "false", "rec.explore" to "0.3",
            "rec.languages" to "ru,en", "rec.manualTopics" to """[{"id":"science","weight":85}]""",
            "rec.unknownLanguage" to "true", "rec.languagePolicyVersion" to "2",
            "rec.epoch" to "7"
        )
        val video = "a".repeat(11)
        val channel = "UC" + "b".repeat(22)
        val fingerprint = "d".repeat(32)
        val envelope = ByteArray(60) { it.toByte() }
        val appearance = AppearanceConfig(false,0x123456)
        AppearanceStore(context).save(appearance)
        for (oldVersion in 6..11) {
            val name = "upgrade-persistence-$oldVersion.db"
            context.deleteDatabase(name)
            val file = context.getDatabasePath(name)
            file.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(file,null).use { db ->
                db.setForeignKeyConstraintsEnabled(true)
                for (version in 1..oldVersion) {
                    val asset = "library/" + version.toString().padStart(3,'0') + ".sql"
                    context.assets.open(asset).bufferedReader().use { reader ->
                        reader.readText().split(';').map(String::trim).filter(String::isNotEmpty).forEach(db::execSQL)
                    }
                }
                settings.forEach { (key,value) ->
                    db.execSQL("INSERT INTO settings(name,value) VALUES(?,?)",arrayOf<Any>(key,value))
                }
                db.execSQL("INSERT INTO videos(id,title) VALUES(?,?)",arrayOf<Any>(video,"Original"))
                db.execSQL("INSERT INTO history VALUES(?,?)",arrayOf<Any>(video,100L))
                db.execSQL("INSERT INTO positions VALUES(?,?)",arrayOf<Any>(video,1200L))
                db.execSQL("INSERT INTO collections VALUES(?,?,?)",arrayOf<Any>("favorite",video,100L))
                db.execSQL("INSERT INTO collections VALUES(?,?,?)",arrayOf<Any>("later",video,110L))
                db.execSQL("INSERT INTO subscriptions(id,name) VALUES(?,?)",arrayOf<Any>(channel,"Channel"))
                db.execSQL("INSERT INTO rec_import_topics VALUES(?,?,?)",arrayOf<Any>("science",1.0,2.0))
                db.execSQL("INSERT INTO rec_evidence(key,kind,video_id,stamp) VALUES(?,?,?,?)",
                    arrayOf<Any>("learned-favorite", "favorite", video, 100L))
                if (oldVersion >= 8) {
                    db.execSQL("INSERT INTO rec_watch_sessions(video_id,visit_key) VALUES(?,?)",
                        arrayOf<Any>(video,"synthetic-visit"))
                }
                if (oldVersion >= 9) {
                    db.execSQL("INSERT INTO rec_import_watch VALUES(?)", arrayOf<Any>(fingerprint))
                    db.execSQL("INSERT INTO rec_import_watch_key VALUES(1,?)", arrayOf<Any>(envelope))
                }
                db.execSQL("INSERT INTO rec_exclusions VALUES('video',?,?)",
                    arrayOf<Any>(video,"Existing exclusion"))
                db.execSQL("INSERT INTO rec_exclusions VALUES('channel',?,?)",
                    arrayOf<Any>(channel,"Excluded channel"))
                db.version = oldVersion
            }
            repeat(2) {
                LibraryDb(context,name,requireCurrentEngine = true).use { db ->
                    assertEquals(11,db.readableDatabase.version)
                    assertEquals(setOf(
                        Triple("video", video, "Existing exclusion"),
                        Triple("channel", channel, "Excluded channel")
                    ), db.exclusions().toSet())
                    assertNull(db.negativeFeedback(db.policy().copy(learning = true), System.currentTimeMillis()))
                    assertEquals(if (oldVersion >= 9) listOf(fingerprint) else emptyList<String>(),
                        db.rows("SELECT fingerprint FROM rec_import_watch") { it.getString(0) })
                    val envelopes = db.rows("SELECT envelope FROM rec_import_watch_key") { it.getBlob(0) }
                    assertEquals(if (oldVersion >= 9) 1 else 0, envelopes.size)
                    if (oldVersion >= 9) assertArrayEquals(envelope, envelopes.single())
                    assertEquals(if (oldVersion >= 8) listOf(0) else emptyList<Int>(),
                        db.rows("SELECT viewing_calibrated FROM rec_watch_sessions WHERE video_id=?",video) { it.getInt(0) })
                    assertTrue(db.confirmedWatchCounts().isEmpty())
                    assertEquals(settings,db.rows("SELECT name,value FROM settings") {
                        it.getString(0) to it.getString(1)
                    }.toMap())
                    assertEquals(Preferences.parse(settings),db.preferences())
                    val policy = db.policy()
                    assertEquals(listOf("ru","en"),policy.languages)
                    assertEquals(85,policy.manualTopics.single { it.id == "science" }.weight)
                    assertFalse(policy.learning)
                    assertEquals(0.3,policy.exploration,0.0)
                    assertEquals(listOf(video),db.shelf(Shelf.HISTORY).map { it.id() })
                    assertEquals(1200L,db.position(video))
                    assertEquals(listOf(video),db.shelf(Shelf.FAVORITES).map { it.id() })
                    assertEquals(listOf(video),db.shelf(Shelf.LATER).map { it.id() })
                    assertEquals(listOf(channel),db.subscriptions().map { it.id })
                    assertEquals(listOf(video),db.learned(now = 110L, enabled = true).seeds)
                    assertEquals(listOf("science"),db.rows("SELECT topic FROM rec_import_topics") { it.getString(0) })
                }
            }
            assertEquals(appearance,AppearanceStore(context).current)
            context.deleteDatabase(name)
        }
    }
}

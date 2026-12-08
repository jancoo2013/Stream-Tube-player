// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.jancoo2013.extractorlab.RecommendationModel as Model

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TakeoutEffectivenessTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val now = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli()

    // Labels are fixed from the meaning of the titles. The matcher and discovered sources
    // never define what counts as relevant. Neutral titles include ambiguous terms.
    private data class Labeled(val expected: String?, val title: String, val channel: String = "Редакция")

    private val russian = listOf(
        Labeled("chess", "Разбираем эндшпиль в партии Карлсена"),
        Labeled("chess", "Как играть сицилианскую защиту"),
        Labeled("chess", "Лучший ход в этой позиции", "Шахматная школа"),
        Labeled("philosophy", "Что такое феноменология"),
        Labeled("philosophy", "Свобода воли и детерминизм"),
        Labeled("crafts", "Настраиваем станок с ЧПУ"),
        Labeled("crafts", "Балансировка шпинделя на производстве"),
        Labeled("crafts", "Выбираем режим резания и подачу"),
        Labeled(null, "История моих неудачных покупок"),
        Labeled(null, "Прохождение техосмотра зимой"),
        Labeled(null, "Акции и скидки на обувь"),
        Labeled(null, "Три дня в пути"),
    )
    private val english = listOf(
        Labeled("chess", "Endgame tactics with a rook and pawn", "Board Lessons"),
        Labeled("chess", "A Sicilian Defense masterclass", "Board Lessons"),
        Labeled("philosophy", "Free will and moral responsibility", "Open Seminar"),
        Labeled("philosophy", "A beginner's guide to phenomenology", "Open Seminar"),
        Labeled("crafts", "Choosing spindle speeds on a lathe", "Shop Class"),
        Labeled("crafts", "Milling aluminum at home", "Shop Class"),
        Labeled(null, "A carafe for the dining room", "House Review"),
        Labeled(null, "Our family history and a reunion", "Family Journal"),
        Labeled(null, "Taking stock of a busy year", "Evening Journal"),
        Labeled(null, "An artificial Christmas tree", "Home Journal"),
    )

    private fun videoId(index: Int) = "vid" + index.toString().padStart(8, '0')
    private fun channelId(index: Int) = "UC" + index.toString().padStart(22, '0')
    private fun watchJson(rows: List<Labeled>) = JSONArray().apply {
        rows.forEachIndexed { i, row ->
            put(JSONObject().put("header", "YouTube").put("title", "Просмотрено: ${row.title}")
                .put("titleUrl", "https://www.youtube.com/watch?v=${videoId(i)}")
                .put("time", "2026-11-${15 + i}T10:04:00.125Z")
                .put("subtitles", JSONArray().put(JSONObject().put("name", row.channel)
                    .put("url", "https://www.youtube.com/channel/${channelId(i)}"))))
        }
    }.toString()

    private fun watchHtml(rows: List<Labeled>) = rows.mapIndexed { index, row ->
        """<div class="outer-cell"><div class="content-cell mdl-typography--body-1">
            Watched <a href="https://www.youtube.com/watch?v=${videoId(100 + index)}">${row.title}</a><br>
            <a href="https://www.youtube.com/channel/${channelId(100 + index)}">${row.channel}</a><br>
            Nov ${15 + index}, 2026, 10:04:00 AM GMT+00:00
            </div></div>"""
    }.joinToString("\n", "<html><body>", "</body></html>")

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, text) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun russianArchive(): ByteArray {
        val root = "Takeout/YouTube and YouTube Music"
        val names = listOf("Шахматная школа", "Философия сознания", "Мастерская CNC")
        val subscriptions = (0 until 34).joinToString("\n", "Channel ID,Channel title\n") { i ->
            "${channelId(200 + i)},${names.getOrElse(i) { "Канал ${i + 1}" }}"
        }
        return zip("$root/subscriptions/subscriptions.csv" to subscriptions,
            "$root/history/история_просмотров.json" to watchJson(russian))
    }

    private fun englishArchive() = zip(
        "Takeout/YouTube and YouTube Music/history/watch-history.json" to "[]",
        "Takeout/YouTube and YouTube Music/history/watch-history.html" to watchHtml(english),
    )

    private fun archive(bytes: ByteArray): TakeoutPreview =
        TakeoutArchive.parse(bytes::inputStream, "synthetic.zip", now)

    private val catalog = listOf(
        Labeled("chess", "Почему Карлсен пожертвовал ладью в эндшпиле"),
        Labeled("philosophy", "Свобода воли против строгого детерминизма"),
        Labeled("crafts", "Режим резания новичка на станке с ЧПУ"),
        Labeled("chess", "The Sicilian Defense against an early attack"),
        Labeled("philosophy", "What phenomenology says about perception"),
        Labeled("crafts", "How to keep a spindle aligned when milling"),
        Labeled("chess", "Зачем изучать дебют и эндшпиль вместе"),
        Labeled("philosophy", "Введение в стоицизм для начинающих"),
        Labeled("crafts", "Что происходит при сварке алюминия"),
        Labeled("chess", "Solving a difficult chess endgame"),
        Labeled("philosophy", "An introduction to moral philosophy"),
        Labeled("crafts", "Setting tool offsets on a CNC lathe"),
        Labeled(null, "Финал чемпионата по футболу"),
        Labeled(null, "Новый рецепт домашнего хлеба"),
        Labeled(null, "Жизнь древних цивилизаций"),
        Labeled(null, "Самые яркие туманности телескопа"),
        Labeled(null, "Баскетбол и игровая подготовка"),
        Labeled(null, "Тест автомобильных шин в дождь"),
        Labeled(null, "Обзор новых сериалов к вечеру"),
        Labeled(null, "Наблюдение за певчими птицами"),
        Labeled(null, "Guide to spring flowers"),
        Labeled(null, "Highlights from a football tournament"),
        Labeled(null, "Easy camping on a summer weekend"),
        Labeled(null, "Economics of rising rents"),
        Labeled(null, "A match from a tennis tournament"),
        Labeled(null, "Cooking dinner for six"),
        Labeled(null, "An orchestra in concert"),
        Labeled(null, "Astronomy photos from last night"),
    )
    private val description = "В выпуске подробный обзор, примеры, дополнительная информация, материалы, заметки, " +
        "практические вопросы, ответы редакции, новые выпуски и комментарии. " +
        "An episode with background, examples, transcript, additional details and links in the description."

    private fun hit(i: Int, row: Labeled): LabProvider.Hit = LabProvider.Hit(
        videoId(300 + i), row.title, "Editorial channel $i", null, 850, -1, null, channelId(300 + i),
        now - (if (row.expected == null) 1 else 55) * DAY_MS, description,
    )
    private fun page(hits: List<LabProvider.Hit>) = LabProvider.SearchResult(hits, hits.size, hits.size, 0, null, null)

    private data class Measures(val russianWatches: Int, val englishWatches: Int, val precision: Double,
        val coverage: Double, val top10: Int, val top20: Int, val discovered: Int,
        val restart: Boolean, val refreshedTop10: Int, val automatic: Boolean)

    private suspend fun measure(): Measures {
        val ru = archive(russianArchive())
        val en = archive(englishArchive())
        assertEquals(34, ru.counts[TakeoutKind.SUBSCRIPTION])
        val labeled = (russian + english).map { row ->
            row.expected to ManualInterests.importTopicIds(
                ManualInterests.importTopicMask(Model.item("", "", row.title, null, null, 0, 0, row.channel))
            ).toSet()
        }
        val correct = labeled.count { (label, predicted) -> label in predicted }
        val precis = correct.toDouble() / labeled.sumOf { it.second.size }.coerceAtLeast(1)
        val coverage = correct.toDouble() / labeled.count { it.first != null }
        val name = "takeout-effectiveness.db"
        context.deleteDatabase(name)
        val library = Library(context, name)
        val pool = catalog.mapIndexed(::hit)
        val relevant = pool.zip(catalog).filter { it.second.expected != null }.map { it.first.id() }.toSet()
        library.change { recSetting("languages", "ru,en") }
        val before = library.read { policy() }
        library.change {
            writeCache("public:overview", pool, now)
            applyTakeout(ru, TakeoutMode.MERGE)
        }
        val imported = library.read { policy() }
        val automatic = shouldRunFeedRefresh(0, 0, imported.hashCode(), before.hashCode(), true)
        val discovered = linkedSetOf<String>()
        suspend fun fetch(source: String): LabProvider.SearchResult {
            if (!source.startsWith("import-topic:")) return page(pool.filter { it.id() !in relevant })
            val topic = source.substringAfterLast(':')
            return page(pool.filterIndexed { i, _ -> catalog[i].expected == topic }).also {
                if (it.hits().isNotEmpty()) discovered += topic
            }
        }
        refreshRecommendations(library, false, { now }, ::fetch, importRevision = imported.takeoutRevision)
        val firstDiscovery = discovered.size
        assertEquals(RefreshOutcome(0, 0), refreshRecommendations(library, false, { now }, {
            error("The same import revision scheduled a second discovery batch")
        }, importRevision = imported.takeoutRevision))
        val first = library.read { recommendations(now = now).rows }
        val restart = LibraryDb(context, name).use { db ->
            db.policy().takeoutRevision == imported.takeoutRevision &&
                db.recommendations(now = now).rows.map { it.hit.id() } == first.map { it.hit.id() }
        }
        refreshRecommendations(library, true, { now + 11_000 }, ::fetch)
        val reranked = library.read { recommendations(now = now + 11_000) }
        val refreshed = homeRecommendationRows(reranked, 1, first.firstOrNull()?.hit?.id())
        fun count(rows: List<RecRow>, n: Int) = rows.take(n).count { it.hit.id() in relevant }
        return Measures(ru.counts[TakeoutKind.WATCH] ?: 0, en.counts[TakeoutKind.WATCH] ?: 0,
            precis, coverage, count(first, 10), count(first, 20), firstDiscovery, restart, count(refreshed, 10), automatic)
    }

    @Test fun reportAgainstFixedLabels() = runBlocking {
        val result = measure()
        println("IMPORT-02 $result")
        assertEquals(russian.size, result.russianWatches)
        assertEquals(english.size, result.englishWatches)
        assertTrue(result.precision >= .90)
        assertTrue(result.coverage >= .85)
        assertTrue(result.top10 >= 8)
        assertTrue(result.top20 >= 10)
        assertEquals(3, result.discovered)
        assertTrue(result.restart)
        assertTrue(result.automatic)
        assertTrue(result.refreshedTop10 >= 8)
    }
}

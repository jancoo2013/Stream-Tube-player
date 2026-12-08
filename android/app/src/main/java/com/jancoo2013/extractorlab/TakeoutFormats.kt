// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab

import android.util.JsonReader
import android.util.JsonToken
import java.io.FilterReader
import java.text.Normalizer
import java.io.PushbackReader
import java.io.Reader
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale
import org.jsoup.Jsoup

internal data class TakeoutSource(val kind: TakeoutKind, val format: String,
    val probeSubscriptionHeader: Boolean = false)

internal object TakeoutFormats {
    private val watchFiles = setOf("watch history", "история просмотров", "история просмотра")
    private val searchFiles = setOf("search history", "история поиска", "история запросов")
    private val subscriptionFiles = setOf("subscriptions", "subscription list", "subscriptions list",
        "channel subscriptions", "подписки", "подписки на каналы", "список подписок")
    private val channelIdHeaders = setOf("channel id", "channel identifier", "идентификатор канала",
        "id канала", "ид канала", "идентификатор youtube канала", "youtube channel id")
    private val channelUrlHeaders = setOf("channel url", "channel link", "url канала", "ссылка на канал",
        "адрес канала", "url адрес канала")
    private val channelNameHeaders = setOf("channel title", "channel name", "название канала", "имя канала")
    private val likesFiles = setOf("liked videos", "likes", "liked-videos", "понравившиеся видео")
    private val savedFiles = setOf("watch later", "watch-later", "смотреть позже")
    private val activityPrefix = Regex("^(watched|searched for|вы посмотрели|вы искали|просмотрено видео|просмотрено|поисковый запрос|поиск|ролик)[:\\s\\u00a0\\u202f]+", RegexOption.IGNORE_CASE)
    private val card = Regex("""<div\b[^>]{0,400}\bclass\s*=\s*["'][^"'>]{0,200}\bouter-cell\b[^"'>]{0,200}["'][^>]{0,400}>""", RegexOption.IGNORE_CASE)
    private val breaks = Regex("(?i)<br\\s*/?>")
    private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val archiveProducts = setOf("youtube", "youtube and youtube music", "youtube и youtube music", "youtube и youtube музыка", "youtube & youtube music")
    private val fileSeparators = Regex("[\\s_\\p{Pd}]+")
    private val duplicateSuffix = Regex("""\s*\(\d{1,3}\)$""")
    private fun filename(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(fileSeparators, " ").trim()
    private val advertisingLabels = setOf("from google ads", "из google рекламы", "из google ads", "из рекламы google", "из google реклама")
    private val minTimestamp = Instant.parse("2005-01-01T00:00:00Z").toEpochMilli()

    fun source(path: String, inArchive: Boolean): TakeoutSource? {
        val parts = path.split('/')
        val file = Normalizer.normalize(parts.last(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        // Avoid treating other Takeout products' activity as YouTube history.
        if (inArchive && filename(parts.first()) in setOf("takeout", "архиватор") && parts.size > 2 &&
            filename(parts[1]) !in archiveProducts
        ) return null
        val format = file.substringAfterLast('.', "")
        val stem = file.substringBeforeLast('.').replace(duplicateSuffix, "")
        val normalized = filename(stem)
        val playlist = stem.removeSuffix("-videos").removeSuffix(" - videos")
        val kind = when {
            normalized in watchFiles && format in setOf("json", "html") -> TakeoutKind.WATCH
            normalized in searchFiles && format in setOf("json", "html") -> TakeoutKind.SEARCH
            format == "csv" && (normalized in subscriptionFiles ||
                (inArchive && parts.dropLast(1).lastOrNull()?.let { filename(it) in subscriptionFiles } == true)) -> TakeoutKind.SUBSCRIPTION
            playlist in likesFiles && format == "csv" -> TakeoutKind.LIKE
            playlist in savedFiles && format == "csv" -> TakeoutKind.SAVED
            format == "csv" && (stem.endsWith("-videos") || stem.endsWith(" - videos")) -> TakeoutKind.SAVED
            // A user-selected standalone CSV may have been renamed by Downloads.
            // Require a subscription-specific header before treating it as such.
            !inArchive && format == "csv" -> return TakeoutSource(TakeoutKind.SUBSCRIPTION, format, true)
            else -> return null
        }
        return TakeoutSource(kind, format)
    }

    fun parse(reader: Reader, source: TakeoutSource, now: Long, emit: (TakeoutEvent?) -> Unit) {
        val convert = { record: TakeoutRow -> emit(event(record, source.kind, now)) }
        when (source.format) {
            "json" -> json(reader, convert)
            "html" -> html(reader, source.kind, convert)
            "csv" -> csv(reader, source, convert, { emit(null) })
        }
    }

    private fun event(r: TakeoutRow, kind: TakeoutKind, now: Long): TakeoutEvent? {
        if (r.ignore) return null
        val channel = r.channelId?.takeIf(NetworkPolicy::validChannelId)
            ?: youtubeUri(r.channelUrl)?.path?.removePrefix("/channel/")?.takeIf(NetworkPolicy::validChannelId)
        val title = r.title?.trim()?.replaceFirst(activityPrefix, "")?.trim()?.take(512)
        val video = r.videoId?.takeIf(NetworkPolicy::validId) ?: videoId(r.link)
            ?: if (kind == TakeoutKind.WATCH && r.link == null) videoId(title) else null
        val time = if (kind == TakeoutKind.SUBSCRIPTION) null
            else r.time?.takeIf(String::isNotBlank)?.let { date(it, now) ?: return null }
        val query = if (kind == TakeoutKind.SEARCH) {
            val uri = youtubeUri(r.link)
            if (r.link != null && uri?.path != "/results") return null
            parameter(uri, "search_query") ?: title
        } else null
        val key = when (kind) {
            TakeoutKind.SUBSCRIPTION -> "sub:" + (channel ?: return null)
            TakeoutKind.LIKE -> "like:" + (video ?: return null)
            TakeoutKind.SAVED -> "saved:" + (video ?: return null)
            TakeoutKind.WATCH -> "watch:" + (video ?: return null) + ":" + ((time ?: return null) / 1000)
            TakeoutKind.SEARCH -> {
                val normalized = query?.trim()?.take(512)?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
                val hash = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
                "search:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(hash) +
                    ":" + ((time ?: return null) / 1000)
            }
        }
        val text = when (kind) {
            TakeoutKind.SEARCH -> query?.take(512)
            TakeoutKind.SUBSCRIPTION -> r.channelTitle?.take(512) ?: title
            else -> title?.takeUnless { videoId(it) != null }
        }
        val item = RecommendationModel.item(video, channel, text, null, null, 0, 0, r.channelTitle?.take(256))
        val subscriptionName = if (kind == TakeoutKind.SUBSCRIPTION) {
            (r.channelTitle ?: title)?.filterNot { it.isISOControl() }?.trim()?.take(160)?.takeIf { it.isNotBlank() }
        } else null
        return TakeoutEvent(key, kind, video, channel, time, ManualInterests.importTopicMask(item), subscriptionName)
    }

    private fun youtubeUri(value: String?): URI? = uri(value)?.takeIf { it.host.lowercase(Locale.ROOT) in youtubeHosts }

    private fun uri(value: String?): URI? {
        if (value == null || value.length > 4096) return null
        return runCatching { URI(value) }.getOrNull()?.takeIf {
            it.scheme.equals("https", true) && it.host != null && it.rawUserInfo == null && it.port in setOf(-1, 443)
        }
    }

    private fun parameter(uri: URI?, name: String): String? = uri?.rawQuery?.split('&')
        ?.firstOrNull { it.substringBefore('=') == name }
        ?.substringAfter('=', "")?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }

    private fun videoId(value: String?): String? {
        val url = uri(value) ?: return null
        val host = url.host.lowercase(Locale.ROOT)
        val id = when {
            host == "youtu.be" -> url.path.removePrefix("/")
            host !in youtubeHosts -> null
            url.path == "/watch" -> parameter(url, "v")
            url.path.startsWith("/shorts/") -> url.path.removePrefix("/shorts/")
            url.path.startsWith("/live/") -> url.path.removePrefix("/live/")
            else -> null
        }
        return id?.takeIf(NetworkPolicy::validId)
    }

    private val russian = Locale.forLanguageTag("ru")
    private val htmlDates = listOf(
        "MMM d, uuuu, h:mm:ss a z" to Locale.US,
        "MMM d, uuuu, HH:mm:ss z" to Locale.US,
        "d MMM uuuu 'г'., HH:mm:ss z" to russian,
        "d MMM uuuu, HH:mm:ss z" to russian,
        "d MMMM uuuu 'г'., HH:mm:ss z" to russian,
        "d MMMM uuuu, HH:mm:ss z" to russian,
        "dd.MM.uuuu, HH:mm:ss z" to russian,
    ).map { (pattern, locale) ->
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(locale)
            .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    }
    private val compactOffset = Regex("([+-]\\d{2})(\\d{2})$")
    private val localizedZone = Regex("(?i)(?:Гринвич|МСK|МСК)$")
    private val russianMonth = Regex("(?i)^(\\d{1,2} )(янв|фев|мар|апр|июн|июл|авг|сен|сент|окт|ноя|нояб|дек)\\.? (\\d{4})")
    private val fullMonth = mapOf("янв" to "января", "фев" to "февраля", "мар" to "марта", "апр" to "апреля",
        "июн" to "июня", "июл" to "июля", "авг" to "августа", "сен" to "сентября", "сент" to "сентября",
        "окт" to "октября", "ноя" to "ноября", "нояб" to "ноября", "дек" to "декабря")

    private fun date(value: String, now: Long): Long? {
        if (value.length > 100) return null
        val clean = value.trim().replace('\u202f', ' ').replace('\u00a0', ' ').replace('\u2212', '-')
            .replace(localizedZone) { if (it.value.equals("Гринвич", true)) "GMT" else "GMT+03:00" }
            .replace(russianMonth) { match ->
                match.groupValues[1] + fullMonth.getValue(match.groupValues[2].lowercase(russian)) + " " + match.groupValues[3]
            }
        val offset = clean.replace(compactOffset) { it.groupValues[1] + ":" + it.groupValues[2] }
        val instant = runCatching { Instant.parse(offset) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(offset).toInstant() }.getOrNull()
            ?: htmlDates.firstNotNullOfOrNull { pattern ->
                runCatching { ZonedDateTime.parse(offset, pattern).toInstant() }.getOrNull()
            }
        return instant?.let { runCatching { it.toEpochMilli() }.getOrNull() }
            ?.takeIf { it in minTimestamp..now + DAY_MS }
    }

    private fun json(reader: Reader, emit: (TakeoutRow) -> Unit) {
        val input = JsonReader(BoundedJsonReader(reader))
        if (input.peek() != JsonToken.BEGIN_ARRAY) invalid()
        input.beginArray()
        while (input.hasNext()) {
            if (input.peek() != JsonToken.BEGIN_OBJECT) {
                input.skipValue()
                emit(TakeoutRow(ignore = true))
                continue
            }
            val row = TakeoutRow()
            input.beginObject()
            while (input.hasNext()) {
                when (input.nextName()) {
                    "title" -> row.title = input.text()
                    "titleUrl" -> row.link = input.text()
                    "time" -> row.time = input.text()
                    "subtitles" -> {
                        if (input.peek() != JsonToken.BEGIN_ARRAY) { input.skipValue(); continue }
                        input.beginArray()
                        while (input.hasNext()) {
                            if (input.peek() != JsonToken.BEGIN_OBJECT) { input.skipValue(); continue }
                            input.beginObject()
                            while (input.hasNext()) when (input.nextName()) {
                                "name" -> input.text()?.let { if (row.channelTitle == null) row.channelTitle = it }
                                "url" -> input.text()?.let {
                                    if (row.channelUrl == null && youtubeUri(it)?.path?.startsWith("/channel/") == true)
                                        row.channelUrl = it
                                }
                                else -> input.skipValue()
                            }
                            input.endObject()
                        }
                        input.endArray()
                    }
                    "details" -> {
                        if (input.peek() != JsonToken.BEGIN_ARRAY) { input.skipValue(); continue }
                        input.beginArray()
                        while (input.hasNext()) {
                            if (input.peek() != JsonToken.BEGIN_OBJECT) { input.skipValue(); continue }
                            input.beginObject()
                            while (input.hasNext()) {
                                if (input.nextName() == "name") {
                                    if (input.text().orEmpty().trim().lowercase(Locale.ROOT) in
                                        advertisingLabels) row.ignore = true
                                } else input.skipValue()
                            }
                            input.endObject()
                        }
                        input.endArray()
                    }
                    else -> input.skipValue()
                }
            }
            input.endObject()
            emit(row)
        }
        input.endArray()
        if (input.peek() != JsonToken.END_DOCUMENT) invalid()
    }

    private fun JsonReader.text(): String? = if (peek() == JsonToken.STRING) nextString() else {
        skipValue()
        null
    }

    private fun html(reader: Reader, kind: TakeoutKind, emit: (TakeoutRow) -> Unit) {
        val buffer = CharArray(8192)
        var pending = ""
        var started = false
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            pending += String(buffer, 0, count)
            while (true) {
                val boundary = card.find(pending, if (started) 1 else 0) ?: break
                if (started) emit(htmlRow(pending.substring(0, boundary.range.first), kind))
                pending = pending.substring(boundary.range.first)
                started = true
            }
            if (!started) pending = pending.takeLast(1024)
            if (pending.length > 64 * 1024) throw TakeoutException(TakeoutIssue.LIMIT)
        }
        if (started) emit(htmlRow(pending, kind))
        else if (pending.isNotBlank() && !pending.contains("</html>", true)) invalid()
    }

    private fun htmlRow(fragment: String, kind: TakeoutKind): TakeoutRow {
        val document = Jsoup.parseBodyFragment(fragment)
        document.select("script,style,iframe,object,embed,svg,template,form").remove()
        val cell = document.selectFirst(".content-cell.mdl-typography--body-1") ?: document.selectFirst(".content-cell")
            ?: return TakeoutRow(ignore = true)
        if (document.select(".content-cell").any { cell ->
                advertisingLabels.any { cell.text().contains(it, true) }
            })
            return TakeoutRow(ignore = true)
        val links = cell.select("a[href]")
        val action = links.firstOrNull {
            if (kind == TakeoutKind.SEARCH) youtubeUri(it.attr("href"))?.path == "/results" else videoId(it.attr("href")) != null
        }
        val channel = links.firstOrNull {
            val path = youtubeUri(it.attr("href"))?.path.orEmpty()
            path.startsWith("/channel/") || path.startsWith("/@") || path.startsWith("/c/") || path.startsWith("/user/")
        }
        val firstLine = Jsoup.parseBodyFragment(cell.html().split(breaks, limit = 2).first()).text()
        val timestamp = cell.html().split(breaks).drop(1).firstNotNullOfOrNull { part ->
            Jsoup.parseBodyFragment(part).text().trim().takeIf {
                it.length in 10..100 && it.any(Char::isDigit) && it.contains(':')
            }
        }
        return TakeoutRow(
            title = action?.text() ?: firstLine,
            link = action?.attr("href"),
            time = timestamp,
            channelUrl = channel?.attr("href"),
            channelTitle = channel?.text(),
        )
    }

    private fun csv(reader: Reader, source: TakeoutSource, emit: (TakeoutRow) -> Unit, skip: () -> Unit) {
        val csv = TakeoutCsv(reader)
        val subscription = source.kind == TakeoutKind.SUBSCRIPTION
        val required = if (subscription) channelIdHeaders
            else setOf("video id", "идентификатор видео", "id видео")
        var header: List<String>? = null
        fun missingHeader(): Nothing = throw TakeoutException(
            if (source.probeSubscriptionHeader) TakeoutIssue.UNSUPPORTED else TakeoutIssue.INVALID)
        repeat(32) {
            if (header == null) {
                val row = csv.next() ?: missingHeader()
                val fields = row.map { filename(it).trimStart('\uFEFF') }
                val hasId = fields.any { it in required }
                val hasUrl = subscription && fields.any { it in channelUrlHeaders }
                val hasName = subscription && fields.any { it in channelNameHeaders }
                // For an unknown filename, demand two independent channel columns.
                val accepted = if (source.probeSubscriptionHeader) (hasId && (hasUrl || hasName)) ||
                    (hasUrl && hasName) else hasId || hasUrl
                if (accepted) header = fields
            }
        }
        val columns = header ?: missingHeader()
        val idIndex = columns.indexOfFirst { it in required }
        while (true) {
            val values = csv.next() ?: break
            if (values.all(String::isBlank)) continue
            if (values.size != columns.size) { skip(); continue }
            fun column(names: Set<String>) = values.getOrNull(columns.indexOfFirst { it in names })?.trim()
            fun field(vararg names: String) = column(names.toSet())
            val id = values.getOrNull(idIndex)?.trim()
            emit(TakeoutRow(
                title = field("video title", "название видео"),
                time = field("time added", "playlist video creation timestamp", "video creation timestamp",
                    "timestamp", "время добавления"),
                channelTitle = column(channelNameHeaders),
                channelUrl = column(channelUrlHeaders),
                channelId = if (subscription) id else column(channelIdHeaders),
                videoId = if (subscription) null else id,
            ))
        }
    }
}

private data class TakeoutRow(
    var title: String? = null,
    var link: String? = null,
    var time: String? = null,
    var channelId: String? = null,
    var channelTitle: String? = null,
    var channelUrl: String? = null,
    var videoId: String? = null,
    var ignore: Boolean = false,
)

private fun invalid(): Nothing = throw TakeoutException(TakeoutIssue.INVALID)

private class TakeoutCsv(reader: Reader) {
    private val input = PushbackReader(reader, 1)

    fun next(): List<String>? {
        val cells = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var quoteClosed = false
        var chars = 0
        fun finishField() {
            if (cells.size >= 64) throw TakeoutException(TakeoutIssue.LIMIT)
            cells += field.toString()
            field.setLength(0)
            quoteClosed = false
        }
        while (true) {
            val ch = input.read()
            if (ch < 0) {
                if (quoted) invalid()
                if (chars == 0) return null
                break
            }
            if (++chars > 32 * 1024) throw TakeoutException(TakeoutIssue.LIMIT)
            if (quoted) {
                if (ch != '"'.code) field.append(ch.toChar())
                else {
                    val next = input.read()
                    if (next == '"'.code) field.append('"')
                    else {
                        if (next >= 0) input.unread(next)
                        quoted = false
                        quoteClosed = true
                    }
                }
                continue
            }
            when (ch) {
                ','.code -> finishField()
                '\r'.code, '\n'.code -> {
                    if (ch == '\r'.code) {
                        val next = input.read()
                        if (next >= 0 && next != '\n'.code) input.unread(next)
                    }
                    break
                }
                '"'.code -> {
                    if (field.isNotEmpty() || quoteClosed) invalid()
                    quoted = true
                }
                else -> {
                    if (quoteClosed) invalid()
                    field.append(ch.toChar())
                }
            }
        }
        finishField()
        return cells
    }
}

/** Also bounds unknown strings and nested values skipped by Android's streaming reader. */
private class BoundedJsonReader(reader: Reader) : FilterReader(reader) {
    private var quoted = false
    private var escaped = false
    private var stringSize = 0
    private var depth = 0

    override fun read(buffer: CharArray, offset: Int, count: Int): Int =
        super.read(buffer, offset, count).also { read ->
            for (i in offset until offset + read) inspect(buffer[i])
        }

    override fun read(): Int = super.read().also { if (it >= 0) inspect(it.toChar()) }

    private fun inspect(ch: Char) {
        if (quoted) {
            if (++stringSize > 16 * 1024) throw TakeoutException(TakeoutIssue.LIMIT)
            if (escaped) escaped = false
            else if (ch == '\\') escaped = true
            else if (ch == '"') quoted = false
        } else when (ch) {
            '"' -> { quoted = true; stringSize = 0 }
            '[', '{' -> if (++depth > 48) throw TakeoutException(TakeoutIssue.LIMIT)
            ']', '}' -> depth--
        }
    }
}

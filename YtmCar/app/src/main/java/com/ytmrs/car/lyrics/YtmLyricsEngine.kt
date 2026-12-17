package com.ytmrs.car.lyrics

import android.content.Context
import android.util.Xml
import com.ytmrs.car.api.YtmInnerTubeClient
import com.ytmrs.car.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Multi-provider Karaoke & Synced Lyrics engine ported from ytm-rs/src/lyrics.rs:
 * 1. Better Lyrics caching proxy (`ytm-rs-lyrics.grapedjuice.workers.dev/v2/lyrics`) — Apple-style word/syllable TTML, QRC, LRC.
 * 2. Unison community lyrics (`unison.betterlyrics.org/lyrics`) — word/line TTML & LRC.
 * 3. LRCLib direct (`lrclib.net/api/search`) — synced LRC & word-stamped LRC.
 * 4. YouTube Music native Lyrics tab — plain text fallback.
 *
 * Caches every fetched track's lyrics to `filesDir/lyrics_cache/{videoId}.json` AND generates clean `.lrc`
 * for offline downloads and M4A embedding.
 */
class YtmLyricsEngine(context: Context, private val innerTube: YtmInnerTubeClient) {

    companion object {
        private const val LYRICS_PROXY_URL = "https://ytm-rs-lyrics.grapedjuice.workers.dev/v2/lyrics"
        private const val UNISON_URL = "https://unison.betterlyrics.org/lyrics"
        private const val LRCLIB_SEARCH_URL = "https://lrclib.net/api/search"
        private const val USER_AGENT = "ytm-rs/0.4.2 (+https://github.com/grapedjuice/ytm-rs)"
        private const val INSTRUMENTAL_GAP_MS = 5000
    }

    private val cacheDir = File(context.filesDir, "lyrics_cache").apply { mkdirs() }

    fun getCached(videoId: String, offlineJsonPath: String? = null): YtmLyrics? {
        if (!offlineJsonPath.isNullOrBlank()) {
            val f = File(offlineJsonPath)
            if (f.isFile) {
                runCatching { return YtmLyrics.fromJson(JSONObject(f.readText())) }
            }
        }
        val cached = File(cacheDir, "${safeId(videoId)}.json")
        if (cached.isFile) {
            runCatching { return YtmLyrics.fromJson(JSONObject(cached.readText())) }
        }
        return null
    }

    fun fetchLyrics(
        track: YtmTrack,
        lyricsBrowseId: String? = null,
        offlineJsonPath: String? = null
    ): YtmLyrics? {
        getCached(track.id, offlineJsonPath)?.let { return it }

        val durMs = (track.durationSec.takeIf { it > 0 } ?: 210) * 1000
        val candidates = mutableListOf<YtmLyrics>()

        // 1. Better Lyrics SSE Proxy (Word-synced TTML / QRC / LRC)
        runCatching {
            fetchFromBetterLyricsProxy(track, durMs)?.let { candidates.addAll(it) }
        }

        // 2. Unison Community Lyrics if no word-synced yet
        if (candidates.none { it.syncKind == LyricSyncKind.WORD }) {
            runCatching {
                fetchFromUnison(track, durMs)?.let { candidates.add(it) }
            }
        }

        // 3. LRCLib Direct (handles "Artist - Title", "(Official Video)", etc.)
        if (candidates.none { it.syncKind == LyricSyncKind.WORD || it.syncKind == LyricSyncKind.LINE }) {
            runCatching {
                fetchFromLrclib(track, durMs)?.let { candidates.add(it) }
            }
        }

        // 4. YouTube Music native Lyrics tab fallback
        if (candidates.isEmpty()) {
            runCatching {
                val bId = lyricsBrowseId ?: innerTube.fetchWatchNext(track.id).lyricsBrowseId
                if (!bId.isNullOrBlank()) {
                    val plain = innerTube.fetchYoutubePlainLyrics(bId)
                    if (!plain.isNullOrBlank()) {
                        val lines = plain.lines().map { YtmLyricLine(0, 0, it.trim()) }
                        candidates.add(
                            YtmLyrics(
                                providerName = "YouTube Music",
                                syncKind = LyricSyncKind.PLAIN,
                                lines = lines,
                                lrcText = plain
                            )
                        )
                    }
                }
            }
        }

        // Pick richest sync: WORD > LINE > PLAIN
        val best = candidates.minByOrNull {
            when (it.syncKind) {
                LyricSyncKind.WORD -> 0
                LyricSyncKind.LINE -> 1
                LyricSyncKind.PLAIN -> 2
            }
        } ?: return null

        // Cache to disk so future plays & offline mode work immediately
        runCatching {
            File(cacheDir, "${safeId(track.id)}.json").writeText(best.toJson().toString())
        }
        return best
    }

    // ------------------------------------------------------------------ 1. Better Lyrics SSE Proxy

    private fun fetchFromBetterLyricsProxy(track: YtmTrack, defaultDurMs: Int): List<YtmLyrics>? {
        val params = mutableListOf(
            "videoId" to track.id,
            "song" to cleanSongTitle(track.title),
            "artist" to track.artist.substringBefore(",").trim(),
            "alwaysFetchMetadata" to "false"
        )
        if (track.durationSec > 0) params.add("duration" to track.durationSec.toString())
        if (!track.album.isNullOrBlank()) params.add("album" to track.album)

        val formBody = params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

        val conn = (URL(LYRICS_PROXY_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 14000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode != 200) return null
        val sse = readBody(conn)
        return parseBetterLyricsSse(sse, track, defaultDurMs)
    }

    private fun parseBetterLyricsSse(body: String, track: YtmTrack, defaultDurMs: Int): List<YtmLyrics> {
        val out = mutableListOf<YtmLyrics>()
        var durMs = defaultDurMs
        val blocks = body.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            var event = ""
            val dataSb = StringBuilder()
            for (line in block.lines()) {
                when {
                    line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> dataSb.append(line.removePrefix("data:").trim())
                }
            }
            val data = dataSb.toString()
            if (data.isEmpty() || data == "[DONE]") continue
            val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
            if (event == "metadata") {
                val d = obj.optDouble("duration", 0.0)
                if (d > 0.0) durMs = (d * 1000.0).toInt()
                continue
            }
            val provider = obj.optString("provider")
            val results = obj.optJSONObject("results") ?: continue
            when (provider) {
                "golyrics", "binimum" -> {
                    val raw = results.optString("lyrics")
                    if (raw.isNotBlank()) {
                        val ttml = runCatching { JSONObject(raw).optString("ttml").takeIf { it.isNotBlank() } }.getOrNull() ?: raw
                        val parsed = parseTtml(ttml, durMs)
                        if (parsed.isNotEmpty()) {
                            val hasWords = parsed.any { it.words.size > 1 }
                            val sync = if (hasWords) LyricSyncKind.WORD else LyricSyncKind.LINE
                            val name = if (provider == "golyrics") "Better Lyrics" else "BiniLyrics"
                            out.add(YtmLyrics(name, sync, parsed, buildLrcFromLines(track, parsed)))
                        }
                    }
                }
                "lrclib" -> {
                    val synced = results.optString("synced")
                    val plain = results.optString("plain")
                    if (synced.isNotBlank()) {
                        val parsed = parseLrc(synced, durMs)
                        if (parsed.isNotEmpty()) {
                            val sync = if (parsed.any { it.words.size > 1 }) LyricSyncKind.WORD else LyricSyncKind.LINE
                            out.add(YtmLyrics("LRCLib", sync, parsed, synced))
                        }
                    } else if (plain.isNotBlank()) {
                        val lines = plain.lines().map { YtmLyricLine(0, 0, it.trim()) }
                        out.add(YtmLyrics("LRCLib", LyricSyncKind.PLAIN, lines, plain))
                    }
                }
                "kugou" -> {
                    val inner = runCatching { JSONObject(results.optString("lyrics")).optString("lyrics") }.getOrNull()
                    if (!inner.isNullOrBlank()) {
                        val parsed = parseLrc(inner, durMs)
                        if (parsed.isNotEmpty()) {
                            out.add(YtmLyrics("KuGou", LyricSyncKind.LINE, parsed, inner))
                        }
                    }
                }
            }
        }
        return out
    }

    // ------------------------------------------------------------------ 2. Unison Community Lyrics

    private fun fetchFromUnison(track: YtmTrack, durMs: Int): YtmLyrics? {
        val qs = buildString {
            append("v=").append(URLEncoder.encode(track.id, "UTF-8"))
            append("&t=").append(URLEncoder.encode(cleanSongTitle(track.title), "UTF-8"))
            append("&a=").append(URLEncoder.encode(track.artist.substringBefore(",").trim(), "UTF-8"))
            if (track.durationSec > 0) append("&d=").append(track.durationSec)
        }
        val conn = (URL("$UNISON_URL?$qs").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        if (conn.responseCode != 200) return null
        val obj = JSONObject(readBody(conn))
        val data = obj.optJSONObject("data") ?: obj
        val format = data.optString("format")
        val text = data.optString("lyrics")
        if (text.isBlank()) return null
        return when (format) {
            "ttml" -> {
                val lines = parseTtml(text, durMs)
                if (lines.isEmpty()) null else {
                    val sync = if (lines.any { it.words.size > 1 }) LyricSyncKind.WORD else LyricSyncKind.LINE
                    YtmLyrics("Unison", sync, lines, buildLrcFromLines(track, lines))
                }
            }
            "lrc" -> {
                val lines = parseLrc(text, durMs)
                if (lines.isEmpty()) null else {
                    val sync = if (lines.any { it.words.size > 1 }) LyricSyncKind.WORD else LyricSyncKind.LINE
                    YtmLyrics("Unison", sync, lines, text)
                }
            }
            else -> null
        }
    }

    // ------------------------------------------------------------------ 3. LRCLib Direct Search

    private fun fetchFromLrclib(track: YtmTrack, durMs: Int): YtmLyrics? {
        val cleanTitle = cleanSongTitle(track.title)
        val mainArtist = track.artist.substringBefore(",").substringBefore("&").trim()
        val qs = "track_name=${URLEncoder.encode(cleanTitle, "UTF-8")}&artist_name=${URLEncoder.encode(mainArtist, "UTF-8")}"
        val conn = (URL("$LRCLIB_SEARCH_URL?$qs").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 7000
            readTimeout = 9000
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        if (conn.responseCode != 200) return null
        val arr = JSONArray(readBody(conn))
        if (arr.length() == 0) return null

        var bestHit: JSONObject? = null
        var bestScore = Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val h = arr.optJSONObject(i) ?: continue
            if (h.optBoolean("instrumental", false)) continue
            val synced = h.optString("syncedLyrics")
            val plain = h.optString("plainLyrics")
            if (synced.isBlank() && plain.isBlank()) continue
            val hitDurMs = (h.optDouble("duration", 0.0) * 1000.0).toInt()
            val delta = if (track.durationSec > 0 && hitDurMs > 0) kotlin.math.abs(hitDurMs - durMs) else 3000
            val penalty = (if (synced.isBlank()) 100_000 else 0) + delta
            if (penalty < bestScore) {
                bestScore = penalty
                bestHit = h
            }
        }
        val chosen = bestHit ?: return null
        val synced = chosen.optString("syncedLyrics")
        if (synced.isNotBlank() && synced != "null") {
            val parsed = parseLrc(synced, durMs)
            if (parsed.isNotEmpty()) {
                val kind = if (parsed.any { it.words.size > 1 }) LyricSyncKind.WORD else LyricSyncKind.LINE
                return YtmLyrics("LRCLib", kind, parsed, synced)
            }
        }
        val plain = chosen.optString("plainLyrics")
        if (plain.isNotBlank() && plain != "null") {
            val lines = plain.lines().map { YtmLyricLine(0, 0, it.trim()) }
            return YtmLyrics("LRCLib", LyricSyncKind.PLAIN, lines, plain)
        }
        return null
    }

    // ------------------------------------------------------------------ TTML & LRC Parsers

    fun parseTtml(ttmlXml: String, songDurMs: Int): List<YtmLyricLine> {
        val rawLines = mutableListOf<YtmLyricLine>()
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(ttmlXml))

            var inP = false
            var pBegin = 0
            var pEnd = -1
            var pAgent: String? = null
            val pWords = mutableListOf<YtmLyricWord>()
            val pText = StringBuilder()

            var inSpan = false
            var spanBegin = -1
            var spanEnd = -1
            var spanIsBg = false
            var skipSpanMeta = false
            val spanText = StringBuilder()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.lowercase(Locale.ROOT).substringAfterLast(':')
                        if (tag == "p") {
                            inP = true
                            pBegin = parseTtmlTime(attrValue(parser, "begin")) ?: 0
                            pEnd = parseTtmlTime(attrValue(parser, "end")) ?: -1
                            pAgent = attrValue(parser, "ttm:agent") ?: attrValue(parser, "agent")
                            pWords.clear()
                            pText.setLength(0)
                        } else if (inP && tag == "span") {
                            val role = attrValue(parser, "ttm:role") ?: attrValue(parser, "role") ?: ""
                            if (role.contains("x-translation") || role.contains("x-roman")) {
                                skipSpanMeta = true
                            } else {
                                inSpan = true
                                if (role.contains("x-bg")) spanIsBg = true
                                spanBegin = parseTtmlTime(attrValue(parser, "begin")) ?: -1
                                spanEnd = parseTtmlTime(attrValue(parser, "end")) ?: -1
                                spanText.setLength(0)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        if (inP && !skipSpanMeta) {
                            val t = parser.text ?: ""
                            if (inSpan) {
                                spanText.append(t)
                            } else {
                                pText.append(t)
                                if (pWords.isNotEmpty() && t.isNotEmpty() && t.all { it.isWhitespace() }) {
                                    val last = pWords.removeAt(pWords.lastIndex)
                                    pWords.add(last.copy(text = last.text + " "))
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.lowercase(Locale.ROOT).substringAfterLast(':')
                        if (tag == "span") {
                            if (skipSpanMeta) {
                                skipSpanMeta = false
                            } else if (inSpan) {
                                val wordStr = spanText.toString()
                                if (wordStr.isNotEmpty()) {
                                    pText.append(wordStr)
                                    if (spanBegin >= 0) {
                                        val dur = if (spanEnd > spanBegin) spanEnd - spanBegin else 250
                                        pWords.add(YtmLyricWord(wordStr, spanBegin, dur))
                                    }
                                }
                                inSpan = false
                            }
                        } else if (tag == "p" && inP) {
                            val fullText = pText.toString().replace(Regex("\\s+"), " ").trim()
                            if (fullText.isNotEmpty()) {
                                val start = if (pWords.isNotEmpty()) minOf(pBegin, pWords.first().startMs) else pBegin
                                val end = when {
                                    pEnd > start -> pEnd
                                    pWords.isNotEmpty() -> pWords.last().let { it.startMs + it.durMs }
                                    else -> -1
                                }
                                rawLines.add(
                                    YtmLyricLine(
                                        startMs = start,
                                        durMs = if (end > start) end - start else -1,
                                        text = fullText,
                                        words = pWords.toList(),
                                        isBgVocal = spanIsBg,
                                        agent = pAgent
                                    )
                                )
                            }
                            inP = false
                            spanIsBg = false
                        }
                    }
                }
                event = parser.next()
            }
        }
        return finalizeTimedLines(rawLines, songDurMs)
    }

    fun parseLrc(lrcText: String, songDurMs: Int): List<YtmLyricLine> {
        val lineTagRegex = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        val wordTagRegex = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>([^<]*)")
        val raw = mutableListOf<YtmLyricLine>()

        for (rawLine in lrcText.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val matches = lineTagRegex.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val body = trimmed.substring(matches.last().range.last + 1).trim()

            // Check Enhanced LRC word timestamps: <00:12.34>word
            val wordMatches = wordTagRegex.findAll(body).toList()
            val words = mutableListOf<YtmLyricWord>()
            val plainText: String
            if (wordMatches.isNotEmpty()) {
                val sb = StringBuilder()
                val stamps = wordMatches.map { m ->
                    val ms = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    val txt = m.groupValues[4]
                    sb.append(txt)
                    ms to txt
                }
                for (i in stamps.indices) {
                    val (sMs, txt) = stamps[i]
                    val nextMs = stamps.getOrNull(i + 1)?.first ?: (sMs + 350)
                    if (txt.isNotEmpty()) {
                        words.add(YtmLyricWord(txt, sMs, (nextMs - sMs).coerceAtLeast(80)))
                    }
                }
                plainText = sb.toString().replace(Regex("\\s+"), " ").trim()
            } else {
                plainText = body
            }

            if (plainText.isEmpty()) continue

            for (m in matches) {
                val startMs = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                raw.add(
                    YtmLyricLine(
                        startMs = startMs,
                        durMs = -1,
                        text = plainText,
                        words = words
                    )
                )
            }
        }
        raw.sortBy { it.startMs }
        return finalizeTimedLines(raw, songDurMs)
    }

    private fun finalizeTimedLines(input: List<YtmLyricLine>, songDurMs: Int): List<YtmLyricLine> {
        if (input.isEmpty()) return emptyList()
        val fixed = input.mapIndexed { idx, line ->
            val nextStart = input.getOrNull(idx + 1)?.startMs ?: songDurMs.coerceAtLeast(line.startMs + 3000)
            val dur = if (line.durMs > 0) line.durMs else (nextStart - line.startMs).coerceAtLeast(500)
            line.copy(durMs = dur)
        }
        // Insert instrumental break indicators (•••) on gaps > 5 seconds, just like ytm-rs insert_instrumentals
        val out = ArrayList<YtmLyricLine>(fixed.size + 4)
        if (fixed.first().startMs > INSTRUMENTAL_GAP_MS) {
            out.add(YtmLyricLine(startMs = 0, durMs = fixed.first().startMs, text = "•••", instrumental = true))
        }
        for (i in fixed.indices) {
            val cur = fixed[i]
            out.add(cur)
            if (i + 1 < fixed.size) {
                val gap = fixed[i + 1].startMs - cur.endMs
                if (gap > INSTRUMENTAL_GAP_MS) {
                    out.add(YtmLyricLine(startMs = cur.endMs, durMs = gap, text = "•••", instrumental = true))
                }
            }
        }
        return out
    }

    fun buildLrcFromLines(track: YtmTrack, lines: List<YtmLyricLine>): String {
        val sb = StringBuilder()
        sb.append("[ti:").append(track.title.replace("]", "")).append("]\n")
        sb.append("[ar:").append(track.artist.replace("]", "")).append("]\n")
        if (!track.album.isNullOrBlank()) {
            sb.append("[al:").append(track.album.replace("]", "")).append("]\n")
        }
        for (line in lines) {
            if (line.instrumental) continue
            sb.append(formatLrcTimestamp(line.startMs)).append(line.text).append('\n')
        }
        return sb.toString()
    }

    private fun formatLrcTimestamp(ms: Int): String {
        val clamped = ms.coerceAtLeast(0)
        val mins = clamped / 60000
        val secs = (clamped % 60000) / 1000
        val hundredths = (clamped % 1000) / 10
        return String.format(Locale.US, "[%02d:%02d.%02d]", mins, secs, hundredths)
    }

    private fun parseTtmlTime(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim()
        if (s.endsWith("ms")) return s.removeSuffix("ms").toDoubleOrNull()?.toInt()
        if (s.endsWith("s")) return (s.removeSuffix("s").toDoubleOrNull()?.times(1000.0))?.toInt()
        val parts = s.split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                val sec = parts[2].toDoubleOrNull() ?: return null
                ((h * 3600 + m * 60) * 1000 + (sec * 1000.0).toInt())
            }
            2 -> {
                val m = parts[0].toIntOrNull() ?: return null
                val sec = parts[1].toDoubleOrNull() ?: return null
                (m * 60 * 1000 + (sec * 1000.0).toInt())
            }
            else -> (s.toDoubleOrNull()?.times(1000.0))?.toInt()
        }
    }

    private fun toMs(minStr: String, secStr: String, fracStr: String): Int {
        val m = minStr.toIntOrNull() ?: 0
        val s = secStr.toIntOrNull() ?: 0
        val fracMs = when (fracStr.length) {
            0 -> 0
            1 -> (fracStr.toIntOrNull() ?: 0) * 100
            2 -> (fracStr.toIntOrNull() ?: 0) * 10
            else -> fracStr.take(3).toIntOrNull() ?: 0
        }
        return m * 60_000 + s * 1_000 + fracMs
    }

    private fun attrValue(parser: XmlPullParser, name: String): String? {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i).equals(name, ignoreCase = true)) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }

    private fun cleanSongTitle(title: String): String =
        title
            .replace(Regex("\\((?:Official|Lyric|Music|Audio|HD|4K)[^)]*\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\[(?:Official|Lyric|Music|Audio|HD|4K)[^]]*]", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { title }

    private fun safeId(id: String): String =
        id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "unknown" }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = runCatching { conn.inputStream }.getOrElse { conn.errorStream } ?: return ""
        val decoded = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
            GZIPInputStream(stream)
        } else {
            stream
        }
        return BufferedReader(InputStreamReader(decoded, Charsets.UTF_8)).use { it.readText() }
    }
}

package com.ytmrs.car.api

import android.content.Context
import android.util.Base64
import com.ytmrs.car.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/**
 * Anonymous YouTube Music InnerTube engine ported 1:1 from ytm-rs (ytmapi.rs, ytm.rs, innertube.rs).
 * Requires ZERO Google account login:
 * - Browsing/Search/Albums/Playlists/Lyrics tab use anonymous WEB_REMIX (Cookie: SOCS=CAISAiAD).
 * - Album studio-audio resolution uses anonymous ANDROID_VR.
 * - Audio streaming & downloads use anonymous VISIONOS (itag 140 AAC / itag 251 Opus) + IOS_PRODUCER fallback.
 */
class YtmInnerTubeClient(context: Context) {

    companion object {
        private const val ORIGIN = "https://music.youtube.com"
        private const val FALLBACK_WEB_VERSION = "1.20261006.10.00"
        private const val CONSENT_COOKIE = "SOCS=CAISAiAD"
        const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
        const val VISIONOS_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        const val IOS_PRODUCER_UA =
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        // Search filter params from ytm-rs/src/ytm.rs
        const val FILTER_SONGS = "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"
        const val FILTER_ALBUMS = "EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"
        const val FILTER_ARTISTS = "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D"
        const val FILTER_PLAYLISTS = "EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D"
        const val FILTER_COMMUNITY = "EgeKAQQoAEABahIQAxAEEAkQDhAKEAUQERAQEBU%3D"
    }

    private val cacheFile = File(context.filesDir, "ytmapi_visitor.json")
    @Volatile private var webVersion: String = FALLBACK_WEB_VERSION
    @Volatile private var visitorData: String = ""
    @Volatile private var fetchedAtSec: Long = 0L

    init {
        loadCachedVisitor()
    }

    private fun loadCachedVisitor() {
        runCatching {
            if (cacheFile.isFile) {
                val obj = JSONObject(cacheFile.readText())
                webVersion = obj.optString("version", FALLBACK_WEB_VERSION).ifBlank { FALLBACK_WEB_VERSION }
                visitorData = obj.optString("visitorData", "")
                fetchedAtSec = obj.optLong("at", 0L)
            }
        }
    }

    @Synchronized
    private fun ensureVisitorData() {
        val nowSec = System.currentTimeMillis() / 1000L
        if (visitorData.isNotBlank() && nowSec - fetchedAtSec < 86400L) return
        runCatching {
            val conn = (URL(ORIGIN).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("User-Agent", WEB_UA)
                setRequestProperty("Cookie", CONSENT_COOKIE)
                setRequestProperty("Accept-Encoding", "gzip")
            }
            val html = readBody(conn)
            between(html, "\"INNERTUBE_CLIENT_VERSION\":\"", "\"")?.takeIf { it.isNotBlank() }?.let {
                webVersion = it
            }
            between(html, "\"VISITOR_DATA\":\"", "\"")?.takeIf { it.isNotBlank() }?.let {
                visitorData = it
            }
            fetchedAtSec = nowSec
            cacheFile.writeText(JSONObject().apply {
                put("version", webVersion)
                put("visitorData", visitorData)
                put("at", fetchedAtSec)
            }.toString())
        }
    }

    // ------------------------------------------------------------------ InnerTube WEB_REMIX calls

    fun callWebRemix(endpoint: String, body: JSONObject, hl: String = "es", gl: String = "CO"): JSONObject {
        ensureVisitorData()
        val tz = TimeZone.getDefault()
        val payload = JSONObject(body.toString())
        payload.put("context", JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", webVersion)
                put("platform", "DESKTOP")
                put("originalUrl", ORIGIN)
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
                put("hl", hl)
                put("gl", gl)
                put("timeZone", tz.id)
                put("utcOffsetMinutes", tz.getOffset(System.currentTimeMillis()) / 60000)
            })
            put("request", JSONObject().put("useSsl", true))
            put("user", JSONObject().put("lockedSafetyMode", false))
        })

        val url = URL("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10000
            readTimeout = 15000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", WEB_UA)
            setRequestProperty("Origin", ORIGIN)
            setRequestProperty("X-Origin", ORIGIN)
            setRequestProperty("Referer", ORIGIN)
            setRequestProperty("X-YouTube-Client-Name", "67")
            setRequestProperty("X-YouTube-Client-Version", webVersion)
            setRequestProperty("Cookie", CONSENT_COOKIE)
            if (visitorData.isNotBlank()) {
                setRequestProperty("X-Goog-Visitor-Id", visitorData)
            }
        }
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        conn.outputStream.use { it.write(bytes) }
        val respText = readBody(conn)
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("HTTP ${conn.responseCode} en $endpoint")
        }
        val json = JSONObject(respText)
        // Capture visitorData if returned in responseContext
        json.optJSONObject("responseContext")?.optString("visitorData")?.takeIf { it.isNotBlank() }?.let {
            if (visitorData.isBlank()) visitorData = it
        }
        return json
    }

    // ------------------------------------------------------------------ Home, Explore, Moods

    fun fetchHome(params: String? = null): YtmHomeFeed {
        val body = JSONObject().put("browseId", "FEmusic_home")
        if (!params.isNullOrBlank()) body.put("params", params)
        val root = callWebRemix("browse", body)
        val sec = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer") ?: return YtmHomeFeed(emptyList(), emptyList())

        val chips = mutableListOf<YtmChip>()
        val chipArr = sec.optJSONObject("header")?.optJSONObject("chipCloudRenderer")?.optJSONArray("chips")
        if (chipArr != null) {
            for (i in 0 until chipArr.length()) {
                val c = chipArr.optJSONObject(i)?.optJSONObject("chipCloudChipRenderer") ?: continue
                val title = runsText(c.optJSONObject("text")) ?: continue
                if (title.equals("Podcasts", ignoreCase = true)) continue
                val selected = c.optBoolean("isSelected", false)
                val ep = if (selected) c.optJSONObject("onDeselectedCommand") else c.optJSONObject("navigationEndpoint")
                val chipParams = ep?.optJSONObject("browseEndpoint")?.optString("params")?.takeIf { it.isNotBlank() }
                chips.add(YtmChip(title = title, params = chipParams, selected = selected))
            }
        }

        val shelves = parseShelves(sec.optJSONArray("contents"))
        return YtmHomeFeed(chips = chips, shelves = shelves)
    }

    fun fetchExplore(): List<YtmShelf> {
        val shelves = mutableListOf<YtmShelf>()
        runCatching {
            val root = callWebRemix("browse", JSONObject().put("browseId", "FEmusic_explore"))
            val sec = root.optJSONObject("contents")
                ?.optJSONObject("singleColumnBrowseResultsRenderer")
                ?.optJSONArray("tabs")?.optJSONObject(0)
                ?.optJSONObject("tabRenderer")?.optJSONObject("content")
                ?.optJSONObject("sectionListRenderer")
            shelves.addAll(parseShelves(sec?.optJSONArray("contents")))
        }
        if (shelves.isEmpty()) {
            runCatching {
                val charts = callWebRemix("browse", JSONObject().put("browseId", "FEmusic_charts"))
                val sec = charts.optJSONObject("contents")
                    ?.optJSONObject("singleColumnBrowseResultsRenderer")
                    ?.optJSONArray("tabs")?.optJSONObject(0)
                    ?.optJSONObject("tabRenderer")?.optJSONObject("content")
                    ?.optJSONObject("sectionListRenderer")
                shelves.addAll(parseShelves(sec?.optJSONArray("contents")))
            }
        }
        return shelves
    }

    fun fetchMoodGroups(): List<YtmMoodGroup> {
        val root = callWebRemix("browse", JSONObject().put("browseId", "FEmusic_moods_and_genres"))
        val sec = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer") ?: return emptyList()
        val groups = mutableListOf<YtmMoodGroup>()
        val contents = sec.optJSONArray("contents") ?: return emptyList()
        for (i in 0 until contents.length()) {
            val grid = contents.optJSONObject(i)?.optJSONObject("gridRenderer") ?: continue
            val title = runsText(grid.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")?.optJSONObject("title")) ?: continue
            val items = grid.optJSONArray("items") ?: continue
            val moods = mutableListOf<YtmMood>()
            for (j in 0 until items.length()) {
                val b = items.optJSONObject(j)?.optJSONObject("musicNavigationButtonRenderer") ?: continue
                val mTitle = runsText(b.optJSONObject("buttonText")) ?: continue
                val mParams = b.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint")?.optString("params") ?: continue
                if (mParams.isBlank()) continue
                val color = b.optJSONObject("solid")?.optLong("leftStripeColor", 0xFFFF3048L)?.toInt() ?: 0xFFFF3048.toInt()
                moods.add(YtmMood(mTitle, mParams, color))
            }
            if (moods.isNotEmpty()) groups.add(YtmMoodGroup(title, moods))
        }
        return groups
    }

    fun fetchMoodCategory(params: String): List<YtmShelf> {
        val root = callWebRemix("browse", JSONObject()
            .put("browseId", "FEmusic_moods_and_genres_category")
            .put("params", params))
        val sec = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
        return parseShelves(sec?.optJSONArray("contents"))
    }

    // ------------------------------------------------------------------ Search & Link parsing

    data class SearchResults(
        val tracks: List<YtmTrack>,
        val cards: List<YtmCard>
    )

    /**
     * Parses pasted YouTube / YouTube Music URLs or bare IDs (VL..., PL..., OLAK..., MPREb_...).
     */
    fun extractDirectTarget(input: String): Pair<CardKind, String>? {
        val trimmed = input.trim()
        if (trimmed.startsWith("MPREb_")) return CardKind.ALBUM to trimmed
        if (trimmed.startsWith("OLAK5uy_") || trimmed.startsWith("PL") || trimmed.startsWith("RDCLAK5uy_")) {
            return CardKind.PLAYLIST to trimmed
        }
        if (trimmed.startsWith("VL") && trimmed.length > 6 && !trimmed.contains(" ")) {
            return CardKind.PLAYLIST to trimmed.removePrefix("VL")
        }
        if (trimmed.contains("youtube.com") || trimmed.contains("youtu.be")) {
            runCatching {
                val uri = android.net.Uri.parse(trimmed)
                val list = uri.getQueryParameter("list")
                if (!list.isNullOrBlank()) {
                    return CardKind.PLAYLIST to list.removePrefix("VL")
                }
                val path = uri.path ?: ""
                if (path.startsWith("/browse/MPREb_")) {
                    return CardKind.ALBUM to path.removePrefix("/browse/")
                }
                if (path.startsWith("/playlist") && !list.isNullOrBlank()) {
                    return CardKind.PLAYLIST to list
                }
            }
        }
        return null
    }

    fun searchSongs(query: String): List<YtmTrack> {
        val root = callWebRemix("search", JSONObject().put("query", query).put("params", FILTER_SONGS))
        return extractSearchRows(root).mapNotNull {
            parseListItem(it.optJSONObject("musicResponsiveListItemRenderer"))
        }
    }

    fun searchCards(query: String, filterParams: String): List<YtmCard> {
        val root = callWebRemix("search", JSONObject().put("query", query).put("params", filterParams))
        return extractSearchRows(root).mapNotNull {
            parseListCard(it.optJSONObject("musicResponsiveListItemRenderer"))
        }
    }

    private fun extractSearchRows(root: JSONObject): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: return out
        for (i in 0 until sections.length()) {
            val shelf = sections.optJSONObject(i)?.optJSONObject("musicShelfRenderer") ?: continue
            val items = shelf.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                items.optJSONObject(j)?.let { out.add(it) }
            }
        }
        return out
    }

    // ------------------------------------------------------------------ Albums, Playlists, Artists

    fun fetchAlbum(browseId: String): YtmCollection {
        val root = callWebRemix("browse", JSONObject().put("browseId", browseId))
        val two = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
        val header = extractResponsiveHeader(two)
        val title = runsText(header?.optJSONObject("title")) ?: "Álbum"
        val artistRuns = header?.optJSONObject("straplineTextOne")
        val artistName = runsText(artistRuns)?.trim() ?: "Artista"
        val subtitleRaw = runsText(header?.optJSONObject("subtitle")) ?: "Álbum"
        val subtitle = "$artistName • $subtitleRaw"
        val thumb = bestThumb(header?.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer"))
        val desc = runsText(header?.optJSONObject("description")
            ?.optJSONObject("musicDescriptionShelfRenderer")?.optJSONObject("description"))

        val tracks = mutableListOf<YtmTrack>()
        val secContents = two?.optJSONObject("secondaryContents")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
        if (secContents != null) {
            for (i in 0 until secContents.length()) {
                val shelfItems = secContents.optJSONObject(i)?.optJSONObject("musicShelfRenderer")?.optJSONArray("contents") ?: continue
                for (j in 0 until shelfItems.length()) {
                    val item = parseListItem(shelfItems.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer")) ?: continue
                    tracks.add(
                        item.copy(
                            artist = item.artist.ifBlank { artistName },
                            album = item.album ?: title,
                            albumId = item.albumId ?: browseId,
                            thumbUrl = item.thumbUrl.ifBlank { thumb }
                        )
                    )
                }
            }
        }

        // Swap music-video IDs for studio song IDs via ANDROID_VR (ported from ytm-rs songs_for_videos)
        val olakId = findAlbumOlakId(header)
        if (olakId != null && tracks.any { it.isVideo }) {
            runCatching {
                val vrSongs = fetchAndroidVrAlbumSongs(olakId)
                if (vrSongs.size == tracks.size) {
                    for (idx in tracks.indices) {
                        val cur = tracks[idx]
                        val vr = vrSongs[idx]
                        if (cur.isVideo && vr.first.isNotBlank()) {
                            tracks[idx] = cur.copy(
                                id = vr.first,
                                durationSec = if (vr.second > 0) vr.second else cur.durationSec,
                                isVideo = false
                            )
                        }
                    }
                }
            }
        }

        return YtmCollection(
            id = browseId,
            title = title,
            subtitle = subtitle,
            description = desc,
            thumbUrl = thumb,
            isAlbum = true,
            tracks = tracks
        )
    }

    fun fetchPlaylist(playlistIdRaw: String): YtmCollection {
        val cleanId = playlistIdRaw.removePrefix("VL")
        val browseId = if (cleanId.startsWith("MPSP")) cleanId else "VL$cleanId"
        val root = callWebRemix("browse", JSONObject().put("browseId", browseId))
        val two = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
        val header = extractResponsiveHeader(two)
        val title = runsText(header?.optJSONObject("title")) ?: "Playlist"
        val owner = header?.optJSONObject("facepile")?.optJSONObject("avatarStackViewModel")
            ?.optJSONObject("text")?.optString("content")?.takeIf { it.isNotBlank() }
            ?: runsText(header?.optJSONObject("straplineTextOne"))
            ?: "YouTube Music"
        val countText = runsText(header?.optJSONObject("secondSubtitle")) ?: ""
        val subtitle = listOfNotNull(owner.takeIf { it.isNotBlank() }, countText.takeIf { it.isNotBlank() }).joinToString(" • ")
        val thumbContainer = header?.optJSONObject("thumbnail")
        val thumbRenderer = thumbContainer?.optJSONObject("musicThumbnailRenderer")
            ?: thumbContainer?.optJSONObject("croppedSquareThumbnailRenderer")
        val thumb = bestThumb(thumbRenderer)
        val desc = runsText(header?.optJSONObject("description")
            ?.optJSONObject("musicDescriptionShelfRenderer")?.optJSONObject("description"))

        val firstSec = two?.optJSONObject("secondaryContents")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
        val shelf = firstSec?.optJSONObject("musicPlaylistShelfRenderer")
            ?: firstSec?.optJSONObject("musicShelfRenderer")

        val tracks = mutableListOf<YtmTrack>()
        var continuationToken: String? = extractContinuation(shelf)
        val items = shelf?.optJSONArray("contents")
        if (items != null) {
            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val r = obj.optJSONObject("musicResponsiveListItemRenderer")
                if (r != null) {
                    if (r.optString("musicItemRendererDisplayPolicy") == "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT") continue
                    parseListItem(r)?.let { t ->
                        tracks.add(if (t.thumbUrl.isBlank()) t.copy(thumbUrl = thumb) else t)
                    }
                } else {
                    val tok = obj.optJSONObject("continuationItemRenderer")
                        ?.optJSONObject("continuationEndpoint")
                        ?.optJSONObject("continuationCommand")
                        ?.optString("token")?.takeIf { it.isNotBlank() }
                    if (tok != null) continuationToken = tok
                }
            }
        }

        // Load up to 2 continuation pages (~300 songs max) so car RAM stays light
        var pages = 0
        while (!continuationToken.isNullOrBlank() && pages < 2 && tracks.size < 300) {
            pages++
            val tok = continuationToken!!
            continuationToken = null
            runCatching {
                val more = callWebRemix("browse", JSONObject().put("continuation", tok))
                val contItems = more.optJSONArray("onResponseReceivedActions")?.optJSONObject(0)
                    ?.optJSONObject("appendContinuationItemsAction")?.optJSONArray("continuationItems")
                    ?: more.optJSONObject("continuationContents")?.optJSONObject("musicPlaylistShelfContinuation")?.optJSONArray("contents")
                if (contItems != null) {
                    for (i in 0 until contItems.length()) {
                        val obj = contItems.optJSONObject(i) ?: continue
                        val r = obj.optJSONObject("musicResponsiveListItemRenderer")
                        if (r != null) {
                            parseListItem(r)?.let { tracks.add(it) }
                        } else {
                            val nextTok = obj.optJSONObject("continuationItemRenderer")
                                ?.optJSONObject("continuationEndpoint")
                                ?.optJSONObject("continuationCommand")
                                ?.optString("token")?.takeIf { it.isNotBlank() }
                            if (nextTok != null) continuationToken = nextTok
                        }
                    }
                }
            }
        }

        return YtmCollection(
            id = cleanId,
            title = title,
            subtitle = subtitle,
            description = desc,
            thumbUrl = thumb.ifBlank { tracks.firstOrNull()?.thumbUrl ?: "" },
            isAlbum = false,
            tracks = tracks
        )
    }

    fun fetchArtist(artistId: String): Pair<String, List<YtmShelf>> {
        val root = callWebRemix("browse", JSONObject().put("browseId", artistId))
        val header = root.optJSONObject("header")?.optJSONObject("musicImmersiveHeaderRenderer")
            ?: root.optJSONObject("header")?.optJSONObject("musicVisualHeaderRenderer")
        val name = runsText(header?.optJSONObject("title")) ?: "Artista"
        val sec = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
        val shelves = mutableListOf<YtmShelf>()
        val contents = sec?.optJSONArray("contents")
        if (contents != null) {
            for (i in 0 until contents.length()) {
                val obj = contents.optJSONObject(i) ?: continue
                val musicShelf = obj.optJSONObject("musicShelfRenderer")
                if (musicShelf != null) {
                    val sTitle = runsText(musicShelf.optJSONObject("title")) ?: "Canciones principales"
                    val items = musicShelf.optJSONArray("contents") ?: JSONArray()
                    val list = mutableListOf<YtmTrack>()
                    for (j in 0 until items.length()) {
                        parseListItem(items.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer"))?.let { list.add(it) }
                    }
                    if (list.isNotEmpty()) {
                        shelves.add(YtmShelf(title = sTitle, isSongGrid = true, tracks = list))
                    }
                } else {
                    parseCarouselShelf(obj)?.let { shelves.add(it) }
                }
            }
        }
        return name to shelves
    }

    // ------------------------------------------------------------------ Watch / Radio Queue & YT Plain Lyrics

    data class WatchNextInfo(
        val radioQueue: List<YtmTrack>,
        val lyricsBrowseId: String?,
        val relatedBrowseId: String?
    )

    fun fetchWatchNext(videoId: String): WatchNextInfo {
        val body = JSONObject()
            .put("videoId", videoId)
            .put("playlistId", "RDAMVM$videoId")
            .put("isAudioOnly", true)
        val root = callWebRemix("next", body)
        val tabs = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs")

        val queue = mutableListOf<YtmTrack>()
        var lyricsId: String? = null
        var relatedId: String? = null

        if (tabs != null) {
            // Tab 0: Up next queue
            val playlistItems = tabs.optJSONObject(0)?.optJSONObject("tabRenderer")
                ?.optJSONObject("content")?.optJSONObject("musicQueueRenderer")
                ?.optJSONObject("content")?.optJSONObject("playlistPanelRenderer")
                ?.optJSONArray("contents")
            if (playlistItems != null) {
                for (i in 0 until playlistItems.length()) {
                    val pvr = playlistItems.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: continue
                    parsePanelItem(pvr)?.let { queue.add(it) }
                }
            }
            // Tab 1: Lyrics browse endpoint
            lyricsId = tabs.optJSONObject(1)?.optJSONObject("tabRenderer")
                ?.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")
                ?.optString("browseId")?.takeIf { it.isNotBlank() }
            // Tab 2: Related browse endpoint
            relatedId = tabs.optJSONObject(2)?.optJSONObject("tabRenderer")
                ?.optJSONObject("endpoint")?.optJSONObject("browseEndpoint")
                ?.optString("browseId")?.takeIf { it.isNotBlank() }
        }
        return WatchNextInfo(queue, lyricsId, relatedId)
    }

    fun fetchRelatedShelves(relatedBrowseId: String): List<YtmShelf> {
        val root = callWebRemix("browse", JSONObject().put("browseId", relatedBrowseId))
        val sec = root.optJSONObject("contents")?.optJSONObject("sectionListRenderer")
        return parseShelves(sec?.optJSONArray("contents"))
    }

    fun fetchYoutubePlainLyrics(lyricsBrowseId: String): String? {
        val root = callWebRemix("browse", JSONObject().put("browseId", lyricsBrowseId))
        val contents = root.optJSONObject("contents")?.optJSONObject("sectionListRenderer")?.optJSONArray("contents") ?: return null
        for (i in 0 until contents.length()) {
            val desc = contents.optJSONObject(i)?.optJSONObject("musicDescriptionShelfRenderer") ?: continue
            val text = runsText(desc.optJSONObject("description"))
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    // ------------------------------------------------------------------ VISIONOS / IOS_PRODUCER Audio Stream Resolver

    /**
     * Resolves direct unciphered googlevideo stream URL without any login or PO token.
     * Supports 3-tier client fallback: VISIONOS -> ANDROID_VR -> IOS_PRODUCER.
     */
    fun resolveAudioStream(videoId: String, preferM4a: Boolean = true): AudioStreamInfo {
        return resolveAudioStreamWithClient(videoId, preferM4a, clientTier = 0)
            ?: resolveAudioStreamWithClient(videoId, preferM4a, clientTier = 1)
            ?: resolveAudioStreamWithClient(videoId, true, clientTier = 2)
            ?: throw IllegalStateException("No se pudo resolver el stream de audio para $videoId")
    }

    fun resolveAudioStreamWithClient(videoId: String, preferM4a: Boolean, clientTier: Int): AudioStreamInfo? {
        ensureVisitorData()
        return runCatching {
            when (clientTier) {
                0 -> {
                    val resp = callMobilePlayer(
                        videoId = videoId,
                        clientName = "VISIONOS",
                        clientId = "101",
                        clientVersion = "1.02",
                        ua = VISIONOS_UA,
                        deviceMake = "Apple",
                        deviceModel = "RealityDevice17,1",
                        osName = "visionOS",
                        osVersion = "26.5.23O471"
                    )
                    pickAudioStream(resp, preferM4a, VISIONOS_UA)
                }
                1 -> {
                    val vrVersion = "1.73.21"
                    val vrUa = "com.google.android.apps.youtube.vr.pico/$vrVersion (Linux; U; Android 10; A8110 Build/QKQ1) gzip"
                    val resp = callMobilePlayer(
                        videoId = videoId,
                        clientName = "ANDROID_VR",
                        clientId = "28",
                        clientVersion = vrVersion,
                        ua = vrUa,
                        deviceMake = "Pico",
                        deviceModel = "A8110",
                        osName = "Android",
                        osVersion = "10",
                        androidSdkVersion = 29
                    )
                    pickAudioStream(resp, preferM4a, vrUa)
                }
                else -> {
                    val resp = callMobilePlayer(
                        videoId = videoId,
                        clientName = "IOS_PRODUCER",
                        clientId = "92",
                        clientVersion = "0.147.945",
                        ua = IOS_PRODUCER_UA,
                        deviceMake = "Apple",
                        deviceModel = "iPhone16,2",
                        osName = "iPhone",
                        osVersion = "18.3.2.22D82"
                    )
                    pickAudioStream(resp, true, IOS_PRODUCER_UA)
                }
            }
        }.getOrNull()
    }

    private fun callMobilePlayer(
        videoId: String,
        clientName: String,
        clientId: String,
        clientVersion: String,
        ua: String,
        deviceMake: String,
        deviceModel: String,
        osName: String,
        osVersion: String,
        androidSdkVersion: Int? = null
    ): JSONObject {
        val body = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", clientName)
                put("clientVersion", clientVersion)
                put("deviceMake", deviceMake)
                put("deviceModel", deviceModel)
                put("userAgent", ua)
                put("osName", osName)
                put("osVersion", osVersion)
                if (androidSdkVersion != null) put("androidSdkVersion", androidSdkVersion)
                put("hl", "en")
                put("gl", "US")
                if (visitorData.isNotBlank()) put("visitorData", visitorData)
            }))
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", ua)
            setRequestProperty("X-YouTube-Client-Name", clientId)
            setRequestProperty("X-YouTube-Client-Version", clientVersion)
            setRequestProperty("Origin", "https://www.youtube.com")
            if (visitorData.isNotBlank()) setRequestProperty("X-Goog-Visitor-Id", visitorData)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val text = readBody(conn)
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("Player HTTP ${conn.responseCode}")
        }
        val resp = JSONObject(text)
        val playability = resp.optJSONObject("playabilityStatus")
        val status = playability?.optString("status") ?: "UNPLAYABLE"
        if (status != "OK") {
            val reason = playability?.optString("reason") ?: "Canción no disponible sin cuenta"
            throw IllegalStateException("$status: $reason")
        }
        return resp
    }

    private fun pickAudioStream(resp: JSONObject, preferM4a: Boolean, ua: String): AudioStreamInfo {
        val streamingData = resp.optJSONObject("streamingData")
            ?: throw IllegalStateException("Sin streamingData en la respuesta")
        val adaptive = streamingData.optJSONArray("adaptiveFormats")
            ?: throw IllegalStateException("Sin formatos de audio en la respuesta")
        val masterHlsUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }

        val itagOrder = if (preferM4a) listOf(140, 251, 139) else listOf(251, 140, 139)
        for (wantedItag in itagOrder) {
            val f = findBestLanguageFormat(adaptive, wantedItag) ?: continue
            val url = f.optString("url")
            if (url.isBlank()) continue
            val size = f.optString("contentLength", "0").toLongOrNull() ?: 0L
            val durMs = f.optString("approxDurationMs", "0").toLongOrNull() ?: 0L
            val bitrate = f.optLong("averageBitrate", f.optLong("bitrate", 128000L))
            val loudness = if (f.has("loudnessDb")) f.optDouble("loudnessDb").toFloat() else null
            val trackAudioId = f.optJSONObject("audioTrack")?.optString("id")?.takeIf { it.isNotBlank() }

            // Resolve HLS AAC-LC (itag 234) media playlist URL as automatic fallback if progressive is 1 MiB-capped
            val hlsAudioUrl = if (masterHlsUrl != null) {
                runCatching { resolveHlsAudioPlaylist(masterHlsUrl, trackAudioId, ua) }.getOrNull()
            } else null

            // In Hi-Fi mode (preferM4a == false) with Opus itag 251, try Opus 48kHz (~160 kbps) progressive first,
            // falling back to HLS AAC-LC 128k only if YouTube blocks progressive past 1 MiB.
            val isOpusPick = !preferM4a && wantedItag == 251
            val useHlsFirst = !isOpusPick && !hlsAudioUrl.isNullOrBlank()

            return AudioStreamInfo(
                url = url,
                sizeBytes = size,
                durationMs = durMs,
                loudnessDb = loudness,
                isOpus = isOpusPick,
                itag = if (useHlsFirst) 234 else wantedItag,
                bitrateBps = bitrate,
                userAgent = ua,
                hlsAudioPlaylistUrl = hlsAudioUrl,
                preferHls = useHlsFirst
            )
        }
        throw IllegalStateException("No se encontró pista de audio compatible")
    }

    private fun isProgressiveCappedAt1MiB(url: String, ua: String): Boolean = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("User-Agent", ua)
            setRequestProperty("Range", "bytes=1048576-1048576")
        }
        val code = conn.responseCode
        conn.disconnect()
        code == 403 || code == 416
    }.getOrDefault(false)

    private fun resolveHlsAudioPlaylist(masterUrl: String, preferredTrackId: String?, ua: String): String? {
        val conn = (URL(masterUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", ua)
            setRequestProperty("Accept-Encoding", "gzip")
        }
        if (conn.responseCode !in 200..299) return null
        val master = readBody(conn)
        // Prefer GROUP-ID="234" (AAC-LC 128k), fallback to "233"
        return extractHlsRenditionUri(master, "234", preferredTrackId)
            ?: extractHlsRenditionUri(master, "233", preferredTrackId)
    }

    private fun extractHlsRenditionUri(master: String, groupId: String, trackId: String?): String? {
        val groupMarker = "GROUP-ID=\"$groupId\""
        val renditions = master.lines().filter {
            it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains(groupMarker) && it.contains("URI=\"")
        }
        if (renditions.isEmpty()) return null
        val chosen = if (!trackId.isNullOrBlank()) {
            renditions.firstOrNull { it.contains("YT-EXT-AUDIO-CONTENT-ID=\"$trackId\"") } ?: renditions.first()
        } else {
            renditions.firstOrNull { it.contains("DEFAULT=YES") } ?: renditions.first()
        }
        val uriIdx = chosen.indexOf("URI=\"")
        if (uriIdx < 0) return null
        val start = uriIdx + 5
        val end = chosen.indexOf('"', start)
        return if (end > start) chosen.substring(start, end) else null
    }

    fun fetchHlsSegmentUrls(mediaPlaylistUrl: String, ua: String): List<String> {
        val conn = (URL(mediaPlaylistUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("User-Agent", ua)
            setRequestProperty("Accept-Encoding", "gzip")
        }
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("HLS HTTP ${conn.responseCode}")
        }
        val playlist = readBody(conn)
        return playlist.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
    }

    private fun findBestLanguageFormat(formats: JSONArray, itag: Int): JSONObject? {
        val matches = mutableListOf<JSONObject>()
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            if (f.optInt("itag", -1) == itag) matches.add(f)
        }
        if (matches.isEmpty()) return null
        // Prefer original audio track over dubbed tracks (ytm-rs is_original xtags check)
        matches.firstOrNull { isOriginalAudioTrack(it.optString("xtags")) }?.let { return it }
        matches.firstOrNull { it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") == true }?.let { return it }
        return matches.first()
    }

    private fun isOriginalAudioTrack(xtags: String): Boolean {
        if (xtags.isBlank()) return false
        return runCatching {
            val bytes = Base64.decode(xtags, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val str = String(bytes, Charsets.ISO_8859_1)
            str.contains("acont") && str.contains("original")
        }.getOrDefault(false)
    }

    private fun fetchAndroidVrAlbumSongs(olakPlaylistId: String): List<Pair<String, Int>> {
        val version = "1.73.21"
        val body = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "ANDROID_VR")
                put("clientVersion", version)
                put("deviceMake", "Pico")
                put("deviceModel", "A8110")
                put("osName", "Android")
                put("osVersion", "10")
                put("androidSdkVersion", 29)
                put("hl", "en")
                put("gl", "US")
            }))
            put("playlistId", olakPlaylistId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val conn = (URL("https://youtubei.googleapis.com/youtubei/v1/next?prettyPrint=false").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", "com.google.android.apps.youtube.vr.pico/$version (Linux; U; Android 10; A8110 Build/QKQ1) gzip")
            setRequestProperty("X-YouTube-Client-Name", "28")
            setRequestProperty("X-YouTube-Client-Version", version)
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val resp = JSONObject(readBody(conn))
        val list = resp.optJSONObject("contents")?.optJSONObject("singleColumnWatchNextResults")
            ?.optJSONObject("playlist")?.optJSONObject("playlist") ?: return emptyList()
        if (!list.optString("title").startsWith("Album")) return emptyList()
        val arr = list.optJSONArray("contents") ?: return emptyList()
        val out = mutableListOf<Pair<String, Int>>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i)?.optJSONObject("playlistPanelVideoRenderer") ?: return emptyList()
            val vid = r.optString("videoId")
            val dur = runsText(r.optJSONObject("lengthText"))?.let { parseDuration(it) } ?: 0
            out.add(vid to dur)
        }
        return out
    }

    // ------------------------------------------------------------------ JSON Helpers

    private fun parseShelves(contents: JSONArray?): List<YtmShelf> {
        if (contents == null) return emptyList()
        val out = mutableListOf<YtmShelf>()
        for (i in 0 until contents.length()) {
            val obj = contents.optJSONObject(i) ?: continue
            parseCarouselShelf(obj)?.let { out.add(it) }
        }
        return out
    }

    private fun parseCarouselShelf(s: JSONObject): YtmShelf? {
        val r = s.optJSONObject("musicCarouselShelfRenderer") ?: return null
        val h = r.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
        val title = runsText(h?.optJSONObject("title")) ?: return null
        val strapline = runsText(h?.optJSONObject("strapline"))
        val raw = r.optJSONArray("contents") ?: return null

        var hasResponsiveList = false
        for (i in 0 until raw.length()) {
            if (raw.optJSONObject(i)?.has("musicResponsiveListItemRenderer") == true) {
                hasResponsiveList = true
                break
            }
        }
        return if (hasResponsiveList) {
            val tracks = mutableListOf<YtmTrack>()
            for (i in 0 until raw.length()) {
                parseListItem(raw.optJSONObject(i)?.optJSONObject("musicResponsiveListItemRenderer"))?.let { tracks.add(it) }
            }
            if (tracks.isEmpty()) null else YtmShelf(title = title, strapline = strapline, isSongGrid = true, tracks = tracks)
        } else {
            val cards = mutableListOf<YtmCard>()
            for (i in 0 until raw.length()) {
                parseTwoRowCard(raw.optJSONObject(i)?.optJSONObject("musicTwoRowItemRenderer"))?.let { cards.add(it) }
            }
            if (cards.isEmpty()) null else YtmShelf(title = title, strapline = strapline, isSongGrid = false, cards = cards)
        }
    }

    private fun parseTwoRowCard(r: JSONObject?): YtmCard? {
        if (r == null) return null
        val title = runsText(r.optJSONObject("title")) ?: return null
        val subtitle = runsText(r.optJSONObject("subtitle")) ?: ""
        val thumb = bestThumb(r.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer"))
        val nav = r.optJSONObject("navigationEndpoint") ?: return null

        val watchVid = nav.optJSONObject("watchEndpoint")?.optString("videoId")?.takeIf { it.isNotBlank() }
        if (watchVid != null) {
            val explicit = hasExplicitBadge(r.optJSONArray("subtitleBadges"))
            val track = YtmTrack(
                id = watchVid,
                title = title,
                artist = subtitle.substringBefore(" • ").ifBlank { "YouTube Music" },
                thumbUrl = thumb,
                explicit = explicit
            )
            return YtmCard(id = watchVid, title = title, subtitle = subtitle, thumbUrl = thumb, kind = CardKind.SONG, track = track)
        }
        val watchPl = nav.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId")?.takeIf { it.isNotBlank() }
        if (watchPl != null) {
            return YtmCard(id = watchPl.removePrefix("VL"), title = title, subtitle = subtitle, thumbUrl = thumb, kind = CardKind.PLAYLIST)
        }
        val (kind, id) = parseBrowseTarget(nav) ?: return null
        return YtmCard(
            id = id,
            title = title,
            subtitle = subtitle,
            thumbUrl = thumb,
            kind = kind,
            round = kind == CardKind.ARTIST
        )
    }

    private fun parseListCard(r: JSONObject?): YtmCard? {
        if (r == null) return null
        val nav = r.optJSONObject("navigationEndpoint") ?: return null
        val (kind, id) = parseBrowseTarget(nav) ?: return null
        val cols = r.optJSONArray("flexColumns") ?: return null
        val title = runsText(cols.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")) ?: return null
        val subtitle = runsText(cols.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")) ?: ""
        val thumb = bestThumb(r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer"))
        return YtmCard(
            id = id,
            title = title,
            subtitle = subtitle,
            thumbUrl = thumb,
            kind = kind,
            round = kind == CardKind.ARTIST
        )
    }

    private fun parseBrowseTarget(nav: JSONObject): Pair<CardKind, String>? {
        val browseEp = nav.optJSONObject("browseEndpoint") ?: return null
        val id = browseEp.optString("browseId").takeIf { it.isNotBlank() } ?: return null
        val pageType = browseEp.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType") ?: ""
        return when (pageType) {
            "MUSIC_PAGE_TYPE_ALBUM", "MUSIC_PAGE_TYPE_AUDIOBOOK" -> CardKind.ALBUM to id
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL", "MUSIC_PAGE_TYPE_LIBRARY_ARTIST" ->
                CardKind.ARTIST to id.removePrefix("MPLA")
            "MUSIC_PAGE_TYPE_PLAYLIST" -> CardKind.PLAYLIST to id.removePrefix("VL")
            else -> when {
                id.startsWith("MPREb_") -> CardKind.ALBUM to id
                id.startsWith("VL") -> CardKind.PLAYLIST to id.removePrefix("VL")
                id.startsWith("UC") -> CardKind.ARTIST to id
                else -> null
            }
        }
    }

    private fun parseListItem(r: JSONObject?): YtmTrack? {
        if (r == null) return null
        val cols = r.optJSONArray("flexColumns") ?: return null
        val col0Text = cols.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text") ?: return null
        val title = runsText(col0Text) ?: return null
        val id = r.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: findVideoIdInRuns(col0Text)
            ?: r.optJSONObject("overlay")?.optJSONObject("musicItemThumbnailOverlayRenderer")
                ?.optJSONObject("content")?.optJSONObject("musicPlayButtonRenderer")
                ?.optJSONObject("playNavigationEndpoint")?.optJSONObject("watchEndpoint")
                ?.optString("videoId")?.takeIf { it.isNotBlank() }
            ?: return null

        val artists = mutableListOf<String>()
        var artistId: String? = null
        var album: String? = null
        var albumId: String? = null
        var durationSec = 0
        var playsLabel: String? = null

        for (c in 1 until cols.length()) {
            val runs = cols.optJSONObject(c)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.optJSONArray("runs") ?: continue
            var inArtists = (c == 1)
            for (i in 0 until runs.length()) {
                val run = runs.optJSONObject(i) ?: continue
                val txt = run.optString("text", "")
                val trimmed = txt.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed == "•") {
                    inArtists = false
                    continue
                }
                val bEp = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                val bId = bEp?.optString("browseId")?.takeIf { it.isNotBlank() }
                val pType = bEp?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType")

                if (pType == "MUSIC_PAGE_TYPE_ALBUM" || bId?.startsWith("MPREb_") == true) {
                    album = trimmed
                    albumId = bId
                    continue
                }
                if (pType == "MUSIC_PAGE_TYPE_ARTIST" || pType == "MUSIC_PAGE_TYPE_USER_CHANNEL") {
                    if (!artists.contains(trimmed)) artists.add(trimmed)
                    if (artistId == null) artistId = bId
                    continue
                }
                if (durationSec == 0 && looksLikeDuration(trimmed)) {
                    durationSec = parseDuration(trimmed)
                    continue
                }
                if (inArtists && i == 0 && (trimmed.equals("Song", true) || trimmed.equals("Canción", true) || trimmed.equals("Video", true) || trimmed.equals("Vídeo", true))) {
                    continue
                }
                if (inArtists && trimmed != "," && trimmed != "&" && !looksLikeDuration(trimmed)) {
                    artists.add(trimmed)
                } else if (playsLabel == null && trimmed.any { it.isDigit() } && (trimmed.contains("reproducciones", true) || trimmed.contains("plays", true) || trimmed.contains("vistas", true) || trimmed.contains("views", true) || trimmed.endsWith("M") || trimmed.endsWith("K"))) {
                    playsLabel = trimmed
                }
            }
        }

        val fixedDur = r.optJSONArray("fixedColumns")?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
            ?.optJSONObject("text")?.let { runsText(it) }
        if (!fixedDur.isNullOrBlank() && looksLikeDuration(fixedDur.trim())) {
            durationSec = parseDuration(fixedDur.trim())
        }

        val thumb = bestThumb(r.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer"))
        val explicit = hasExplicitBadge(r.optJSONArray("badges"))
        val isVideo = r.toString().let {
            it.contains("MUSIC_VIDEO_TYPE_OMV") || it.contains("MUSIC_VIDEO_TYPE_UGC")
        }

        return YtmTrack(
            id = id,
            title = title,
            artist = artists.joinToString(", ").ifBlank { "YouTube Music" },
            artistId = artistId,
            album = album,
            albumId = albumId,
            durationSec = durationSec,
            thumbUrl = thumb,
            explicit = explicit,
            isVideo = isVideo,
            playsLabel = playsLabel
        )
    }

    private fun parsePanelItem(r: JSONObject): YtmTrack? {
        val id = r.optString("videoId").takeIf { it.isNotBlank() } ?: return null
        val title = runsText(r.optJSONObject("title")) ?: return null
        val byline = r.optJSONObject("longBylineText")
        val runs = byline?.optJSONArray("runs")
        val artists = mutableListOf<String>()
        var artistId: String? = null
        var album: String? = null
        var albumId: String? = null
        if (runs != null) {
            var beforeDot = true
            for (i in 0 until runs.length()) {
                val run = runs.optJSONObject(i) ?: continue
                val txt = run.optString("text", "").trim()
                if (txt.isEmpty()) continue
                if (txt == "•") {
                    beforeDot = false
                    continue
                }
                val bEp = run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
                val bId = bEp?.optString("browseId")
                val pType = bEp?.optJSONObject("browseEndpointContextSupportedConfigs")
                    ?.optJSONObject("browseEndpointContextMusicConfig")?.optString("pageType")
                if (pType == "MUSIC_PAGE_TYPE_ALBUM") {
                    album = txt
                    albumId = bId
                } else if (pType == "MUSIC_PAGE_TYPE_ARTIST" || pType == "MUSIC_PAGE_TYPE_USER_CHANNEL" || (beforeDot && txt != "&" && txt != ",")) {
                    if (!artists.contains(txt)) artists.add(txt)
                    if (artistId == null && !bId.isNullOrBlank()) artistId = bId
                }
            }
        }
        val dur = runsText(r.optJSONObject("lengthText"))?.let { parseDuration(it) } ?: 0
        val thumb = bestThumb(r)
        val explicit = hasExplicitBadge(r.optJSONArray("badges"))
        return YtmTrack(
            id = id,
            title = title,
            artist = artists.joinToString(", ").ifBlank { "YouTube Music" },
            artistId = artistId,
            album = album,
            albumId = albumId,
            durationSec = dur,
            thumbUrl = thumb,
            explicit = explicit
        )
    }

    private fun extractResponsiveHeader(two: JSONObject?): JSONObject? {
        val c = two?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0) ?: return null
        return c.optJSONObject("musicResponsiveHeaderRenderer")
            ?: c.optJSONObject("musicEditablePlaylistDetailHeaderRenderer")
                ?.optJSONObject("header")?.optJSONObject("musicResponsiveHeaderRenderer")
    }

    private fun findAlbumOlakId(header: JSONObject?): String? {
        val buttons = header?.optJSONArray("buttons") ?: return null
        for (i in 0 until buttons.length()) {
            val b = buttons.optJSONObject(i) ?: continue
            val playEp = b.optJSONObject("musicPlayButtonRenderer")?.optJSONObject("playNavigationEndpoint")
            val pl = playEp?.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId")
                ?: playEp?.optJSONObject("watchEndpoint")?.optString("playlistId")
            if (!pl.isNullOrBlank() && pl.startsWith("OLAK")) return pl
        }
        return null
    }

    private fun extractContinuation(obj: JSONObject?): String? =
        obj?.optJSONArray("continuations")?.optJSONObject(0)
            ?.optJSONObject("nextContinuationData")?.optString("continuation")
            ?.takeIf { it.isNotBlank() }

    private fun findVideoIdInRuns(textObj: JSONObject?): String? {
        val runs = textObj?.optJSONArray("runs") ?: return null
        for (i in 0 until runs.length()) {
            val vid = runs.optJSONObject(i)?.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")?.optString("videoId")
            if (!vid.isNullOrBlank()) return vid
        }
        return null
    }

    private fun hasExplicitBadge(badges: JSONArray?): Boolean {
        if (badges == null) return false
        for (i in 0 until badges.length()) {
            val iconType = badges.optJSONObject(i)?.optJSONObject("musicInlineBadgeRenderer")
                ?.optJSONObject("icon")?.optString("iconType")
            if (iconType == "MUSIC_EXPLICIT_BADGE") return true
        }
        return false
    }

    private fun bestThumb(renderer: JSONObject?): String {
        if (renderer == null) return ""
        val arr = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?: renderer.optJSONArray("thumbnails")
            ?: return ""
        var best = ""
        var bestW = -1
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val u = t.optString("url")
            val w = t.optInt("width", 0)
            if (u.isNotBlank() && w >= bestW) {
                best = u
                bestW = w
            }
        }
        return best
    }

    private fun runsText(textObj: JSONObject?): String? {
        if (textObj == null) return null
        textObj.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = textObj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "") ?: "")
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun looksLikeDuration(s: String): Boolean =
        s.contains(':') && s.split(':').all { it.isNotEmpty() && it.all(Char::isDigit) }

    private fun parseDuration(s: String): Int {
        var total = 0
        for (part in s.trim().split(':')) {
            val n = part.toIntOrNull() ?: return 0
            total = total * 60 + n
        }
        return total
    }

    private fun between(src: String, start: String, end: String): String? {
        val i = src.indexOf(start)
        if (i < 0) return null
        val from = i + start.length
        val j = src.indexOf(end, from)
        if (j < 0) return null
        return src.substring(from, j)
    }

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

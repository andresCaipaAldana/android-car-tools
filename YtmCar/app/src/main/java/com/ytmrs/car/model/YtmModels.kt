package com.ytmrs.car.model

import org.json.JSONArray
import org.json.JSONObject

data class YtmTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val durationSec: Int = 0,
    val thumbUrl: String = "",
    val explicit: Boolean = false,
    val isVideo: Boolean = false,
    val playsLabel: String? = null
) {
    val highResThumbUrl: String
        get() = upgradeThumbUrl(thumbUrl, 544)

    val subtitleLine: String
        get() = buildString {
            append(artist.ifBlank { "YouTube Music" })
            if (!album.isNullOrBlank()) {
                append(" • ")
                append(album)
            } else if (!playsLabel.isNullOrBlank()) {
                append(" • ")
                append(playsLabel)
            }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        if (artistId != null) put("artistId", artistId)
        if (album != null) put("album", album)
        if (albumId != null) put("albumId", albumId)
        put("durationSec", durationSec)
        put("thumbUrl", thumbUrl)
        put("explicit", explicit)
        put("isVideo", isVideo)
        if (playsLabel != null) put("playsLabel", playsLabel)
    }

    companion object {
        fun upgradeThumbUrl(url: String, sizePx: Int = 544): String {
            if (url.isBlank()) return ""
            // Googleusercontent thumbnails support =w544-h544-l90-rj
            if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
                val base = url.substringBefore("=w").substringBefore("=s")
                if (base != url) {
                    return "$base=w$sizePx-h$sizePx-l90-rj"
                }
            }
            if (url.contains("i.ytimg.com/vi/")) {
                val vid = url.substringAfter("i.ytimg.com/vi/").substringBefore("/")
                if (vid.isNotBlank()) {
                    return "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                }
            }
            return url
        }

        fun fromJson(obj: JSONObject): YtmTrack = YtmTrack(
            id = obj.optString("id"),
            title = obj.optString("title"),
            artist = obj.optString("artist"),
            artistId = obj.optString("artistId").takeIf { it.isNotBlank() },
            album = obj.optString("album").takeIf { it.isNotBlank() },
            albumId = obj.optString("albumId").takeIf { it.isNotBlank() },
            durationSec = obj.optInt("durationSec", 0),
            thumbUrl = obj.optString("thumbUrl"),
            explicit = obj.optBoolean("explicit", false),
            isVideo = obj.optBoolean("isVideo", false),
            playsLabel = obj.optString("playsLabel").takeIf { it.isNotBlank() }
        )
    }
}

enum class CardKind { SONG, ALBUM, PLAYLIST, ARTIST }

data class YtmCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbUrl: String,
    val kind: CardKind,
    val track: YtmTrack? = null,
    val round: Boolean = false
) {
    val highResThumbUrl: String
        get() = YtmTrack.upgradeThumbUrl(thumbUrl, 544)

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("subtitle", subtitle)
        put("thumbUrl", thumbUrl)
        put("kind", kind.name)
        put("round", round)
        if (track != null) put("track", track.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject): YtmCard = YtmCard(
            id = obj.optString("id"),
            title = obj.optString("title"),
            subtitle = obj.optString("subtitle"),
            thumbUrl = obj.optString("thumbUrl"),
            kind = runCatching { CardKind.valueOf(obj.optString("kind")) }.getOrDefault(CardKind.PLAYLIST),
            track = obj.optJSONObject("track")?.let { YtmTrack.fromJson(it) },
            round = obj.optBoolean("round", false)
        )
    }
}

data class YtmChip(
    val title: String,
    val params: String?,
    val selected: Boolean = false
)

data class YtmShelf(
    val title: String,
    val strapline: String? = null,
    val isSongGrid: Boolean = false,
    val cards: List<YtmCard> = emptyList(),
    val tracks: List<YtmTrack> = emptyList()
)

data class YtmHomeFeed(
    val chips: List<YtmChip>,
    val shelves: List<YtmShelf>
)

data class YtmCollection(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String? = null,
    val thumbUrl: String = "",
    val isAlbum: Boolean = false,
    val tracks: List<YtmTrack> = emptyList()
) {
    val highResThumbUrl: String
        get() = YtmTrack.upgradeThumbUrl(thumbUrl, 544)
}

data class YtmMood(
    val title: String,
    val params: String,
    val stripeColor: Int
)

data class YtmMoodGroup(
    val title: String,
    val moods: List<YtmMood>
)

data class AudioStreamInfo(
    val url: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val loudnessDb: Float?,
    val isOpus: Boolean,
    val itag: Int,
    val bitrateBps: Long,
    val userAgent: String,
    val hlsAudioPlaylistUrl: String? = null,
    val preferHls: Boolean = false
)

enum class LyricSyncKind { WORD, LINE, PLAIN }

data class YtmLyricWord(
    val text: String,
    val startMs: Int,
    val durMs: Int
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", text)
        put("s", startMs)
        put("d", durMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): YtmLyricWord = YtmLyricWord(
            text = obj.optString("t"),
            startMs = obj.optInt("s", 0),
            durMs = obj.optInt("d", 0)
        )
    }
}

data class YtmLyricLine(
    val startMs: Int,
    val durMs: Int,
    val text: String,
    val words: List<YtmLyricWord> = emptyList(),
    val instrumental: Boolean = false,
    val isBgVocal: Boolean = false,
    val agent: String? = null
) {
    val endMs: Int get() = startMs + durMs.coerceAtLeast(0)

    fun toJson(): JSONObject = JSONObject().apply {
        put("s", startMs)
        put("d", durMs)
        put("text", text)
        put("inst", instrumental)
        put("bg", isBgVocal)
        if (agent != null) put("agent", agent)
        if (words.isNotEmpty()) {
            val arr = JSONArray()
            words.forEach { arr.put(it.toJson()) }
            put("w", arr)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): YtmLyricLine {
            val wArr = obj.optJSONArray("w")
            val words = mutableListOf<YtmLyricWord>()
            if (wArr != null) {
                for (i in 0 until wArr.length()) {
                    wArr.optJSONObject(i)?.let { words.add(YtmLyricWord.fromJson(it)) }
                }
            }
            return YtmLyricLine(
                startMs = obj.optInt("s", 0),
                durMs = obj.optInt("d", 0),
                text = obj.optString("text"),
                words = words,
                instrumental = obj.optBoolean("inst", false),
                isBgVocal = obj.optBoolean("bg", false),
                agent = obj.optString("agent").takeIf { it.isNotBlank() }
            )
        }
    }
}

data class YtmLyrics(
    val providerName: String,
    val syncKind: LyricSyncKind,
    val lines: List<YtmLyricLine>,
    val lrcText: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("providerName", providerName)
        put("syncKind", syncKind.name)
        put("lrcText", lrcText)
        val arr = JSONArray()
        lines.forEach { arr.put(it.toJson()) }
        put("lines", arr)
    }

    companion object {
        fun fromJson(obj: JSONObject): YtmLyrics {
            val arr = obj.optJSONArray("lines") ?: JSONArray()
            val list = ArrayList<YtmLyricLine>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(YtmLyricLine.fromJson(it)) }
            }
            val sync = runCatching { LyricSyncKind.valueOf(obj.optString("syncKind")) }
                .getOrDefault(LyricSyncKind.PLAIN)
            return YtmLyrics(
                providerName = obj.optString("providerName", "Offline"),
                syncKind = sync,
                lines = list,
                lrcText = obj.optString("lrcText", "")
            )
        }
    }
}

data class DownloadedEntry(
    val track: YtmTrack,
    val audioPath: String,
    val coverPath: String,
    val lrcPath: String,
    val lyricsJsonPath: String,
    val listId: String? = null,
    val listTitle: String? = null,
    val savedAtMs: Long = System.currentTimeMillis(),
    val sizeBytes: Long = 0L,
    val hasLyrics: Boolean = false,
    val lyricsSynced: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("track", track.toJson())
        put("audioPath", audioPath)
        put("coverPath", coverPath)
        put("lrcPath", lrcPath)
        put("lyricsJsonPath", lyricsJsonPath)
        if (listId != null) put("listId", listId)
        if (listTitle != null) put("listTitle", listTitle)
        put("savedAtMs", savedAtMs)
        put("sizeBytes", sizeBytes)
        put("hasLyrics", hasLyrics)
        put("lyricsSynced", lyricsSynced)
    }

    companion object {
        fun fromJson(obj: JSONObject): DownloadedEntry = DownloadedEntry(
            track = YtmTrack.fromJson(obj.getJSONObject("track")),
            audioPath = obj.optString("audioPath"),
            coverPath = obj.optString("coverPath"),
            lrcPath = obj.optString("lrcPath"),
            lyricsJsonPath = obj.optString("lyricsJsonPath"),
            listId = obj.optString("listId").takeIf { it.isNotBlank() },
            listTitle = obj.optString("listTitle").takeIf { it.isNotBlank() },
            savedAtMs = obj.optLong("savedAtMs", 0L),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            hasLyrics = obj.optBoolean("hasLyrics", false),
            lyricsSynced = obj.optBoolean("lyricsSynced", false)
        )
    }
}

package com.ytmrs.car.data

import android.content.Context
import com.ytmrs.car.model.YtmCard
import com.ytmrs.car.model.YtmTrack
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local storage for Liked Songs, Saved Playlists/Albums, Listening History, and UI Preferences.
 * 100% local on the car head unit — zero Google login required.
 */
class YtmLibraryStore(context: Context) {

    private val prefs = context.getSharedPreferences("ytmrs_car_prefs", Context.MODE_PRIVATE)
    private val likedFile = File(context.filesDir, "liked_songs.json")
    private val collectionsFile = File(context.filesDir, "saved_collections.json")
    private val historyFile = File(context.filesDir, "play_history.json")

    private val likedTracks = LinkedHashMap<String, YtmTrack>()
    private val savedCollections = LinkedHashMap<String, YtmCard>()
    private val historyTracks = ArrayList<YtmTrack>()

    init {
        loadAll()
    }

    var themeId: String
        get() = prefs.getString("theme_id", "apple-music") ?: "apple-music"
        set(value) = prefs.edit().putString("theme_id", value).apply()

    var lightMode: Boolean
        get() = prefs.getBoolean("light_mode", false)
        set(value) = prefs.edit().putBoolean("light_mode", value).apply()

    var sidebarCollapsed: Boolean
        get() = prefs.getBoolean("sidebar_collapsed", false)
        set(value) = prefs.edit().putBoolean("sidebar_collapsed", value).apply()

    var fontChoice: String
        get() = prefs.getString("font_choice", "Inter") ?: "Inter"
        set(value) = prefs.edit().putString("font_choice", value).apply()

    var organizeDownloadsByList: Boolean
        get() = prefs.getBoolean("downloads_per_list", true)
        set(value) = prefs.edit().putBoolean("downloads_per_list", value).apply()

    var hifiOpusEnabled: Boolean
        get() = prefs.getBoolean("hifi_opus_enabled", true)
        set(value) = prefs.edit().putBoolean("hifi_opus_enabled", value).apply()

    var eqEnabled: Boolean
        get() = prefs.getBoolean("eq_enabled", true)
        set(value) = prefs.edit().putBoolean("eq_enabled", value).apply()

    var eqPresetName: String
        get() = prefs.getString("eq_preset", "Car Hi-Fi") ?: "Car Hi-Fi"
        set(value) = prefs.edit().putString("eq_preset", value).apply()

    var bassBoostStrength: Int
        get() = prefs.getInt("bass_boost_strength", 280)
        set(value) = prefs.edit().putInt("bass_boost_strength", value.coerceIn(0, 1000)).apply()

    var loudnessGainMb: Int
        get() = prefs.getInt("loudness_gain_mb", 250)
        set(value) = prefs.edit().putInt("loudness_gain_mb", value.coerceIn(0, 900)).apply()

    fun getCustomEqBands(): List<Int> {
        val raw = prefs.getString("eq_custom_bands", "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }

    fun setCustomEqBands(levelsMb: List<Int>) {
        prefs.edit().putString("eq_custom_bands", levelsMb.joinToString(",")).apply()
    }

    @Synchronized
    private fun loadAll() {
        runCatching {
            if (likedFile.isFile) {
                val arr = JSONArray(likedFile.readText())
                for (i in 0 until arr.length()) {
                    val t = YtmTrack.fromJson(arr.getJSONObject(i))
                    likedTracks[t.id] = t
                }
            }
        }
        runCatching {
            if (collectionsFile.isFile) {
                val arr = JSONArray(collectionsFile.readText())
                for (i in 0 until arr.length()) {
                    val c = YtmCard.fromJson(arr.getJSONObject(i))
                    savedCollections[c.id] = c
                }
            }
        }
        runCatching {
            if (historyFile.isFile) {
                val arr = JSONArray(historyFile.readText())
                for (i in 0 until arr.length()) {
                    historyTracks.add(YtmTrack.fromJson(arr.getJSONObject(i)))
                }
            }
        }
    }

    @Synchronized
    fun isLiked(videoId: String): Boolean = likedTracks.containsKey(videoId)

    @Synchronized
    fun toggleLike(track: YtmTrack): Boolean {
        val nowLiked = if (likedTracks.containsKey(track.id)) {
            likedTracks.remove(track.id)
            false
        } else {
            // Put newest first by rebuilding or inserting
            val copy = LinkedHashMap<String, YtmTrack>()
            copy[track.id] = track
            copy.putAll(likedTracks)
            likedTracks.clear()
            likedTracks.putAll(copy)
            true
        }
        saveTracksFile(likedFile, likedTracks.values.toList())
        return nowLiked
    }

    @Synchronized
    fun getLikedSongs(): List<YtmTrack> = likedTracks.values.toList()

    @Synchronized
    fun isCollectionSaved(id: String): Boolean = savedCollections.containsKey(id)

    @Synchronized
    fun toggleSaveCollection(card: YtmCard): Boolean {
        val saved = if (savedCollections.containsKey(card.id)) {
            savedCollections.remove(card.id)
            false
        } else {
            val copy = LinkedHashMap<String, YtmCard>()
            copy[card.id] = card
            copy.putAll(savedCollections)
            savedCollections.clear()
            savedCollections.putAll(copy)
            true
        }
        val arr = JSONArray()
        savedCollections.values.forEach { arr.put(it.toJson()) }
        runCatching { collectionsFile.writeText(arr.toString()) }
        return saved
    }

    @Synchronized
    fun getSavedCollections(): List<YtmCard> = savedCollections.values.toList()

    @Synchronized
    fun recordHistory(track: YtmTrack) {
        historyTracks.removeAll { it.id == track.id }
        historyTracks.add(0, track)
        while (historyTracks.size > 150) {
            historyTracks.removeAt(historyTracks.lastIndex)
        }
        saveTracksFile(historyFile, historyTracks)
    }

    @Synchronized
    fun getHistory(): List<YtmTrack> = historyTracks.toList()

    private fun saveTracksFile(file: File, tracks: List<YtmTrack>) {
        runCatching {
            val arr = JSONArray()
            tracks.forEach { arr.put(it.toJson()) }
            file.writeText(arr.toString())
        }
    }
}

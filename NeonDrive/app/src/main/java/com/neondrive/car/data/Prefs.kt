package com.neondrive.car.data

import android.content.Context
import android.content.SharedPreferences
import com.neondrive.car.media.BtControlStrategy
import com.neondrive.car.theme.DriveThemeId
import org.json.JSONArray
import org.json.JSONObject

data class FavoritePlace(
    val id: String,
    val name: String,
    val address: String
)

data class GpsAlertPoint(
    val id: String,
    val label: String,
    val category: String, // "fotomulta", "resalto", "peaje", "peligro"
    val lat: Double,
    val lon: Double,
    val speedLimitKmh: Int = 0,
    val isPreloaded: Boolean = false
) {
    val emoji: String
        get() = when (category) {
            "fotomulta" -> "📷"
            "resalto" -> "〰"
            "peaje" -> "🛣"
            else -> "⚠"
        }
}

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("neondrive_prefs", Context.MODE_PRIVATE)

    var themeId: DriveThemeId
        get() = DriveThemeId.fromKey(sp.getString(KEY_THEME, DriveThemeId.CARPLAY_DARK.key))
        set(value) {
            sp.edit().putString(KEY_THEME, value.key).apply()
        }

    var overlayEnabled: Boolean
        get() = sp.getBoolean(KEY_OVERLAY_ENABLED, true)
        set(value) {
            sp.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()
        }

    var autoStartOnBoot: Boolean
        get() = sp.getBoolean(KEY_AUTO_START, true)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_START, value).apply()
        }

    var autoOpenAppOnBoot: Boolean
        get() = sp.getBoolean(KEY_AUTO_OPEN_APP, true)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_OPEN_APP, value).apply()
        }

    var showSpeedOnOverlay: Boolean
        get() = sp.getBoolean(KEY_OVERLAY_SPEED, true)
        set(value) {
            sp.edit().putBoolean(KEY_OVERLAY_SPEED, value).apply()
        }

    var speedLimitKmh: Int
        get() = sp.getInt(KEY_SPEED_LIMIT, 60)
        set(value) {
            sp.edit().putInt(KEY_SPEED_LIMIT, value).apply()
        }

    var mapStyleKey: String
        get() = sp.getString(KEY_MAP_STYLE, "auto") ?: "auto"
        set(value) {
            sp.edit().putString(KEY_MAP_STYLE, value).apply()
        }

    var mapHeadingUp: Boolean
        get() = sp.getBoolean(KEY_MAP_HEADING_UP, true)
        set(value) {
            sp.edit().putBoolean(KEY_MAP_HEADING_UP, value).apply()
        }

    var map3dEnabled: Boolean
        get() = sp.getBoolean(KEY_MAP_3D_ENABLED, true)
        set(value) {
            sp.edit().putBoolean(KEY_MAP_3D_ENABLED, value).apply()
        }

    var map3dBuildingsEnabled: Boolean
        get() = sp.getBoolean(KEY_MAP_3D_BUILDINGS, true)
        set(value) {
            sp.edit().putBoolean(KEY_MAP_3D_BUILDINGS, value).apply()
        }

    var navigateInMiniMap: Boolean
        get() = sp.getBoolean(KEY_NAV_IN_MINIMAP, true)
        set(value) {
            sp.edit().putBoolean(KEY_NAV_IN_MINIMAP, value).apply()
        }

    var voicePersonaKey: String
        get() = sp.getString(KEY_VOICE_PERSONA, "unsc") ?: "unsc"
        set(value) {
            sp.edit().putString(KEY_VOICE_PERSONA, value).apply()
        }

    var btStrategy: BtControlStrategy
        get() = BtControlStrategy.fromKey(sp.getString(KEY_BT_STRATEGY, BtControlStrategy.AUTO.key))
        set(value) {
            sp.edit().putString(KEY_BT_STRATEGY, value.key).apply()
        }

    var homeAddress: String
        get() = sp.getString(KEY_HOME_ADDR, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_HOME_ADDR, value.trim()).apply()
        }

    var workAddress: String
        get() = sp.getString(KEY_WORK_ADDR, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_WORK_ADDR, value.trim()).apply()
        }

    /**
     * Hook for optional first-run defaults; kept empty in the public repository.
     */
    fun ensurePreprogrammedDefaults() {
        if (sp.getBoolean(KEY_DEFAULTS_V5_SEEDED, false)) return
        sp.edit().putBoolean(KEY_DEFAULTS_V5_SEEDED, true).apply()
    }

    // Legacy single-favorite fields kept for seamless migration
    var favoriteLabel: String
        get() = sp.getString(KEY_FAV_LABEL, "Favorito") ?: "Favorito"
        set(value) {
            sp.edit().putString(KEY_FAV_LABEL, value.trim().ifEmpty { "Favorito" }).apply()
        }

    var favoriteAddress: String
        get() = sp.getString(KEY_FAV_ADDR, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_FAV_ADDR, value.trim()).apply()
        }

    fun getFavorites(): List<FavoritePlace> {
        val raw = sp.getString(KEY_FAVORITES_JSON, null)
        if (raw == null) {
            // Migrate legacy single favorite if the user already saved one in v2.x
            val legacyAddr = favoriteAddress
            if (legacyAddr.isNotBlank()) {
                val migrated = listOf(
                    FavoritePlace(
                        id = "fav_migrated",
                        name = favoriteLabel.ifBlank { "Favorito 1" },
                        address = legacyAddr
                    )
                )
                saveFavorites(migrated)
                return migrated
            }
            return emptyList()
        }
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val addr = obj.optString("address", "").trim()
                    if (addr.isNotEmpty()) {
                        add(
                            FavoritePlace(
                                id = obj.optString("id", "fav_$i"),
                                name = obj.optString("name", "Lugar ${i + 1}").trim().ifEmpty { "Lugar ${i + 1}" },
                                address = addr
                            )
                        )
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveFavorites(list: List<FavoritePlace>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("address", item.address)
                }
            )
        }
        sp.edit().putString(KEY_FAVORITES_JSON, arr.toString()).apply()
    }

    fun getGpsAlerts(): List<GpsAlertPoint> {
        val raw = sp.getString(KEY_GPS_ALERTS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        GpsAlertPoint(
                            id = obj.optString("id", "alert_$i"),
                            label = obj.optString("label", "Alerta"),
                            category = obj.optString("category", "fotomulta"),
                            lat = obj.optDouble("lat", 0.0),
                            lon = obj.optDouble("lon", 0.0)
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveGpsAlerts(list: List<GpsAlertPoint>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("label", item.label)
                    put("category", item.category)
                    put("lat", item.lat)
                    put("lon", item.lon)
                }
            )
        }
        sp.edit().putString(KEY_GPS_ALERTS_JSON, arr.toString()).apply()
    }

    var lastLat: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(Double.NaN)))
        set(value) {
            sp.edit().putLong(KEY_LAST_LAT, java.lang.Double.doubleToRawLongBits(value)).apply()
        }

    var lastLon: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(Double.NaN)))
        set(value) {
            sp.edit().putLong(KEY_LAST_LON, java.lang.Double.doubleToRawLongBits(value)).apply()
        }

    fun hasLastLocation(): Boolean = !lastLat.isNaN() && !lastLon.isNaN()

    var cachedWeatherLabel: String
        get() = sp.getString(KEY_WEATHER_LABEL, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_WEATHER_LABEL, value).apply()
        }

    var cachedWeatherTs: Long
        get() = sp.getLong(KEY_WEATHER_TS, 0L)
        set(value) {
            sp.edit().putLong(KEY_WEATHER_TS, value).apply()
        }

    var customBtPackage: String
        get() = sp.getString(KEY_CUSTOM_BT_PKG, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_CUSTOM_BT_PKG, value.trim()).apply()
        }

    var customRadioPackage: String
        get() = sp.getString(KEY_CUSTOM_RADIO_PKG, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_CUSTOM_RADIO_PKG, value.trim()).apply()
        }

    var christmasOverlayEnabled: Boolean
        get() = sp.getBoolean(KEY_CHRISTMAS_OVERLAY, false)
        set(value) {
            sp.edit().putBoolean(KEY_CHRISTMAS_OVERLAY, value).apply()
        }

    var aburraCamerasEnabled: Boolean
        get() = sp.getBoolean(KEY_ABURRA_CAMERAS, true)
        set(value) {
            sp.edit().putBoolean(KEY_ABURRA_CAMERAS, value).apply()
        }

    var activeAudioSource: String
        get() = sp.getString(KEY_AUDIO_SOURCE, "bt") ?: "bt"
        set(value) {
            sp.edit().putString(KEY_AUDIO_SOURCE, value).apply()
        }

    var sidebarOpacityPercent: Int
        get() = sp.getInt(KEY_SIDEBAR_OPACITY, 92).coerceIn(55, 100)
        set(value) {
            sp.edit().putInt(KEY_SIDEBAR_OPACITY, value.coerceIn(55, 100)).apply()
        }

    companion object {
        private const val KEY_THEME = "theme_id"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_AUTO_START = "auto_start_boot"
        private const val KEY_AUTO_OPEN_APP = "auto_open_app_boot"
        private const val KEY_OVERLAY_SPEED = "overlay_show_speed"
        private const val KEY_SPEED_LIMIT = "speed_limit_kmh"
        private const val KEY_MAP_STYLE = "map_style_key"
        private const val KEY_MAP_HEADING_UP = "map_heading_up"
        private const val KEY_MAP_3D_ENABLED = "map_3d_enabled"
        private const val KEY_MAP_3D_BUILDINGS = "map_3d_buildings"
        private const val KEY_NAV_IN_MINIMAP = "nav_in_minimap"
        private const val KEY_VOICE_PERSONA = "voice_persona_key"
        private const val KEY_BT_STRATEGY = "bt_strategy"
        private const val KEY_HOME_ADDR = "home_address"
        private const val KEY_WORK_ADDR = "work_address"
        private const val KEY_FAV_LABEL = "fav_label"
        private const val KEY_FAV_ADDR = "fav_address"
        private const val KEY_FAVORITES_JSON = "favorites_list_json"
        private const val KEY_GPS_ALERTS_JSON = "gps_alerts_json"
        private const val KEY_LAST_LAT = "last_lat"
        private const val KEY_LAST_LON = "last_lon"
        private const val KEY_WEATHER_LABEL = "weather_label"
        private const val KEY_WEATHER_TS = "weather_ts"
        private const val KEY_CUSTOM_BT_PKG = "custom_bt_package"
        private const val KEY_CUSTOM_RADIO_PKG = "custom_radio_package"
        private const val KEY_CHRISTMAS_OVERLAY = "christmas_overlay_enabled"
        private const val KEY_ABURRA_CAMERAS = "aburra_cameras_enabled"
        private const val KEY_AUDIO_SOURCE = "active_audio_source"
        private const val KEY_SIDEBAR_OPACITY = "sidebar_opacity"
        private const val KEY_DEFAULTS_V5_SEEDED = "defaults_v5_seeded"
    }
}

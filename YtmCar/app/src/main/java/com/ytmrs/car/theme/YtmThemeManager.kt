package com.ytmrs.car.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.json.JSONObject

/**
 * Parses and applies all 30 real `assets/themes/presets/<id>.json` theme presets from `ytm-rs`
 * (`ytm-rs`, `Apple Music`, `Material 3`, `Spicy`, `Spinning Record`, `reCover`, `Burn`, `Expressive`, etc.).
 */
data class YtmThemePreset(
    val id: String,
    val name: String,
    val blurb: String,
    val creators: String,
    val fixedAccentColor: Int?, // null = follow cover art accent
    val bgMode: String, // "kawarp", "cover_static", "accent_gradient", "solid", "cover_fullbleed"
    val solidColor: Int,
    val npDim: Float,
    val scrimAlpha: Float,
    val saturation: Float,
    val animSpeed: Float,
    val coverRadiusDp: Float,
    val isSpinningRecord: Boolean,
    val spinSecs: Float,
    val fullbleedLeftCover: Boolean,
    val lyricsAlign: String, // "left", "center", "right"
    val lyricsFont: String,
    val lyricsDimAlpha: Float,
    val titleAlign: String,
    val showTitleUnderCover: Boolean,
    val barRadiusDp: Float,
    val barFloating: Boolean,
    val cardRadiusDp: Float
)

class YtmThemeManager(private val context: Context) {

    private val presets = LinkedHashMap<String, YtmThemePreset>()

    init {
        loadBundledPresets()
    }

    private fun loadBundledPresets() {
        val files = runCatching { context.assets.list("themes/presets") }.getOrNull() ?: emptyArray()
        val parsed = mutableListOf<YtmThemePreset>()
        for (fileName in files) {
            if (!fileName.endsWith(".json")) continue
            runCatching {
                val jsonText = context.assets.open("themes/presets/$fileName").bufferedReader().use { it.readText() }
                parsed.add(parsePreset(JSONObject(jsonText), fileName.removeSuffix(".json")))
            }
        }
        // Put flagship ytm-rs themes first in the gallery, then alphabetical
        val featuredOrder = listOf(
            "ytm-rs", "apple-music", "material3", "spicy-for-ytm",
            "spinning-record", "recover-theme", "apple-music-v3", "burn", "expressive", "fluent"
        )
        parsed.sortWith(compareBy<YtmThemePreset> {
            val idx = featuredOrder.indexOf(it.id)
            if (idx >= 0) idx else 100
        }.thenBy { it.name.lowercase() })

        for (p in parsed) {
            presets[p.id] = p
        }
    }

    fun allPresets(): List<YtmThemePreset> = presets.values.toList()

    fun getPreset(id: String): YtmThemePreset =
        presets[id] ?: presets["ytm-rs"] ?: presets.values.first()

    fun loadPreviewCover(id: String): Bitmap? = runCatching {
        context.assets.open("themes/covers/$id.jpg").use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    // Visual surface tokens matching ytm-rs/src/theme.rs
    fun baseBg(preset: YtmThemePreset, light: Boolean): Int =
        if (light) Color.rgb(246, 244, 248) else preset.solidColor

    fun sidebarBg(light: Boolean): Int =
        if (light) Color.argb(235, 238, 236, 242) else Color.argb(215, 18, 16, 22)

    fun surfaceCardBg(light: Boolean): Int =
        if (light) Color.argb(235, 255, 255, 255) else Color.argb(180, 28, 25, 34)

    fun playerBarBg(preset: YtmThemePreset, light: Boolean): Int =
        if (light) Color.argb(242, 250, 249, 252)
        else if (preset.barFloating) Color.argb(215, 24, 21, 29)
        else Color.argb(235, 16, 14, 20)

    fun textPrimary(light: Boolean): Int =
        if (light) Color.rgb(22, 20, 26) else Color.rgb(242, 240, 245)

    fun textDim(light: Boolean): Int =
        if (light) Color.rgb(86, 82, 94) else Color.rgb(178, 172, 186)

    fun textFaint(light: Boolean): Int =
        if (light) Color.rgb(124, 118, 132) else Color.rgb(130, 124, 140)

    fun resolveAccent(preset: YtmThemePreset, coverAccent: Int?): Int =
        preset.fixedAccentColor ?: coverAccent ?: Color.rgb(255, 48, 72)

    private fun parsePreset(obj: JSONObject, fallbackId: String): YtmThemePreset {
        val id = obj.optString("id", fallbackId)
        val name = obj.optString("name", id)
        val blurb = obj.optString("blurb", "")
        val creatorsArr = obj.optJSONArray("creators")
        val creators = buildString {
            if (creatorsArr != null) {
                for (i in 0 until creatorsArr.length()) {
                    if (i > 0) append(", ")
                    append(creatorsArr.optString(i))
                }
            }
        }
        val accentStr = obj.optString("accent", "cover")
        val fixedAccent = if (accentStr.startsWith("#")) parseHexColor(accentStr) else null

        val bg = obj.optJSONObject("background")
        val bgMode = bg?.optString("mode", "kawarp") ?: "kawarp"
        val solidColor = parseHexColor(bg?.optString("solid", "#0c0a0e")) ?: Color.rgb(12, 10, 14)
        val npDim = bg?.optDouble("np_dim", 0.65)?.toFloat()?.coerceIn(0.15f, 1f) ?: 0.65f
        val scrim = bg?.optDouble("scrim", 0.28)?.toFloat()?.coerceIn(0f, 0.75f) ?: 0.28f
        val sat = bg?.optDouble("saturation", 1.55)?.toFloat()?.coerceIn(0.5f, 2.5f) ?: 1.55f
        val speed = bg?.optDouble("speed", 1.0)?.toFloat()?.coerceIn(0.2f, 2.5f) ?: 1.0f
        val fullbleedLeft = (bg?.has("fullscreen_fullbleed") == true) || id == "recover-theme"

        val cover = obj.optJSONObject("cover")
        val shape = cover?.optString("shape", "rounded") ?: "rounded"
        val isRecord = shape == "record" || id == "spinning-record"
        val spinSecs = cover?.optDouble("spin_secs", if (isRecord) 45.0 else 0.0)?.toFloat() ?: 0f
        val coverRadius = cover?.optDouble("radius", 12.0)?.toFloat() ?: 12f

        val lyrics = obj.optJSONObject("lyrics")
        val lyricsAlign = lyrics?.optString("align", "left") ?: "left"
        val lyricsFont = lyrics?.optString("font", "Inter") ?: "Inter"
        val lyricsDim = lyrics?.optDouble("dim_alpha", 0.26)?.toFloat()?.coerceIn(0.12f, 0.55f) ?: 0.26f

        val np = obj.optJSONObject("now_playing")
        val titleAlign = np?.optString("title_align", "left") ?: "left"
        val showTitle = np?.optBoolean("show_title", true) ?: true

        val chrome = obj.optJSONObject("chrome")
        val barRadius = chrome?.optDouble("bar_radius", 0.0)?.toFloat() ?: 0f
        val barMarginArr = chrome?.optJSONArray("bar_margin")
        val barFloating = barRadius > 4f && (barMarginArr?.optDouble(0, 0.0) ?: 0.0) > 0.0

        val app = obj.optJSONObject("app")
        val cardRadius = app?.optDouble("card_radius", 8.0)?.toFloat() ?: 8f

        return YtmThemePreset(
            id = id,
            name = name,
            blurb = blurb,
            creators = creators,
            fixedAccentColor = fixedAccent,
            bgMode = bgMode,
            solidColor = solidColor,
            npDim = npDim,
            scrimAlpha = scrim,
            saturation = sat,
            animSpeed = speed,
            coverRadiusDp = coverRadius,
            isSpinningRecord = isRecord,
            spinSecs = spinSecs,
            fullbleedLeftCover = fullbleedLeft,
            lyricsAlign = lyricsAlign,
            lyricsFont = lyricsFont,
            lyricsDimAlpha = lyricsDim,
            titleAlign = titleAlign,
            showTitleUnderCover = showTitle || !isRecord,
            barRadiusDp = barRadius,
            barFloating = barFloating,
            cardRadiusDp = cardRadius
        )
    }

    private fun parseHexColor(raw: String?): Int? {
        if (raw.isNullOrBlank() || !raw.startsWith("#")) return null
        return runCatching { Color.parseColor(raw.trim()) }.getOrNull()
    }
}

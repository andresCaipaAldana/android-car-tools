package com.ytmrs.car.theme

import android.content.Context
import android.graphics.Typeface

/**
 * Loads the exact SIL OFL & ISC `.ttf` typefaces bundled from `ytm-rs/assets/fonts/`
 * plus exact Unicode glyph constants from `ytm-rs/src/theme.rs` (`pub mod icon`).
 */
object YtmFonts {

    private val cache = HashMap<String, Typeface>()

    fun get(context: Context, assetFile: String): Typeface =
        synchronized(cache) {
            cache.getOrPut(assetFile) {
                runCatching { Typeface.createFromAsset(context.assets, "fonts/$assetFile") }
                    .getOrDefault(Typeface.DEFAULT)
            }
        }

    fun lucide(context: Context): Typeface = get(context, "lucide.ttf")

    fun uiRegular(context: Context, family: String = "Inter"): Typeface = when (familyKey(family)) {
        "dmsans" -> get(context, "DMSans-Regular.ttf")
        "googlesansflex" -> get(context, "GoogleSansFlex-Regular.ttf")
        "figtree" -> get(context, "Figtree-Regular.ttf")
        "instrumentsans" -> get(context, "InstrumentSans-Regular.ttf")
        else -> get(context, "Inter-Regular.ttf")
    }

    fun uiMedium(context: Context, family: String = "Inter"): Typeface = when (familyKey(family)) {
        "dmsans" -> get(context, "DMSans-Medium.ttf")
        "googlesansflex" -> get(context, "GoogleSansFlex-Medium.ttf")
        "figtree" -> get(context, "Figtree-Medium.ttf")
        "instrumentsans" -> get(context, "InstrumentSans-Medium.ttf")
        else -> get(context, "Inter-Medium.ttf")
    }

    fun uiSemiBold(context: Context, family: String = "Inter"): Typeface = when (familyKey(family)) {
        "dmsans" -> get(context, "DMSans-SemiBold.ttf")
        "googlesansflex" -> get(context, "GoogleSansFlex-SemiBold.ttf")
        "figtree" -> get(context, "Figtree-SemiBold.ttf")
        "instrumentsans" -> get(context, "InstrumentSans-SemiBold.ttf")
        else -> get(context, "Inter-SemiBold.ttf")
    }

    fun uiBold(context: Context, family: String = "Inter"): Typeface = when (familyKey(family)) {
        "dmsans" -> get(context, "DMSans-Bold.ttf")
        "googlesansflex" -> get(context, "GoogleSansFlex-Bold.ttf")
        "figtree" -> get(context, "Figtree-ExtraBold.ttf")
        "instrumentsans" -> get(context, "InstrumentSans-SemiBold.ttf")
        else -> get(context, "Inter-ExtraBold.ttf")
    }

    private fun familyKey(name: String): String {
        val clean = name.lowercase().replace(" ", "")
        return when {
            clean.contains("dmsans") -> "dmsans"
            clean.contains("google") -> "googlesansflex"
            clean.contains("figtree") || clean.contains("spotify") || clean.contains("circular") -> "figtree"
            clean.contains("instrument") || clean.contains("switzer") -> "instrumentsans"
            else -> "inter"
        }
    }

    /** Exact Lucide glyph codepoints from ytm-rs/src/theme.rs#L988-L1045 */
    object Icon {
        const val HOUSE = "\uE0F5"
        const val COMPASS = "\uE09B"
        const val LIBRARY = "\uE100"
        const val SEARCH = "\uE151"
        const val CHEVRON_LEFT = "\uE06E"
        const val CHEVRON_RIGHT = "\uE06F"
        const val CHEVRON_UP = "\uE070"
        const val CHEVRON_DOWN = "\uE06D"
        const val PLAY = "\uE13C"
        const val PAUSE = "\uE12E"
        const val SKIP_BACK = "\uE15F"
        const val SKIP_FORWARD = "\uE160"
        const val SHUFFLE = "\uE15E"
        const val REPEAT = "\uE146"
        const val REPEAT_1 = "\uE1FD"
        const val VOLUME_2 = "\uE1AB"
        const val VOLUME_1 = "\uE1AA"
        const val VOLUME_X = "\uE1AC"
        const val HEART = "\uE0F2"
        const val THUMBS_DOWN = "\uE189"
        const val LIST_MUSIC = "\uE2E0"
        const val MIC_VOCAL = "\uE349"
        const val X = "\uE1B2"
        const val HISTORY = "\uE1F5"
        const val TRASH_2 = "\uE18E"
        const val ELLIPSIS_VERTICAL = "\uE0B7"
        const val LIST_PLUS = "\uE23F"
        const val RADIO = "\uE142"
        const val DISC_3 = "\uE494"
        const val SETTINGS = "\uE154"
        const val MUSIC = "\uE122"
        const val SPARKLES = "\uE412"
        const val CHECK = "\uE06C"
        const val EXPAND = "\uE21A"
        const val SHRINK = "\uE220"
        const val LINK = "\uE102"
        const val DOWNLOAD = "\uE0B2"
        const val FOLDER_OPEN = "\uE247"
    }
}

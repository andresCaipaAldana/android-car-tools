package com.neondrive.car.theme

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.annotation.DrawableRes
import com.neondrive.car.R
import java.util.Calendar

enum class DriveThemeId(
    val key: String,
    val title: String,
    val subtitle: String,
    val badgeEmoji: String
) {
    CARPLAY_AUTO(
        "carplay_auto",
        "Modo Base Auto",
        "Moderno esmeralda • Día/Noche automático",
        "✦"
    ),
    CARPLAY_DARK(
        "carplay_dark",
        "Modo Base",
        "Estilo moderno oscuro con acento esmeralda",
        "✦"
    ),
    CARPLAY_LIGHT(
        "carplay_light",
        "CarPlay Día",
        "Claro translúcido de alta visibilidad",
        "☀"
    ),
    HALLOWEEN(
        "halloween",
        "Halloween",
        "Noche púrpura, luna llena y calabazas",
        "🎃"
    ),
    SNOOPY(
        "snoopy",
        "Snoopy",
        "Cómic clásico • casita roja y pajarito",
        "🎵"
    ),
    SPRING(
        "spring",
        "Primavera",
        "Flores de cerezo, pradera y mariposas",
        "🌸"
    ),
    CHRISTMAS(
        "christmas",
        "Navidad",
        "Árbol iluminado, nieve y destellos dorados",
        "🎄"
    ),
    HALO(
        "halo",
        "Halo UNSC",
        "Noble Team • HUD táctico cian y visor dorado",
        "🛡"
    );

    companion object {
        fun fromKey(key: String?): DriveThemeId =
            values().firstOrNull { it.key == key } ?: CARPLAY_DARK
    }
}

data class ThemePalette(
    val resolvedId: DriveThemeId,
    val isLight: Boolean,
    val bgStart: Int,
    val bgEnd: Int,
    val cardBg: Int,
    val cardBgSecondary: Int,
    val tileBg: Int,
    val cardStroke: Int,
    val tileStroke: Int,
    val strokeWidthDp: Float,
    val dockBgBase: Int,
    val dockStroke: Int,
    val dockActiveBg: Int,
    val dockActiveStroke: Int,
    val dockActiveTint: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accentPrimary: Int,
    val accentSecondary: Int,
    val mapsButtonBg: Int,
    val mapsButtonStroke: Int,
    val mapsButtonText: Int,
    val mapsAccent: Int,
    val searchBg: Int,
    val buttonBg: Int,
    val buttonStroke: Int,
    val buttonIconTint: Int,
    val mediaSideBg: Int,
    val mediaSideStroke: Int,
    val mediaSideTint: Int,
    val playButtonBg: Int,
    val playButtonStroke: Int,
    val playButtonTint: Int,
    val btButtonBg: Int,
    val btButtonStroke: Int,
    val btButtonText: Int,
    val badgeBg: Int,
    val badgeStroke: Int,
    val badgeText: Int,
    val badgeSymbol: String,
    @DrawableRes val artworkDrawableRes: Int?,
    @DrawableRes val stickerHome: Int?,
    @DrawableRes val stickerWork: Int?,
    @DrawableRes val stickerFav: Int?,
    @DrawableRes val stickerGas: Int?,
    @DrawableRes val musicHeaderSticker: Int?,
    val homeIconColor: Int,
    val workIconColor: Int,
    val favIconColor: Int,
    val gasIconColor: Int,
    val highlightPaletteOnDock: Boolean
)

object ThemeManager {

    fun resolve(selected: DriveThemeId): ThemePalette {
        val actual = if (selected == DriveThemeId.CARPLAY_AUTO) {
            val prefs = com.neondrive.car.NeonDriveApp.instance.prefs
            val isDay = if (prefs.hasLastLocation()) {
                com.neondrive.car.gps.SolarCalculator.isDaytime(prefs.lastLat, prefs.lastLon)
            } else {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val minute = Calendar.getInstance().get(Calendar.MINUTE)
                (hour * 60 + minute) in 360..1109
            }
            if (isDay) DriveThemeId.CARPLAY_LIGHT else DriveThemeId.CARPLAY_DARK
        } else {
            selected
        }

        return when (actual) {
            // 1. REDISEÑO BASE (ESTILO MODERNO OSCURO ESMERALDA)
            DriveThemeId.CARPLAY_DARK, DriveThemeId.CARPLAY_AUTO -> ThemePalette(
                resolvedId = DriveThemeId.CARPLAY_DARK,
                isLight = false,
                bgStart = Color.parseColor("#0D1317"),
                bgEnd = Color.parseColor("#111A1E"),
                cardBg = Color.parseColor("#EB151E23"),
                cardBgSecondary = Color.parseColor("#E61A252B"),
                tileBg = Color.parseColor("#FF202B30"),
                cardStroke = Color.parseColor("#4435C99A"),
                tileStroke = Color.parseColor("#334F6770"),
                strokeWidthDp = 1.2f,
                dockBgBase = Color.parseColor("#131B20"),
                dockStroke = Color.parseColor("#38FFFFFF"),
                dockActiveBg = Color.parseColor("#FF23B27E"),
                dockActiveStroke = Color.parseColor("#6656F0B8"),
                dockActiveTint = Color.WHITE,
                textPrimary = Color.parseColor("#F3F7F9"),
                textSecondary = Color.parseColor("#92A4AD"),
                accentPrimary = Color.parseColor("#25C18A"),
                accentSecondary = Color.parseColor("#4AD6B5"),
                mapsButtonBg = Color.parseColor("#FF24B47E"),
                mapsButtonStroke = Color.parseColor("#665AF5BC"),
                mapsButtonText = Color.WHITE,
                mapsAccent = Color.parseColor("#24B47E"),
                searchBg = Color.parseColor("#FF1F2A2F"),
                buttonBg = Color.parseColor("#FF243036"),
                buttonStroke = Color.parseColor("#2EFFFFFF"),
                buttonIconTint = Color.parseColor("#E8F1F5"),
                mediaSideBg = Color.parseColor("#FF29353C"),
                mediaSideStroke = Color.parseColor("#28FFFFFF"),
                mediaSideTint = Color.WHITE,
                playButtonBg = Color.parseColor("#FF32434A"),
                playButtonStroke = Color.parseColor("#6625C18A"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FF243036"),
                btButtonStroke = Color.parseColor("#4435C99A"),
                btButtonText = Color.parseColor("#E8F1F5"),
                badgeBg = Color.parseColor("#B819272B"),
                badgeStroke = Color.parseColor("#6635C99A"),
                badgeText = Color.parseColor("#A8F7DD"),
                badgeSymbol = "✦",
                artworkDrawableRes = null,
                stickerHome = null,
                stickerWork = null,
                stickerFav = null,
                stickerGas = null,
                musicHeaderSticker = null,
                homeIconColor = Color.parseColor("#F04E56"),
                workIconColor = Color.parseColor("#F5A623"),
                favIconColor = Color.parseColor("#F8C537"),
                gasIconColor = Color.parseColor("#2BC494"),
                highlightPaletteOnDock = false
            )

            // CARPLAY DÍA (CLARO TRANSLÚCIDO MODERNO)
            DriveThemeId.CARPLAY_LIGHT -> ThemePalette(
                resolvedId = DriveThemeId.CARPLAY_LIGHT,
                isLight = true,
                bgStart = Color.parseColor("#E4EDF7"),
                bgEnd = Color.parseColor("#F3F7FC"),
                cardBg = Color.parseColor("#F2FFFFFF"),
                cardBgSecondary = Color.parseColor("#EBF4F8FD"),
                tileBg = Color.parseColor("#FFF5F8FC"),
                cardStroke = Color.parseColor("#33122942"),
                tileStroke = Color.parseColor("#24122942"),
                strokeWidthDp = 1.2f,
                dockBgBase = Color.parseColor("#F7FAFF"),
                dockStroke = Color.parseColor("#33122942"),
                dockActiveBg = Color.parseColor("#FF007AFF"),
                dockActiveStroke = Color.parseColor("#55007AFF"),
                dockActiveTint = Color.WHITE,
                textPrimary = Color.parseColor("#131D2E"),
                textSecondary = Color.parseColor("#566982"),
                accentPrimary = Color.parseColor("#007AFF"),
                accentSecondary = Color.parseColor("#34C759"),
                mapsButtonBg = Color.parseColor("#FF24B54A"),
                mapsButtonStroke = Color.TRANSPARENT,
                mapsButtonText = Color.WHITE,
                mapsAccent = Color.parseColor("#24B54A"),
                searchBg = Color.parseColor("#FFEBF1F8"),
                buttonBg = Color.parseColor("#FFE6EEF8"),
                buttonStroke = Color.parseColor("#26122942"),
                buttonIconTint = Color.parseColor("#1A283D"),
                mediaSideBg = Color.parseColor("#FFE4ECF6"),
                mediaSideStroke = Color.parseColor("#26122942"),
                mediaSideTint = Color.parseColor("#1A283D"),
                playButtonBg = Color.parseColor("#FF007AFF"),
                playButtonStroke = Color.TRANSPARENT,
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FFE8F0FA"),
                btButtonStroke = Color.parseColor("#55007AFF"),
                btButtonText = Color.parseColor("#131D2E"),
                badgeBg = Color.parseColor("#D9FFFFFF"),
                badgeStroke = Color.parseColor("#33007AFF"),
                badgeText = Color.parseColor("#0B5ED7"),
                badgeSymbol = "☀",
                artworkDrawableRes = null,
                stickerHome = null,
                stickerWork = null,
                stickerFav = null,
                stickerGas = null,
                musicHeaderSticker = null,
                homeIconColor = Color.parseColor("#E53935"),
                workIconColor = Color.parseColor("#F59E0B"),
                favIconColor = Color.parseColor("#F5B700"),
                gasIconColor = Color.parseColor("#22A85A"),
                highlightPaletteOnDock = false
            )

            // 2. VARIACIÓN HALLOWEEN
            DriveThemeId.HALLOWEEN -> ThemePalette(
                resolvedId = DriveThemeId.HALLOWEEN,
                isLight = false,
                bgStart = Color.parseColor("#140D24"),
                bgEnd = Color.parseColor("#1F1435"),
                cardBg = Color.parseColor("#EB1E1633"),
                cardBgSecondary = Color.parseColor("#E6251B3D"),
                tileBg = Color.parseColor("#FF291F42"),
                cardStroke = Color.parseColor("#558E6AD6"),
                tileStroke = Color.parseColor("#447A5EC2"),
                strokeWidthDp = 1.3f,
                dockBgBase = Color.parseColor("#1A132C"),
                dockStroke = Color.parseColor("#4D8E6AD6"),
                dockActiveBg = Color.parseColor("#FF3B2430"),
                dockActiveStroke = Color.parseColor("#FFFF8A1F"),
                dockActiveTint = Color.parseColor("#FFFF9E40"),
                textPrimary = Color.parseColor("#FAF6FF"),
                textSecondary = Color.parseColor("#B2A4CF"),
                accentPrimary = Color.parseColor("#FF8A1F"),
                accentSecondary = Color.parseColor("#9C6BFF"),
                mapsButtonBg = Color.parseColor("#FF3C3357"),
                mapsButtonStroke = Color.parseColor("#889E8AD4"),
                mapsButtonText = Color.parseColor("#FAF6FF"),
                mapsAccent = Color.parseColor("#FF8A1F"),
                searchBg = Color.parseColor("#FF2A2142"),
                buttonBg = Color.parseColor("#FF33284F"),
                buttonStroke = Color.parseColor("#558A74BA"),
                buttonIconTint = Color.parseColor("#EFE9FA"),
                mediaSideBg = Color.parseColor("#FF342A52"),
                mediaSideStroke = Color.parseColor("#4D8D77BF"),
                mediaSideTint = Color.WHITE,
                playButtonBg = Color.parseColor("#FF4A2A34"),
                playButtonStroke = Color.parseColor("#FFFF8A1F"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FF31264D"),
                btButtonStroke = Color.parseColor("#668D77BF"),
                btButtonText = Color.parseColor("#F5EFFF"),
                badgeBg = Color.parseColor("#CC26183D"),
                badgeStroke = Color.parseColor("#CCFF8A1F"),
                badgeText = Color.parseColor("#FFBA73"),
                badgeSymbol = "🎃",
                artworkDrawableRes = R.drawable.art_halloween,
                stickerHome = R.drawable.ic_sticker_ghost,
                stickerWork = R.drawable.ic_sticker_pumpkin,
                stickerFav = R.drawable.ic_sticker_ghost,
                stickerGas = R.drawable.ic_sticker_pumpkin,
                musicHeaderSticker = null,
                homeIconColor = Color.parseColor("#9B6BFF"),
                workIconColor = Color.parseColor("#FF8A1F"),
                favIconColor = Color.parseColor("#FFC107"),
                gasIconColor = Color.parseColor("#4A9EFF"),
                highlightPaletteOnDock = true
            )

            // 3. VARIACIÓN SNOOPY (CÓMIC CLÁSICO)
            DriveThemeId.SNOOPY -> ThemePalette(
                resolvedId = DriveThemeId.SNOOPY,
                isLight = true,
                bgStart = Color.parseColor("#F7F0DB"),
                bgEnd = Color.parseColor("#EFE5C6"),
                cardBg = Color.parseColor("#FFFCF8EE"),
                cardBgSecondary = Color.parseColor("#FFFFF9E8"),
                tileBg = Color.parseColor("#FFFFFFFF"),
                cardStroke = Color.parseColor("#FFD2C4A0"),
                tileStroke = Color.parseColor("#FFE4D9BA"),
                strokeWidthDp = 1.6f,
                dockBgBase = Color.parseColor("#FDF8EA"),
                dockStroke = Color.parseColor("#FFD2C4A0"),
                dockActiveBg = Color.parseColor("#FFD3E6F8"),
                dockActiveStroke = Color.parseColor("#FF2E6DA4"),
                dockActiveTint = Color.parseColor("#FF23527C"),
                textPrimary = Color.parseColor("#1D1B18"),
                textSecondary = Color.parseColor("#6A6355"),
                accentPrimary = Color.parseColor("#D93829"),
                accentSecondary = Color.parseColor("#F7C948"),
                mapsButtonBg = Color.parseColor("#FF397EC4"),
                mapsButtonStroke = Color.parseColor("#FF2A629C"),
                mapsButtonText = Color.WHITE,
                mapsAccent = Color.parseColor("#397EC4"),
                searchBg = Color.parseColor("#FFF4EDD8"),
                buttonBg = Color.parseColor("#FFFFFBF0"),
                buttonStroke = Color.parseColor("#FF222222"),
                buttonIconTint = Color.parseColor("#1D1B18"),
                mediaSideBg = Color.parseColor("#FFF7C948"),
                mediaSideStroke = Color.parseColor("#FF1F1F1F"),
                mediaSideTint = Color.parseColor("#FF1D1B18"),
                playButtonBg = Color.parseColor("#FFD93829"),
                playButtonStroke = Color.parseColor("#FF1F1F1F"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FFFFFBF0"),
                btButtonStroke = Color.parseColor("#FF1F1F1F"),
                btButtonText = Color.parseColor("#1D1B18"),
                badgeBg = Color.parseColor("#EBFFFDF7"),
                badgeStroke = Color.parseColor("#FF1F1F1F"),
                badgeText = Color.parseColor("#1D1B18"),
                badgeSymbol = "🎵",
                artworkDrawableRes = R.drawable.art_snoopy,
                stickerHome = null,
                stickerWork = null,
                stickerFav = null,
                stickerGas = null,
                musicHeaderSticker = R.drawable.ic_snoopy_woodstock,
                homeIconColor = Color.parseColor("#D93829"),
                workIconColor = Color.parseColor("#E6A817"),
                favIconColor = Color.parseColor("#F5B800"),
                gasIconColor = Color.parseColor("#3B7DBE"),
                highlightPaletteOnDock = true
            )

            // 4. VARIACIÓN PRIMAVERA
            DriveThemeId.SPRING -> ThemePalette(
                resolvedId = DriveThemeId.SPRING,
                isLight = true,
                bgStart = Color.parseColor("#CDE3CA"),
                bgEnd = Color.parseColor("#D8EAD5"),
                cardBg = Color.parseColor("#F2F8FBF5"),
                cardBgSecondary = Color.parseColor("#F5FCFFFA"),
                tileBg = Color.parseColor("#FAFFFFFF"),
                cardStroke = Color.parseColor("#7783B880"),
                tileStroke = Color.parseColor("#5597C995"),
                strokeWidthDp = 1.4f,
                dockBgBase = Color.parseColor("#F4FAF3"),
                dockStroke = Color.parseColor("#7783B880"),
                dockActiveBg = Color.parseColor("#FFFCE2D4"),
                dockActiveStroke = Color.parseColor("#FFEF8F7E"),
                dockActiveTint = Color.parseColor("#FFD96A5B"),
                textPrimary = Color.parseColor("#233627"),
                textSecondary = Color.parseColor("#5B7560"),
                accentPrimary = Color.parseColor("#F08A8B"),
                accentSecondary = Color.parseColor("#88C284"),
                mapsButtonBg = Color.parseColor("#FF7FB778"),
                mapsButtonStroke = Color.parseColor("#665E9B57"),
                mapsButtonText = Color.WHITE,
                mapsAccent = Color.parseColor("#7FB778"),
                searchBg = Color.parseColor("#FFEBF4EA"),
                buttonBg = Color.parseColor("#FFEBF4EA"),
                buttonStroke = Color.parseColor("#5588BC84"),
                buttonIconTint = Color.parseColor("#2E4833"),
                mediaSideBg = Color.parseColor("#FF88C284"),
                mediaSideStroke = Color.parseColor("#5566A162"),
                mediaSideTint = Color.WHITE,
                playButtonBg = Color.parseColor("#FFF08B8C"),
                playButtonStroke = Color.parseColor("#55D96869"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FFF3F9F2"),
                btButtonStroke = Color.parseColor("#7783B880"),
                btButtonText = Color.parseColor("#2A4230"),
                badgeBg = Color.parseColor("#E6FFFFFF"),
                badgeStroke = Color.parseColor("#88F08B8C"),
                badgeText = Color.parseColor("#35523B"),
                badgeSymbol = "🌸",
                artworkDrawableRes = R.drawable.art_spring,
                stickerHome = R.drawable.ic_sticker_blossom,
                stickerWork = R.drawable.ic_sticker_blossom,
                stickerFav = R.drawable.ic_sticker_blossom,
                stickerGas = R.drawable.ic_sticker_leaf,
                musicHeaderSticker = null,
                homeIconColor = Color.parseColor("#E86A74"),
                workIconColor = Color.parseColor("#EAA236"),
                favIconColor = Color.parseColor("#F4C430"),
                gasIconColor = Color.parseColor("#54A89B"),
                highlightPaletteOnDock = true
            )

            // 5. VARIACIÓN NAVIDAD
            DriveThemeId.CHRISTMAS -> ThemePalette(
                resolvedId = DriveThemeId.CHRISTMAS,
                isLight = false,
                bgStart = Color.parseColor("#0B1922"),
                bgEnd = Color.parseColor("#132620"),
                cardBg = Color.parseColor("#EB13242B"),
                cardBgSecondary = Color.parseColor("#E6192E28"),
                tileBg = Color.parseColor("#FF1B3036"),
                cardStroke = Color.parseColor("#66FFD54F"),
                tileStroke = Color.parseColor("#44FFD54F"),
                strokeWidthDp = 1.4f,
                dockBgBase = Color.parseColor("#112128"),
                dockStroke = Color.parseColor("#66FFD54F"),
                dockActiveBg = Color.parseColor("#FFC62828"),
                dockActiveStroke = Color.parseColor("#FFFFD54F"),
                dockActiveTint = Color.parseColor("#FFFFF8E1"),
                textPrimary = Color.parseColor("#FFFDF5"),
                textSecondary = Color.parseColor("#B5CFC9"),
                accentPrimary = Color.parseColor("#D32F2F"),
                accentSecondary = Color.parseColor("#FFD54F"),
                mapsButtonBg = Color.parseColor("#FF2E8B57"),
                mapsButtonStroke = Color.parseColor("#88FFD54F"),
                mapsButtonText = Color.WHITE,
                mapsAccent = Color.parseColor("#2E8B57"),
                searchBg = Color.parseColor("#FF1C3238"),
                buttonBg = Color.parseColor("#FF1F3834"),
                buttonStroke = Color.parseColor("#55FFD54F"),
                buttonIconTint = Color.parseColor("#FFFDF5"),
                mediaSideBg = Color.parseColor("#FF1F3A32"),
                mediaSideStroke = Color.parseColor("#66FFD54F"),
                mediaSideTint = Color.parseColor("#FFFDF5"),
                playButtonBg = Color.parseColor("#FFC62828"),
                playButtonStroke = Color.parseColor("#FFFFD54F"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FF1C3334"),
                btButtonStroke = Color.parseColor("#66FFD54F"),
                btButtonText = Color.parseColor("#FFFDF5"),
                badgeBg = Color.parseColor("#CC14292B"),
                badgeStroke = Color.parseColor("#CCFFD54F"),
                badgeText = Color.parseColor("#FFE082"),
                badgeSymbol = "🎄",
                artworkDrawableRes = R.drawable.art_christmas,
                stickerHome = R.drawable.ic_sticker_ornament,
                stickerWork = R.drawable.ic_sticker_snowflake,
                stickerFav = R.drawable.ic_sticker_gift,
                stickerGas = R.drawable.ic_sticker_snowflake,
                musicHeaderSticker = null,
                homeIconColor = Color.parseColor("#EF5350"),
                workIconColor = Color.parseColor("#FFD54F"),
                favIconColor = Color.parseColor("#FFCA28"),
                gasIconColor = Color.parseColor("#4CAF50"),
                highlightPaletteOnDock = true
            )

            // 6. VARIACIÓN HALO REACH (UNSC TACTICAL HUD)
            DriveThemeId.HALO -> ThemePalette(
                resolvedId = DriveThemeId.HALO,
                isLight = false,
                bgStart = Color.parseColor("#0B1116"),
                bgEnd = Color.parseColor("#111B24"),
                cardBg = Color.parseColor("#EE121C25"),
                cardBgSecondary = Color.parseColor("#E817232E"),
                tileBg = Color.parseColor("#FF192632"),
                cardStroke = Color.parseColor("#6638BDF8"),
                tileStroke = Color.parseColor("#4438BDF8"),
                strokeWidthDp = 1.4f,
                dockBgBase = Color.parseColor("#101922"),
                dockStroke = Color.parseColor("#5938BDF8"),
                dockActiveBg = Color.parseColor("#FF1F2E28"),
                dockActiveStroke = Color.parseColor("#FFF5A623"),
                dockActiveTint = Color.parseColor("#FFF5A623"),
                textPrimary = Color.parseColor("#EEF6FB"),
                textSecondary = Color.parseColor("#8FA9BC"),
                accentPrimary = Color.parseColor("#38BDF8"),
                accentSecondary = Color.parseColor("#F5A623"),
                mapsButtonBg = Color.parseColor("#FF3E503B"),
                mapsButtonStroke = Color.parseColor("#9938BDF8"),
                mapsButtonText = Color.parseColor("#F2FAFF"),
                mapsAccent = Color.parseColor("#38BDF8"),
                searchBg = Color.parseColor("#FF192631"),
                buttonBg = Color.parseColor("#FF192632"),
                buttonStroke = Color.parseColor("#5538BDF8"),
                buttonIconTint = Color.parseColor("#E6F4FC"),
                mediaSideBg = Color.parseColor("#FF192632"),
                mediaSideStroke = Color.parseColor("#5538BDF8"),
                mediaSideTint = Color.WHITE,
                playButtonBg = Color.parseColor("#FF20303D"),
                playButtonStroke = Color.parseColor("#FFF5A623"),
                playButtonTint = Color.WHITE,
                btButtonBg = Color.parseColor("#FF1A2834"),
                btButtonStroke = Color.parseColor("#6638BDF8"),
                btButtonText = Color.parseColor("#E8F6FF"),
                badgeBg = Color.parseColor("#CC0D1822"),
                badgeStroke = Color.parseColor("#BB38BDF8"),
                badgeText = Color.parseColor("#F7C96E"),
                badgeSymbol = "🛡",
                artworkDrawableRes = R.drawable.art_halo,
                stickerHome = null,
                stickerWork = null,
                stickerFav = null,
                stickerGas = null,
                musicHeaderSticker = R.drawable.ic_halo_unsc,
                homeIconColor = Color.parseColor("#38BDF8"),
                workIconColor = Color.parseColor("#4B5D46"),
                favIconColor = Color.parseColor("#F5A623"),
                gasIconColor = Color.parseColor("#38BDF8"),
                highlightPaletteOnDock = true
            )
        }
    }

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun makeBackgroundGradient(palette: ThemePalette): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(palette.bgStart, palette.bgEnd)
        )
    }

    fun makeCardDrawable(
        context: Context,
        palette: ThemePalette,
        cornerDp: Float = 20f,
        secondary: Boolean = false
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerDp).toFloat()
            setColor(if (secondary) palette.cardBgSecondary else palette.cardBg)
            setStroke(dp(context, palette.strokeWidthDp), palette.cardStroke)
        }
    }

    fun makeBorderOverlay(
        context: Context,
        strokeColor: Int,
        strokeDp: Float,
        cornerDp: Float = 20f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerDp).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(context, strokeDp), strokeColor)
        }
    }

    fun makeDockDrawable(
        context: Context,
        palette: ThemePalette,
        opacityPercent: Int,
        cornerDp: Float = 18f
    ): GradientDrawable {
        val alpha = ((opacityPercent / 100f) * 255).toInt().coerceIn(135, 255)
        val colorWithAlpha = Color.argb(
            alpha,
            Color.red(palette.dockBgBase),
            Color.green(palette.dockBgBase),
            Color.blue(palette.dockBgBase)
        )
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerDp).toFloat()
            setColor(colorWithAlpha)
            setStroke(dp(context, palette.strokeWidthDp), palette.dockStroke)
        }
    }

    fun makePillButton(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0f,
        cornerDp: Float = 14f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, cornerDp).toFloat()
            setColor(fillColor)
            if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
                setStroke(dp(context, strokeDp), strokeColor)
            }
        }
    }

    fun makeCircleButton(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
                setStroke(dp(context, strokeDp), strokeColor)
            }
        }
    }
}

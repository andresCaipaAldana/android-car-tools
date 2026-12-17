package com.ytmrs.car.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import com.ytmrs.car.data.YtmLibraryStore
import com.ytmrs.car.theme.YtmFonts
import com.ytmrs.car.theme.YtmThemeManager
import com.ytmrs.car.theme.YtmThemePreset

/**
 * Interactive 30-Theme Gallery & Appearance Settings Dialog using the real preview covers
 * from `ytm-rs/assets/themes/covers/<id>.jpg` (`themes-grid.webp` 1:1).
 */
object ThemeStoreDialog {

    private val FONTS = listOf("Theme", "Inter", "DM Sans", "Google Sans Flex", "Figtree", "Instrument Sans")

    fun show(
        context: Context,
        themeManager: YtmThemeManager,
        libraryStore: YtmLibraryStore,
        onChanged: () -> Unit
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 19, 28))
                cornerRadius = 16f * density
                setStroke(dp(1), Color.argb(45, 255, 255, 255))
            }
        }

        // Header Row: Title + Dark/Light switch + Close button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "Apariencia y 30 Temas de ytm-rs"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiBold(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(title)

        val modeBtn = TextView(context).apply {
            text = if (libraryStore.lightMode) "☀ Modo Claro" else "🌙 Modo Oscuro"
            textSize = 12.5f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiSemiBold(context)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = pillDrawable(Color.argb(40, 255, 255, 255), 16f * density)
            setOnClickListener {
                libraryStore.lightMode = !libraryStore.lightMode
                text = if (libraryStore.lightMode) "☀ Modo Claro" else "🌙 Modo Oscuro"
                onChanged()
            }
        }
        header.addView(modeBtn)

        val closeBtn = TextView(context).apply {
            text = YtmFonts.Icon.X
            typeface = YtmFonts.lucide(context)
            textSize = 17f
            setTextColor(Color.rgb(190, 185, 200))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(10) }
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(closeBtn)
        root.addView(header)

        // Font selector chips row
        val fontRowScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }
        val fontRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val fontLabel = TextView(context).apply {
            text = "Fuente:"
            textSize = 12.5f
            setTextColor(Color.rgb(175, 170, 186))
            typeface = YtmFonts.uiMedium(context)
            setPadding(0, 0, dp(10), 0)
        }
        fontRow.addView(fontLabel)

        fun refreshFontChips() {
            fontRow.removeViews(1, fontRow.childCount - 1)
            val curFont = libraryStore.fontChoice
            for (fName in FONTS) {
                val active = curFont.equals(fName, ignoreCase = true)
                val chip = TextView(context).apply {
                    text = if (fName == "Theme") "Del tema" else fName
                    textSize = 12f
                    typeface = YtmFonts.uiSemiBold(context, if (fName == "Theme") "Inter" else fName)
                    setTextColor(if (active) Color.rgb(18, 16, 22) else Color.rgb(232, 228, 238))
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = pillDrawable(
                        if (active) Color.WHITE else Color.argb(32, 255, 255, 255),
                        14f * density
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener {
                        libraryStore.fontChoice = fName
                        refreshFontChips()
                        onChanged()
                    }
                }
                fontRow.addView(chip)
            }
        }
        refreshFontChips()
        fontRowScroll.addView(fontRow)
        root.addView(fontRowScroll)

        // 3-Column Grid of all 30 Themes with their bundled preview cover JPEGs!
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(370))
        }
        val gridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val presets = themeManager.allPresets()
        val cols = 3
        var rowLayout: LinearLayout? = null

        for ((idx, preset) in presets.withIndex()) {
            if (idx % cols == 0) {
                rowLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                }
                gridContainer.addView(rowLayout)
            }
            val card = buildThemeCard(context, themeManager, preset, libraryStore.themeId == preset.id, density) {
                libraryStore.themeId = preset.id
                onChanged()
                dialog.dismiss()
            }
            rowLayout?.addView(card)
        }
        // Pad remaining empty columns in last row so weights match
        val rem = presets.size % cols
        if (rem != 0 && rowLayout != null) {
            repeat(cols - rem) {
                rowLayout.addView(Space(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(10), 1f).apply { marginStart = dp(5); marginEnd = dp(5) }
                })
            }
        }

        scroll.addView(gridContainer)
        root.addView(scroll)

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((context.resources.displayMetrics.widthPixels * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun buildThemeCard(
        context: Context,
        themeManager: YtmThemeManager,
        preset: YtmThemePreset,
        isSelected: Boolean,
        density: Float,
        onSelect: () -> Unit
    ): LinearLayout {
        val dp = { v: Int -> (v * density).toInt() }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5)
                marginEnd = dp(5)
            }
            setPadding(dp(8), dp(8), dp(8), dp(10))
            background = GradientDrawable().apply {
                setColor(if (isSelected) Color.argb(65, 255, 48, 72) else Color.argb(26, 255, 255, 255))
                cornerRadius = 12f * density
                setStroke(
                    dp(if (isSelected) 2 else 1),
                    if (isSelected) Color.rgb(255, 68, 92) else Color.argb(36, 255, 255, 255)
                )
            }
            setOnClickListener { onSelect() }
        }

        val previewImg = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96))
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(preset.solidColor)
            themeManager.loadPreviewCover(preset.id)?.let { setImageBitmap(it) }
        }
        card.addView(previewImg)

        val nameRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(7), dp(2), 0)
        }
        val nameTv = TextView(context).apply {
            text = if (isSelected) "✓ ${preset.name}" else preset.name
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiBold(context)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        nameRow.addView(nameTv)
        card.addView(nameRow)

        val blurbTv = TextView(context).apply {
            text = preset.blurb.ifBlank { "Tema oficial de ytm-rs" }
            textSize = 11f
            setTextColor(Color.rgb(174, 168, 184))
            typeface = YtmFonts.uiRegular(context)
            maxLines = 2
            setPadding(dp(2), dp(2), dp(2), 0)
        }
        card.addView(blurbTv)
        return card
    }

    private fun pillDrawable(color: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx
        }
}

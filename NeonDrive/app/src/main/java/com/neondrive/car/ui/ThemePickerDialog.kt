package com.neondrive.car.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.R
import com.neondrive.car.overlay.CarDockOverlayService
import com.neondrive.car.theme.DriveThemeId
import com.neondrive.car.theme.ThemeManager

object ThemePickerDialog {

    fun show(context: Context, onThemeChanged: () -> Unit) {
        val prefs = NeonDriveApp.instance.prefs
        val currentPalette = ThemeManager.resolve(prefs.themeId)

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_themes, null)
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = view.findViewById<LinearLayout>(R.id.dialogThemesRoot)
        root.background = ThemeManager.makeCardDrawable(context, currentPalette, cornerDp = 22f)

        view.findViewById<TextView>(R.id.tvThemesDialogTitle).setTextColor(currentPalette.textPrimary)
        view.findViewById<TextView>(R.id.tvThemesDialogSub).setTextColor(currentPalette.textSecondary)

        val container = view.findViewById<LinearLayout>(R.id.themesListContainer)

        // Superimposable Christmas Mode Banner Toggle (layers over Halo, Snoopy, or ANY theme!)
        val dp = { v: Float -> ThemeManager.dp(context, v) }
        val xmasBanner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        val xmasEmoji = TextView(context).apply {
            text = "🎄"
            textSize = 22f
            setPadding(0, 0, dp(10f), 0)
        }
        val xmasTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val xmasTitle = TextView(context).apply {
            text = "Capa Navideña Superpuesta (Halo / Snoopy / Todos)"
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#FFFDF5"))
        }
        val xmasSub = TextView(context).apply {
            text = "Agrega nieve animada, guirnaldas con luces, gorro de Santa y trineo sobre tu tema actual"
            textSize = 11f
            setTextColor(Color.parseColor("#D5E8DF"))
        }
        xmasTextCol.addView(xmasTitle)
        xmasTextCol.addView(xmasSub)

        val xmasPill = TextView(context).apply {
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }

        fun styleXmasBanner() {
            val active = prefs.christmasOverlayEnabled
            xmasBanner.background = ThemeManager.makePillButton(
                context,
                fillColor = if (active) Color.parseColor("#FF183A28") else Color.parseColor("#FF1A252E"),
                strokeColor = if (active) Color.parseColor("#FFFFD54F") else Color.parseColor("#55E53935"),
                strokeDp = if (active) 2.0f else 1.2f,
                cornerDp = 15f
            )
            xmasPill.text = if (active) "ACTIVO ✓" else "Activar ❄"
            xmasPill.background = ThemeManager.makePillButton(
                context,
                fillColor = if (active) Color.parseColor("#FFD32F2F") else Color.parseColor("#FF2A3A47"),
                strokeColor = if (active) Color.parseColor("#FFFFD54F") else Color.parseColor("#44FFFFFF"),
                strokeDp = 1.2f,
                cornerDp = 11f
            )
            xmasPill.setTextColor(Color.WHITE)
        }
        styleXmasBanner()

        xmasBanner.addView(xmasEmoji)
        xmasBanner.addView(xmasTextCol)
        xmasBanner.addView(xmasPill)
        xmasBanner.setOnClickListener {
            prefs.christmasOverlayEnabled = !prefs.christmasOverlayEnabled
            styleXmasBanner()
            CarDockOverlayService.refreshTheme(context)
            onThemeChanged()
        }
        container.addView(xmasBanner)

        val themes = DriveThemeId.values()

        // Arrange in 2 columns for wide car landscape screens
        var i = 0
        while (i < themes.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = ThemeManager.dp(context, 8f)
                }
            }

            val first = themes[i]
            row.addView(buildThemeTile(context, first, prefs.themeId == first, addEndMargin = true) {
                prefs.themeId = first
                CarDockOverlayService.refreshTheme(context)
                onThemeChanged()
                dialog.dismiss()
            })

            if (i + 1 < themes.size) {
                val second = themes[i + 1]
                row.addView(buildThemeTile(context, second, prefs.themeId == second, addEndMargin = false) {
                    prefs.themeId = second
                    CarDockOverlayService.refreshTheme(context)
                    onThemeChanged()
                    dialog.dismiss()
                })
            } else {
                // Empty spacer so last item keeps balanced width
                row.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }

            container.addView(row)
            i += 2
        }

        dialog.show()
        val width = (context.resources.displayMetrics.widthPixels * 0.78f).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun buildThemeTile(
        context: Context,
        themeId: DriveThemeId,
        selected: Boolean,
        addEndMargin: Boolean,
        onClick: () -> Unit
    ): View {
        val preview = ThemeManager.resolve(themeId)
        val dp = { v: Float -> ThemeManager.dp(context, v) }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (addEndMargin) marginEnd = dp(8f)
            }
            background = ThemeManager.makePillButton(
                context,
                fillColor = preview.bgStart,
                strokeColor = if (selected) preview.accentPrimary else preview.cardStroke,
                strokeDp = if (selected) 2.5f else 1.2f,
                cornerDp = 16f
            )
            setOnClickListener { onClick() }
        }

        val badge: View = when (themeId) {
            DriveThemeId.SNOOPY -> android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_snoopy_profile)
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(dp(42f), dp(42f)).apply { marginEnd = dp(10f) }
                background = ThemeManager.makeCircleButton(context, preview.dockActiveBg, preview.dockActiveStroke, 1.3f)
            }
            DriveThemeId.HALO -> android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_halo_spartan)
                scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(dp(42f), dp(42f)).apply { marginEnd = dp(10f) }
                background = ThemeManager.makeCircleButton(context, preview.dockActiveBg, preview.dockActiveStroke, 1.3f)
            }
            else -> TextView(context).apply {
                text = themeId.badgeEmoji
                textSize = 22f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(42f), dp(42f)).apply {
                    marginEnd = dp(10f)
                }
                background = ThemeManager.makeCircleButton(context, preview.cardBg, preview.cardStroke, 1f)
                setTextColor(preview.textPrimary)
            }
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val title = TextView(context).apply {
            text = if (selected) "${themeId.title}  ✓" else themeId.title
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(preview.textPrimary)
            maxLines = 1
        }

        val sub = TextView(context).apply {
            text = themeId.subtitle
            textSize = 11f
            setTextColor(preview.textSecondary)
            maxLines = 1
        }

        // Mini color swatch dots
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4f)
            }
        }
        val swatchColors = intArrayOf(preview.accentPrimary, preview.accentSecondary, preview.mapsAccent)
        for (c in swatchColors) {
            swatchRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10f), dp(10f)).apply {
                    marginEnd = dp(5f)
                }
                background = ThemeManager.makeCircleButton(context, c)
            })
        }

        textCol.addView(title)
        textCol.addView(sub)
        textCol.addView(swatchRow)

        card.addView(badge)
        card.addView(textCol)
        return card
    }
}

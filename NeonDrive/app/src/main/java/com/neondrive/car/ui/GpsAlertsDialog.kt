package com.neondrive.car.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.location.Location
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.data.GpsAlertPoint
import com.neondrive.car.data.SpeedCameraCatalog
import com.neondrive.car.gps.CarGpsManager
import com.neondrive.car.theme.ThemeManager
import java.util.Locale
import java.util.UUID

object GpsAlertsDialog {

    fun show(context: Context, onChanged: () -> Unit) {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)
        val dp = { v: Float -> ThemeManager.dp(context, v) }

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
            background = ThemeManager.makeCardDrawable(context, palette, cornerDp = 22f)
        }

        val tvTitle = TextView(context).apply {
            text = "⚠ Alertas GPS de 1 toque (aviso a 300 m)"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        }
        val tvSub = TextView(context).apply {
            text = "Marca tu ubicación actual sin internet; NeonDrive te avisará 300 m antes al volver a pasar."
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(2f), 0, dp(10f))
        }
        root.addView(tvTitle)
        root.addView(tvSub)

        // 4 instant save buttons
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12f) }
        }

        val presets = listOf(
            Triple("fotomulta", "📷 Fotomulta", Color.parseColor("#E53935")),
            Triple("resalto", "〰 Resalto", Color.parseColor("#F59E0B")),
            Triple("peaje", "🛣 Peaje", Color.parseColor("#2563EB")),
            Triple("peligro", "⚠ Peligro", Color.parseColor("#D97706"))
        )

        val listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Toggle banner for 99 preloaded official Valle de Aburrá ANSV speed cameras
        val allCams = SpeedCameraCatalog.getAllCameras(context)
        val aburraRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        val aburraTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvAburraTitle = TextView(context).apply {
            text = "📷 Fotomultas Valle de Aburrá (${allCams.size} cámaras ANSV)"
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        }
        val tvAburraSub = TextView(context).apply {
            text = "Medellín, Sabaneta, Envigado, Itagüí, Bello, Caldas, Rionegro • 100% offline"
            textSize = 10.8f
            setTextColor(palette.textSecondary)
        }
        aburraTextCol.addView(tvAburraTitle)
        aburraTextCol.addView(tvAburraSub)

        val btnAburraToggle = TextView(context).apply {
            textSize = 11.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
        }
        fun styleAburraToggle() {
            val active = prefs.aburraCamerasEnabled
            aburraRow.background = ThemeManager.makePillButton(
                context,
                fillColor = palette.tileBg,
                strokeColor = if (active) Color.parseColor("#CCE53935") else palette.tileStroke,
                strokeDp = if (active) 1.5f else 1.1f,
                cornerDp = 13f
            )
            btnAburraToggle.text = if (active) "ACTIVAS ✓" else "Desactivadas"
            btnAburraToggle.background = ThemeManager.makePillButton(
                context,
                fillColor = if (active) Color.parseColor("#FFE53935") else palette.buttonBg,
                strokeColor = if (active) Color.parseColor("#FFFFCDD2") else palette.buttonStroke,
                strokeDp = 1f,
                cornerDp = 10f
            )
            btnAburraToggle.setTextColor(if (active) Color.WHITE else palette.textSecondary)
        }
        styleAburraToggle()
        aburraRow.addView(aburraTextCol)
        aburraRow.addView(btnAburraToggle)

        fun renderList() {
            listContainer.removeAllViews()
            val saved = prefs.getGpsAlerts()
            val snap = CarGpsManager.snapshot
            val distBuf = FloatArray(1)

            if (saved.isNotEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Tus alertas personales (${saved.size})"
                    textSize = 11.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(palette.accentPrimary)
                    setPadding(dp(2f), 0, 0, dp(5f))
                })
                for (a in saved) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(6f) }
                        background = ThemeManager.makePillButton(context, palette.tileBg, palette.tileStroke, 1.1f, 12f)
                    }
                    val distText = if (snap.hasFix && !snap.lat.isNaN()) {
                        Location.distanceBetween(snap.lat, snap.lon, a.lat, a.lon, distBuf)
                        val d = distBuf[0]
                        if (d < 1000f) "a ${d.toInt()} m" else String.format(Locale.US, "a %.1f km", d / 1000f)
                    } else {
                        String.format(Locale.US, "%.4f, %.4f", a.lat, a.lon)
                    }
                    val tvInfo = TextView(context).apply {
                        text = "${a.emoji} ${a.label}   •   $distText"
                        textSize = 13f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(palette.textPrimary)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val btnDel = TextView(context).apply {
                        text = "✕"
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#FF6B6B"))
                        layoutParams = LinearLayout.LayoutParams(dp(34f), dp(32f))
                        background = ThemeManager.makePillButton(context, palette.buttonBg, palette.buttonStroke, 1f, 9f)
                        setOnClickListener {
                            prefs.saveGpsAlerts(prefs.getGpsAlerts().filterNot { it.id == a.id })
                            CarGpsManager.refreshAlertsCheck()
                            renderList()
                            onChanged()
                        }
                    }
                    row.addView(tvInfo)
                    row.addView(btnDel)
                    listContainer.addView(row)
                }
            }

            // Show closest 6 preloaded Valle de Aburrá cameras sorted by live GPS distance!
            if (prefs.aburraCamerasEnabled && allCams.isNotEmpty()) {
                val refLat = if (!snap.lat.isNaN()) snap.lat else if (prefs.hasLastLocation()) prefs.lastLat else 6.1515
                val refLon = if (!snap.lon.isNaN()) snap.lon else if (prefs.hasLastLocation()) prefs.lastLon else -75.6164
                val closest = allCams.map { cam ->
                    Location.distanceBetween(refLat, refLon, cam.lat, cam.lon, distBuf)
                    cam to distBuf[0]
                }.sortedBy { it.second }.take(6)

                listContainer.addView(TextView(context).apply {
                    text = "📍 Fotomultas oficiales más cercanas a ti"
                    textSize = 11.5f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor("#FFFF6B6B"))
                    setPadding(dp(2f), dp(4f), 0, dp(5f))
                })
                for ((cam, dist) in closest) {
                    val distLabel = if (dist < 1000f) "a ${dist.toInt()} m" else String.format(Locale.US, "a %.1f km", dist / 1000f)
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(5f) }
                        background = ThemeManager.makePillButton(context, palette.tileBg, palette.tileStroke, 1f, 11f)
                    }
                    val tvCam = TextView(context).apply {
                        text = "📷 ${cam.label}"
                        textSize = 12f
                        setTextColor(palette.textPrimary)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val tvDist = TextView(context).apply {
                        text = distLabel
                        textSize = 11.5f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(palette.accentPrimary)
                        setPadding(dp(8f), 0, 0, 0)
                    }
                    row.addView(tvCam)
                    row.addView(tvDist)
                    listContainer.addView(row)
                }
            } else if (saved.isEmpty()) {
                listContainer.addView(TextView(context).apply {
                    text = "Sin alertas activas. Activa las fotomultas del Valle de Aburrá arriba o marca un punto con 1 toque."
                    textSize = 12.5f
                    setTextColor(palette.textSecondary)
                    gravity = Gravity.CENTER
                    setPadding(dp(12f), dp(22f), dp(12f), dp(22f))
                })
            }
        }

        aburraRow.setOnClickListener {
            prefs.aburraCamerasEnabled = !prefs.aburraCamerasEnabled
            styleAburraToggle()
            CarGpsManager.refreshAlertsCheck()
            renderList()
            onChanged()
        }

        presets.forEachIndexed { idx, (cat, label, color) ->
            val btn = TextView(context).apply {
                text = label
                textSize = 12.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(8f), dp(11f), dp(8f), dp(11f))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < presets.size - 1) marginEnd = dp(7f)
                }
                background = ThemeManager.makePillButton(context, color, cornerDp = 12f)
                setOnClickListener {
                    val snap = CarGpsManager.snapshot
                    val lat = if (!snap.lat.isNaN()) snap.lat else prefs.lastLat
                    val lon = if (!snap.lon.isNaN()) snap.lon else prefs.lastLon
                    if (lat.isNaN() || lon.isNaN()) {
                        Toast.makeText(
                            context,
                            "Esperando señal GPS del radio para guardar esta alerta",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                    val count = prefs.getGpsAlerts().count { it.category == cat } + 1
                    val cleanName = label.substringAfter(" ")
                    val point = GpsAlertPoint(
                        id = UUID.randomUUID().toString(),
                        label = "$cleanName #$count",
                        category = cat,
                        lat = lat,
                        lon = lon
                    )
                    prefs.saveGpsAlerts(prefs.getGpsAlerts() + point)
                    CarGpsManager.refreshAlertsCheck()
                    renderList()
                    onChanged()
                    Toast.makeText(context, "Guardada: ${point.label} ✓", Toast.LENGTH_SHORT).show()
                }
            }
            quickRow.addView(btn)
        }
        root.addView(quickRow)
        root.addView(aburraRow)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(210f)
            )
            addView(listContainer)
        }
        root.addView(scroll)

        renderList()
        dialog.setContentView(root)
        dialog.show()
        val width = (context.resources.displayMetrics.widthPixels * 0.72f).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)
    }
}

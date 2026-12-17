package com.neondrive.car.ui

import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.data.FavoritePlace
import com.neondrive.car.maps.MapsLauncher
import com.neondrive.car.theme.ThemeManager
import java.util.UUID

object FavoritesDialog {

    fun show(
        context: Context,
        onChanged: () -> Unit,
        onNavigate: ((FavoritePlace) -> Unit)? = null
    ) {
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

        // Header row with title + "+ Agregar" button
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(context).apply {
            text = "★ Direcciones Favoritas"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
        }
        val tvSub = TextView(context).apply {
            text = "Toca cualquier lugar para trazar la ruta al instante"
            textSize = 11.5f
            setTextColor(palette.textSecondary)
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvSub)

        val btnAdd = TextView(context).apply {
            text = "+ Agregar dirección"
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.mapsButtonText)
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = ThemeManager.makePillButton(
                context,
                fillColor = palette.mapsButtonBg,
                strokeColor = palette.mapsButtonStroke,
                strokeDp = if (palette.mapsButtonStroke != Color.TRANSPARENT) 1.2f else 0f,
                cornerDp = 14f
            )
        }
        header.addView(titleCol)
        header.addView(btnAdd)
        root.addView(header)

        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(270f)
            )
            addView(listContainer)
        }
        root.addView(scroll)

        fun renderList() {
            listContainer.removeAllViews()
            val items = prefs.getFavorites()
            if (items.isEmpty()) {
                val empty = TextView(context).apply {
                    text = "Aún no tienes direcciones secundarias guardadas.\nToca «+ Agregar dirección» arriba para guardar sitios como Gym, Casa de mamá, Centro comercial, etc."
                    textSize = 13f
                    setTextColor(palette.textSecondary)
                    gravity = Gravity.CENTER
                    setPadding(dp(16f), dp(40f), dp(16f), dp(40f))
                }
                listContainer.addView(empty)
                return
            }

            for (place in items) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f), dp(10f), dp(10f), dp(10f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8f) }
                    background = ThemeManager.makePillButton(
                        context,
                        fillColor = palette.tileBg,
                        strokeColor = palette.tileStroke,
                        strokeDp = 1.2f,
                        cornerDp = 14f
                    )
                    setOnClickListener {
                        dialog.dismiss()
                        if (onNavigate != null) {
                            onNavigate(place)
                        } else {
                            MapsLauncher.navigateTo(context, place.address)
                        }
                    }
                }

                val star = TextView(context).apply {
                    text = "★"
                    textSize = 18f
                    setTextColor(palette.favIconColor)
                    setPadding(0, 0, dp(10f), 0)
                }

                val info = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8f)
                    }
                }
                val tvName = TextView(context).apply {
                    text = place.name
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(palette.textPrimary)
                    maxLines = 1
                }
                val tvAddr = TextView(context).apply {
                    text = place.address
                    textSize = 12f
                    setTextColor(palette.textSecondary)
                    maxLines = 1
                }
                info.addView(tvName)
                info.addView(tvAddr)

                val btnEdit = TextView(context).apply {
                    text = "✎"
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setTextColor(palette.textPrimary)
                    layoutParams = LinearLayout.LayoutParams(dp(38f), dp(36f)).apply { marginEnd = dp(6f) }
                    background = ThemeManager.makePillButton(context, palette.buttonBg, palette.buttonStroke, 1f, 10f)
                    setOnClickListener {
                        showAddEditDialog(context, existing = place) { updated ->
                            val next = prefs.getFavorites().map { if (it.id == updated.id) updated else it }
                            prefs.saveFavorites(next)
                            renderList()
                            onChanged()
                        }
                    }
                }

                val btnDelete = TextView(context).apply {
                    text = "✕"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#FF6B6B"))
                    layoutParams = LinearLayout.LayoutParams(dp(38f), dp(36f))
                    background = ThemeManager.makePillButton(context, palette.buttonBg, palette.buttonStroke, 1f, 10f)
                    setOnClickListener {
                        val next = prefs.getFavorites().filterNot { it.id == place.id }
                        prefs.saveFavorites(next)
                        renderList()
                        onChanged()
                        Toast.makeText(context, "Eliminado: ${place.name}", Toast.LENGTH_SHORT).show()
                    }
                }

                row.addView(star)
                row.addView(info)
                row.addView(btnEdit)
                row.addView(btnDelete)
                listContainer.addView(row)
            }
        }

        btnAdd.setOnClickListener {
            showAddEditDialog(context, existing = null) { created ->
                val next = prefs.getFavorites() + created
                prefs.saveFavorites(next)
                renderList()
                onChanged()
            }
        }

        renderList()
        dialog.setContentView(root)
        dialog.show()
        val width = (context.resources.displayMetrics.widthPixels * 0.72f).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun showAddEditDialog(
        context: Context,
        existing: FavoritePlace?,
        onSaved: (FavoritePlace) -> Unit
    ) {
        val etName = EditText(context).apply {
            hint = "Nombre (ej. Gym, Casa de mamá, Centro)"
            setText(existing?.name ?: "")
            setSingleLine(true)
        }
        val etAddr = EditText(context).apply {
            hint = "Dirección o lugar en Google Maps"
            setText(existing?.address ?: "")
            setSingleLine(true)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(etName)
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(1, 16)
            })
            addView(etAddr)
        }

        AlertDialog.Builder(context)
            .setTitle(if (existing == null) "Nueva dirección favorita" else "Editar favorito")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val name = etName.text.toString().trim()
                val addr = etAddr.text.toString().trim()
                if (addr.isEmpty()) {
                    Toast.makeText(context, "Escribe una dirección válida", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                onSaved(
                    FavoritePlace(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        name = name.ifEmpty { addr.take(18) },
                        address = addr
                    )
                )
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}

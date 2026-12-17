package com.neondrive.car.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.maps.MapsLauncher
import com.neondrive.car.theme.ThemeManager

data class RecommendedPlace(
    val emoji: String,
    val name: String,
    val subtitle: String,
    val query: String,
    val openSearchInGoogleMaps: Boolean = false,
    val fixedLat: Double = Double.NaN,
    val fixedLon: Double = Double.NaN
)

object RecommendationsDialog {

    private enum class Category(val title: String) {
        MALLS("🏬 C. Comerciales"),
        SUPERMARKETS("🛒 Supermercados"),
        METRO("🚇 Metro (S→N)"),
        TOWNS("🏘 Pueblos")
    }

    private val placesByCategory: Map<Category, List<RecommendedPlace>> = mapOf(
        Category.MALLS to listOf(
            RecommendedPlace("🏬", "Mayorca Mega Plaza", "Sabaneta • Calle 51 Sur", "Centro Comercial Mayorca Sabaneta"),
            RecommendedPlace("🏬", "Viva Envigado", "Envigado • Carrera 48", "Centro Comercial Viva Envigado"),
            RecommendedPlace("🏬", "Aves María", "Sabaneta • Parque principal", "Centro Comercial Aves Maria Sabaneta"),
            RecommendedPlace("🏬", "Centro Comercial Santafé", "El Poblado • Av. El Poblado", "Centro Comercial Santafe Medellin"),
            RecommendedPlace("🏬", "Centro Comercial Oviedo", "El Poblado • Milla de Oro", "Centro Comercial Oviedo Medellin"),
            RecommendedPlace("🏬", "Parque Comercial El Tesoro", "El Poblado • Loma El Tesoro", "Parque Comercial El Tesoro Medellin"),
            RecommendedPlace("🏬", "Arkadia Centro Comercial", "Belén • Carrera 70", "Centro Comercial Arkadia Medellin"),
            RecommendedPlace("🏬", "City Plaza", "Envigado • Loma del Escobero", "City Plaza Centro Comercial Envigado"),
            RecommendedPlace("🔍", "Buscar centro comercial cercano", "Abrir búsqueda en Google Maps", "centro comercial", openSearchInGoogleMaps = true)
        ),
        Category.SUPERMARKETS to listOf(
            RecommendedPlace(
                "🛒",
                "PriceSmart Guayabal",
                "Guayabal • Cra. 70 #1-120, Medellín",
                "Cra. 70 #1-120, Guayabal, Medellín, Antioquia",
                fixedLat = 6.212186,
                fixedLon = -75.593576
            ),
            RecommendedPlace(
                "🛒",
                "Súper Mú San Marcos",
                "Envigado • Cra. 43 #32a sur 27",
                "Cra. 43 #32a sur 27, Zona 9, Envigado, Antioquia",
                fixedLat = 6.174200,
                fixedLon = -75.585300
            ),
            RecommendedPlace("🛒", "Merkepaisa Sabaneta", "Sabaneta • Cerca al parque", "Merkepaisa Sabaneta Antioquia"),
            RecommendedPlace("🛒", "Euro Supermercado Sabaneta", "Sabaneta • Av. Las Vegas", "Supermercado Euro Sabaneta"),
            RecommendedPlace("🛒", "Éxito Viva Envigado", "Envigado • Carrera 48", "Exito Viva Envigado"),
            RecommendedPlace("🛒", "Jumbo Las Vegas", "Medellín • Av. Las Vegas", "Jumbo Las Vegas Medellin"),
            RecommendedPlace("🛒", "Carulla Oviedo", "El Poblado • Carrera 43A", "Carulla Oviedo Medellin"),
            RecommendedPlace("🛒", "Tiendas D1 cercana", "Buscar en Google Maps", "Tiendas D1", openSearchInGoogleMaps = true),
            RecommendedPlace("⛽", "Gasolinera cercana", "Buscar estación de servicio", "gasolinera", openSearchInGoogleMaps = true)
        ),
        Category.METRO to listOf(
            RecommendedPlace("🚇", "1. Estación La Estrella", "Sur • Cra. 49 / Autopista Sur", "Estación La Estrella Metro Medellín", fixedLat = 6.152667, fixedLon = -75.625697),
            RecommendedPlace("🚇", "2. Estación Sabaneta", "Sabaneta • Av. Las Vegas / Cl. 67 Sur", "Estación Sabaneta Metro Medellín", fixedLat = 6.157764, fixedLon = -75.616111),
            RecommendedPlace("🚇", "3. Estación Itagüí", "Itagüí • Cra. 49 / Cl. 50 Sur", "Estación Itagüí Metro Medellín", fixedLat = 6.163001, fixedLon = -75.606585),
            RecommendedPlace("🚇", "4. Estación Envigado", "Envigado • Av. Regional / Cl. 37 Sur", "Estación Envigado Metro Medellín", fixedLat = 6.174722, fixedLon = -75.597065),
            RecommendedPlace("🚇", "5. Estación Ayurá", "Envigado • Av. Regional / Cl. 25A Sur", "Estación Ayurá Metro Medellín", fixedLat = 6.186145, fixedLon = -75.586070),
            RecommendedPlace("🚇", "6. Estación Aguacatala", "El Poblado • Cl. 12 Sur / Av. Regional", "Estación Aguacatala Metro Medellín", fixedLat = 6.194170, fixedLon = -75.581700),
            RecommendedPlace("🚇", "7. Estación Poblado", "El Poblado • Cl. 10 / Av. Regional", "Estación Poblado Metro Medellín", fixedLat = 6.211962, fixedLon = -75.578077),
            RecommendedPlace("🚇", "8. Estación Industriales", "Cl. 30 / Av. Regional • Metroplús", "Estación Industriales Metro Medellín", fixedLat = 6.230000, fixedLon = -75.575600),
            RecommendedPlace("🚇", "9. Estación Exposiciones", "Cl. 33 / Av. Regional • Plaza Mayor", "Estación Exposiciones Metro Medellín", fixedLat = 6.238462, fixedLon = -75.573571),
            RecommendedPlace("🚇", "10. Estación Alpujarra", "Cl. 41 / Av. San Juan • Centro Adm.", "Estación Alpujarra Metro Medellín", fixedLat = 6.243342, fixedLon = -75.572228),
            RecommendedPlace("🚇", "11. Estación San Antonio", "Cl. 46 / Av. Oriental • Línea B y Tranvía", "Estación San Antonio Metro Medellín", fixedLat = 6.247220, fixedLon = -75.569700),
            RecommendedPlace("🚇", "12. Estación Parque Berrío", "Centro • Cra. 51 Bolívar / Cl. 50", "Estación Parque Berrío Metro Medellín", fixedLat = 6.250278, fixedLon = -75.568333),
            RecommendedPlace("🚇", "13. Estación Prado", "Prado Centro • Cra. 51 Bolívar / Cl. 57", "Estación Prado Metro Medellín", fixedLat = 6.256940, fixedLon = -75.566100),
            RecommendedPlace("🚇", "14. Estación Hospital", "Cra. 51 Bolívar / Cl. 65 • San Vicente", "Estación Hospital Metro Medellín", fixedLat = 6.263890, fixedLon = -75.563300),
            RecommendedPlace("🚇", "15. Estación Universidad", "Cra. 53 / Cl. 73 • U. de A. / Explora", "Estación Universidad Metro Medellín", fixedLat = 6.269440, fixedLon = -75.565800),
            RecommendedPlace("🚇", "16. Estación Caribe", "Autopista Norte • Terminal del Norte", "Estación Caribe Metro Medellín", fixedLat = 6.278330, fixedLon = -75.569400),
            RecommendedPlace("🚇", "17. Estación Tricentenario", "Autopista Norte / Cl. 95", "Estación Tricentenario Metro Medellín", fixedLat = 6.290364, fixedLon = -75.564681),
            RecommendedPlace("🚇", "18. Estación Acevedo", "Autopista Norte • Metrocable K y P", "Estación Acevedo Metro Medellín", fixedLat = 6.300278, fixedLon = -75.558333),
            RecommendedPlace("🚇", "19. Estación Madera", "Bello Sur • Autopista Norte", "Estación Madera Metro Medellín", fixedLat = 6.315830, fixedLon = -75.555400),
            RecommendedPlace("🚇", "20. Estación Bello", "Bello Centro • Cra. 46 / Cl. 44", "Estación Bello Metro Medellín", fixedLat = 6.330280, fixedLon = -75.553600),
            RecommendedPlace("🚇", "21. Estación Niquía", "Norte • C.C. Puerta del Norte, Bello", "Estación Niquía Metro Medellín", fixedLat = 6.337780, fixedLon = -75.544400)
        ),
        Category.TOWNS to listOf(
            RecommendedPlace("🏔", "El Retiro", "Oriente • ~35 min por Las Palmas", "Parque Principal El Retiro Antioquia"),
            RecommendedPlace("🌲", "Santa Elena", "Miradores y silleteros • ~45 min", "Parque Principal Santa Elena Medellin"),
            RecommendedPlace("💧", "Guatapé & Piedra del Peñol", "Embalse • ~1h 50m", "Guatape Antioquia"),
            RecommendedPlace("☕", "San Antonio de Pereira", "Postres y parque • Rionegro", "San Antonio de Pereira Rionegro Antioquia"),
            RecommendedPlace("🏛", "Santa Fe de Antioquia", "Pueblo patrimonio • ~1h 15m", "Santa Fe de Antioquia"),
            RecommendedPlace("🌸", "La Ceja", "Oriente Antioqueño • ~50 min", "Parque Principal La Ceja Antioquia"),
            RecommendedPlace("🦜", "Jardín", "Suroeste cafetero • ~3h", "Jardin Antioquia"),
            RecommendedPlace("⛰", "Caldas", "Sur del Valle de Aburrá • ~20 min", "Parque Principal Caldas Antioquia"),
            RecommendedPlace("⛪", "Envigado Parque Principal", "Centro de Envigado • ~12 min", "Parque Principal de Envigado"),
            RecommendedPlace("🌴", "Sabaneta Parque Principal", "Sabaneta • ~5 min", "Parque Principal de Sabaneta")
        )
    )

    fun show(
        context: Context,
        onNavigateInApp: (query: String, label: String, fixedLat: Double, fixedLon: Double) -> Unit
    ) {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)
        val dp = { v: Float -> ThemeManager.dp(context, v) }

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = ThemeManager.makeCardDrawable(context, palette, cornerDp = 22f)
        }

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }
        val tvTitle = TextView(context).apply {
            text = "🧭 Recomendaciones"
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(context).apply {
            text = "✕"
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(34f))
            background = ThemeManager.makePillButton(context, palette.buttonBg, palette.buttonStroke, 1f, 10f)
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(tvTitle)
        header.addView(btnClose)
        root.addView(header)

        // Category tabs row
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10f) }
        }

        var selectedCategory = Category.MALLS
        val tabButtons = HashMap<Category, TextView>()
        val listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun styleTabs() {
            for ((cat, btn) in tabButtons) {
                val active = cat == selectedCategory
                btn.background = ThemeManager.makePillButton(
                    context,
                    fillColor = if (active) palette.accentPrimary else palette.buttonBg,
                    strokeColor = if (active) palette.accentSecondary else palette.tileStroke,
                    strokeDp = if (active) 1.5f else 1f,
                    cornerDp = 12f
                )
                btn.setTextColor(if (active) Color.WHITE else palette.textPrimary)
            }
        }

        fun renderPlaces() {
            listContainer.removeAllViews()
            val list = placesByCategory[selectedCategory].orEmpty()

            // Arrange in 2 columns for wide car landscape ergonomics
            var i = 0
            while (i < list.size) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8f) }
                }
                row.addView(buildPlaceTile(context, list[i], palette, addEndMargin = true) { place ->
                    dialog.dismiss()
                    if (place.openSearchInGoogleMaps) {
                        MapsLauncher.searchInGoogleMaps(context, place.query)
                    } else {
                        onNavigateInApp(place.query, place.name, place.fixedLat, place.fixedLon)
                    }
                })
                if (i + 1 < list.size) {
                    row.addView(buildPlaceTile(context, list[i + 1], palette, addEndMargin = false) { place ->
                        dialog.dismiss()
                        if (place.openSearchInGoogleMaps) {
                            MapsLauncher.searchInGoogleMaps(context, place.query)
                        } else {
                            onNavigateInApp(place.query, place.name, place.fixedLat, place.fixedLon)
                        }
                    })
                } else {
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                }
                listContainer.addView(row)
                i += 2
            }
        }

        Category.values().forEachIndexed { idx, cat ->
            val tab = TextView(context).apply {
                text = cat.title
                textSize = 11.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(6f), dp(9f), dp(6f), dp(9f))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < Category.values().size - 1) marginEnd = dp(6f)
                }
                setOnClickListener {
                    selectedCategory = cat
                    styleTabs()
                    renderPlaces()
                }
            }
            tabButtons[cat] = tab
            tabsRow.addView(tab)
        }
        root.addView(tabsRow)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(275f)
            )
            addView(listContainer)
        }
        root.addView(scroll)

        styleTabs()
        renderPlaces()

        dialog.setContentView(root)
        dialog.show()
        val width = (context.resources.displayMetrics.widthPixels * 0.80f).toInt()
        dialog.window?.setLayout(width, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun buildPlaceTile(
        context: Context,
        place: RecommendedPlace,
        palette: com.neondrive.car.theme.ThemePalette,
        addEndMargin: Boolean,
        onClick: (RecommendedPlace) -> Unit
    ): View {
        val dp = { v: Float -> ThemeManager.dp(context, v) }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11f), dp(9f), dp(10f), dp(9f))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (addEndMargin) marginEnd = dp(8f)
            }
            background = ThemeManager.makePillButton(context, palette.tileBg, palette.tileStroke, 1.1f, 14f)
            setOnClickListener { onClick(place) }
        }

        val emoji = TextView(context).apply {
            text = place.emoji
            textSize = 20f
            setPadding(0, 0, dp(9f), 0)
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvName = TextView(context).apply {
            text = place.name
            textSize = 13.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            maxLines = 1
        }
        val tvSub = TextView(context).apply {
            text = place.subtitle
            textSize = 11f
            setTextColor(palette.textSecondary)
            maxLines = 1
        }
        textCol.addView(tvName)
        textCol.addView(tvSub)
        card.addView(emoji)
        card.addView(textCol)
        return card
    }
}

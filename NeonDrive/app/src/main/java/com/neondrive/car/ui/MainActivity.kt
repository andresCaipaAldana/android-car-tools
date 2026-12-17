package com.neondrive.car.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.R
import com.neondrive.car.data.SpeedCameraCatalog
import com.neondrive.car.databinding.ActivityMainBinding
import com.neondrive.car.gps.CarGpsManager
import com.neondrive.car.gps.GpsSnapshot
import com.neondrive.car.gps.MapStyle
import com.neondrive.car.maps.MapsLauncher
import com.neondrive.car.media.BluetoothMediaController
import com.neondrive.car.media.MediaCommand
import com.neondrive.car.media.MediaStateBus
import com.neondrive.car.media.NowPlayingInfo
import com.neondrive.car.nav.NavProgress
import com.neondrive.car.nav.NavigationManager
import com.neondrive.car.overlay.CarDockOverlayService
import com.neondrive.car.theme.ChristmasOverlayView
import com.neondrive.car.theme.DriveThemeId
import com.neondrive.car.theme.ThemeManager
import com.neondrive.car.voice.VoiceNavigator
import com.neondrive.car.voice.VoicePersona
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val mainHandler = Handler(Looper.getMainLooper())

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("dd MMM", Locale("es", "ES"))

    private var askedLocationOnce = false
    private var isDownloadingOffline = false

    private val navListener: (NavProgress?) -> Unit = { prog ->
        runOnUiThread { renderNavigation(prog) }
    }

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndStatus()
            if (NeonDriveApp.instance.prefs.themeId == DriveThemeId.CARPLAY_AUTO) {
                applyTheme()
            }
            mainHandler.postDelayed(this, 15_000L)
        }
    }

    private val restoreOverlayRunnable = Runnable {
        if (!NeonDriveApp.isMainUiVisible) {
            CarDockOverlayService.setTempHiddenForHome(this, false)
        }
    }

    private val mediaListener: (NowPlayingInfo) -> Unit = { info ->
        runOnUiThread { renderNowPlaying(info) }
    }

    private val gpsListener: (GpsSnapshot) -> Unit = { snap ->
        runOnUiThread { renderGps(snap) }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            CarGpsManager.start(this)
            Toast.makeText(this, "GPS activado ✓", Toast.LENGTH_SHORT).show()
        } else {
            renderGps(CarGpsManager.snapshot)
        }
    }

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                binding.etQuickSearch.setText(spoken)
                if (NeonDriveApp.instance.prefs.navigateInMiniMap) {
                    startSmartNavigation(spoken, spoken)
                } else {
                    MapsLauncher.searchInGoogleMaps(this, spoken)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupRoundedClip(binding.mapCardContainer, 20f)
        setupRoundedClip(binding.artworkContainer, 20f)
        binding.christmasOverlayView.bindAnchors(
            ChristmasOverlayView.Anchors(
                mapCard = binding.mapCardContainer,
                artworkCard = binding.artworkContainer,
                quickCard = binding.cardQuickActions,
                alertBanner = binding.bannerNearbyAlert,
                navBanner = binding.navBannerTop,
                searchBox = binding.searchBoxContainer,
                quickAlertBtn = binding.btnQuickGpsAlert,
                dockMapsBtn = binding.btnSideMaps,
                dockThemesBtn = binding.btnSideThemes,
                dockSettingsBtn = binding.btnSideSettings
            )
        )
        setupClickListeners()
        applyTheme()
        refreshQuickDestinations()
        renderNavigation(NavigationManager.progress)

        if (CarGpsManager.hasLocationPermission(this)) {
            CarGpsManager.start(this)
        } else if (!askedLocationOnce) {
            askedLocationOnce = true
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    private fun setupRoundedClip(view: View, cornerDp: Float) {
        val radiusPx = ThemeManager.dp(this, cornerDp).toFloat()
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
        view.clipToOutline = true
    }

    override fun onResume() {
        super.onResume()
        mainHandler.removeCallbacks(restoreOverlayRunnable)
        NeonDriveApp.isMainUiVisible = true

        if (NeonDriveApp.instance.prefs.overlayEnabled && CarDockOverlayService.canDrawOverlays(this)) {
            CarDockOverlayService.startIfPermitted(this)
            CarDockOverlayService.setTempHiddenForHome(this, true)
        }

        if (CarGpsManager.hasLocationPermission(this)) {
            CarGpsManager.start(this)
        }

        updateOverlayBanner()
        refreshQuickDestinations()
        applyTheme()
        updateClockAndStatus()

        mainHandler.removeCallbacks(clockRunnable)
        mainHandler.post(clockRunnable)
        MediaStateBus.addListener(mediaListener)
        CarGpsManager.addListener(gpsListener)
        NavigationManager.addListener(navListener)
        syncMapControlsFromPrefs()
        binding.christmasOverlayView.setAnimationPaused(false)
    }

    override fun onPause() {
        super.onPause()
        binding.christmasOverlayView.setAnimationPaused(true)
        mainHandler.removeCallbacks(clockRunnable)
        MediaStateBus.removeListener(mediaListener)
        CarGpsManager.removeListener(gpsListener)
        NavigationManager.removeListener(navListener)
        NeonDriveApp.isMainUiVisible = false

        mainHandler.postDelayed(restoreOverlayRunnable, 220L)
    }

    private fun setupClickListeners() {
        binding.btnSideMaps.setOnClickListener {
            pulse(it)
            MapsLauncher.openGoogleMaps(this)
        }

        binding.btnSideBluetooth.setOnClickListener {
            pulse(it)
            CarDockOverlayService.startIfPermitted(this)
            BluetoothMediaController.launchBluetoothApp(this)
        }

        binding.btnSideThemes.setOnClickListener {
            pulse(it)
            ThemePickerDialog.show(this) { applyTheme() }
        }

        binding.btnSideApps.setOnClickListener {
            pulse(it)
            AppsDrawerDialog.show(this)
        }

        binding.btnSideSettings.setOnClickListener {
            pulse(it)
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnGrantOverlay.setOnClickListener {
            requestOverlayPermission()
        }

        // Quick Search bar (bottom-right card)
        binding.btnDoSearch.setOnClickListener {
            pulse(it)
            performMapSearch()
        }

        binding.etQuickSearch.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event != null &&
                event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_GO || isEnter) {
                performMapSearch()
                true
            } else {
                false
            }
        }

        binding.btnVoiceSearch.setOnClickListener {
            pulse(it)
            launchVoiceSearch()
        }

        // 1. Casa (preprogrammed Sabaneta, tap to navigate, long press to edit)
        binding.tileDestHome.setOnClickListener {
            pulse(it)
            val addr = NeonDriveApp.instance.prefs.homeAddress
            if (addr.isBlank()) {
                showQuickAddressDialog("Casa", addr) { saved ->
                    NeonDriveApp.instance.prefs.homeAddress = saved
                    refreshQuickDestinations()
                }
            } else {
                startSmartNavigation(addr, "Casa")
            }
        }
        binding.tileDestHome.setOnLongClickListener {
            showQuickAddressDialog("Casa", NeonDriveApp.instance.prefs.homeAddress) { saved ->
                NeonDriveApp.instance.prefs.homeAddress = saved
                refreshQuickDestinations()
            }
            true
        }

        // 2. Trabajo
        binding.tileDestWork.setOnClickListener {
            pulse(it)
            val addr = NeonDriveApp.instance.prefs.workAddress
            if (addr.isBlank()) {
                showQuickAddressDialog("Trabajo", addr) { saved ->
                    NeonDriveApp.instance.prefs.workAddress = saved
                    refreshQuickDestinations()
                }
            } else {
                startSmartNavigation(addr, "Trabajo")
            }
        }
        binding.tileDestWork.setOnLongClickListener {
            showQuickAddressDialog("Trabajo", NeonDriveApp.instance.prefs.workAddress) { saved ->
                NeonDriveApp.instance.prefs.workAddress = saved
                refreshQuickDestinations()
            }
            true
        }

        // 3. Favoritos (unlimited user-saved places)
        binding.tileDestFav.setOnClickListener {
            pulse(it)
            FavoritesDialog.show(
                context = this,
                onChanged = { refreshQuickDestinations() },
                onNavigate = { place -> startSmartNavigation(place.address, place.name) }
            )
        }

        // 4. Recomendaciones (replaces Gasolinera -> Centros Comerciales, Supermercados, Pueblos Cercanos)
        binding.tileDestRecommend.setOnClickListener {
            pulse(it)
            RecommendationsDialog.show(this) { query, label, fixedLat, fixedLon ->
                startSmartNavigation(query, label, fixedLat, fixedLon)
            }
        }

        // Circular HUD Speedometer (long press resets trip) & Road-Sign Speed Limit (tap cycles limit)
        binding.speedometerGauge.setOnLongClickListener {
            pulse(it)
            CarGpsManager.resetTrip()
            Toast.makeText(this, "Viaje reiniciado ↺", Toast.LENGTH_SHORT).show()
            true
        }
        binding.speedLimitSign.setOnClickListener {
            pulse(it)
            cycleSpeedLimit()
        }

        binding.btnQuickGpsAlert.setOnClickListener {
            pulse(it)
            if (!CarGpsManager.hasLocationPermission(this)) {
                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            } else {
                GpsAlertsDialog.show(this) {
                    renderGps(CarGpsManager.snapshot)
                    binding.miniMapView.invalidate()
                }
            }
        }

        // Full-height Live Map interactive controls
        binding.miniMapView.onPanStateChanged = { panned ->
            binding.btnMapRecenter.visibility = if (panned) View.VISIBLE else View.GONE
        }
        binding.btnMapRecenter.setOnClickListener {
            pulse(it)
            binding.miniMapView.recenter()
        }
        binding.btnMap3dToggle.setOnClickListener {
            pulse(it)
            val prefs = NeonDriveApp.instance.prefs
            prefs.map3dEnabled = !prefs.map3dEnabled
            syncMapControlsFromPrefs(animate3d = true)
            Toast.makeText(
                this,
                if (prefs.map3dEnabled) "Vista 3D Nivel 3 activada 🏙" else "Vista 2D clásica",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnMap3dToggle.setOnLongClickListener {
            val prefs = NeonDriveApp.instance.prefs
            prefs.map3dBuildingsEnabled = !prefs.map3dBuildingsEnabled
            binding.miniMapView.set3dBuildingsEnabled(prefs.map3dBuildingsEnabled)
            Toast.makeText(
                this,
                if (prefs.map3dBuildingsEnabled) "Edificios 3D activados 🏢" else "Solo perspectiva 3D (sin edificios)",
                Toast.LENGTH_SHORT
            ).show()
            true
        }
        binding.btnMapHeadingMode.setOnClickListener {
            pulse(it)
            val prefs = NeonDriveApp.instance.prefs
            prefs.mapHeadingUp = !prefs.mapHeadingUp
            syncMapControlsFromPrefs()
            Toast.makeText(
                this,
                if (prefs.mapHeadingUp) "Mapa: Rumbo arriba 🚗" else "Mapa: Norte arriba 🧭",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnMapStyleCycle.setOnClickListener {
            pulse(it)
            val prefs = NeonDriveApp.instance.prefs
            val next = MapStyle.fromKey(prefs.mapStyleKey).next()
            prefs.mapStyleKey = next.key
            syncMapControlsFromPrefs()
        }
        binding.btnMapZoomIn.setOnClickListener {
            pulse(it)
            binding.miniMapView.zoomIn()
        }
        binding.btnMapZoomOut.setOnClickListener {
            pulse(it)
            binding.miniMapView.zoomOut()
        }
        binding.btnMapOfflineSave.setOnClickListener {
            pulse(it)
            triggerOfflineZoneDownload()
        }
        binding.btnMiniMapVoice.setOnClickListener {
            pulse(it)
            cycleVoicePersonaQuick()
        }
        binding.btnNavVoicePill.setOnClickListener {
            pulse(it)
            cycleVoicePersonaQuick()
        }
        binding.btnNavHandoffGoogle.setOnClickListener {
            pulse(it)
            val route = NavigationManager.progress?.route
            if (route != null) {
                MapsLauncher.navigateTo(this, route.destinationQuery)
            } else {
                MapsLauncher.openGoogleMaps(this)
            }
        }
        binding.btnNavStop.setOnClickListener {
            pulse(it)
            NavigationManager.stopNavigation()
            Toast.makeText(this, "Navegación detenida", Toast.LENGTH_SHORT).show()
        }

        // Top artwork area or theme pill opens Theme Picker; music container absorbs accidental taps between media buttons
        binding.artworkContainer.setOnClickListener {
            ThemePickerDialog.show(this) { applyTheme() }
        }
        binding.tvActiveThemePill.setOnClickListener {
            pulse(it)
            ThemePickerDialog.show(this) { applyTheme() }
        }
        binding.cardMusic.setOnClickListener { /* keep media taps isolated from artwork theme picker */ }

        // Music Bluetooth controls
        binding.btnHomePrev.setOnClickListener {
            pulse(it)
            BluetoothMediaController.sendCommand(this, MediaCommand.PREVIOUS)
        }

        binding.btnHomePlayPause.setOnClickListener {
            pulse(it)
            BluetoothMediaController.sendCommand(this, MediaCommand.PLAY_PAUSE)
        }

        binding.btnHomeNext.setOnClickListener {
            pulse(it)
            BluetoothMediaController.sendCommand(this, MediaCommand.NEXT)
        }

        binding.btnHomeVolDown.setOnClickListener {
            pulse(it)
            BluetoothMediaController.adjustVolume(this, raise = false)
        }

        binding.btnHomeVolUp.setOnClickListener {
            pulse(it)
            BluetoothMediaController.adjustVolume(this, raise = true)
        }

        binding.btnOpenBtApp.setOnClickListener {
            pulse(it)
            CarDockOverlayService.startIfPermitted(this)
            BluetoothMediaController.launchBluetoothApp(this)
        }

        // Car Native FM/AM Radio Button (tap to open, long-press to select radio app)
        binding.btnOpenFmRadio.setOnClickListener {
            pulse(it)
            CarDockOverlayService.startIfPermitted(this)
            if (!BluetoothMediaController.launchFmRadioApp(this)) {
                showRadioAppPickerDialog()
            }
        }
        binding.btnOpenFmRadio.setOnLongClickListener {
            showRadioAppPickerDialog()
            true
        }
    }

    private fun showRadioAppPickerDialog() {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }

        if (apps.isEmpty()) {
            Toast.makeText(this, "No se encontraron apps de Radio FM instaladas", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = apps.map { "${it.loadLabel(pm)} (${it.activityInfo.packageName})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("📻 Elegir app de Radio FM del carro")
            .setItems(labels) { _, which ->
                val chosenPkg = apps[which].activityInfo.packageName
                NeonDriveApp.instance.prefs.customRadioPackage = chosenPkg
                Toast.makeText(this, "Radio FM guardada ✓", Toast.LENGTH_SHORT).show()
                CarDockOverlayService.startIfPermitted(this)
                BluetoothMediaController.launchFmRadioApp(this)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun cycleSpeedLimit() {
        val prefs = NeonDriveApp.instance.prefs
        val options = intArrayOf(40, 50, 60, 80, 100, 0)
        val idx = options.indexOf(prefs.speedLimitKmh)
        val next = options[(idx + 1) % options.size]
        prefs.speedLimitKmh = next
        renderGps(CarGpsManager.snapshot)
        Toast.makeText(
            this,
            if (next > 0) "Límite de velocidad: $next km/h" else "Alerta de velocidad desactivada",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun renderGps(snap: GpsSnapshot) {
        val prefs = NeonDriveApp.instance.prefs

        // Circular HUD Speedometer + Trip Computer
        val limit = prefs.speedLimitKmh
        val overLimit = limit > 0 && snap.speedKmh > limit
        val mins = snap.tripDurationSec / 60L
        val secs = snap.tripDurationSec % 60L
        val tripText = String.format(Locale.US, "%.1f km • %02d:%02d", snap.tripDistanceKm, mins, secs)
        binding.speedometerGauge.updateTelemetry(snap.speedKmh, limit, tripText)

        // Round White Traffic Speed Limit Sign with Red Ring
        if (limit > 0) {
            binding.tvSignLimitNum.text = limit.toString()
            binding.tvSignLimitUnit.text = "km/h"
            if (overLimit) {
                binding.speedLimitSign.background = ThemeManager.makeCircleButton(
                    this,
                    fillColor = Color.parseColor("#FFFF3B30"),
                    strokeColor = Color.WHITE,
                    strokeDp = 2.6f
                )
                binding.tvSignLimitNum.setTextColor(Color.WHITE)
                binding.tvSignLimitUnit.setTextColor(Color.WHITE)
            } else {
                binding.speedLimitSign.background = ThemeManager.makeCircleButton(
                    this,
                    fillColor = Color.parseColor("#FCFFFFFF"),
                    strokeColor = Color.parseColor("#FFD32F2F"),
                    strokeDp = 3.8f
                )
                binding.tvSignLimitNum.setTextColor(Color.parseColor("#111111"))
                binding.tvSignLimitUnit.setTextColor(Color.parseColor("#333333"))
            }
        } else {
            binding.tvSignLimitNum.text = "OFF"
            binding.tvSignLimitUnit.text = "límite"
            binding.speedLimitSign.background = ThemeManager.makeCircleButton(
                this,
                fillColor = Color.parseColor("#E6F2F2F2"),
                strokeColor = Color.parseColor("#FF7A8691"),
                strokeDp = 3.0f
            )
            binding.tvSignLimitNum.setTextColor(Color.parseColor("#444444"))
            binding.tvSignLimitUnit.setTextColor(Color.parseColor("#666666"))
        }

        // Compass & Altitude pill under circular gauge
        binding.tvHudCompass.text = if (snap.hasAltitude) {
            "🧭 ${snap.compassLabel} • ${snap.altitudeMeters}m"
        } else {
            "🧭 ${snap.compassLabel}"
        }

        // Satellite status pill (idle top-left)
        binding.tvHudSatStatus.text = when {
            !snap.hasPermission -> "🛰 Sin GPS"
            snap.hasFix -> "🛰 ${if (snap.satellitesUsed > 0) "${snap.satellitesUsed} sat" else "GPS OK"}"
            else -> "🛰 Busc…"
        }

        // Quick mark GPS alert pill (shows official Valle de Aburrá cameras + user custom alerts)
        val alertCount = prefs.getGpsAlerts().size
        val camCount = SpeedCameraCatalog.getActiveCameras(this, prefs.aburraCamerasEnabled).size
        binding.btnQuickGpsAlert.text = when {
            !snap.hasPermission -> "🛰 Activar permiso GPS"
            camCount > 0 && alertCount > 0 -> "📷 $camCount cámaras + $alertCount"
            camCount > 0 -> "📷 $camCount fotomultas • + Marcar"
            else -> "⚠ Marcar alerta GPS ($alertCount)"
        }

        // Weather badge on left sidebar + idle footer summary
        if (snap.weatherLabel.isNotBlank()) {
            binding.tvHomeWeather.text = snap.weatherLabel
            binding.tvHomeWeather.visibility = View.VISIBLE
            if (NavigationManager.progress == null) {
                binding.tvNavEtaSummary.text = "${snap.weatherLabel}  •  Listo para navegar"
            }
        } else {
            binding.tvHomeWeather.visibility = View.GONE
            if (NavigationManager.progress == null) {
                binding.tvNavEtaSummary.text = "Listo para navegar • Toca un destino"
            }
        }

        // Live full-height map update
        binding.miniMapView.updateLocation(snap.lat, snap.lon, snap.bearingDeg, snap.hasFix)

        // 300m Proximity Alert Banner across top
        val nearby = snap.nearbyAlert
        if (nearby != null) {
            binding.bannerNearbyAlert.visibility = View.VISIBLE
            binding.tvNearbyAlertText.text =
                "${nearby.alert.emoji} ${nearby.alert.label} a ${nearby.distanceMeters} m"
        } else {
            binding.bannerNearbyAlert.visibility = View.GONE
        }
        binding.christmasOverlayView.invalidate()
    }

    private fun hideKeyboard() {
        try {
            binding.etQuickSearch.clearFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(binding.etQuickSearch.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    private fun startSmartNavigation(
        query: String,
        label: String,
        fixedLat: Double = Double.NaN,
        fixedLon: Double = Double.NaN
    ) {
        hideKeyboard()
        val prefs = NeonDriveApp.instance.prefs
        if (!prefs.navigateInMiniMap) {
            MapsLauncher.navigateTo(this, query)
            return
        }

        val snap = CarGpsManager.snapshot
        val originLat = if (!snap.lat.isNaN()) snap.lat else if (prefs.hasLastLocation()) prefs.lastLat else 6.1515
        val originLon = if (!snap.lon.isNaN()) snap.lon else if (prefs.hasLastLocation()) prefs.lastLon else -75.6164

        binding.miniMapView.recenter()
        Toast.makeText(this, "Calculando ruta hacia $label…", Toast.LENGTH_SHORT).show()

        NavigationManager.startRouteToQuery(
            originLat = originLat,
            originLon = originLon,
            destinationQuery = query,
            displayName = label,
            fixedLat = fixedLat,
            fixedLon = fixedLon,
            onError = { msg ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            },
            onStarted = {
                binding.miniMapView.recenter()
            }
        )
    }

    private fun renderNavigation(prog: NavProgress?) {
        binding.miniMapView.setActiveRoute(prog?.route)
        val topControlsLp = binding.mapTopControls.layoutParams as FrameLayout.LayoutParams
        if (prog == null) {
            binding.navBannerTop.visibility = View.GONE
            binding.mapTopLeftIdle.visibility = View.VISIBLE
            binding.btnNavStop.visibility = View.GONE
            binding.btnMapOfflineSave.visibility = View.VISIBLE
            topControlsLp.topMargin = ThemeManager.dp(this, 9f)
            binding.mapTopControls.layoutParams = topControlsLp

            val weather = CarGpsManager.snapshot.weatherLabel
            binding.tvNavEtaSummary.text = if (weather.isNotBlank()) {
                "$weather  •  Listo para navegar"
            } else {
                "Listo para navegar • Toca un destino"
            }
            binding.christmasOverlayView.invalidate()
            return
        }

        binding.navBannerTop.visibility = View.VISIBLE
        binding.mapTopLeftIdle.visibility = View.GONE
        binding.btnNavStop.visibility = View.VISIBLE
        binding.btnMapOfflineSave.visibility = View.GONE
        topControlsLp.topMargin = ThemeManager.dp(this, 66f)
        binding.mapTopControls.layoutParams = topControlsLp

        if (prog.arrived) {
            binding.tvNavArrow.text = "🏁"
            binding.tvNavInstruction.text = "Llegaste a ${prog.route.destinationName}"
            binding.tvNavNextDist.text = "Objetivo alcanzado"
            binding.tvNavEtaSummary.text = "Destino alcanzado ✓"
        } else {
            binding.tvNavArrow.text = prog.currentStep.arrow
            binding.tvNavInstruction.text = prog.currentStep.instructionEs
            val d = prog.distanceToNextTurnMeters
            binding.tvNavNextDist.text = if (d < 1000) "en $d m" else String.format(Locale.US, "en %.1f km", d / 1000f)
            binding.tvNavEtaSummary.text = String.format(
                Locale.US,
                "%.1f km  •  %d min  •  Llegas %s",
                prog.remainingDistanceKm,
                prog.remainingMinutes,
                prog.etaClock
            )
        }
        binding.btnNavVoicePill.text = VoiceNavigator.currentPersona().badge.substringBefore(" ")
        binding.christmasOverlayView.invalidate()
    }

    private fun syncMapControlsFromPrefs(animate3d: Boolean = false) {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)
        val style = MapStyle.fromKey(prefs.mapStyleKey)
        binding.miniMapView.setMapStyle(style)
        binding.miniMapView.setHeadingUp(prefs.mapHeadingUp)
        binding.miniMapView.set3dMode(prefs.map3dEnabled, animated = animate3d)
        binding.miniMapView.set3dBuildingsEnabled(prefs.map3dBuildingsEnabled)
        binding.btnMap3dToggle.text = if (prefs.map3dEnabled) "3D" else "2D"
        binding.btnMap3dToggle.background = ThemeManager.makePillButton(
            this,
            fillColor = if (prefs.map3dEnabled) palette.accentPrimary else withAlpha(palette.badgeBg, if (palette.isLight) 235 else 212),
            strokeColor = if (prefs.map3dEnabled) palette.accentSecondary else palette.badgeStroke,
            strokeDp = if (prefs.map3dEnabled) 1.3f else 1.15f,
            cornerDp = 11f
        )
        binding.btnMap3dToggle.setTextColor(if (prefs.map3dEnabled) Color.WHITE else palette.textPrimary)
        binding.btnMapStyleCycle.text = style.shortLabel
        binding.btnMapHeadingMode.text = if (prefs.mapHeadingUp) "🚗" else "🧭"
        val persona = VoiceNavigator.currentPersona()
        binding.btnMiniMapVoice.text = persona.badge
        binding.btnNavVoicePill.text = persona.badge.substringBefore(" ")
    }

    private fun cycleVoicePersonaQuick() {
        val prefs = NeonDriveApp.instance.prefs
        val all = VoicePersona.values()
        val cur = VoicePersona.fromKey(prefs.voicePersonaKey)
        val next = all[(cur.ordinal + 1) % all.size]
        prefs.voicePersonaKey = next.key
        syncMapControlsFromPrefs()
        Toast.makeText(this, "Voz: ${next.label}", Toast.LENGTH_SHORT).show()
        VoiceNavigator.testCurrentVoice()
    }

    private fun triggerOfflineZoneDownload() {
        if (isDownloadingOffline) return
        if (!DeviceDiagnostics.isNetworkConnected(this)) {
            Toast.makeText(this, "Conecta el radio a Wi-Fi o Hotspot para descargar tu zona offline", Toast.LENGTH_LONG).show()
            return
        }
        isDownloadingOffline = true
        binding.btnMapOfflineSave.text = "⬇ 0%"
        binding.miniMapView.downloadCurrentZoneOffline(
            onProgress = { done, total ->
                val pct = ((done * 100f) / total.coerceAtLeast(1)).toInt()
                binding.btnMapOfflineSave.text = "⬇ $pct%"
            },
            onComplete = { count ->
                isDownloadingOffline = false
                binding.btnMapOfflineSave.text = "✓ Offline"
                Toast.makeText(this, "Zona guardada offline ($count mapas listos ✓)", Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun performMapSearch() {
        hideKeyboard()
        val query = binding.etQuickSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) {
            MapsLauncher.openGoogleMaps(this)
        } else if (NeonDriveApp.instance.prefs.navigateInMiniMap) {
            startSmartNavigation(query, query)
        } else {
            MapsLauncher.searchInGoogleMaps(this, query)
        }
    }

    private fun launchVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "¿A dónde quieres ir?")
        }
        try {
            voiceSearchLauncher.launch(intent)
        } catch (_: Throwable) {
            Toast.makeText(
                this,
                "Este radio no tiene búsqueda por voz instalada; usa el teclado o Google Maps",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showQuickAddressDialog(title: String, currentValue: String, onSave: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(currentValue)
            hint = "Ej: Calle 10 # 43A-30, Medellín"
            setSingleLine(true)
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(48, 24, 48, 8)
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this)
            .setTitle("Dirección para $title")
            .setMessage("Al tocar $title iniciará la ruta en el mapa. (Mantén presionado para cambiarla después).")
            .setView(wrapper)
            .setPositiveButton("Guardar") { _, _ ->
                onSave(input.text.toString().trim())
                Toast.makeText(this, "Destino $title guardado", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun requestOverlayPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Throwable) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                } catch (_: Throwable) {
                    Toast.makeText(
                        this,
                        "Ve a Ajustes → Aplicaciones → NeonDrive → Mostrar sobre otras apps",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun updateOverlayBanner() {
        val needsPerm = NeonDriveApp.instance.prefs.overlayEnabled && !CarDockOverlayService.canDrawOverlays(this)
        binding.bannerOverlayPerm.visibility = if (needsPerm) View.VISIBLE else View.GONE
    }

    private fun refreshQuickDestinations() {
        val prefs = NeonDriveApp.instance.prefs
        binding.tvDestHomeSub.text = prefs.homeAddress.ifBlank { "Guardar" }
        binding.tvDestWorkSub.text = prefs.workAddress.ifBlank { "Guardar" }
        val favCount = prefs.getFavorites().size
        binding.tvDestFavTitle.text = "Favoritos"
        binding.tvDestFavSub.text = if (favCount == 0) "Agregar +" else "$favCount ${if (favCount == 1) "sitio" else "sitios"}"
    }

    private fun updateClockAndStatus() {
        val now = Date()
        binding.tvHomeClock.text = timeFormat.format(now)
        binding.tvHomeDate.text = dateFormat.format(now).replace(".", "").lowercase()

        val palette = ThemeManager.resolve(NeonDriveApp.instance.prefs.themeId)
        val connected = DeviceDiagnostics.isNetworkConnected(this)
        binding.ivSignalBattery.setColorFilter(
            if (connected) palette.textPrimary else palette.textSecondary
        )
    }

    private fun renderNowPlaying(info: NowPlayingInfo) {
        if (info.hasTrackInfo) {
            binding.tvMusicTitle.text = info.title
            binding.tvMusicArtist.text = info.artist.ifBlank { "Reproduciendo vía Bluetooth" }
        } else {
            binding.tvMusicTitle.setText(R.string.bt_music_default_title)
            binding.tvMusicArtist.text = "iPhone • Toca para controlar"
        }
    }

    private fun bindSticker(view: ImageView, resId: Int?) {
        if (resId != null) {
            view.setImageResource(resId)
            view.visibility = View.VISIBLE
        } else {
            view.setImageDrawable(null)
            view.visibility = View.GONE
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun applyTheme() {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)

        // Root background gradient
        binding.rootContainer.background = ThemeManager.makeBackgroundGradient(palette)

        // Left integrated CarPlay dock
        binding.homeDock.background = ThemeManager.makeDockDrawable(
            this,
            palette,
            opacityPercent = 96,
            cornerDp = 18f
        )
        binding.tvHomeClock.setTextColor(palette.textPrimary)
        binding.tvHomeDate.setTextColor(palette.textSecondary)
        binding.tvHomeWeather.setTextColor(palette.accentPrimary)
        binding.ivSignalBattery.setColorFilter(palette.textSecondary)

        val isSnoopy = palette.resolvedId == DriveThemeId.SNOOPY
        val isHalo = palette.resolvedId == DriveThemeId.HALO
        val hasCustomIconKit = isSnoopy || isHalo

        when {
            isSnoopy -> {
                binding.btnSideMaps.setImageResource(R.drawable.ic_snoopy_map_pin)
                binding.btnSideBluetooth.setImageResource(R.drawable.ic_snoopy_bt)
                binding.btnSideThemes.setImageResource(R.drawable.ic_snoopy_profile)
                binding.btnSideApps.setImageResource(R.drawable.ic_snoopy_apps)
                binding.btnSideSettings.setImageResource(R.drawable.ic_snoopy_settings)
            }
            isHalo -> {
                binding.btnSideMaps.setImageResource(R.drawable.ic_halo_map_pin)
                binding.btnSideBluetooth.setImageResource(R.drawable.ic_halo_bt)
                binding.btnSideThemes.setImageResource(R.drawable.ic_halo_spartan)
                binding.btnSideApps.setImageResource(R.drawable.ic_halo_apps)
                binding.btnSideSettings.setImageResource(R.drawable.ic_halo_settings)
            }
            else -> {
                binding.btnSideMaps.setImageResource(R.drawable.ic_maps)
                binding.btnSideBluetooth.setImageResource(R.drawable.ic_bluetooth)
                binding.btnSideThemes.setImageResource(R.drawable.ic_palette)
                binding.btnSideApps.setImageResource(R.drawable.ic_apps)
                binding.btnSideSettings.setImageResource(R.drawable.ic_settings)
            }
        }

        val allDockButtons = listOf(
            binding.btnSideMaps,
            binding.btnSideBluetooth,
            binding.btnSideThemes,
            binding.btnSideApps,
            binding.btnSideSettings
        )
        val activeDockBtn = if (palette.highlightPaletteOnDock) {
            binding.btnSideThemes
        } else {
            binding.btnSideMaps
        }
        val padSide = ThemeManager.dp(this, if (hasCustomIconKit) 5f else 10f)
        for (btn in allDockButtons) {
            btn.setPadding(padSide, padSide, padSide, padSide)
            if (btn === activeDockBtn) {
                btn.background = ThemeManager.makePillButton(
                    this,
                    fillColor = palette.dockActiveBg,
                    strokeColor = palette.dockActiveStroke,
                    strokeDp = 1.6f,
                    cornerDp = 13f
                )
                if (hasCustomIconKit) btn.clearColorFilter() else btn.setColorFilter(palette.dockActiveTint)
            } else {
                btn.setBackgroundColor(Color.TRANSPARENT)
                if (hasCustomIconKit) btn.clearColorFilter() else btn.setColorFilter(palette.textSecondary)
            }
        }

        // Permission & GPS Alert Banners
        binding.bannerOverlayPerm.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.cardBg,
            strokeColor = palette.accentPrimary,
            strokeDp = 1.5f,
            cornerDp = 14f
        )
        binding.tvPermMessage.setTextColor(palette.textPrimary)
        binding.btnGrantOverlay.background = ThemeManager.makePillButton(this, palette.accentPrimary, cornerDp = 12f)
        binding.btnGrantOverlay.setTextColor(Color.WHITE)

        binding.bannerNearbyAlert.background = ThemeManager.makePillButton(
            this,
            fillColor = Color.parseColor("#E6D93829"),
            strokeColor = Color.parseColor("#FFFFD54F"),
            strokeDp = 1.6f,
            cornerDp = 14f
        )

        // ============================================================
        // LEFT-CENTER: FULL-HEIGHT LIVE MAP + CIRCULAR HUD SPEEDOMETER
        // ============================================================
        val cardFrameStroke = if (isSnoopy) Color.parseColor("#FF1F1F1F") else palette.cardStroke
        val cardFrameDp = if (isSnoopy) 1.8f else palette.strokeWidthDp
        binding.mapBorderOverlay.background = ThemeManager.makeBorderOverlay(
            this,
            strokeColor = cardFrameStroke,
            strokeDp = cardFrameDp,
            cornerDp = 20f
        )

        binding.miniMapView.setThemeStyle(
            resolvedTheme = palette.resolvedId,
            isDark = !palette.isLight,
            accent = palette.accentPrimary,
            secondary = palette.accentSecondary
        )

        binding.speedometerGauge.setStyle(
            isLight = palette.isLight,
            dockBg = palette.dockBgBase,
            borderColor = if (isSnoopy) Color.parseColor("#CC1F1F1F") else palette.cardStroke,
            accent = palette.accentPrimary,
            primaryText = palette.textPrimary,
            secondaryText = palette.textSecondary
        )

        val mapPillFill = withAlpha(palette.badgeBg, if (palette.isLight) 235 else 212)
        val mapOverlayBg = {
            ThemeManager.makePillButton(this, mapPillFill, palette.badgeStroke, 1.15f, 11f)
        }
        listOf(
            binding.tvHudSatStatus,
            binding.btnMiniMapVoice,
            binding.btnMapHeadingMode,
            binding.btnMapStyleCycle,
            binding.btnMapZoomIn,
            binding.btnMapZoomOut,
            binding.tvHudCompass,
            binding.btnMapOfflineSave
        ).forEach { v ->
            v.background = mapOverlayBg()
            v.setTextColor(palette.textPrimary)
        }

        binding.btnQuickGpsAlert.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.cardBg, if (palette.isLight) 238 else 216),
            strokeColor = palette.cardStroke,
            strokeDp = 1.2f,
            cornerDp = 12f
        )
        binding.btnQuickGpsAlert.setTextColor(palette.textPrimary)

        binding.btnMapRecenter.background = ThemeManager.makePillButton(this, palette.accentPrimary, cornerDp = 11f)
        binding.btnMapRecenter.setTextColor(Color.WHITE)

        binding.navBannerTop.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.cardBg, if (palette.isLight) 244 else 224),
            strokeColor = palette.accentPrimary,
            strokeDp = 1.5f,
            cornerDp = 14f
        )
        binding.tvNavArrow.setTextColor(palette.accentPrimary)
        binding.tvNavInstruction.setTextColor(palette.textPrimary)
        binding.tvNavNextDist.setTextColor(if (palette.isLight) palette.accentPrimary else palette.accentSecondary)
        binding.btnNavVoicePill.background = ThemeManager.makePillButton(this, palette.buttonBg, palette.buttonStroke, 1f, 9f)
        binding.btnNavVoicePill.setTextColor(palette.textPrimary)

        binding.navFooterBar.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.cardBg, if (palette.isLight) 244 else 226),
            strokeColor = palette.cardStroke,
            strokeDp = 1.2f,
            cornerDp = 13f
        )
        binding.tvNavEtaSummary.setTextColor(palette.textPrimary)
        binding.btnNavHandoffGoogle.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.mapsButtonBg,
            strokeColor = palette.mapsButtonStroke,
            strokeDp = if (palette.mapsButtonStroke != Color.TRANSPARENT) 1.1f else 0f,
            cornerDp = 9f
        )
        binding.btnNavHandoffGoogle.setTextColor(palette.mapsButtonText)
        binding.btnNavStop.background = ThemeManager.makePillButton(this, Color.parseColor("#DDFF3B30"), cornerDp = 9f)
        binding.btnNavStop.setTextColor(Color.WHITE)

        // ============================================================
        // TOP-RIGHT: FUSED HERO ARTWORK + TRANSLUCENT GLASS MUSIC CARD
        // ============================================================
        val xmasOverlay = prefs.christmasOverlayEnabled
        binding.christmasOverlayView.setFestiveEnabled(xmasOverlay)
        binding.speedometerGauge.setChristmasMode(xmasOverlay)
        binding.miniMapView.setChristmasMode(xmasOverlay)

        val artRes = if (isHalo && xmasOverlay) {
            R.drawable.art_halo_christmas
        } else {
            palette.artworkDrawableRes
        }
        if (artRes != null) {
            binding.themeArtworkView.visibility = View.GONE
            binding.ivThemePhoto.setImageResource(artRes)
            binding.ivThemePhoto.visibility = View.VISIBLE
        } else {
            binding.ivThemePhoto.setImageDrawable(null)
            binding.ivThemePhoto.visibility = View.GONE
            binding.themeArtworkView.setLightMode(palette.isLight)
            binding.themeArtworkView.visibility = View.VISIBLE
        }

        // Smooth translucent vertical scrim so artwork shines at top & blends into frosted glass behind controls
        val glassMidAlpha = if (palette.isLight) 210 else 192
        val glassBottomAlpha = if (palette.isLight) 244 else 232
        binding.musicGlassScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(palette.cardBg, glassMidAlpha),
                withAlpha(palette.cardBg, glassBottomAlpha)
            )
        )
        binding.cardMusic.background = null

        binding.artworkBorderOverlay.background = ThemeManager.makeBorderOverlay(
            this,
            strokeColor = cardFrameStroke,
            strokeDp = cardFrameDp,
            cornerDp = 20f
        )

        val basePillLabel = if (prefs.themeId == DriveThemeId.CARPLAY_AUTO) {
            "${palette.badgeSymbol} ${if (palette.isLight) "CarPlay Día" else "Modo Base"}"
        } else {
            "${prefs.themeId.badgeEmoji} ${prefs.themeId.title}"
        }
        val pillLabel = if (xmasOverlay && prefs.themeId != DriveThemeId.CHRISTMAS) {
            "$basePillLabel • ¡Feliz Navidad!"
        } else {
            basePillLabel
        }
        binding.tvActiveThemePill.text = pillLabel
        binding.tvActiveThemePill.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.badgeBg,
            strokeColor = palette.badgeStroke,
            strokeDp = 1.2f,
            cornerDp = 14f
        )
        binding.tvActiveThemePill.setTextColor(palette.badgeText)

        val showMusicSquare = palette.resolvedId == DriveThemeId.CARPLAY_DARK ||
            palette.resolvedId == DriveThemeId.CARPLAY_LIGHT ||
            palette.resolvedId == DriveThemeId.CHRISTMAS
        if (showMusicSquare) {
            binding.ivMusicBadge.visibility = View.VISIBLE
            binding.ivMusicBadge.background = ThemeManager.makePillButton(
                this,
                fillColor = withAlpha(palette.buttonBg, 200),
                strokeColor = palette.cardStroke,
                strokeDp = 1f,
                cornerDp = 10f
            )
            binding.ivMusicBadge.setColorFilter(palette.accentPrimary)
        } else {
            binding.ivMusicBadge.visibility = View.GONE
        }

        bindSticker(
            binding.ivMusicNotesSticker,
            when {
                isSnoopy -> R.drawable.ic_snoopy_notes
                isHalo -> R.drawable.ic_halo_waves
                else -> null
            }
        )
        bindSticker(binding.ivMusicHeaderSticker, palette.musicHeaderSticker)

        binding.tvMusicTitle.setTextColor(palette.textPrimary)
        binding.tvMusicArtist.setTextColor(palette.textSecondary)

        val mediaPad = ThemeManager.dp(this, if (isHalo) 6f else 10f)
        val mediaStrokeDp = if (isSnoopy) 1.6f else 1.25f
        val glassBtnAlpha = if (isSnoopy) 242 else if (palette.isLight) 225 else 178
        val glassPlayAlpha = if (isSnoopy) 246 else if (isHalo) 186 else 208

        val playFillColor = if (isHalo) {
            Color.argb(glassPlayAlpha, 128, 86, 30) // Warm amber visor glass glow matching mockup!
        } else {
            withAlpha(palette.playButtonBg, glassPlayAlpha)
        }

        binding.btnHomePrev.setPadding(mediaPad, mediaPad, mediaPad, mediaPad)
        binding.btnHomePrev.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_prev
            isHalo -> R.drawable.ic_halo_prev
            else -> R.drawable.ic_prev
        })
        binding.btnHomePrev.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.mediaSideBg, glassBtnAlpha),
            strokeColor = palette.mediaSideStroke,
            strokeDp = mediaStrokeDp,
            cornerDp = 11f
        )
        if (hasCustomIconKit) binding.btnHomePrev.clearColorFilter() else binding.btnHomePrev.setColorFilter(palette.mediaSideTint)

        binding.btnHomePlayPause.setPadding(mediaPad, mediaPad, mediaPad, mediaPad)
        binding.btnHomePlayPause.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_pause
            isHalo -> R.drawable.ic_halo_pause
            else -> R.drawable.ic_pause_clean
        })
        binding.btnHomePlayPause.background = ThemeManager.makePillButton(
            this,
            fillColor = playFillColor,
            strokeColor = palette.playButtonStroke,
            strokeDp = if (palette.playButtonStroke != Color.TRANSPARENT) 1.7f else 0f,
            cornerDp = 11f
        )
        if (isHalo) binding.btnHomePlayPause.clearColorFilter() else binding.btnHomePlayPause.setColorFilter(palette.playButtonTint)

        binding.btnHomeNext.setPadding(mediaPad, mediaPad, mediaPad, mediaPad)
        binding.btnHomeNext.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_next
            isHalo -> R.drawable.ic_halo_next
            else -> R.drawable.ic_next
        })
        binding.btnHomeNext.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.mediaSideBg, glassBtnAlpha),
            strokeColor = palette.mediaSideStroke,
            strokeDp = mediaStrokeDp,
            cornerDp = 11f
        )
        if (hasCustomIconKit) binding.btnHomeNext.clearColorFilter() else binding.btnHomeNext.setColorFilter(palette.mediaSideTint)

        val volPad = ThemeManager.dp(this, if (isHalo) 4f else 7f)
        val volStrokeDp = if (isSnoopy) 1.5f else 1.2f

        binding.btnHomeVolDown.setPadding(volPad, volPad, volPad, volPad)
        binding.btnHomeVolDown.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_vol_down
            isHalo -> R.drawable.ic_halo_vol_down
            else -> R.drawable.ic_vol_down
        })
        binding.btnHomeVolDown.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.buttonBg, glassBtnAlpha),
            strokeColor = palette.buttonStroke,
            strokeDp = volStrokeDp,
            cornerDp = 10f
        )
        if (hasCustomIconKit) binding.btnHomeVolDown.clearColorFilter() else binding.btnHomeVolDown.setColorFilter(palette.buttonIconTint)

        binding.btnHomeVolUp.setPadding(volPad, volPad, volPad, volPad)
        binding.btnHomeVolUp.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_vol_up
            isHalo -> R.drawable.ic_halo_vol_up
            else -> R.drawable.ic_vol_up
        })
        binding.btnHomeVolUp.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.buttonBg, glassBtnAlpha),
            strokeColor = palette.buttonStroke,
            strokeDp = volStrokeDp,
            cornerDp = 10f
        )
        if (hasCustomIconKit) binding.btnHomeVolUp.clearColorFilter() else binding.btnHomeVolUp.setColorFilter(palette.buttonIconTint)

        binding.btnOpenBtApp.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.btButtonBg, glassBtnAlpha),
            strokeColor = palette.btButtonStroke,
            strokeDp = volStrokeDp,
            cornerDp = 10f
        )
        when {
            isSnoopy -> {
                binding.ivBtRadioIcon.setImageResource(R.drawable.ic_snoopy_bt_radio)
                binding.ivBtRadioIcon.visibility = View.VISIBLE
            }
            isHalo -> {
                binding.ivBtRadioIcon.setImageResource(R.drawable.ic_halo_bt_radio)
                binding.ivBtRadioIcon.visibility = View.VISIBLE
            }
            else -> {
                binding.ivBtRadioIcon.visibility = View.GONE
            }
        }
        binding.tvOpenBtApp.setTextColor(palette.btButtonText)

        binding.btnOpenFmRadio.background = ThemeManager.makePillButton(
            this,
            fillColor = withAlpha(palette.btButtonBg, glassBtnAlpha),
            strokeColor = palette.btButtonStroke,
            strokeDp = volStrokeDp,
            cornerDp = 10f
        )
        binding.ivFmRadioIcon.setColorFilter(if (isSnoopy) palette.textPrimary else palette.accentPrimary)
        binding.tvOpenFmRadio.setTextColor(palette.btButtonText)

        // ============================================================
        // BOTTOM-RIGHT: 4 QUICK SHORTCUTS + SLIM SEARCH BAR CARD
        // ============================================================
        binding.cardQuickActions.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.cardBg,
            strokeColor = cardFrameStroke,
            strokeDp = cardFrameDp,
            cornerDp = 20f
        )

        binding.searchBoxContainer.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.searchBg,
            strokeColor = palette.tileStroke,
            strokeDp = 1.15f,
            cornerDp = 12f
        )
        binding.ivSearchLeading.setColorFilter(palette.textSecondary)
        binding.etQuickSearch.setTextColor(palette.textPrimary)
        binding.etQuickSearch.setHintTextColor(palette.textSecondary)
        binding.btnVoiceSearch.setColorFilter(palette.textSecondary)
        binding.searchDivider.setBackgroundColor(palette.tileStroke)
        binding.btnDoSearch.setColorFilter(palette.textSecondary)

        val destIconSizePx = ThemeManager.dp(this, when {
            isHalo -> 34f
            isSnoopy -> 32f
            else -> 24f
        })
        val recIconSizePx = ThemeManager.dp(this, if (hasCustomIconKit) 28f else 24f)

        val tileConfigs = listOf(
            Triple(binding.tileDestHome, binding.ivDestHome to palette.homeIconColor, binding.ivStickerHome to palette.stickerHome),
            Triple(binding.tileDestWork, binding.ivDestWork to palette.workIconColor, binding.ivStickerWork to palette.stickerWork),
            Triple(binding.tileDestFav, binding.ivDestFav to palette.favIconColor, binding.ivStickerFav to palette.stickerFav),
            Triple(binding.tileDestRecommend, binding.ivDestRec to palette.gasIconColor, binding.ivStickerRec to palette.stickerGas)
        )
        val snoopyMainIcons = intArrayOf(
            R.drawable.ic_snoopy_home,
            R.drawable.ic_snoopy_work,
            R.drawable.ic_snoopy_fav,
            R.drawable.ic_recommendations
        )
        val haloMainIcons = intArrayOf(
            R.drawable.ic_halo_home,
            R.drawable.ic_halo_work,
            R.drawable.ic_halo_fav,
            R.drawable.ic_recommendations
        )
        val standardMainIcons = intArrayOf(
            R.drawable.ic_house,
            R.drawable.ic_work,
            R.drawable.ic_star,
            R.drawable.ic_recommendations
        )

        tileConfigs.forEachIndexed { idx, (tile, iconPair, stickerPair) ->
            tile.background = ThemeManager.makePillButton(
                this,
                fillColor = palette.tileBg,
                strokeColor = palette.tileStroke,
                strokeDp = if (hasCustomIconKit) 1.25f else 1.1f,
                cornerDp = 14f
            )
            val iconView = iconPair.first
            val targetPx = if (idx == 3) recIconSizePx else destIconSizePx
            val lp = iconView.layoutParams
            if (lp.width != targetPx || lp.height != targetPx) {
                lp.width = targetPx
                lp.height = targetPx
                iconView.layoutParams = lp
            }
            when {
                idx == 3 -> {
                    iconView.setImageResource(R.drawable.ic_recommendations)
                    iconView.setColorFilter(iconPair.second)
                }
                isSnoopy -> {
                    iconView.setImageResource(snoopyMainIcons[idx])
                    iconView.clearColorFilter()
                }
                isHalo -> {
                    iconView.setImageResource(haloMainIcons[idx])
                    iconView.clearColorFilter()
                }
                else -> {
                    iconView.setImageResource(standardMainIcons[idx])
                    iconView.setColorFilter(iconPair.second)
                }
            }
            bindSticker(stickerPair.first, stickerPair.second)
        }
        listOf(binding.tvDestHomeTitle, binding.tvDestWorkTitle, binding.tvDestFavTitle, binding.tvDestRecTitle)
            .forEach { it.setTextColor(palette.textPrimary) }
        listOf(binding.tvDestHomeSub, binding.tvDestWorkSub, binding.tvDestFavSub, binding.tvDestRecSub)
            .forEach { it.setTextColor(palette.textSecondary) }

        // Refresh GPS & navigation overlays for the active theme
        syncMapControlsFromPrefs()
        renderGps(CarGpsManager.snapshot)
    }

    private fun pulse(v: View) {
        v.animate().cancel()
        v.scaleX = 0.92f
        v.scaleY = 0.92f
        v.animate().scaleX(1f).scaleY(1f).setDuration(100L).start()
    }
}

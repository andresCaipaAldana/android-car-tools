package com.neondrive.car.ui

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.databinding.ActivitySettingsBinding
import com.neondrive.car.gps.CarGpsManager
import com.neondrive.car.media.BluetoothMediaController
import com.neondrive.car.media.BtControlStrategy
import com.neondrive.car.media.MediaCommand
import com.neondrive.car.media.MediaStateBus
import com.neondrive.car.overlay.CarDockOverlayService
import com.neondrive.car.theme.ThemeManager
import com.neondrive.car.voice.VoiceNavigator
import com.neondrive.car.voice.VoicePersona

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val mainHandler = Handler(Looper.getMainLooper())

    private val restoreOverlayRunnable = Runnable {
        if (!NeonDriveApp.isMainUiVisible) {
            CarDockOverlayService.setTempHiddenForHome(this, false)
        }
    }

    private val gpsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            CarGpsManager.start(this)
            Toast.makeText(this, "GPS activado ✓", Toast.LENGTH_SHORT).show()
        }
        refreshPermissionButtons()
        binding.tvDiagnostics.text = DeviceDiagnostics.buildSummary(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        loadValues()
        setupListeners()
        applyTheme()
        buildBtCalibratorRows()
    }

    override fun onResume() {
        super.onResume()
        mainHandler.removeCallbacks(restoreOverlayRunnable)
        NeonDriveApp.isMainUiVisible = true
        CarDockOverlayService.setTempHiddenForHome(this, true)
        refreshPermissionButtons()
        refreshSpeedLimitLabel()
        binding.tvDiagnostics.text = DeviceDiagnostics.buildSummary(this)
    }

    override fun onPause() {
        super.onPause()
        NeonDriveApp.isMainUiVisible = false
        mainHandler.postDelayed(restoreOverlayRunnable, 220L)
    }

    private fun loadValues() {
        val prefs = NeonDriveApp.instance.prefs
        binding.swAutoOpenApp.isChecked = prefs.autoOpenAppOnBoot
        binding.swOverlayEnabled.isChecked = prefs.overlayEnabled
        binding.swAutoStart.isChecked = prefs.autoStartOnBoot
        binding.swNavInMiniMap.isChecked = prefs.navigateInMiniMap
        binding.swOverlaySpeed.isChecked = prefs.showSpeedOnOverlay
        binding.seekOpacity.progress = (prefs.sidebarOpacityPercent - 55).coerceIn(0, 45)
        binding.tvOpacityLabel.text = "Opacidad barra lateral: ${prefs.sidebarOpacityPercent}%"

        binding.etAddrHome.setText(prefs.homeAddress)
        binding.etAddrWork.setText(prefs.workAddress)
        refreshSpeedLimitLabel()
        refreshVoiceLabel()
    }

    private fun refreshVoiceLabel() {
        val persona = VoiceNavigator.currentPersona()
        binding.tvVoicePersonaLabel.text = "Voz: ${persona.label}"
    }

    private fun refreshSpeedLimitLabel() {
        val limit = NeonDriveApp.instance.prefs.speedLimitKmh
        binding.tvSpeedLimitLabel.text = if (limit > 0) {
            "Alerta límite de velocidad: $limit km/h"
        } else {
            "Alerta límite de velocidad: Desactivada"
        }
    }

    private fun setupListeners() {
        val prefs = NeonDriveApp.instance.prefs

        binding.btnSettingsBack.setOnClickListener { finish() }

        binding.btnSettingsThemes.setOnClickListener {
            ThemePickerDialog.show(this) {
                applyTheme()
                buildBtCalibratorRows()
            }
        }

        binding.swAutoOpenApp.setOnCheckedChangeListener { _, checked ->
            prefs.autoOpenAppOnBoot = checked
        }

        binding.swOverlayEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.overlayEnabled = checked
            if (checked) {
                if (CarDockOverlayService.canDrawOverlays(this)) {
                    CarDockOverlayService.startIfPermitted(this)
                    CarDockOverlayService.setTempHiddenForHome(this, true)
                } else {
                    Toast.makeText(this, "Activa primero el permiso Overlay abajo", Toast.LENGTH_SHORT).show()
                }
            } else {
                CarDockOverlayService.stop(this)
            }
        }

        binding.swAutoStart.setOnCheckedChangeListener { _, checked ->
            prefs.autoStartOnBoot = checked
        }

        binding.swNavInMiniMap.setOnCheckedChangeListener { _, checked ->
            prefs.navigateInMiniMap = checked
        }

        binding.swOverlaySpeed.setOnCheckedChangeListener { _, checked ->
            prefs.showSpeedOnOverlay = checked
            CarDockOverlayService.refreshTheme(this)
        }

        binding.btnCycleVoicePersona.setOnClickListener {
            val all = VoicePersona.values()
            val cur = VoiceNavigator.currentPersona()
            val next = all[(cur.ordinal + 1) % all.size]
            prefs.voicePersonaKey = next.key
            refreshVoiceLabel()
            VoiceNavigator.testCurrentVoice()
        }

        binding.btnTestVoice.setOnClickListener {
            VoiceNavigator.testCurrentVoice()
        }

        binding.btnCycleSpeedLimit.setOnClickListener {
            val options = intArrayOf(40, 50, 60, 80, 100, 0)
            val idx = options.indexOf(prefs.speedLimitKmh)
            prefs.speedLimitKmh = options[(idx + 1) % options.size]
            refreshSpeedLimitLabel()
            CarDockOverlayService.refreshTheme(this)
        }

        binding.seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 55 + progress
                prefs.sidebarOpacityPercent = pct
                binding.tvOpacityLabel.text = "Opacidad barra lateral: $pct%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                CarDockOverlayService.refreshTheme(this@SettingsActivity)
            }
        })

        binding.btnPermOverlay.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Throwable) {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    } catch (_: Throwable) {
                        Toast.makeText(this, "Abre Ajustes → Aplicaciones → Mostrar sobre otras apps", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        binding.btnPermGps.setOnClickListener {
            if (CarGpsManager.hasLocationPermission(this)) {
                CarGpsManager.start(this)
                Toast.makeText(this, "Permiso GPS ya está activo ✓", Toast.LENGTH_SHORT).show()
            } else {
                gpsPermLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        binding.btnPermNotifications.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: Throwable) {
                Toast.makeText(this, "Este radio no expone el menú de Acceso a Notificaciones", Toast.LENGTH_LONG).show()
            }
        }

        binding.btnSaveAddresses.setOnClickListener {
            prefs.homeAddress = binding.etAddrHome.text.toString()
            prefs.workAddress = binding.etAddrWork.text.toString()
            Toast.makeText(this, "Casa y Trabajo guardados ✓", Toast.LENGTH_SHORT).show()
        }

        binding.btnManageFavorites.setOnClickListener {
            FavoritesDialog.show(this, onChanged = {
                binding.tvDiagnostics.text = DeviceDiagnostics.buildSummary(this)
            })
        }

        binding.btnManageGpsAlerts.setOnClickListener {
            GpsAlertsDialog.show(this) {
                binding.tvDiagnostics.text = DeviceDiagnostics.buildSummary(this)
            }
        }
    }

    private fun refreshPermissionButtons() {
        val palette = ThemeManager.resolve(NeonDriveApp.instance.prefs.themeId)

        val overlayOk = CarDockOverlayService.canDrawOverlays(this)
        binding.btnPermOverlay.text = if (overlayOk) "Overlay ✓" else "Activar Overlay"
        binding.btnPermOverlay.background = ThemeManager.makePillButton(
            this,
            fillColor = if (overlayOk) palette.mapsAccent else palette.accentPrimary,
            cornerDp = 11f
        )
        binding.btnPermOverlay.setTextColor(Color.WHITE)

        val gpsOk = CarGpsManager.hasLocationPermission(this)
        binding.btnPermGps.text = if (gpsOk) "GPS ✓" else "Activar GPS"
        binding.btnPermGps.background = ThemeManager.makePillButton(
            this,
            fillColor = if (gpsOk) palette.mapsAccent else palette.accentPrimary,
            cornerDp = 11f
        )
        binding.btnPermGps.setTextColor(Color.WHITE)

        val notifOk = MediaStateBus.isNotificationAccessEnabled(this)
        binding.btnPermNotifications.text = if (notifOk) "Media ✓" else "Lector Media"
        binding.btnPermNotifications.background = ThemeManager.makePillButton(
            this,
            fillColor = if (notifOk) palette.mapsAccent else palette.buttonBg,
            strokeColor = palette.cardStroke,
            strokeDp = 1f,
            cornerDp = 11f
        )
        binding.btnPermNotifications.setTextColor(if (notifOk) Color.WHITE else palette.textPrimary)
    }

    private fun buildBtCalibratorRows() {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)
        val dp = { v: Float -> ThemeManager.dp(this, v) }

        binding.btStrategiesContainer.removeAllViews()

        for (strategy in BtControlStrategy.values()) {
            val isSelected = prefs.btStrategy == strategy

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(8f), dp(8f), dp(8f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(7f)
                }
                background = ThemeManager.makePillButton(
                    this@SettingsActivity,
                    fillColor = palette.cardBgSecondary,
                    strokeColor = if (isSelected) palette.accentPrimary else palette.cardStroke,
                    strokeDp = if (isSelected) 2f else 1f,
                    cornerDp = 12f
                )
                setOnClickListener {
                    prefs.btStrategy = strategy
                    buildBtCalibratorRows()
                    Toast.makeText(
                        this@SettingsActivity,
                        "Método guardado: ${strategy.label}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8f)
                }
            }

            val tvLabel = TextView(this).apply {
                text = if (isSelected) "● ${strategy.label}" else "○ ${strategy.label}"
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(if (isSelected) palette.accentPrimary else palette.textPrimary)
            }

            val tvDesc = TextView(this).apply {
                text = strategy.description
                textSize = 11f
                setTextColor(palette.textSecondary)
            }

            val btnTest = TextView(this).apply {
                text = "Probar ⏭"
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                background = ThemeManager.makePillButton(
                    this@SettingsActivity,
                    fillColor = palette.accentPrimary,
                    cornerDp = 10f
                )
                setTextColor(Color.WHITE)
                setOnClickListener {
                    BluetoothMediaController.sendCommand(
                        this@SettingsActivity,
                        MediaCommand.NEXT,
                        overrideStrategy = strategy
                    )
                    Toast.makeText(
                        this@SettingsActivity,
                        "Enviando «Siguiente» vía ${strategy.label}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            textCol.addView(tvLabel)
            textCol.addView(tvDesc)
            row.addView(textCol)
            row.addView(btnTest)
            binding.btStrategiesContainer.addView(row)
        }
    }

    private fun applyTheme() {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)

        binding.settingsRoot.background = ThemeManager.makeBackgroundGradient(palette)

        binding.btnSettingsBack.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.cardBg,
            strokeColor = palette.cardStroke,
            strokeDp = 1.2f,
            cornerDp = 12f
        )
        binding.btnSettingsBack.setTextColor(palette.textPrimary)

        binding.tvSettingsTitle.setTextColor(palette.textPrimary)

        binding.btnSettingsThemes.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.accentPrimary,
            cornerDp = 12f
        )
        binding.btnSettingsThemes.setTextColor(Color.WHITE)

        listOf(
            binding.cardSettingsOverlay,
            binding.cardSettingsAddresses,
            binding.cardSettingsBt,
            binding.cardSettingsDiag
        ).forEach { it.background = ThemeManager.makeCardDrawable(this, palette, cornerDp = 18f) }

        listOf(
            binding.tvSecOverlay,
            binding.tvSecAddresses,
            binding.tvSecBt,
            binding.tvSecDiag
        ).forEach { it.setTextColor(palette.textPrimary) }

        binding.swAutoOpenApp.setTextColor(palette.textPrimary)
        binding.swOverlayEnabled.setTextColor(palette.textPrimary)
        binding.swAutoStart.setTextColor(palette.textPrimary)
        binding.swNavInMiniMap.setTextColor(palette.textPrimary)
        binding.swOverlaySpeed.setTextColor(palette.textPrimary)
        binding.tvVoicePersonaLabel.setTextColor(palette.textPrimary)
        binding.btnCycleVoicePersona.background = ThemeManager.makePillButton(this, palette.accentPrimary, cornerDp = 10f)
        binding.btnCycleVoicePersona.setTextColor(Color.WHITE)
        binding.btnTestVoice.background = ThemeManager.makePillButton(this, palette.buttonBg, palette.accentPrimary, 1.2f, 10f)
        binding.btnTestVoice.setTextColor(palette.textPrimary)
        binding.tvSpeedLimitLabel.setTextColor(palette.textPrimary)
        binding.btnCycleSpeedLimit.background = ThemeManager.makePillButton(this, palette.accentPrimary, cornerDp = 10f)
        binding.btnCycleSpeedLimit.setTextColor(Color.WHITE)

        binding.tvOpacityLabel.setTextColor(palette.textSecondary)
        binding.tvSecBtHint.setTextColor(palette.textSecondary)
        binding.tvDiagnostics.setTextColor(palette.textSecondary)

        listOf(binding.etAddrHome, binding.etAddrWork).forEach { inp ->
            inp.background = ThemeManager.makePillButton(
                this,
                fillColor = palette.cardBgSecondary,
                strokeColor = palette.cardStroke,
                strokeDp = 1f,
                cornerDp = 10f
            )
            inp.setTextColor(palette.textPrimary)
            inp.setHintTextColor(palette.textSecondary)
        }

        binding.btnSaveAddresses.background = ThemeManager.makePillButton(this, palette.mapsAccent, cornerDp = 12f)
        binding.btnSaveAddresses.setTextColor(Color.WHITE)

        binding.btnManageFavorites.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.buttonBg,
            strokeColor = palette.accentPrimary,
            strokeDp = 1.2f,
            cornerDp = 11f
        )
        binding.btnManageFavorites.setTextColor(palette.textPrimary)

        binding.btnManageGpsAlerts.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.buttonBg,
            strokeColor = palette.accentSecondary,
            strokeDp = 1.2f,
            cornerDp = 11f
        )
        binding.btnManageGpsAlerts.setTextColor(palette.textPrimary)

        refreshPermissionButtons()
    }
}

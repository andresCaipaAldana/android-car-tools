package com.neondrive.car.ui

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.gps.CarGpsManager
import com.neondrive.car.maps.MapsLauncher
import com.neondrive.car.media.BluetoothMediaController
import com.neondrive.car.media.MediaStateBus
import com.neondrive.car.overlay.CarDockOverlayService

object DeviceDiagnostics {

    fun buildSummary(context: Context): String {
        val dm = context.resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt()
        val heightDp = (dm.heightPixels / dm.density).toInt()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024 * 1024)
        val availMb = memInfo.availMem / (1024 * 1024)

        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val btPkgs = BluetoothMediaController.detectInstalledBtPackages(context)
        val mapsOk = if (MapsLauncher.isGoogleMapsInstalled(context)) "Instalado ✓" else "No detectado"
        val overlayOk = if (CarDockOverlayService.canDrawOverlays(context)) "Activo ✓" else "Sin permiso"
        val notifOk = if (MediaStateBus.isNotificationAccessEnabled(context)) "Activo ✓" else "Inactivo"

        val gpsSnap = CarGpsManager.snapshot
        val gpsStatus = when {
            !gpsSnap.hasPermission -> "Sin permiso"
            gpsSnap.hasFix -> "Señal ✓ (${gpsSnap.satellitesUsed} sat)"
            else -> "Buscando satélites…"
        }
        val prefs = NeonDriveApp.instance.prefs

        return buildString {
            appendLine("• Android reportado: ${Build.VERSION.RELEASE}  |  API real: ${Build.VERSION.SDK_INT}")
            appendLine("• Modelo / Hardware: ${Build.MODEL} (${Build.HARDWARE} / ${Build.BOARD})")
            appendLine("• Arquitectura CPU: $abis")
            appendLine("• Pantalla real: ${dm.widthPixels}×${dm.heightPixels} px (${widthDp}×${heightDp} dp @ ${dm.densityDpi} dpi)")
            appendLine("• Memoria RAM: ${availMb} MB libres de ${totalMb} MB")
            appendLine("• GPS: $gpsStatus  |  Clima: ${gpsSnap.weatherLabel.ifBlank { "Sin conexión" }}")
            appendLine("• Favoritos: ${prefs.getFavorites().size}  |  Alertas GPS: ${prefs.getGpsAlerts().size}")
            appendLine("• Google Maps: $mapsOk  |  Overlay: $overlayOk  |  Media: $notifOk")
            appendLine("• Clips de voz propios: Android/data/com.neondrive.car/files/voices/")
            append("• Paquetes BT detectados: ")
            append(if (btPkgs.isEmpty()) "Ninguno específico (usará ajustes BT)" else btPkgs.joinToString(", "))
        }
    }

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Throwable) {
            false
        }
    }
}

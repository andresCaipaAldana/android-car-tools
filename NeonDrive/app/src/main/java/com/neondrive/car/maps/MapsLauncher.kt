package com.neondrive.car.maps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.neondrive.car.overlay.CarDockOverlayService

object MapsLauncher {

    private const val GOOGLE_MAPS_PKG = "com.google.android.apps.maps"

    fun openGoogleMaps(context: Context) {
        CarDockOverlayService.startIfPermitted(context)

        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(GOOGLE_MAPS_PKG)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            context.startActivity(launchIntent)
            return
        }

        // Fallback to generic geo intent if Google Maps package isn't found
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(fallback)
        } catch (_: Throwable) {
            Toast.makeText(context, "Instala Google Maps en el radio para navegar", Toast.LENGTH_LONG).show()
        }
    }

    fun searchInGoogleMaps(context: Context, query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            openGoogleMaps(context)
            return
        }
        CarDockOverlayService.startIfPermitted(context)

        val uri = Uri.parse("geo:0,0?q=${Uri.encode(clean)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(GOOGLE_MAPS_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            // Retry without forcing package
            val generic = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(generic)
            } catch (_: Throwable) {
                Toast.makeText(context, "No se pudo abrir Google Maps", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun navigateTo(context: Context, destination: String) {
        val clean = destination.trim()
        if (clean.isEmpty()) {
            openGoogleMaps(context)
            return
        }
        CarDockOverlayService.startIfPermitted(context)

        val uri = Uri.parse("google.navigation:q=${Uri.encode(clean)}&mode=d")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(GOOGLE_MAPS_PKG)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            searchInGoogleMaps(context, clean)
        }
    }

    fun isGoogleMapsInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(GOOGLE_MAPS_PKG, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }
}

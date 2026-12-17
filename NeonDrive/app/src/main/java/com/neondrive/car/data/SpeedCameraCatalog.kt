package com.neondrive.car.data

import android.content.Context
import com.neondrive.car.R
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Offline built-in catalog of 99 official ANSV authorized & operating speed cameras (SAST)
 * across the Valle de Aburrá & Oriente Antioqueño (Medellín, Sabaneta, Envigado, Itagüí,
 * Bello, Caldas, Rionegro, La Ceja).
 * Zero network needed — loads once into ~15 KB of RAM.
 */
object SpeedCameraCatalog {

    @Volatile
    private var cached: List<GpsAlertPoint>? = null

    fun getAllCameras(context: Context): List<GpsAlertPoint> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val loaded = try {
                val raw = context.resources.openRawResource(R.raw.valle_aburra_cameras).use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                }
                val arr = JSONArray(raw)
                ArrayList<GpsAlertPoint>(arr.length()).apply {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val muni = o.optString("m", "")
                        val addr = o.optString("a", "Fotodetección")
                        val speed = o.optInt("v", 0)
                        val speedTag = if (speed > 0) " ($speed km/h)" else ""
                        add(
                            GpsAlertPoint(
                                id = o.optString("id", "aburra_$i"),
                                label = "Fotomulta $muni • $addr$speedTag",
                                category = "fotomulta",
                                lat = o.optDouble("lat", 0.0),
                                lon = o.optDouble("lon", 0.0),
                                speedLimitKmh = speed,
                                isPreloaded = true
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
            cached = loaded
            return loaded
        }
    }

    fun getActiveCameras(context: Context, enabled: Boolean): List<GpsAlertPoint> {
        return if (enabled) getAllCameras(context) else emptyList()
    }
}

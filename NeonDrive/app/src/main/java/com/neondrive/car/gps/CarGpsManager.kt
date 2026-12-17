package com.neondrive.car.gps

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.data.GpsAlertPoint
import com.neondrive.car.data.SpeedCameraCatalog
import com.neondrive.car.nav.GeoPoint
import com.neondrive.car.nav.NavigationManager
import com.neondrive.car.ui.DeviceDiagnostics
import com.neondrive.car.voice.VoiceNavigator
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

data class NearbyAlert(
    val alert: GpsAlertPoint,
    val distanceMeters: Int
)

data class GpsSnapshot(
    val hasPermission: Boolean = false,
    val hasFix: Boolean = false,
    val lat: Double = Double.NaN,
    val lon: Double = Double.NaN,
    val speedKmh: Int = 0,
    val bearingDeg: Float = 0f,
    val compassLabel: String = "--",
    val altitudeMeters: Int = 0,
    val hasAltitude: Boolean = false,
    val satellitesUsed: Int = 0,
    val tripDistanceKm: Float = 0f,
    val tripDurationSec: Long = 0L,
    val tripMaxSpeedKmh: Int = 0,
    val tripAvgSpeedKmh: Int = 0,
    val weatherLabel: String = "",
    val nearbyAlert: NearbyAlert? = null
)

object CarGpsManager {

    private const val ALERT_RADIUS_METERS = 300f
    private const val WEATHER_REFRESH_MS = 20 * 60 * 1000L
    private const val ALERT_BEEP_COOLDOWN_MS = 60_000L

    private val listeners = CopyOnWriteArrayList<(GpsSnapshot) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var snapshot: GpsSnapshot = GpsSnapshot()
        private set

    private var locationManager: LocationManager? = null
    private var isStarted = false
    private var satellitesUsed = 0

    // Trip computer accumulators
    private var prevTripLocation: Location? = null
    private var tripDistanceMeters = 0.0
    private var tripStartMillis = 0L
    private var tripActiveMillis = 0L
    private var lastMovingTickMillis = 0L
    private var tripMaxSpeed = 0

    // Alert chime cooldown per alert id
    private val lastAlertBeepMap = HashMap<String, Long>()

    // Recent breadcrumb trail for Mini-Map drawing (last 80 points)
    private val breadcrumbTrail = ArrayList<GeoPoint>(84)
    private var lastTrailLocation: Location? = null

    fun getTrailSnapshot(): List<GeoPoint> = synchronized(breadcrumbTrail) {
        breadcrumbTrail.toList()
    }

    private var gnssCallback: GnssStatus.Callback? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            processLocation(location)
        }

        @Deprecated("Deprecated in Android API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    fun hasLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun addListener(listener: (GpsSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun removeListener(listener: (GpsSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    @SuppressLint("MissingPermission")
    fun start(context: Context) {
        val appCtx = context.applicationContext
        val prefs = NeonDriveApp.instance.prefs

        if (!hasLocationPermission(appCtx)) {
            updateSnapshot(
                snapshot.copy(
                    hasPermission = false,
                    weatherLabel = prefs.cachedWeatherLabel
                )
            )
            return
        }

        if (isStarted) {
            updateSnapshot(snapshot.copy(hasPermission = true))
            return
        }

        val lm = appCtx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        isStarted = true
        tripStartMillis = System.currentTimeMillis()

        // Seed cached location & weather immediately so UI is responsive from second 0
        var initialLat = if (prefs.hasLastLocation()) prefs.lastLat else Double.NaN
        var initialLon = if (prefs.hasLastLocation()) prefs.lastLon else Double.NaN

        val lastKnown = try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
        } catch (_: Throwable) {
            null
        }
        if (lastKnown != null) {
            initialLat = lastKnown.latitude
            initialLon = lastKnown.longitude
            prefs.lastLat = initialLat
            prefs.lastLon = initialLon
        }

        updateSnapshot(
            snapshot.copy(
                hasPermission = true,
                hasFix = !initialLat.isNaN(),
                lat = initialLat,
                lon = initialLon,
                altitudeMeters = lastKnown?.altitude?.roundToInt() ?: 0,
                hasAltitude = lastKnown?.hasAltitude() == true,
                weatherLabel = prefs.cachedWeatherLabel
            )
        )

        if (!initialLat.isNaN()) {
            maybeRefreshWeather(appCtx, initialLat, initialLon)
        }

        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    1000L,
                    1f,
                    locationListener,
                    Looper.getMainLooper()
                )
            }
        } catch (_: Throwable) {
        }

        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    10_000L,
                    15f,
                    locationListener,
                    Looper.getMainLooper()
                )
            }
        } catch (_: Throwable) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                val cb = object : GnssStatus.Callback() {
                    override fun onSatelliteStatusChanged(status: GnssStatus) {
                        var used = 0
                        for (i in 0 until status.satelliteCount) {
                            if (status.usedInFix(i)) used++
                        }
                        satellitesUsed = used
                        if (snapshot.satellitesUsed != used) {
                            updateSnapshot(snapshot.copy(satellitesUsed = used))
                        }
                    }
                }
                gnssCallback = cb
                lm.registerGnssStatusCallback(cb, mainHandler)
            } catch (_: Throwable) {
            }
        }
    }

    fun resetTrip() {
        prevTripLocation = null
        tripDistanceMeters = 0.0
        tripStartMillis = System.currentTimeMillis()
        tripActiveMillis = 0L
        lastMovingTickMillis = 0L
        tripMaxSpeed = 0
        updateSnapshot(
            snapshot.copy(
                tripDistanceKm = 0f,
                tripDurationSec = 0L,
                tripMaxSpeedKmh = 0,
                tripAvgSpeedKmh = 0
            )
        )
    }

    fun refreshAlertsCheck() {
        val s = snapshot
        if (s.hasFix && !s.lat.isNaN()) {
            val loc = Location("cached").apply {
                latitude = s.lat
                longitude = s.lon
            }
            val nearby = findClosestAlert(loc)
            updateSnapshot(s.copy(nearbyAlert = nearby))
        }
    }

    private fun processLocation(location: Location) {
        val prefs = NeonDriveApp.instance.prefs
        val now = System.currentTimeMillis()

        prefs.lastLat = location.latitude
        prefs.lastLon = location.longitude

        // Smooth & filter GPS speed noise when parked (< 2.5 km/h -> 0)
        val rawSpeedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val cleanSpeed = if (rawSpeedKmh < 2.5f) 0 else rawSpeedKmh.roundToInt()

        // Bearing / compass (preserve previous heading when stopped)
        val bearing = if (location.hasBearing() && cleanSpeed >= 3) {
            location.bearing
        } else {
            snapshot.bearingDeg
        }
        val compass = if (cleanSpeed >= 3 || snapshot.compassLabel != "--") {
            bearingToCompass(bearing)
        } else {
            "--"
        }

        // Trip computer update (ignore big GPS jumps > 250m in a single 1s tick)
        val prev = prevTripLocation
        if (prev != null && location.provider == LocationManager.GPS_PROVIDER) {
            val delta = prev.distanceTo(location)
            if (delta in 1.5f..250f && cleanSpeed >= 3) {
                tripDistanceMeters += delta
            }
        }
        if (location.provider == LocationManager.GPS_PROVIDER || prevTripLocation == null) {
            prevTripLocation = location
        }

        if (cleanSpeed >= 3) {
            if (lastMovingTickMillis > 0L) {
                val dt = (now - lastMovingTickMillis).coerceIn(0L, 5000L)
                tripActiveMillis += dt
            }
            lastMovingTickMillis = now
        } else {
            lastMovingTickMillis = 0L
        }

        if (cleanSpeed > tripMaxSpeed) {
            tripMaxSpeed = cleanSpeed
        }

        val distKm = (tripDistanceMeters / 1000.0).toFloat()
        val elapsedSec = if (tripActiveMillis > 0L) {
            tripActiveMillis / 1000L
        } else {
            ((now - tripStartMillis) / 1000L).coerceAtLeast(0L)
        }
        val avgKmh = if (tripActiveMillis >= 10_000L && distKm > 0.05f) {
            (distKm / (tripActiveMillis / 3_600_000.0)).roundToInt()
        } else {
            0
        }

        // Record breadcrumb point every >= 12 meters while driving
        val prevTrail = lastTrailLocation
        if (prevTrail == null || prevTrail.distanceTo(location) >= 12f) {
            lastTrailLocation = location
            synchronized(breadcrumbTrail) {
                breadcrumbTrail.add(GeoPoint(location.latitude, location.longitude))
                if (breadcrumbTrail.size > 80) {
                    breadcrumbTrail.removeAt(0)
                }
            }
        }

        // Feed live turn-by-turn navigation tracker
        NavigationManager.onLocationUpdate(location.latitude, location.longitude, cleanSpeed)

        // Check saved custom GPS alerts within 300m
        val nearby = findClosestAlert(location)
        if (nearby != null) {
            val lastBeep = lastAlertBeepMap[nearby.alert.id] ?: 0L
            if (now - lastBeep > ALERT_BEEP_COOLDOWN_MS) {
                lastAlertBeepMap[nearby.alert.id] = now
                playSoftAlertChime()
                VoiceNavigator.announceGpsAlert(nearby.alert.label, nearby.distanceMeters)
            }
        }

        maybeRefreshWeather(NeonDriveApp.instance, location.latitude, location.longitude)

        updateSnapshot(
            snapshot.copy(
                hasPermission = true,
                hasFix = true,
                lat = location.latitude,
                lon = location.longitude,
                speedKmh = cleanSpeed,
                bearingDeg = bearing,
                compassLabel = compass,
                altitudeMeters = if (location.hasAltitude()) location.altitude.roundToInt() else snapshot.altitudeMeters,
                hasAltitude = location.hasAltitude() || snapshot.hasAltitude,
                satellitesUsed = satellitesUsed,
                tripDistanceKm = distKm,
                tripDurationSec = elapsedSec,
                tripMaxSpeedKmh = tripMaxSpeed,
                tripAvgSpeedKmh = avgKmh,
                weatherLabel = prefs.cachedWeatherLabel,
                nearbyAlert = nearby
            )
        )
    }

    private fun findClosestAlert(location: Location): NearbyAlert? {
        val app = NeonDriveApp.instance
        val prefs = app.prefs
        val customAlerts = prefs.getGpsAlerts()
        val preloaded = SpeedCameraCatalog.getActiveCameras(app, prefs.aburraCamerasEnabled)
        if (customAlerts.isEmpty() && preloaded.isEmpty()) return null

        val results = FloatArray(1)
        var best: NearbyAlert? = null

        fun scan(list: List<GpsAlertPoint>) {
            for (a in list) {
                Location.distanceBetween(location.latitude, location.longitude, a.lat, a.lon, results)
                val dist = results[0]
                if (dist <= ALERT_RADIUS_METERS) {
                    if (best == null || dist < best!!.distanceMeters) {
                        best = NearbyAlert(a, dist.roundToInt())
                    }
                }
            }
        }
        scan(customAlerts)
        scan(preloaded)
        return best
    }

    private fun maybeRefreshWeather(context: Context, lat: Double, lon: Double) {
        val prefs = NeonDriveApp.instance.prefs
        val now = System.currentTimeMillis()
        if (now - prefs.cachedWeatherTs < WEATHER_REFRESH_MS && prefs.cachedWeatherLabel.isNotBlank()) {
            return
        }
        if (!DeviceDiagnostics.isNetworkConnected(context)) return

        WeatherFetcher.fetchAsync(lat, lon) { label ->
            prefs.cachedWeatherLabel = label
            prefs.cachedWeatherTs = System.currentTimeMillis()
            mainHandler.post {
                updateSnapshot(snapshot.copy(weatherLabel = label))
            }
        }
    }

    private fun playSoftAlertChime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 260)
            mainHandler.postDelayed({
                try {
                    tg.release()
                } catch (_: Throwable) {
                }
            }, 350L)
        } catch (_: Throwable) {
        }
    }

    private fun updateSnapshot(newSnapshot: GpsSnapshot) {
        snapshot = newSnapshot
        for (l in listeners) {
            l(newSnapshot)
        }
    }

    private fun bearingToCompass(deg: Float): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SO", "O", "NO")
        val idx = (((deg % 360f + 360f) % 360f) / 45f).roundToInt() % 8
        return dirs[idx]
    }
}

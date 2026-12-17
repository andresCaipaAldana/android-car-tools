package com.neondrive.car.nav

import android.location.Location
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.neondrive.car.voice.VoiceNavigator
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class GeoPoint(val lat: Double, val lon: Double)

data class RouteStep(
    val instructionEs: String,
    val arrow: String,
    val clipKey: String,
    val streetName: String,
    val distanceMeters: Double,
    val lat: Double,
    val lon: Double
)

data class ActiveRoute(
    val destinationName: String,
    val destinationQuery: String,
    val destLat: Double,
    val destLon: Double,
    val polyline: List<GeoPoint>,
    val steps: List<RouteStep>,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double
)

data class NavProgress(
    val route: ActiveRoute,
    val stepIndex: Int,
    val currentStep: RouteStep,
    val distanceToNextTurnMeters: Int,
    val remainingDistanceKm: Float,
    val remainingMinutes: Int,
    val etaClock: String,
    val arrived: Boolean
)

/**
 * Free zero-API-key turn-by-turn navigation engine powered by Photon/Nominatim + OSRM.
 */
object NavigationManager {

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(NavProgress?) -> Unit>()
    private val etaFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    @Volatile
    var progress: NavProgress? = null
        private set

    private var announcedFarStep = -1
    private var announcedNearStep = -1
    private var arrivalAnnounced = false

    fun addListener(listener: (NavProgress?) -> Unit) {
        listeners.add(listener)
        listener(progress)
    }

    fun removeListener(listener: (NavProgress?) -> Unit) {
        listeners.remove(listener)
    }

    fun isNavigating(): Boolean = progress != null

    fun stopNavigation() {
        announcedFarStep = -1
        announcedNearStep = -1
        arrivalAnnounced = false
        publish(null)
    }

    fun startRouteToQuery(
        originLat: Double,
        originLon: Double,
        destinationQuery: String,
        displayName: String = destinationQuery,
        fixedLat: Double = Double.NaN,
        fixedLon: Double = Double.NaN,
        onError: (String) -> Unit,
        onStarted: (ActiveRoute) -> Unit
    ) {
        executor.execute {
            try {
                val target = when {
                    !fixedLat.isNaN() && !fixedLon.isNaN() -> Triple(fixedLat, fixedLon, displayName)
                    else -> resolveKnownAddress(destinationQuery, displayName)
                        ?: geocode(destinationQuery, originLat, originLon)
                }
                if (target == null) {
                    mainHandler.post {
                        onError("No encontré «$destinationQuery» en el mapa. Toca «G. Maps» para buscarlo allá.")
                    }
                    return@execute
                }
                val (route, routeErr) = fetchOsrmRoute(
                    originLat = originLat,
                    originLon = originLon,
                    destLat = target.first,
                    destLon = target.second,
                    destName = displayName.ifBlank { target.third },
                    destQuery = destinationQuery
                )
                if (route == null) {
                    mainHandler.post {
                        val hint = if (routeErr.isNotBlank()) " ($routeErr)" else ""
                        onError("No se pudo trazar la ruta$hint. Verifica Hotspot o toca «G. Maps».")
                    }
                    return@execute
                }

                announcedFarStep = -1
                announcedNearStep = -1
                arrivalAnnounced = false

                val initialStep = route.steps.firstOrNull() ?: RouteStep(
                    instructionEs = "Dirígete hacia ${route.destinationName}",
                    arrow = "⬆",
                    clipKey = "recto",
                    streetName = "",
                    distanceMeters = route.totalDistanceMeters,
                    lat = route.destLat,
                    lon = route.destLon
                )
                val distKm = (route.totalDistanceMeters / 1000.0).toFloat()
                val mins = (route.totalDurationSeconds / 60.0).roundToInt().coerceAtLeast(1)
                val eta = etaFormat.format(Date(System.currentTimeMillis() + mins * 60_000L))

                val nav = NavProgress(
                    route = route,
                    stepIndex = 0,
                    currentStep = initialStep,
                    distanceToNextTurnMeters = initialStep.distanceMeters.roundToInt(),
                    remainingDistanceKm = distKm,
                    remainingMinutes = mins,
                    etaClock = eta,
                    arrived = false
                )

                mainHandler.post {
                    publish(nav)
                    VoiceNavigator.announceRouteStarted(route.destinationName, distKm, mins)
                    onStarted(route)
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    onError("Error calculando ruta. Verifica internet o abre Google Maps.")
                }
            }
        }
    }

    fun onLocationUpdate(lat: Double, lon: Double, speedKmh: Int) {
        val current = progress ?: return
        if (current.arrived) return
        val route = current.route
        val distBuf = FloatArray(1)

        // Check arrival (< 40m to final destination)
        Location.distanceBetween(lat, lon, route.destLat, route.destLon, distBuf)
        val distToDest = distBuf[0]
        if (distToDest <= 40f) {
            val done = current.copy(
                distanceToNextTurnMeters = 0,
                remainingDistanceKm = 0f,
                remainingMinutes = 0,
                arrived = true
            )
            publish(done)
            if (!arrivalAnnounced) {
                arrivalAnnounced = true
                VoiceNavigator.announceArrival(route.destinationName)
            }
            return
        }

        // Advance step if close to upcoming maneuver point
        var idx = current.stepIndex
        if (idx + 1 < route.steps.size) {
            val nextStep = route.steps[idx + 1]
            Location.distanceBetween(lat, lon, nextStep.lat, nextStep.lon, distBuf)
            val distNext = distBuf[0]
            if (distNext <= 35f) {
                idx++
            }
        }

        val activeStep = route.steps.getOrElse(idx) { route.steps.last() }
        val targetForStep = route.steps.getOrNull(idx + 1) ?: activeStep
        Location.distanceBetween(lat, lon, targetForStep.lat, targetForStep.lon, distBuf)
        val distToTurn = distBuf[0].roundToInt().coerceAtLeast(0)

        // Voice announcements for upcoming maneuver
        if (idx + 1 < route.steps.size) {
            val upcoming = route.steps[idx + 1]
            if (distToTurn in 160..280 && announcedFarStep != idx + 1) {
                announcedFarStep = idx + 1
                VoiceNavigator.announceManeuver(upcoming.instructionEs, distToTurn, upcoming.clipKey)
            } else if (distToTurn in 25..80 && announcedNearStep != idx + 1) {
                announcedNearStep = idx + 1
                VoiceNavigator.announceManeuver(upcoming.instructionEs, distToTurn, upcoming.clipKey)
            }
        }

        // Estimate remaining distance & ETA from current step onwards
        var remainingMeters = distToTurn.toDouble()
        for (i in (idx + 1) until route.steps.size) {
            remainingMeters += route.steps[i].distanceMeters
        }
        val remKm = (remainingMeters / 1000.0).toFloat().coerceAtLeast(distToDest / 1000f)
        val estSpeedKmh = if (speedKmh >= 15) speedKmh.toDouble() else 30.0
        val remMin = ((remKm / estSpeedKmh) * 60.0).roundToInt().coerceAtLeast(1)
        val eta = etaFormat.format(Date(System.currentTimeMillis() + remMin * 60_000L))

        val displayStep = route.steps.getOrNull(idx + 1) ?: activeStep
        publish(
            NavProgress(
                route = route,
                stepIndex = idx,
                currentStep = displayStep,
                distanceToNextTurnMeters = distToTurn,
                remainingDistanceKm = remKm,
                remainingMinutes = remMin,
                etaClock = eta,
                arrived = false
            )
        )
    }

    private fun resolveKnownAddress(query: String, label: String): Triple<Double, Double, String>? {
        return null
    }

    private fun geocode(query: String, biasLat: Double, biasLon: Double): Triple<Double, Double, String>? {
        // Try exact query first, then Colombian '#' cleaned street-intersection fallback
        val variants = buildList {
            add(query)
            if (query.contains("#")) {
                val cleaned = query
                    .replace("#", " ")
                    .replace(Regex("-\\s*\\d+"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleaned.isNotEmpty() && cleaned != query) add(cleaned)
            }
        }

        for (candidate in variants) {
            val encoded = Uri.encode(candidate)

            // 1. Photon (fast, local-biased around current GPS!)
            try {
                val biasPart = if (!biasLat.isNaN() && !biasLon.isNaN()) {
                    String.format(Locale.US, "&lat=%.5f&lon=%.5f", biasLat, biasLon)
                } else {
                    ""
                }
                val (body, _) = httpGet("https://photon.komoot.io/api/?q=$encoded$biasPart&limit=3")
                if (body != null) {
                    val features = JSONObject(body).optJSONArray("features")
                    if (features != null && features.length() > 0) {
                        val feat = features.getJSONObject(0)
                        val coords = feat.getJSONObject("geometry").getJSONArray("coordinates")
                        val props = feat.optJSONObject("properties")
                        val label = props?.optString("name", "")?.ifBlank {
                            props.optString("street", query)
                        } ?: query
                        return Triple(coords.getDouble(1), coords.getDouble(0), label)
                    }
                }
            } catch (_: Throwable) {
            }

            // 2. Fallback: Nominatim OpenStreetMap
            try {
                val (body, _) = httpGet("https://nominatim.openstreetmap.org/search?format=json&limit=2&countrycodes=co&q=$encoded")
                if (body != null) {
                    val arr = org.json.JSONArray(body)
                    if (arr.length() > 0) {
                        val item = arr.getJSONObject(0)
                        val lat = item.getString("lat").toDouble()
                        val lon = item.getString("lon").toDouble()
                        val name = item.optString("display_name", query).substringBefore(",")
                        return Triple(lat, lon, name)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun fetchOsrmRoute(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        destName: String,
        destQuery: String
    ): Pair<ActiveRoute?, String> {
        val coordPath = String.format(
            Locale.US,
            "%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
            originLon, originLat, destLon, destLat
        )
        // Multi-server fallback: HTTPS primary (ISRG X1+X2), German FOSSGIS mirror, and HTTP OSRM for legacy Android 8.1 TLS
        val endpoints = listOf(
            "https://router.project-osrm.org/route/v1/driving/$coordPath",
            "https://routing.openstreetmap.de/routed-car/route/v1/driving/$coordPath",
            "http://router.project-osrm.org/route/v1/driving/$coordPath"
        )

        var lastErr = "sin respuesta"
        for (url in endpoints) {
            val (body, err) = httpGet(url)
            if (body == null) {
                lastErr = err
                continue
            }
            try {
                val root = JSONObject(body)
                val routes = root.optJSONArray("routes")
                if (routes == null || routes.length() == 0) {
                    lastErr = root.optString("code", "sin ruta")
                    continue
                }

                val routeObj = routes.getJSONObject(0)
                val totalDist = routeObj.optDouble("distance", 0.0)
                val totalDur = routeObj.optDouble("duration", 0.0)

                val coords = routeObj.getJSONObject("geometry").getJSONArray("coordinates")
                val poly = ArrayList<GeoPoint>(coords.length())
                for (i in 0 until coords.length()) {
                    val pt = coords.getJSONArray(i)
                    poly.add(GeoPoint(pt.getDouble(1), pt.getDouble(0)))
                }

                val stepsList = ArrayList<RouteStep>()
                val legs = routeObj.optJSONArray("legs")
                if (legs != null && legs.length() > 0) {
                    val steps = legs.getJSONObject(0).optJSONArray("steps")
                    if (steps != null) {
                        for (i in 0 until steps.length()) {
                            val s = steps.getJSONObject(i)
                            val maneuver = s.getJSONObject("maneuver")
                            val type = maneuver.optString("type", "")
                            val modifier = maneuver.optString("modifier", "")
                            val street = s.optString("name", "").trim()
                            val dist = s.optDouble("distance", 0.0)
                            val loc = maneuver.getJSONArray("location")
                            val (inst, arrow, clip) = buildSpanishInstruction(type, modifier, street)
                            stepsList.add(
                                RouteStep(
                                    instructionEs = inst,
                                    arrow = arrow,
                                    clipKey = clip,
                                    streetName = street,
                                    distanceMeters = dist,
                                    lat = loc.getDouble(1),
                                    lon = loc.getDouble(0)
                                )
                            )
                        }
                    }
                }

                return ActiveRoute(
                    destinationName = destName,
                    destinationQuery = destQuery,
                    destLat = destLat,
                    destLon = destLon,
                    polyline = poly,
                    steps = stepsList,
                    totalDistanceMeters = totalDist,
                    totalDurationSeconds = totalDur
                ) to ""
            } catch (t: Throwable) {
                lastErr = t.javaClass.simpleName
            }
        }
        return null to lastErr
    }

    private fun buildSpanishInstruction(
        type: String,
        modifier: String,
        street: String
    ): Triple<String, String, String> {
        val onStreet = if (street.isNotEmpty()) " por $street" else ""
        return when (type) {
            "depart" -> Triple("Inicia$onStreet", "⬆", "recto")
            "arrive" -> Triple("Llegarás a tu destino", "🏁", "llegaste")
            "roundabout", "rotary" -> Triple("Toma la rotonda$onStreet", "↺", "rotonda")
            else -> when {
                modifier.contains("right") && modifier.contains("slight") ->
                    Triple("Mantente a la derecha$onStreet", "↗", "derecha")
                modifier.contains("left") && modifier.contains("slight") ->
                    Triple("Mantente a la izquierda$onStreet", "↖", "izquierda")
                modifier.contains("right") ->
                    Triple("Gira a la derecha$onStreet", "↱", "derecha")
                modifier.contains("left") ->
                    Triple("Gira a la izquierda$onStreet", "↰", "izquierda")
                modifier.contains("uturn") ->
                    Triple("Haz retorno en U$onStreet", "↶", "izquierda")
                else ->
                    Triple("Continúa recto$onStreet", "⬆", "recto")
            }
        }
    }

    private fun httpGet(urlStr: String): Pair<String?, String> {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12_000
                readTimeout = 14_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NeonDriveCar/6.2 (Android Automotive)")
            }
            val code = conn.responseCode
            val res = if (code == 200) {
                BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            } else {
                null
            }
            conn.disconnect()
            if (res != null) res to "" else null to "HTTP $code"
        } catch (t: Throwable) {
            null to (t.javaClass.simpleName ?: "red")
        }
    }

    private fun publish(nav: NavProgress?) {
        progress = nav
        for (l in listeners) {
            l(nav)
        }
    }
}

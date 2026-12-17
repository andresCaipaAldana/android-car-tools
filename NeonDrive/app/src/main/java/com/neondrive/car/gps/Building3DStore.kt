package com.neondrive.car.gps

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

data class Building3D(
    val lats: DoubleArray,
    val lons: DoubleArray,
    val centerLat: Double,
    val centerLon: Double,
    val heightMeters: Float
)

/**
 * Ultra-fast CDN 3D Building Tile Store powered by OSMBuildings GeoJSON z15 tiles.
 * - Downloads compact z15 building tiles (~50-80 KB, ~50 ms) with real footprints & heights.
 * - Persists parsed compact JSON to disk cache so daily city routes keep 3D buildings offline!
 * - Keeps memory footprint tiny (< 400 KB) for 2 GB RAM Allwinner T3L head units.
 */
class Building3DStore(context: Context) {

    private val cacheDir = File(context.cacheDir, "buildings_3d_v2").apply { mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())

    fun getBuildingsAround(lat: Double, lon: Double, onLoaded: () -> Unit): List<Building3D> {
        val (txD, tyD) = latLonToZ15(lat, lon)
        val cx = floor(txD).toInt()
        val cy = floor(tyD).toInt()
        val fx = txD - cx
        val fy = tyD - cy

        val dxList = if (fx < 0.35) intArrayOf(0, -1) else if (fx > 0.65) intArrayOf(0, 1) else intArrayOf(0)
        val dyList = if (fy < 0.35) intArrayOf(0, -1) else if (fy > 0.65) intArrayOf(0, 1) else intArrayOf(0)

        val result = ArrayList<Building3D>(220)
        for (dx in dxList) {
            for (dy in dyList) {
                val tileList = getOrFetchTile(cx + dx, cy + dy, onLoaded)
                if (tileList != null) {
                    result.addAll(tileList)
                }
            }
        }
        return result
    }

    private fun getOrFetchTile(tx: Int, ty: Int, onLoaded: () -> Unit): List<Building3D>? {
        val key = "${TILE_ZOOM}_${tx}_${ty}"
        memCache.get(key)?.let { return it }

        val lastFail = failedTimestamp[key] ?: 0L
        if (System.currentTimeMillis() - lastFail < 30_000L) {
            return null
        }

        if (inFlight.add(key)) {
            executor.execute {
                try {
                    val file = File(cacheDir, "b_$key.json")
                    var parsed: List<Building3D>? = null
                    if (file.exists() && file.length() > 8) {
                        parsed = try {
                            decodeCompactJson(file.readText())
                        } catch (_: Throwable) {
                            null
                        }
                    }

                    if (parsed == null) {
                        val fetched = fetchOsmBuildingsTile(tx, ty)
                        if (fetched != null) {
                            parsed = fetched
                            try {
                                file.writeText(encodeCompactJson(fetched))
                            } catch (_: Throwable) {
                            }
                        } else {
                            failedTimestamp[key] = System.currentTimeMillis()
                        }
                    }

                    if (parsed != null) {
                        memCache.put(key, parsed)
                        mainHandler.post(onLoaded)
                    }
                } finally {
                    inFlight.remove(key)
                }
            }
        }
        return null
    }

    private fun fetchOsmBuildingsTile(tx: Int, ty: Int): List<Building3D>? {
        val urlStr = "https://data.osmbuildings.org/0.2/59fcc2e8/tile/$TILE_ZOOM/$tx/$ty.json"
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "NeonDriveCar/6.0 (Android Automotive 3D)")
            }
            val code = conn.responseCode
            val result = when (code) {
                200 -> {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    parseGeoJson(body)
                }
                204, 404 -> emptyList() // Tile with no mapped buildings
                else -> null
            }
            conn.disconnect()
            result
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseGeoJson(body: String): List<Building3D> {
        val root = JSONObject(body)
        val features = root.optJSONArray("features") ?: return emptyList()
        val maxBuildings = features.length().coerceAtMost(240)
        val out = ArrayList<Building3D>(maxBuildings)

        for (i in 0 until maxBuildings) {
            val feat = features.getJSONObject(i)
            val geom = feat.optJSONObject("geometry") ?: continue
            val gType = geom.optString("type", "")
            val coordsRoot = geom.optJSONArray("coordinates") ?: continue

            val ring: JSONArray = when (gType) {
                "Polygon" -> coordsRoot.optJSONArray(0) ?: continue
                "MultiPolygon" -> coordsRoot.optJSONArray(0)?.optJSONArray(0) ?: continue
                else -> continue
            }

            val rawCount = ring.length()
            if (rawCount < 4) continue

            val firstPt = ring.getJSONArray(0)
            val lastPt = ring.getJSONArray(rawCount - 1)
            val usableCount = if (
                abs(firstPt.optDouble(0) - lastPt.optDouble(0)) < 1e-7 &&
                abs(firstPt.optDouble(1) - lastPt.optDouble(1)) < 1e-7
            ) rawCount - 1 else rawCount
            if (usableCount < 3) continue

            // Simplify dense polygons to max 10 vertices for crisp 60fps Canvas drawing
            val step = if (usableCount > 10) usableCount / 10.0 else 1.0
            val count = if (usableCount > 10) 10 else usableCount
            val lats = DoubleArray(count)
            val lons = DoubleArray(count)
            var sumLat = 0.0
            var sumLon = 0.0
            for (k in 0 until count) {
                val idx = (k * step).toInt().coerceIn(0, usableCount - 1)
                val pt = ring.getJSONArray(idx)
                val lo = pt.getDouble(0)
                val la = pt.getDouble(1)
                lons[k] = lo
                lats[k] = la
                sumLat += la
                sumLon += lo
            }

            val props = feat.optJSONObject("properties")
            val rawH = props?.optDouble("height", 0.0)?.toFloat() ?: 0f
            val levels = props?.optDouble("levels", 0.0)?.toFloat() ?: 0f
            val idHash = feat.optString("id", "$i").hashCode()
            val heightM = when {
                rawH > 4.5f -> rawH.coerceIn(6f, 70f)
                levels >= 2f -> (levels * 3.6f).coerceIn(7f, 70f)
                else -> 8.5f + (abs(idHash) % 7) * 1.6f // Realistic varied 2-5 story silhouette when OSM height isn't tagged
            }

            out.add(
                Building3D(
                    lats = lats,
                    lons = lons,
                    centerLat = sumLat / count,
                    centerLon = sumLon / count,
                    heightMeters = heightM
                )
            )
        }
        return out
    }

    private fun latLonToZ15(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
        val n = 2.0.pow(TILE_ZOOM.toDouble())
        val x = (lonDeg + 180.0) / 360.0 * n
        val latRad = Math.toRadians(latDeg.coerceIn(-85.0, 85.0))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return x to y
    }

    private fun encodeCompactJson(buildings: List<Building3D>): String {
        val arr = JSONArray()
        for (b in buildings) {
            val obj = JSONObject()
            obj.put("h", b.heightMeters.toDouble())
            val pts = JSONArray()
            for (i in b.lats.indices) {
                pts.put(b.lats[i])
                pts.put(b.lons[i])
            }
            obj.put("p", pts)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeCompactJson(raw: String): List<Building3D> {
        val arr = JSONArray(raw)
        val out = ArrayList<Building3D>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val h = obj.optDouble("h", 9.5).toFloat()
            val pts = obj.optJSONArray("p") ?: continue
            val count = pts.length() / 2
            if (count < 3) continue
            val lats = DoubleArray(count)
            val lons = DoubleArray(count)
            var sLat = 0.0
            var sLon = 0.0
            for (k in 0 until count) {
                val la = pts.getDouble(k * 2)
                val lo = pts.getDouble(k * 2 + 1)
                lats[k] = la
                lons[k] = lo
                sLat += la
                sLon += lo
            }
            out.add(Building3D(lats, lons, sLat / count, sLon / count, h))
        }
        return out
    }

    companion object {
        private const val TILE_ZOOM = 15
        private val executor = Executors.newFixedThreadPool(2)
        private val inFlight = Collections.synchronizedSet(HashSet<String>())
        private val failedTimestamp = ConcurrentHashMap<String, Long>()
        private val memCache = object : LruCache<String, List<Building3D>>(8) {
            override fun sizeOf(key: String, value: List<Building3D>): Int = 1
        }
    }
}

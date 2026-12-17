package com.neondrive.car.gps

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Fetches live local temperature + weather icon from Open-Meteo (100% free, no API key).
 */
object WeatherFetcher {

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var inFlight = false

    fun fetchAsync(lat: Double, lon: Double, onResult: (String) -> Unit) {
        if (inFlight) return
        inFlight = true
        executor.execute {
            try {
                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current_weather=true",
                    lat,
                    lon
                )
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "NeonDriveCar/3.0")
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val cw = JSONObject(body).optJSONObject("current_weather")
                    if (cw != null) {
                        val temp = cw.optDouble("temperature", Double.NaN)
                        val code = cw.optInt("weathercode", -1)
                        val isDay = cw.optInt("is_day", 1) == 1
                        if (!temp.isNaN()) {
                            val label = "${temp.roundToInt()}° ${codeToEmoji(code, isDay)}"
                            onResult(label)
                        }
                    }
                }
                conn.disconnect()
            } catch (_: Throwable) {
                // Offline or timeout — keep cached weather silently
            } finally {
                inFlight = false
            }
        }
    }

    private fun codeToEmoji(code: Int, isDay: Boolean): String = when (code) {
        0 -> if (isDay) "☀" else "☾"
        1, 2 -> if (isDay) "⛅" else "☁"
        3 -> "☁"
        45, 48 -> "🌫"
        51, 53, 55, 56, 57 -> "🌦"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧"
        71, 73, 75, 77, 85, 86 -> "❄"
        95, 96, 99 -> "⛈"
        else -> if (isDay) "⛅" else "☾"
    }
}

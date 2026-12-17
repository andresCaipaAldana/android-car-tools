package com.neondrive.car.gps

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Computes true astronomical solar elevation for a given GPS latitude/longitude and local time.
 * Used by "Modo Base Auto" for exact sunrise/sunset switching without needing internet.
 */
object SolarCalculator {

    fun isDaytime(latDeg: Double, lonDeg: Double): Boolean {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val dayOfYear = utc.get(Calendar.DAY_OF_YEAR)
        val utcHours = utc.get(Calendar.HOUR_OF_DAY) +
            utc.get(Calendar.MINUTE) / 60.0 +
            utc.get(Calendar.SECOND) / 3600.0

        // Fractional year in radians
        val gamma = 2.0 * Math.PI / 365.0 * (dayOfYear - 1 + (utcHours - 12.0) / 24.0)

        // Equation of time (minutes)
        val eqTime = 229.18 * (
            0.000075 +
                0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
                0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma)
            )

        // Solar declination angle (radians)
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma) -
            0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)

        // True solar time (minutes) and hour angle (degrees)
        val trueSolarTimeMin = (utcHours * 60.0 + eqTime + 4.0 * lonDeg + 1440.0) % 1440.0
        val hourAngleDeg = trueSolarTimeMin / 4.0 - 180.0

        val latRad = Math.toRadians(latDeg)
        val haRad = Math.toRadians(hourAngleDeg)

        val sinElev = sin(latRad) * sin(decl) + cos(latRad) * cos(decl) * cos(haRad)
        val elevDeg = Math.toDegrees(asin(sinElev.coerceIn(-1.0, 1.0)))

        // Daytime when sun is above civil horizon (-1.5 deg avoids flickering at twilight)
        return elevDeg > -1.5
    }
}

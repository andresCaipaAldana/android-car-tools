package com.neondrive.car.gps

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Sleek circular translucent automotive HUD speedometer gauge floating over the live map:
 * - Semi-transparent dial with metallic rim & radial speed tick marks
 * - Dynamic speed arc (0..120 km/h) that shifts to vivid crimson if exceeding speed limit
 * - Big digital km/h readout + integrated live Trip Computer (distance • duration)
 */
class SpeedometerGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var speedKmh: Int = 0
    private var speedLimitKmh: Int = 60
    private var tripSummary: String = "0.0 km • 00:00"
    private var christmasMode: Boolean = false

    private var dialBgColor: Int = Color.parseColor("#CC111C26")
    private var rimColor: Int = Color.parseColor("#6638BDF8")
    private var trackColor: Int = Color.parseColor("#33FFFFFF")
    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var textPrimary: Int = Color.WHITE
    private var textSecondary: Int = Color.parseColor("#B0C6D6")

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val tripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val arcRect = RectF()

    fun setStyle(
        isLight: Boolean,
        dockBg: Int,
        borderColor: Int,
        accent: Int,
        primaryText: Int,
        secondaryText: Int
    ) {
        dialBgColor = Color.argb(
            if (isLight) 232 else 208,
            Color.red(dockBg),
            Color.green(dockBg),
            Color.blue(dockBg)
        )
        rimColor = borderColor
        trackColor = if (isLight) Color.parseColor("#28000000") else Color.parseColor("#30FFFFFF")
        accentColor = accent
        textPrimary = primaryText
        textSecondary = secondaryText
        invalidate()
    }

    fun setChristmasMode(enabled: Boolean) {
        if (christmasMode != enabled) {
            christmasMode = enabled
            invalidate()
        }
    }

    fun updateTelemetry(speed: Int, limit: Int, tripText: String) {
        speedKmh = speed.coerceAtLeast(0)
        speedLimitKmh = limit
        tripSummary = tripText
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return

        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerR = size * 0.485f

        // 1. Frosted circular dial face + outer metallic rim
        bgPaint.color = dialBgColor
        canvas.drawCircle(cx, cy, outerR, bgPaint)

        rimPaint.color = if (christmasMode) Color.parseColor("#DDE3F2FD") else rimColor
        rimPaint.strokeWidth = size * if (christmasMode) 0.025f else 0.018f
        canvas.drawCircle(cx, cy, outerR - rimPaint.strokeWidth * 0.5f, rimPaint)

        if (christmasMode) {
            // Subtle crystalline snowflakes etched inside frosted dial
            tickPaint.color = Color.parseColor("#66E3F2FD")
            tickPaint.strokeWidth = size * 0.011f
            drawMiniSnowflake(canvas, cx - outerR * 0.44f, cy - outerR * 0.36f, size * 0.055f)
            drawMiniSnowflake(canvas, cx + outerR * 0.46f, cy + outerR * 0.08f, size * 0.045f)
        }

        // 2. Speed gauge track (240 deg sweep from 150° to 390°)
        val arcInset = size * 0.085f
        arcRect.set(cx - outerR + arcInset, cy - outerR + arcInset, cx + outerR - arcInset, cy + outerR - arcInset)

        val startAngle = 145f
        val sweepTotal = 250f
        trackPaint.color = trackColor
        trackPaint.strokeWidth = size * 0.045f
        canvas.drawArc(arcRect, startAngle, sweepTotal, false, trackPaint)

        // 3. Subtle tick marks around outer gauge perimeter
        tickPaint.color = trackColor
        tickPaint.strokeWidth = size * 0.012f
        val tickOuter = outerR - size * 0.032f
        val tickInner = outerR - size * 0.064f
        for (i in 0..12) {
            val deg = startAngle + (sweepTotal * i / 12f)
            val rad = Math.toRadians(deg.toDouble())
            val x0 = cx + (cos(rad) * tickInner).toFloat()
            val y0 = cy + (sin(rad) * tickInner).toFloat()
            val x1 = cx + (cos(rad) * tickOuter).toFloat()
            val y1 = cy + (sin(rad) * tickOuter).toFloat()
            canvas.drawLine(x0, y0, x1, y1, tickPaint)
        }

        // 4. Active speed arc
        val overLimit = speedLimitKmh > 0 && speedKmh > speedLimitKmh
        val ratio = (speedKmh / 120f).coerceIn(0f, 1f)
        val activeColor = if (overLimit) Color.parseColor("#FF3B30") else accentColor
        if (ratio > 0.01f) {
            arcPaint.color = activeColor
            arcPaint.strokeWidth = size * 0.048f
            canvas.drawArc(arcRect, startAngle, sweepTotal * ratio, false, arcPaint)
        }

        // 5. Big digital speed number + km/h + trip readout
        speedPaint.color = if (overLimit) Color.parseColor("#FF453A") else textPrimary
        speedPaint.textSize = size * 0.30f
        canvas.drawText(speedKmh.toString(), cx, cy + size * 0.045f, speedPaint)

        unitPaint.color = activeColor
        unitPaint.textSize = size * 0.095f
        canvas.drawText("km/h", cx, cy + size * 0.165f, unitPaint)

        tripPaint.color = textSecondary
        tripPaint.textSize = size * 0.078f
        canvas.drawText(tripSummary, cx, cy + size * 0.29f, tripPaint)
    }

    private fun drawMiniSnowflake(canvas: Canvas, sx: Float, sy: Float, r: Float) {
        for (i in 0..2) {
            val rad = Math.toRadians(i * 60.0)
            val dx = (cos(rad) * r).toFloat()
            val dy = (sin(rad) * r).toFloat()
            canvas.drawLine(sx - dx, sy - dy, sx + dx, sy + dy, tickPaint)
        }
    }
}

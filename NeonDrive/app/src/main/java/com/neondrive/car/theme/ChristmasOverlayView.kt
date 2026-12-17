package com.neondrive.car.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultra-lightweight, touch-transparent Christmas overlay that layers over ANY NeonDrive theme
 * (Halo UNSC, Snoopy, Modo Base, Primavera, etc.):
 * - Evergreen pine garlands with twinkling multi-color Christmas lights & red ribbon bows
 * - Sculpted snow caps & translucent icicles along card corners and search bar
 * - Santa hat perched on the dock's Theme Avatar (Spartan / Snoopy / Palette) + holly on Settings
 * - Gentle low-CPU animated snowfall (~20 fps, auto-paused when off-screen)
 */
class ChristmasOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Anchors(
        val mapCard: View,
        val artworkCard: View,
        val quickCard: View,
        val alertBanner: View,
        val navBanner: View,
        val searchBox: View,
        val quickAlertBtn: View,
        val dockMapsBtn: View,
        val dockThemesBtn: View,
        val dockSettingsBtn: View
    )

    private data class SnowFlake(
        var xFrac: Float,
        var yFrac: Float,
        val radiusDp: Float,
        val speedY: Float,
        val driftX: Float,
        val phase: Float,
        val alpha: Int
    )

    private var anchors: Anchors? = null
    private var festiveEnabled: Boolean = false
    private var isPaused: Boolean = false
    private var animTick: Long = 0L

    private val dp = context.resources.displayMetrics.density
    private val selfLoc = IntArray(2)
    private val tmpLoc = IntArray(2)
    private val rectBuf = RectF()
    private val pathBuf = Path()

    private val snowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val snowShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#5590CAF9")
    }
    private val iciclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#BBE3F2FD")
    }
    private val pineDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FF144724")
    }
    private val pineMidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FF1E6B34")
    }
    private val pineLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FF2E8B47")
    }
    private val berryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFE53935")
    }
    private val bowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFD32F2F")
    }
    private val bowHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#FFFFCDD2")
    }
    private val bulbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bulbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val wirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#AA1B3B22")
        strokeWidth = 1.4f * dp
    }
    private val hatRedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FFD92929")
    }
    private val hatShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#FF8C1414")
        strokeWidth = 1.1f * dp
    }

    private val bulbColors = intArrayOf(
        Color.parseColor("#FFFFD54F"), // Warm gold
        Color.parseColor("#FFFF453A"), // Ruby red
        Color.parseColor("#FF38BDF8"), // Ice cyan
        Color.parseColor("#FF34C759"), // Emerald green
        Color.parseColor("#FFFF9F0A")  // Amber
    )

    private val snowflakes: List<SnowFlake> = List(34) { i ->
        val rnd = Random(1225 + i * 37)
        SnowFlake(
            xFrac = rnd.nextFloat(),
            yFrac = rnd.nextFloat(),
            radiusDp = 1.2f + rnd.nextFloat() * 2.1f,
            speedY = 0.0022f + rnd.nextFloat() * 0.0038f,
            driftX = (rnd.nextFloat() - 0.35f) * 0.0014f,
            phase = rnd.nextFloat() * (2f * PI.toFloat()),
            alpha = 110 + rnd.nextInt(125)
        )
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!festiveEnabled || isPaused || visibility != VISIBLE) return
            animTick++
            for (f in snowflakes) {
                f.yFrac += f.speedY
                f.xFrac += f.driftX + sin(animTick * 0.06f + f.phase) * 0.00055f
                if (f.yFrac > 1.03f) {
                    f.yFrac = -0.03f
                    f.xFrac = (f.xFrac + 0.37f) % 1f
                }
                if (f.xFrac < -0.02f) f.xFrac = 1.02f
                if (f.xFrac > 1.02f) f.xFrac = -0.02f
            }
            invalidate()
            postDelayed(this, 50L) // Smooth ~20 fps, minimal CPU on Allwinner T3L
        }
    }

    init {
        isClickable = false
        isFocusable = false
    }

    fun bindAnchors(a: Anchors) {
        anchors = a
        invalidate()
    }

    fun setFestiveEnabled(enabled: Boolean) {
        festiveEnabled = enabled
        visibility = if (enabled) VISIBLE else GONE
        removeCallbacks(tickRunnable)
        if (enabled && !isPaused) {
            post(tickRunnable)
        }
    }

    fun setAnimationPaused(paused: Boolean) {
        isPaused = paused
        removeCallbacks(tickRunnable)
        if (festiveEnabled && !paused && visibility == VISIBLE) {
            post(tickRunnable)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        super.onDetachedFromWindow()
    }

    private fun viewRect(v: View?): RectF? {
        if (v == null || v.visibility != VISIBLE || v.width <= 0 || v.height <= 0) return null
        v.getLocationInWindow(tmpLoc)
        val left = (tmpLoc[0] - selfLoc[0]).toFloat()
        val top = (tmpLoc[1] - selfLoc[1]).toFloat()
        return RectF(left, top, left + v.width, top + v.height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!festiveEnabled || width <= 0 || height <= 0) return
        getLocationInWindow(selfLoc)
        val a = anchors ?: return
        val phase = animTick * 0.14f

        // 1. Top Alert Banner garlands (when visible)
        viewRect(a.alertBanner)?.let { r ->
            drawCornerGarland(canvas, r.left + 8f * dp, r.top + 3f * dp, r.left + 145f * dp, r.top + 2f * dp, sag = 6f * dp, phase = phase, seed = 1)
            drawCornerGarland(canvas, r.right - 145f * dp, r.top + 2f * dp, r.right - 8f * dp, r.top + 3f * dp, sag = 6f * dp, phase = phase + 1.4f, seed = 2)
        }

        // 2. Full-height Map Card snowcaps, icicles & garland
        viewRect(a.mapCard)?.let { r ->
            // Top-left snowcap + icicles
            drawSnowCap(canvas, r.left + 12f * dp, r.top + 1f * dp, 130f * dp, 6.5f * dp)
            drawIcicles(canvas, r.left + 22f * dp, r.top + 4f * dp, 5)

            // Bottom-left and bottom-right snowdrifts
            drawSnowCap(canvas, r.left + 10f * dp, r.bottom - 5f * dp, 96f * dp, 5.5f * dp)
            drawSnowCap(canvas, r.right - 110f * dp, r.bottom - 5f * dp, 98f * dp, 5.5f * dp)

            // If navBanner is visible, decorate its top-right with pine garland + bow & bottom-left with icicles
            val navR = viewRect(a.navBanner)
            if (navR != null) {
                drawSnowCap(canvas, navR.left + 14f * dp, navR.top + 0.5f * dp, 150f * dp, 5f * dp)
                drawIcicles(canvas, navR.left + 18f * dp, navR.bottom - 1f * dp, 4)
                drawCornerGarland(canvas, navR.right - 165f * dp, navR.top + 2f * dp, navR.right - 6f * dp, navR.top + 4f * dp, sag = 5f * dp, phase = phase + 0.8f, seed = 3)
                drawRedBow(canvas, navR.right - 88f * dp, navR.top + 4f * dp, 7.5f * dp)
            } else {
                // Idle map: subtle pine garland along top-right corner
                drawCornerGarland(canvas, r.right - 155f * dp, r.top + 3f * dp, r.right - 12f * dp, r.top + 5f * dp, sag = 5f * dp, phase = phase + 0.8f, seed = 3)
                drawSnowCap(canvas, r.centerX() - 60f * dp, r.top + 1f * dp, 120f * dp, 5f * dp)
            }
        }

        // Quick GPS Alert Pill tiny holly sprigs at corners
        viewRect(a.quickAlertBtn)?.let { r ->
            drawMiniHolly(canvas, r.left + 6f * dp, r.top + 2f * dp, 0.85f)
            drawMiniHolly(canvas, r.right - 6f * dp, r.top + 2f * dp, 0.85f)
        }

        // 3. Top-Right Fused Hero + Music Card garlands, snow & big festive bow
        viewRect(a.artworkCard)?.let { r ->
            // Top-left frosted snow cap
            drawSnowCap(canvas, r.left + 12f * dp, r.top + 1f * dp, 138f * dp, 6.5f * dp)

            // Top-right curved pine garland + vivid red ribbon bow!
            drawCornerGarland(canvas, r.right - 115f * dp, r.top + 3f * dp, r.right - 8f * dp, r.top + 6f * dp, sag = 5f * dp, phase = phase + 2.1f, seed = 4)
            drawVerticalGarland(canvas, r.right - 4f * dp, r.top + 12f * dp, r.top + 88f * dp, phase = phase + 2.6f, seed = 5)
            drawRedBow(canvas, r.right - 16f * dp, r.top + 14f * dp, 11.5f * dp)

            // Bottom rim of Music Card / seam above Quick Actions: lush glowing garland!
            drawCornerGarland(canvas, r.left + 10f * dp, r.bottom - 2f * dp, r.centerX() - 4f * dp, r.bottom - 1f * dp, sag = 4.5f * dp, phase = phase + 0.4f, seed = 6)
            drawCornerGarland(canvas, r.centerX() + 4f * dp, r.bottom - 1f * dp, r.right - 10f * dp, r.bottom - 2f * dp, sag = 4.5f * dp, phase = phase + 1.9f, seed = 7)
        }

        // 4. Bottom-Right Quick Actions & Search Bar snow caps + top corner sprigs
        viewRect(a.quickCard)?.let { r ->
            drawMiniHolly(canvas, r.left + 14f * dp, r.top + 4f * dp, 1.05f)
            drawMiniHolly(canvas, r.right - 14f * dp, r.top + 4f * dp, 1.05f)
        }
        viewRect(a.searchBox)?.let { r ->
            drawSnowCap(canvas, r.left + 8f * dp, r.top + 0.5f * dp, 62f * dp, 4.5f * dp)
            drawSnowCap(canvas, r.right - 68f * dp, r.top + 0.5f * dp, 60f * dp, 4.5f * dp)
        }

        // 5. Left Dock Festive Accents: Santa Hat on Avatar, mini lights on Map pin, holly on Settings!
        viewRect(a.dockThemesBtn)?.let { r ->
            drawSantaHat(canvas, r.centerX(), r.top + 4f * dp, r.width() * 0.62f)
        }
        viewRect(a.dockMapsBtn)?.let { r ->
            drawTinyBulb(canvas, r.left + 9f * dp, r.top + 11f * dp, bulbColors[0], phase + 0.2f, 2.2f * dp)
            drawTinyBulb(canvas, r.right - 9f * dp, r.top + 13f * dp, bulbColors[1], phase + 1.7f, 2.2f * dp)
            drawTinyBulb(canvas, r.centerX(), r.top + 6f * dp, bulbColors[2], phase + 3.1f, 2.1f * dp)
        }
        viewRect(a.dockSettingsBtn)?.let { r ->
            drawMiniHolly(canvas, r.right - 9f * dp, r.bottom - 10f * dp, 0.9f)
        }

        // 6. Gentle animated falling snow across the entire cockpit
        val w = width.toFloat()
        val h = height.toFloat()
        for (f in snowflakes) {
            val sx = f.xFrac * w
            val sy = f.yFrac * h
            snowPaint.color = Color.argb(f.alpha, 245, 250, 255)
            canvas.drawCircle(sx, sy, f.radiusDp * dp, snowPaint)
        }
    }

    private fun drawSnowCap(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        pathBuf.reset()
        pathBuf.moveTo(x, y + h * 0.35f)
        pathBuf.cubicTo(x + w * 0.18f, y - h * 0.55f, x + w * 0.38f, y + h * 0.65f, x + w * 0.58f, y - h * 0.30f)
        pathBuf.cubicTo(x + w * 0.78f, y - h * 0.75f, x + w * 0.90f, y + h * 0.45f, x + w, y + h * 0.30f)
        pathBuf.cubicTo(x + w * 0.84f, y + h * 1.15f, x + w * 0.22f, y + h * 1.10f, x, y + h * 0.35f)
        pathBuf.close()

        canvas.save()
        canvas.translate(0f, 1.5f * dp)
        canvas.drawPath(pathBuf, snowShadowPaint)
        canvas.restore()

        snowPaint.color = Color.parseColor("#EBF4FAFF")
        canvas.drawPath(pathBuf, snowPaint)
    }

    private fun drawIcicles(canvas: Canvas, startX: Float, y: Float, count: Int) {
        for (i in 0 until count) {
            val ix = startX + i * 11f * dp
            val len = (7f + ((i * 5 + 3) % 8)) * dp
            val halfW = (2.0f + (i % 2) * 0.7f) * dp
            pathBuf.reset()
            pathBuf.moveTo(ix - halfW, y)
            pathBuf.lineTo(ix + halfW, y)
            pathBuf.lineTo(ix + halfW * 0.15f, y + len)
            pathBuf.close()
            canvas.drawPath(pathBuf, iciclePaint)
        }
    }

    private fun drawCornerGarland(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        sag: Float,
        phase: Float,
        seed: Int
    ) {
        val steps = 16
        val midX = (x0 + x1) * 0.5f
        val midY = (y0 + y1) * 0.5f + sag

        // Draw evergreen pine needles along quadratic curve
        pineDarkPaint.strokeWidth = 3.2f * dp
        pineMidPaint.strokeWidth = 2.4f * dp
        pineLightPaint.strokeWidth = 1.6f * dp

        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val inv = 1f - t
            val px = inv * inv * x0 + 2f * inv * t * midX + t * t * x1
            val py = inv * inv * y0 + 2f * inv * t * midY + t * t * y1

            val needleLen = (5.5f + (i % 3) * 1.8f) * dp
            val angleBase = if (i % 2 == 0) 0.75f else -0.65f
            val dx1 = cos(angleBase) * needleLen
            val dy1 = sin(angleBase) * needleLen
            canvas.drawLine(px, py, px + dx1, py + dy1, pineDarkPaint)
            canvas.drawLine(px, py, px - dx1 * 0.7f, py + needleLen * 0.65f, pineMidPaint)
            if (i % 2 == 0) {
                canvas.drawLine(px, py, px + dx1 * 0.45f, py - needleLen * 0.55f, pineLightPaint)
            }
        }

        // Fairy lights & holly berries along the garland
        val bulbCount = 5
        for (b in 0 until bulbCount) {
            val t = (b + 0.5f) / bulbCount.toFloat()
            val inv = 1f - t
            val bx = inv * inv * x0 + 2f * inv * t * midX + t * t * x1
            val by = inv * inv * y0 + 2f * inv * t * midY + t * t * y1 + 1.5f * dp
            val color = bulbColors[(b + seed) % bulbColors.size]
            drawTinyBulb(canvas, bx, by, color, phase + b * 1.1f + seed, 2.7f * dp)
        }
    }

    private fun drawVerticalGarland(canvas: Canvas, x: Float, y0: Float, y1: Float, phase: Float, seed: Int) {
        val steps = 10
        pineDarkPaint.strokeWidth = 3.0f * dp
        pineMidPaint.strokeWidth = 2.1f * dp
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val py = y0 + (y1 - y0) * t
            val len = (5.0f + (i % 3) * 1.6f) * dp
            canvas.drawLine(x, py, x - len * 0.85f, py + len * 0.45f, pineDarkPaint)
            canvas.drawLine(x, py, x - len * 0.55f, py - len * 0.35f, pineMidPaint)
        }
        for (b in 0..2) {
            val t = (b + 0.5f) / 3f
            val by = y0 + (y1 - y0) * t
            drawTinyBulb(canvas, x - 3f * dp, by, bulbColors[(b + seed) % bulbColors.size], phase + b * 1.3f, 2.5f * dp)
        }
    }

    private fun drawTinyBulb(canvas: Canvas, cx: Float, cy: Float, color: Int, phase: Float, radius: Float) {
        val twinkle = 0.62f + 0.38f * sin(phase)
        val glowAlpha = (115 * twinkle).toInt().coerceIn(30, 150)
        bulbGlowPaint.color = Color.argb(glowAlpha, Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawCircle(cx, cy, radius * 2.35f, bulbGlowPaint)

        bulbCorePaint.color = color
        canvas.drawCircle(cx, cy, radius, bulbCorePaint)

        bulbCorePaint.color = Color.argb((210 * twinkle).toInt(), 255, 255, 255)
        canvas.drawCircle(cx - radius * 0.25f, cy - radius * 0.25f, radius * 0.38f, bulbCorePaint)
    }

    private fun drawRedBow(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        bowHighlightPaint.strokeWidth = 1.2f * dp
        // Ribbon tails
        pathBuf.reset()
        pathBuf.moveTo(cx, cy + size * 0.1f)
        pathBuf.lineTo(cx - size * 0.65f, cy + size * 1.15f)
        pathBuf.lineTo(cx - size * 0.18f, cy + size * 0.95f)
        pathBuf.close()
        canvas.drawPath(pathBuf, bowPaint)

        pathBuf.reset()
        pathBuf.moveTo(cx, cy + size * 0.1f)
        pathBuf.lineTo(cx + size * 0.72f, cy + size * 1.05f)
        pathBuf.lineTo(cx + size * 0.24f, cy + size * 0.92f)
        pathBuf.close()
        canvas.drawPath(pathBuf, bowPaint)

        // Left & right bow loops
        rectBuf.set(cx - size * 1.05f, cy - size * 0.55f, cx - size * 0.05f, cy + size * 0.38f)
        canvas.drawOval(rectBuf, bowPaint)
        canvas.drawOval(rectBuf, bowHighlightPaint)

        rectBuf.set(cx + size * 0.05f, cy - size * 0.55f, cx + size * 1.05f, cy + size * 0.38f)
        canvas.drawOval(rectBuf, bowPaint)
        canvas.drawOval(rectBuf, bowHighlightPaint)

        // Center knot
        canvas.drawCircle(cx, cy - size * 0.06f, size * 0.28f, bowPaint)
        canvas.drawCircle(cx, cy - size * 0.06f, size * 0.28f, bowHighlightPaint)
    }

    private fun drawMiniHolly(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        val s = 5.2f * dp * scale
        pineMidPaint.strokeWidth = 3.2f * dp * scale
        canvas.drawLine(cx, cy, cx - s * 1.3f, cy - s * 0.35f, pineMidPaint)
        canvas.drawLine(cx, cy, cx + s * 1.3f, cy - s * 0.35f, pineMidPaint)
        canvas.drawCircle(cx - s * 0.35f, cy + s * 0.18f, 2.0f * dp * scale, berryPaint)
        canvas.drawCircle(cx + s * 0.35f, cy + s * 0.18f, 2.0f * dp * scale, berryPaint)
        canvas.drawCircle(cx, cy - s * 0.22f, 2.1f * dp * scale, berryPaint)
    }

    private fun drawSantaHat(canvas: Canvas, cx: Float, brimY: Float, hatWidth: Float) {
        val hw = hatWidth * 0.5f
        val hh = hatWidth * 0.62f

        // Red pointed hat body curling right
        pathBuf.reset()
        pathBuf.moveTo(cx - hw * 0.88f, brimY + 1.5f * dp)
        pathBuf.cubicTo(cx - hw * 0.55f, brimY - hh * 1.05f, cx + hw * 0.45f, brimY - hh * 1.12f, cx + hw * 1.08f, brimY - hh * 0.25f)
        pathBuf.cubicTo(cx + hw * 0.85f, brimY - hh * 0.05f, cx + hw * 0.80f, brimY + 1.5f * dp, cx + hw * 0.82f, brimY + 1.5f * dp)
        pathBuf.close()
        canvas.drawPath(pathBuf, hatRedPaint)
        canvas.drawPath(pathBuf, hatShadePaint)

        // Fluffy white fur brim
        snowPaint.color = Color.parseColor("#FFFDFEFF")
        rectBuf.set(cx - hw * 0.96f, brimY - 1.5f * dp, cx + hw * 0.96f, brimY + 4.2f * dp)
        canvas.drawRoundRect(rectBuf, 3f * dp, 3f * dp, snowPaint)

        // Fluffy white pom-pom at tip
        canvas.drawCircle(cx + hw * 1.10f, brimY - hh * 0.18f, 3.4f * dp, snowPaint)
    }
}

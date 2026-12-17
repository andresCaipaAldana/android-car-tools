package com.ytmrs.car.ui.views

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.ytmrs.car.data.YtmImageCache
import com.ytmrs.car.theme.YtmThemePreset
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated Kawarp Album-Art Backdrop ported from ytm-rs/src/backdrop.rs + nowplaying.rs:
 * - Crossfades smoothly between tracks' 64x64 Kawarp-tinted & blurred palettes.
 * - Slowly drifts, counter-rotates and pulses two bilinearly upscaled layers when mode == "kawarp".
 * - Supports `cover_static`, `accent_gradient`, `solid`, and `reCover` full-bleed left cover with horizontal fade!
 */
class KawarpBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrixA = Matrix()
    private val matrixB = Matrix()

    private var prevBlurred: Bitmap? = null
    private var currBlurred: Bitmap? = null
    private var fullCover: Bitmap? = null
    private var crossfadeStartMs = 0L

    private var preset: YtmThemePreset? = null
    private var isBrowseSurface = false
    private var isLightMode = false
    private var isMusicPlaying = false
    private var phaseSec = 0.0
    private var lastFrameMs = 0L

    fun configureMode(browseSurface: Boolean) {
        isBrowseSurface = browseSurface
        invalidate()
    }

    fun setTheme(theme: YtmThemePreset, light: Boolean) {
        preset = theme
        isLightMode = light
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        if (isMusicPlaying != playing) {
            isMusicPlaying = playing
            lastFrameMs = System.currentTimeMillis()
            if (playing) postInvalidateOnAnimation()
        }
    }

    fun setArtwork(palette: YtmImageCache.CoverPalette?, hdCover: Bitmap?) {
        val incoming = palette?.blurred64
        if (incoming !== currBlurred) {
            prevBlurred = currBlurred
            currBlurred = incoming
            crossfadeStartMs = System.currentTimeMillis()
        }
        fullCover = hdCover
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val look = preset
        if (isBrowseSurface && isLightMode) {
            canvas.drawColor(Color.rgb(246, 244, 248))
            return
        }

        val baseColor = look?.solidColor ?: Color.rgb(12, 10, 14)
        canvas.drawColor(baseColor)

        val now = System.currentTimeMillis()
        if (lastFrameMs == 0L) lastFrameMs = now
        val dt = ((now - lastFrameMs).coerceIn(0L, 100L)) / 1000.0
        lastFrameMs = now

        val speed = (look?.animSpeed ?: 1.0f).toDouble()
        val animate = !isBrowseSurface && isMusicPlaying && (look?.bgMode == "kawarp" || look == null)
        if (animate) {
            phaseSec += dt * speed
        }

        val art = currBlurred
        if (art == null || look?.bgMode == "solid") {
            return
        }

        // `reCover` full-bleed high-res cover on the left fading smoothly to dark on the right
        if (!isBrowseSurface && look?.fullbleedLeftCover == true && fullCover != null) {
            val cov = fullCover!!
            val side = maxOf(h, w * 0.56f)
            val dst = RectF(0f, (h - side) * 0.5f, side, (h + side) * 0.5f)
            bitmapPaint.alpha = 235
            canvas.drawBitmap(cov, null, dst, bitmapPaint)
            scrimPaint.shader = LinearGradient(
                side * 0.25f, 0f, side, 0f,
                intArrayOf(Color.TRANSPARENT, Color.argb(190, 12, 10, 14), baseColor),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
            scrimPaint.shader = null
            return
        }

        val fadeElapsed = (now - crossfadeStartMs) / 1100f
        val blend = fadeElapsed.coerceIn(0f, 1f)

        val dimFactor = if (isBrowseSurface) 0.34f else (look?.npDim ?: 0.68f)

        if (blend < 1f && prevBlurred != null) {
            drawWarpedLayer(canvas, prevBlurred!!, w, h, phaseSec, ((1f - blend) * dimFactor * 255f).toInt())
        }
        drawWarpedLayer(canvas, art, w, h, phaseSec, (blend * dimFactor * 255f).toInt())

        // Soft darkening scrim so white lyrics & text always pop cleanly (just like ytm-rs readable_dim + scrim)
        val scrimAlpha = if (isBrowseSurface) {
            165
        } else {
            ((look?.scrimAlpha ?: 0.28f) * 255f).toInt().coerceIn(45, 175)
        }
        scrimPaint.shader = null
        scrimPaint.color = Color.argb(scrimAlpha, 8, 7, 11)
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        if (animate || blend < 1f) {
            postInvalidateDelayed(33L) // Smooth 30 FPS low-power car animation
        }
    }

    private fun drawWarpedLayer(canvas: Canvas, bmp: Bitmap, w: Float, h: Float, t: Double, alpha: Int) {
        if (alpha <= 2) return
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val baseScale = maxOf(w / bw, h / bh) * 1.48f

        // Primary drifting & breathing Kawarp layer
        val driftX = (sin(t * 0.23) * w * 0.08).toFloat()
        val driftY = (cos(t * 0.19) * h * 0.08).toFloat()
        val pulse = (1.0 + sin(t * 0.41) * 0.06).toFloat()
        val degA = (t * 4.2 % 360.0).toFloat()

        matrixA.reset()
        matrixA.postTranslate(-bw * 0.5f, -bh * 0.5f)
        matrixA.postScale(baseScale * pulse, baseScale * pulse)
        matrixA.postRotate(degA)
        matrixA.postTranslate(w * 0.5f + driftX, h * 0.5f + driftY)

        bitmapPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bmp, matrixA, bitmapPaint)

        // Secondary counter-rotating translucent wave layer for authentic Kawarp fluid motion
        if (!isBrowseSurface) {
            val degB = (-t * 3.1 % 360.0).toFloat()
            val driftBX = (cos(t * 0.29) * w * 0.10).toFloat()
            val driftBY = (sin(t * 0.21) * h * 0.09).toFloat()
            matrixB.reset()
            matrixB.postTranslate(-bw * 0.5f, -bh * 0.5f)
            matrixB.postScale(baseScale * 1.15f, baseScale * 1.15f)
            matrixB.postRotate(degB)
            matrixB.postTranslate(w * 0.5f + driftBX, h * 0.5f + driftBY)
            bitmapPaint.alpha = (alpha * 0.52f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, matrixB, bitmapPaint)
        }
    }
}

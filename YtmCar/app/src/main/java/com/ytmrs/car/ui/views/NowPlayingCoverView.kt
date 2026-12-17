package com.ytmrs.car.ui.views

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.ytmrs.car.theme.YtmThemePreset
import kotlin.math.min

/**
 * Renders Now Playing's high-resolution album cover sleeve with deep ambient shadow,
 * rounded corners (`cover.radius` from the active theme JSON), OR a continuously spinning
 * vinyl disc when the `Spinning Record` theme is active!
 */
class NowPlayingCoverView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var coverBitmap: Bitmap? = null
    private var bitmapShader: BitmapShader? = null
    private val shaderMatrix = Matrix()

    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 0, 0, 0)
    }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 38, 34, 46)
    }
    private val vinylGroovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(38, 255, 255, 255)
    }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(16, 14, 20)
    }

    private var isRecordMode = false
    private var spinSecs = 45f
    private var radiusDp = 12f
    private var isPlaying = false
    private var angleDeg = 0f
    private var lastMs = 0L

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // Enables smooth blur shadow on API 24-31
    }

    fun setCover(bmp: Bitmap?) {
        coverBitmap = bmp
        bitmapShader = bmp?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        invalidate()
    }

    fun setTheme(preset: YtmThemePreset) {
        isRecordMode = preset.isSpinningRecord
        spinSecs = if (preset.spinSecs > 1f) preset.spinSecs else 45f
        radiusDp = preset.coverRadiusDp
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        isPlaying = playing
        lastMs = System.currentTimeMillis()
        if (playing || isRecordMode) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val pad = 16f * density
        val side = (min(w, h) - pad * 2f).coerceAtLeast(40f)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rect = RectF(cx - side * 0.5f, cy - side * 0.5f, cx + side * 0.5f, cy + side * 0.5f)

        shadowPaint.setShadowLayer(14f * density, 0f, 7f * density, Color.argb(145, 0, 0, 0))

        val bmp = coverBitmap
        val shader = bitmapShader

        if (isRecordMode) {
            val now = System.currentTimeMillis()
            if (lastMs == 0L) lastMs = now
            val dt = ((now - lastMs).coerceIn(0L, 100L)) / 1000f
            lastMs = now
            if (isPlaying) {
                angleDeg = (angleDeg + (360f / spinSecs) * dt) % 360f
            }

            val r = side * 0.5f
            canvas.drawCircle(cx, cy, r, shadowPaint)

            if (bmp != null && shader != null) {
                shaderMatrix.reset()
                val scale = maxOf(side / bmp.width, side / bmp.height)
                shaderMatrix.postTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
                shaderMatrix.postScale(scale, scale)
                shaderMatrix.postRotate(angleDeg)
                shaderMatrix.postTranslate(cx, cy)
                shader.setLocalMatrix(shaderMatrix)
                artPaint.shader = shader
                canvas.drawCircle(cx, cy, r, artPaint)
                artPaint.shader = null
            } else {
                canvas.drawCircle(cx, cy, r, placeholderPaint)
            }

            // Subtle vinyl rim, inner ring & center spindle hole
            canvas.drawCircle(cx, cy, r - 2f, vinylGroovePaint)
            canvas.drawCircle(cx, cy, r * 0.34f, vinylGroovePaint)
            canvas.drawCircle(cx, cy, r * 0.085f, holePaint)
            canvas.drawCircle(cx, cy, r * 0.085f, vinylGroovePaint)

            if (isPlaying) {
                postInvalidateDelayed(33L)
            }
        } else {
            val cornerPx = radiusDp * density
            canvas.drawRoundRect(rect, cornerPx, cornerPx, shadowPaint)
            if (bmp != null && shader != null) {
                shaderMatrix.reset()
                val scale = maxOf(side / bmp.width, side / bmp.height)
                shaderMatrix.postTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
                shaderMatrix.postScale(scale, scale)
                shaderMatrix.postTranslate(cx, cy)
                shader.setLocalMatrix(shaderMatrix)
                artPaint.shader = shader
                canvas.drawRoundRect(rect, cornerPx, cornerPx, artPaint)
                artPaint.shader = null
            } else {
                canvas.drawRoundRect(rect, cornerPx, cornerPx, placeholderPaint)
            }
        }
    }
}

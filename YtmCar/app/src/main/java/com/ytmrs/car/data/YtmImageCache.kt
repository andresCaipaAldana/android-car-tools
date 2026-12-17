package com.ytmrs.car.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import com.ytmrs.car.api.YtmInnerTubeClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight cover-art loader + disk cache + Kawarp 64x64 blurred backdrop & vivid accent extractor
 * ported from ytm-rs/src/art.rs (optimized for 2 GB RAM car head units).
 */
class YtmImageCache(context: Context) {

    data class CoverPalette(
        val blurred64: Bitmap,
        val accentColor: Int,
        val darkTintColor: Int,
        val brightness: Float
    )

    private val diskDir = File(context.cacheDir, "covers_cache").apply { mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)

    // Cap memory cache to 16 MB so total app PSS stays super low on 2 GB RAM head unit
    private val memCache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun getFromMemory(key: String): Bitmap? = memCache.get(key)

    fun loadInto(
        imageView: ImageView,
        urlOrPath: String,
        localFallbackPath: String? = null,
        targetPx: Int = 256,
        onLoaded: ((Bitmap) -> Unit)? = null
    ) {
        val effectiveKey = "$localFallbackPath|$urlOrPath|$targetPx"
        imageView.tag = effectiveKey

        memCache.get(effectiveKey)?.let { bmp ->
            imageView.setImageBitmap(bmp)
            onLoaded?.invoke(bmp)
            return
        }

        pool.execute {
            val bmp = fetchBitmapSync(urlOrPath, localFallbackPath, targetPx)
            if (bmp != null) {
                memCache.put(effectiveKey, bmp)
                mainHandler.post {
                    if (imageView.tag == effectiveKey) {
                        imageView.setImageBitmap(bmp)
                    }
                    onLoaded?.invoke(bmp)
                }
            }
        }
    }

    fun loadBitmapAsync(
        urlOrPath: String,
        localFallbackPath: String? = null,
        targetPx: Int = 544,
        callback: (Bitmap?) -> Unit
    ) {
        val key = "$localFallbackPath|$urlOrPath|$targetPx"
        memCache.get(key)?.let {
            callback(it)
            return
        }
        pool.execute {
            val bmp = fetchBitmapSync(urlOrPath, localFallbackPath, targetPx)
            if (bmp != null) memCache.put(key, bmp)
            mainHandler.post { callback(bmp) }
        }
    }

    fun fetchBitmapSync(urlOrPath: String, localFallbackPath: String? = null, targetPx: Int = 544): Bitmap? {
        // 1. Offline downloaded cover file first!
        if (!localFallbackPath.isNullOrBlank()) {
            val localFile = File(localFallbackPath)
            if (localFile.isFile && localFile.length() > 0) {
                decodeSquareScaled(localFile.readBytes(), targetPx)?.let { return it }
            }
        }
        if (urlOrPath.isBlank()) return null

        // If urlOrPath itself is a local file path
        if (urlOrPath.startsWith("/")) {
            val f = File(urlOrPath)
            if (f.isFile) return decodeSquareScaled(f.readBytes(), targetPx)
        }

        val diskFile = File(diskDir, "${sha1Hex(urlOrPath)}.jpg")
        if (diskFile.isFile && diskFile.length() > 0) {
            decodeSquareScaled(diskFile.readBytes(), targetPx)?.let { return it }
        }

        return runCatching {
            val bytes = downloadRawBytes(urlOrPath) ?: return null
            runCatching { diskFile.writeBytes(bytes) }
            decodeSquareScaled(bytes, targetPx)
        }.getOrNull()
    }

    /**
     * Downloads raw cover image and normalizes it to a clean square JPEG (up to 600x600)
     * for offline storage & M4A embedding (just like ytm-rs playlist_cover / cover tagger).
     */
    fun downloadSquareCoverJpeg(url: String, maxSide: Int = 600): ByteArray? {
        if (url.isBlank()) return null
        val raw = downloadRawBytes(url) ?: return null
        val bmp = decodeSquareScaled(raw, maxSide) ?: return raw
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }

    private fun downloadRawBytes(url: String): ByteArray? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty("User-Agent", YtmInnerTubeClient.WEB_UA)
        }
        if (conn.responseCode !in 200..299) return null
        conn.inputStream.use { it.readBytes() }
    }.getOrNull()

    private fun decodeSquareScaled(bytes: ByteArray, targetPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        val minDim = min(bounds.outWidth, bounds.outHeight)
        while (minDim / (sample * 2) >= targetPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        // Center-crop 4:3 YouTube thumbnails to 1:1 square sleeve (removes black letterbox bars!)
        val w = decoded.width
        val h = decoded.height
        val side = min(w, h)
        val cropped = if (w != h) {
            Bitmap.createBitmap(decoded, (w - side) / 2, (h - side) / 2, side, side)
        } else {
            decoded
        }
        if (side > targetPx && targetPx > 0) {
            Bitmap.createScaledBitmap(cropped, targetPx, targetPx, true)
        } else {
            cropped
        }
    }.getOrNull()

    /**
     * Port of ytm-rs/src/art.rs:
     * Resizes cover to 64x64, extracts vivid lifted accent color across 12 hue bins,
     * tints dark areas toward the accent (45% Kawarp pull), and box-blurs 6 passes.
     */
    fun extractKawarpPalette(source: Bitmap, saturationBoost: Float = 1.5f): CoverPalette {
        val n = 64
        val small = Bitmap.createScaledBitmap(source, n, n, true)
        val pixels = IntArray(n * n)
        small.getPixels(pixels, 0, n, 0, 0, n, n)

        val binScore = FloatArray(12)
        val binR = FloatArray(12)
        val binG = FloatArray(12)
        val binB = FloatArray(12)
        var vividCount = 0
        var lumaSum = 0f
        val hsv = FloatArray(3)

        for (px in pixels) {
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            lumaSum += luma
            Color.RGBToHSV(r, g, b, hsv)
            val sat = hsv[1]
            val v = hsv[2]
            // Vividness only counts where color is genuinely visible (ignores near-black sensor noise)
            val score = sat * v * (1f - (luma - 0.55f).coerceAtLeast(0f) * 0.9f)
            if (score > 0.08f && luma in 0.06f..0.92f) {
                vividCount++
                val bin = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
                binScore[bin] += score
                binR[bin] += r * score
                binG[bin] += g * score
                binB[bin] += b * score
            }
        }

        val avgBrightness = (lumaSum / (n * n)).coerceIn(0f, 1f)
        val bestBin = binScore.indices.maxByOrNull { binScore[it] } ?: 0
        val hasVivid = vividCount >= (n * n * 0.015f) && binScore[bestBin] > 0f

        var accR = 255f
        var accG = 48f
        var accB = 72f
        if (hasVivid) {
            val w = binScore[bestBin]
            accR = binR[bestBin] / w
            accG = binG[bestBin] / w
            accB = binB[bestBin] / w
            // Lift accent luma so it has >= 3:1 contrast on dark surfaces
            val accLuma = 0.299f * accR + 0.587f * accG + 0.114f * accB
            if (accLuma < 115f) {
                val lift = (115f - accLuma) / 255f
                accR = accR + (255f - accR) * lift
                accG = accG + (255f - accG) * lift
                accB = accB + (255f - accB) * lift
            }
        } else {
            accR = 210f; accG = 208f; accB = 216f
        }
        val accentColor = Color.rgb(
            accR.roundToInt().coerceIn(0, 255),
            accG.roundToInt().coerceIn(0, 255),
            accB.roundToInt().coerceIn(0, 255)
        )

        // Tint dark pixels toward dimmed accent & boost saturation before 6-pass box blur
        val tintR = accR * 0.42f
        val tintG = accG * 0.42f
        val tintB = accB * 0.42f
        val darkTintColor = Color.rgb(
            (accR * 0.16f).roundToInt().coerceIn(10, 60),
            (accG * 0.16f).roundToInt().coerceIn(10, 60),
            (accB * 0.16f).roundToInt().coerceIn(12, 65)
        )

        var rBuf = FloatArray(n * n)
        var gBuf = FloatArray(n * n)
        var bBuf = FloatArray(n * n)

        for (i in pixels.indices) {
            var r = Color.red(pixels[i]).toFloat()
            var g = Color.green(pixels[i]).toFloat()
            var b = Color.blue(pixels[i]).toFloat()
            val l = (0.299f * r + 0.587f * g + 0.114f * b)
            if (hasVivid) {
                val darkPull = (1f - (l / 140f).coerceIn(0f, 1f)) * 0.45f
                r += (tintR - r) * darkPull
                g += (tintG - g) * darkPull
                b += (tintB - b) * darkPull
            }
            val gray = 0.299f * r + 0.587f * g + 0.114f * b
            r = (gray + (r - gray) * saturationBoost).coerceIn(0f, 255f)
            g = (gray + (g - gray) * saturationBoost).coerceIn(0f, 255f)
            b = (gray + (b - gray) * saturationBoost).coerceIn(0f, 255f)
            rBuf[i] = r
            gBuf[i] = g
            bBuf[i] = b
        }

        // 6-pass separable 5-tap blur on 64x64 (super cheap: 64*64*6 = 24k ops, < 0.4 ms!)
        val tmpR = FloatArray(n * n)
        val tmpG = FloatArray(n * n)
        val tmpB = FloatArray(n * n)
        val radius = 4
        repeat(6) {
            // Horizontal
            for (y in 0 until n) {
                val row = y * n
                for (x in 0 until n) {
                    var sr = 0f; var sg = 0f; var sb = 0f; var cnt = 0
                    for (dx in -radius..radius) {
                        val xx = (x + dx).coerceIn(0, n - 1)
                        val idx = row + xx
                        sr += rBuf[idx]; sg += gBuf[idx]; sb += bBuf[idx]; cnt++
                    }
                    val outIdx = row + x
                    tmpR[outIdx] = sr / cnt; tmpG[outIdx] = sg / cnt; tmpB[outIdx] = sb / cnt
                }
            }
            // Vertical
            for (y in 0 until n) {
                for (x in 0 until n) {
                    var sr = 0f; var sg = 0f; var sb = 0f; var cnt = 0
                    for (dy in -radius..radius) {
                        val yy = (y + dy).coerceIn(0, n - 1)
                        val idx = yy * n + x
                        sr += tmpR[idx]; sg += tmpG[idx]; sb += tmpB[idx]; cnt++
                    }
                    val outIdx = y * n + x
                    rBuf[outIdx] = sr / cnt; gBuf[outIdx] = sg / cnt; bBuf[outIdx] = sb / cnt
                }
            }
        }

        val outPixels = IntArray(n * n)
        for (i in outPixels.indices) {
            outPixels[i] = Color.rgb(
                rBuf[i].roundToInt().coerceIn(0, 255),
                gBuf[i].roundToInt().coerceIn(0, 255),
                bBuf[i].roundToInt().coerceIn(0, 255)
            )
        }
        val blurred = Bitmap.createBitmap(outPixels, n, n, Bitmap.Config.ARGB_8888)
        return CoverPalette(
            blurred64 = blurred,
            accentColor = accentColor,
            darkTintColor = darkTintColor,
            brightness = avgBrightness
        )
    }

    private fun sha1Hex(s: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

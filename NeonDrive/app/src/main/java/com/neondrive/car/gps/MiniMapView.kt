package com.neondrive.car.gps

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.data.GpsAlertPoint
import com.neondrive.car.data.SpeedCameraCatalog
import com.neondrive.car.nav.ActiveRoute
import com.neondrive.car.theme.DriveThemeId
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

enum class MapStyle(val key: String, val shortLabel: String) {
    AUTO("auto", "Auto"),
    DARK("dark", "Oscuro"),
    LIGHT("light", "Claro"),
    SATELLITE("sat", "Satélite");

    fun next(): MapStyle {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromKey(key: String?): MapStyle =
            values().firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * Lightweight native automotive 2D & Level 3 3D Perspective Map View:
 * - True 3D cockpit camera perspective (50° tilt, forward focal offset, horizon sky & distance haze)
 * - Real 3D extruded OSM buildings (with directional lighting, theme styling & snowy Christmas roofs)
 * - Watermark-free OSM tiles (with tuned dark navy filter) + Esri World Imagery satellite
 * - Smooth animated 2D <-> 3D camera transition, Heading-Up rotation, 3D ground-plane finger panning
 * - Active OSRM turn-by-turn route ribbon, 300m radar rings, thematic 3D vehicle cursor & offline cache
 */
class MiniMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val tileRootDir = File(context.cacheDir, "map_tiles_v4b").apply { mkdirs() }
    private val buildingStore = Building3DStore(context)

    private var lat: Double = 6.1515
    private var lon: Double = -75.6164
    private var hasGpsFix: Boolean = false
    private var bearingDeg: Float = 0f
    private var zoom: Int = 16

    private var themeId: DriveThemeId = DriveThemeId.CARPLAY_DARK
    private var isThemeDark: Boolean = true
    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var secondaryColor: Int = Color.parseColor("#F5A623")
    private var mapStyle: MapStyle = MapStyle.AUTO
    private var headingUp: Boolean = true
    private var christmasMode: Boolean = false

    // Level 3: 3D Perspective & Extruded Buildings state
    private var is3dEnabled: Boolean = true
    private var is3dBuildingsEnabled: Boolean = true
    private var currentTiltDeg: Float = MAX_TILT_DEG
    private var tiltAnimator: ValueAnimator? = null

    private val camera3d = Camera()
    private val groundMatrix = Matrix()
    private val invGroundMatrix = Matrix()
    private val roofMatrix = Matrix()
    private val touchPts = FloatArray(4)

    private var activeRoute: ActiveRoute? = null

    // Finger panning offset (in world pixels at current zoom)
    private var panPxX: Double = 0.0
    private var panPxY: Double = 0.0
    private var isUserPanned: Boolean = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var movedDistance = 0f

    var onPanStateChanged: ((Boolean) -> Unit)? = null
    var onMapTapped: (() -> Unit)? = null

    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val darkMapFilter = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -0.84f, 0f, 0f, 0f, 224f,
                0f, -0.82f, 0f, 0f, 232f,
                0f, 0f, -0.76f, 0f, 240f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1EFFFFFF")
        strokeWidth = 1f
    }
    private val routeHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 16f
    }
    private val routeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 7.5f
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4.5f
    }
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.WHITE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#66000000")
    }
    private val alertFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val alertRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.parseColor("#99FF5252")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 22f
    }
    private val camTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        textSize = 10.5f * context.resources.displayMetrics.density
    }

    // 3D Building & Horizon Paints
    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val roofPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val roofEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f
    }
    private val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var cachedHorizonW = -1
    private var cachedHorizonH = -1
    private var cachedHorizonKey = ""

    private val pathBuf = Path()
    private val arrowPath = Path()
    private val polyPath = Path()

    // Reusable buffers for 3D building rendering (zero allocations in onDraw!)
    private data class DrawableBuilding(
        val building: Building3D,
        val sortY: Float,
        val heightPx: Float
    )
    private val visibleBuildings = ArrayList<DrawableBuilding>(96)
    private val rawPtsBuf = FloatArray(24)
    private val groundPtsBuf = FloatArray(24)
    private val roofPtsBuf = FloatArray(24)
    private val centroidBuf = FloatArray(2)

    fun setThemeStyle(resolvedTheme: DriveThemeId, isDark: Boolean, accent: Int, secondary: Int) {
        themeId = resolvedTheme
        isThemeDark = isDark
        accentColor = accent
        secondaryColor = secondary
        cachedHorizonKey = ""
        invalidate()
    }

    fun setMapStyle(style: MapStyle) {
        if (mapStyle != style) {
            mapStyle = style
            cachedHorizonKey = ""
            invalidate()
        }
    }

    fun setHeadingUp(enabled: Boolean) {
        headingUp = enabled
        invalidate()
    }

    fun setChristmasMode(enabled: Boolean) {
        if (christmasMode != enabled) {
            christmasMode = enabled
            cachedHorizonKey = ""
            invalidate()
        }
    }

    fun set3dMode(enabled: Boolean, animated: Boolean = true) {
        is3dEnabled = enabled
        val target = if (enabled) MAX_TILT_DEG else 0f
        tiltAnimator?.cancel()
        if (!animated || width == 0) {
            currentTiltDeg = target
            invalidate()
            return
        }
        tiltAnimator = ValueAnimator.ofFloat(currentTiltDeg, target).apply {
            duration = 380L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener {
                currentTiltDeg = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun set3dBuildingsEnabled(enabled: Boolean) {
        if (is3dBuildingsEnabled != enabled) {
            is3dBuildingsEnabled = enabled
            invalidate()
        }
    }

    fun setActiveRoute(route: ActiveRoute?) {
        activeRoute = route
        invalidate()
    }

    fun updateLocation(latitude: Double, longitude: Double, bearing: Float, hasFix: Boolean) {
        if (!latitude.isNaN() && !longitude.isNaN()) {
            lat = latitude
            lon = longitude
            hasGpsFix = hasFix
            bearingDeg = bearing
            invalidate()
        }
    }

    fun recenter() {
        panPxX = 0.0
        panPxY = 0.0
        if (isUserPanned) {
            isUserPanned = false
            onPanStateChanged?.invoke(false)
        }
        invalidate()
    }

    fun zoomIn() {
        if (zoom < 18) {
            zoom++
            panPxX *= 2.0
            panPxY *= 2.0
            invalidate()
        }
    }

    fun zoomOut() {
        if (zoom > 12) {
            zoom--
            panPxX /= 2.0
            panPxY /= 2.0
            invalidate()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastTouchX = event.x
                lastTouchY = event.y
                movedDistance = 0f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val prevX = lastTouchX
                val prevY = lastTouchY
                val curX = event.x
                val curY = event.y
                lastTouchX = curX
                lastTouchY = curY
                movedDistance += abs(curX - prevX) + abs(curY - prevY)

                if (movedDistance > 10f) {
                    var dx = curX - prevX
                    var dy = curY - prevY

                    // In 3D mode, unproject screen drag onto the tilted ground plane for natural feel
                    if (currentTiltDeg > 1f && groundMatrix.invert(invGroundMatrix)) {
                        val minY = height * 0.28f
                        touchPts[0] = prevX
                        touchPts[1] = prevY.coerceAtLeast(minY)
                        touchPts[2] = curX
                        touchPts[3] = curY.coerceAtLeast(minY)
                        invGroundMatrix.mapPoints(touchPts)
                        dx = (touchPts[2] - touchPts[0]).coerceIn(-120f, 120f)
                        dy = (touchPts[3] - touchPts[1]).coerceIn(-120f, 120f)
                    }

                    val rotRad = Math.toRadians(currentMapRotationDeg().toDouble())
                    val cosR = cos(-rotRad)
                    val sinR = sin(-rotRad)
                    val worldDx = dx * cosR - dy * sinR
                    val worldDy = dx * sinR + dy * cosR
                    panPxX -= worldDx
                    panPxY -= worldDy
                    if (!isUserPanned) {
                        isUserPanned = true
                        onPanStateChanged?.invoke(true)
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (movedDistance < 14f) {
                    onMapTapped?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun currentMapRotationDeg(): Float {
        return if (headingUp && !isUserPanned) -bearingDeg else 0f
    }

    private fun resolvedProviderKey(): String = when (mapStyle) {
        MapStyle.DARK -> "osm_dark"
        MapStyle.LIGHT -> "osm_light"
        MapStyle.SATELLITE -> "sat"
        MapStyle.AUTO -> if (isThemeDark) "osm_dark" else "osm_light"
    }

    private fun buildCameraMatrices(pivotX: Float, pivotY: Float, tiltDeg: Float, scale3d: Float) {
        if (tiltDeg <= 0.2f) {
            groundMatrix.reset()
            return
        }
        camera3d.save()
        camera3d.setLocation(0f, 0f, CAMERA_Z_UNITS)
        camera3d.rotateX(tiltDeg)
        camera3d.getMatrix(groundMatrix)
        camera3d.restore()
        groundMatrix.preScale(scale3d, scale3d)
        groundMatrix.preTranslate(-pivotX, -pivotY)
        groundMatrix.postTranslate(pivotX, pivotY)
    }

    private fun computeRoofMatrix(pivotX: Float, pivotY: Float, tiltDeg: Float, scale3d: Float, heightPx: Float) {
        val tiltRad = Math.toRadians(tiltDeg.toDouble())
        val hScaled = heightPx * scale3d
        // Extrude straight UP perpendicular to the tilted map surface in Camera coordinates (+Y = up, -Z = closer)
        val dyCam = (hScaled * sin(tiltRad)).toFloat()
        val dzCam = -(hScaled * cos(tiltRad)).toFloat()

        camera3d.save()
        camera3d.setLocation(0f, 0f, CAMERA_Z_UNITS)
        camera3d.translate(0f, dyCam, dzCam)
        camera3d.rotateX(tiltDeg)
        camera3d.getMatrix(roofMatrix)
        camera3d.restore()
        roofMatrix.preScale(scale3d, scale3d)
        roofMatrix.preTranslate(-pivotX, -pivotY)
        roofMatrix.postTranslate(pivotX, pivotY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val provider = resolvedProviderKey()
        val isLightMap = provider == "osm_light"
        tilePaint.colorFilter = if (provider == "osm_dark") darkMapFilter else null
        canvas.drawColor(if (isLightMap) Color.parseColor("#D8E7F2") else Color.parseColor("#0B141D"))

        val tileSize = 256.0
        val (carTx, carTy) = latLonToTileDouble(lat, lon, zoom)
        val viewTx = carTx + panPxX / tileSize
        val viewTy = carTy + panPxY / tileSize

        val baseX = floor(viewTx).toInt()
        val baseY = floor(viewTy).toInt()
        val offsetX = ((viewTx - baseX) * tileSize).toFloat()
        val offsetY = ((viewTy - baseY) * tileSize).toFloat()
        val maxTile = (1 shl zoom) - 1

        val tiltFrac = (currentTiltDeg / MAX_TILT_DEG).coerceIn(0f, 1f)
        val scale3d = 1f + 0.16f * tiltFrac
        val pivotX = w * (0.50f + 0.03f * tiltFrac)
        val pivotY = h * (0.50f + 0.17f * tiltFrac)
        val rotDeg = currentMapRotationDeg()
        val rotRad = Math.toRadians(rotDeg.toDouble())
        val cosR = cos(rotRad).toFloat()
        val sinR = sin(rotRad).toFloat()

        buildCameraMatrices(pivotX, pivotY, currentTiltDeg, scale3d)

        // Helper: project (lat, lon) -> un-tilted rotated canvas coords around (pivotX, pivotY)
        fun projectFlat(pLat: Double, pLon: Double): Pair<Float, Float> {
            val (tx, ty) = latLonToTileDouble(pLat, pLon, zoom)
            val dx = ((tx - viewTx) * tileSize).toFloat()
            val dy = ((ty - viewTy) * tileSize).toFloat()
            val rx = pivotX + dx * cosR - dy * sinR
            val ry = pivotY + dx * sinR + dy * cosR
            return rx to ry
        }

        // ============================================================
        // PASS 1: 3D GROUND PLANE (TILES, TRAIL, ROUTE RIBBON, RADARS)
        // ============================================================
        canvas.save()
        if (currentTiltDeg > 0.2f) {
            canvas.concat(groundMatrix)
        }

        canvas.save()
        if (rotDeg != 0f) {
            canvas.rotate(rotDeg, pivotX, pivotY)
        }

        val rangeX = if (tiltFrac > 0.15f) 3 else 2
        val rangeYMin = if (tiltFrac > 0.15f) -4 else -2
        val rangeYMax = 2
        val padClipX = if (tiltFrac > 0.15f) 420f else 160f
        val padClipTop = if (tiltFrac > 0.15f) 620f else 160f
        val padClipBot = if (tiltFrac > 0.15f) 280f else 160f

        var anyTileDrawn = false
        for (dx in -rangeX..rangeX) {
            for (dy in rangeYMin..rangeYMax) {
                val tx = baseX + dx
                val ty = baseY + dy
                if (tx < 0 || ty < 0 || tx > maxTile || ty > maxTile) continue

                val drawX = pivotX - offsetX + (dx * tileSize).toFloat()
                val drawY = pivotY - offsetY + (dy * tileSize).toFloat()
                if (drawX + 256f < -padClipX || drawX > w + padClipX ||
                    drawY + 256f < -padClipTop || drawY > h + padClipBot
                ) continue

                val bmp = getOrFetchTile(provider, zoom, tx, ty)
                if (bmp != null) {
                    canvas.drawBitmap(bmp, drawX, drawY, tilePaint)
                    anyTileDrawn = true
                } else {
                    canvas.drawRect(drawX, drawY, drawX + 256f, drawY + 256f, gridPaint)
                }
            }
        }

        // Helper inside rotated tile frame
        fun projectInTileFrame(pLat: Double, pLon: Double): Pair<Float, Float> {
            val (tx, ty) = latLonToTileDouble(pLat, pLon, zoom)
            return (pivotX + ((tx - viewTx) * tileSize).toFloat()) to (pivotY + ((ty - viewTy) * tileSize).toFloat())
        }

        // Breadcrumb driving trail
        val trail = CarGpsManager.getTrailSnapshot()
        if (trail.size >= 2) {
            pathBuf.reset()
            trail.forEachIndexed { i, pt ->
                val (px, py) = projectInTileFrame(pt.lat, pt.lon)
                if (i == 0) pathBuf.moveTo(px, py) else pathBuf.lineTo(px, py)
            }
            trailPaint.color = Color.argb(125, Color.red(secondaryColor), Color.green(secondaryColor), Color.blue(secondaryColor))
            canvas.drawPath(pathBuf, trailPaint)
        }

        // Active turn-by-turn route ribbon (thick glowing 3D highway strip!)
        val route = activeRoute
        if (route != null && route.polyline.size >= 2) {
            pathBuf.reset()
            route.polyline.forEachIndexed { i, pt ->
                val (px, py) = projectInTileFrame(pt.lat, pt.lon)
                if (i == 0) pathBuf.moveTo(px, py) else pathBuf.lineTo(px, py)
            }
            val routeColor = when (themeId) {
                DriveThemeId.SNOOPY -> Color.parseColor("#D93829")
                DriveThemeId.HALO -> Color.parseColor("#38BDF8")
                else -> accentColor
            }
            routeHaloPaint.strokeWidth = 14f + 5f * tiltFrac
            routeCorePaint.strokeWidth = 6.5f + 2.5f * tiltFrac
            routeHaloPaint.color = Color.argb(110, Color.red(routeColor), Color.green(routeColor), Color.blue(routeColor))
            routeCorePaint.color = routeColor
            canvas.drawPath(pathBuf, routeHaloPaint)
            canvas.drawPath(pathBuf, routeCorePaint)

            val (dx, dy) = projectInTileFrame(route.destLat, route.destLon)
            markerFill.color = Color.parseColor("#30D158")
            canvas.drawCircle(dx, dy, 12f, markerFill)
            markerStroke.color = Color.WHITE
            markerStroke.strokeWidth = 2.8f
            canvas.drawCircle(dx, dy, 12f, markerStroke)
        }

        // Saved custom GPS alerts + approaching official Valle de Aburrá speed camera 300m rings on ground plane
        val prefs = NeonDriveApp.instance.prefs
        val customAlerts: List<GpsAlertPoint> = prefs.getGpsAlerts()
        val aburraCams: List<GpsAlertPoint> = SpeedCameraCatalog.getActiveCameras(context, prefs.aburraCamerasEnabled)
        val metersPerPixel = (156543.03392 * cos(Math.toRadians(lat)) / 2.0.pow(zoom.toDouble())).toFloat()
        val radius300Px = (300f / metersPerPixel).coerceIn(18f, 52f)
        val drawnRingCenters = ArrayList<Pair<Float, Float>>()

        for (a in customAlerts) {
            val (ax, ay) = projectInTileFrame(a.lat, a.lon)
            if (ax in -160f..(w + 160f) && ay in -300f..(h + 160f)) {
                val duplicateRing = drawnRingCenters.any { (px, py) ->
                    abs(px - ax) < 28f && abs(py - ay) < 28f
                }
                if (!duplicateRing) {
                    drawnRingCenters.add(ax to ay)
                    alertFill.color = Color.parseColor("#1EFF5252")
                    canvas.drawCircle(ax, ay, radius300Px, alertFill)
                    canvas.drawCircle(ax, ay, radius300Px, alertRing)
                }
                alertFill.color = Color.parseColor("#FFE53935")
                canvas.drawCircle(ax, ay, 7.5f, alertFill)
                markerStroke.color = Color.WHITE
                markerStroke.strokeWidth = 2.4f
                canvas.drawCircle(ax, ay, 7.5f, markerStroke)
            }
        }

        // Only draw 300m radar ring around official cameras within ~750m so map stays clean & uncluttered
        val ringDistBuf = FloatArray(1)
        for (cam in aburraCams) {
            if (abs(cam.lat - lat) > 0.012 || abs(cam.lon - lon) > 0.012) continue
            android.location.Location.distanceBetween(lat, lon, cam.lat, cam.lon, ringDistBuf)
            if (ringDistBuf[0] <= 750f) {
                val (ax, ay) = projectInTileFrame(cam.lat, cam.lon)
                if (ax in -160f..(w + 160f) && ay in -320f..(h + 160f)) {
                    alertFill.color = Color.parseColor("#1AFF3B30")
                    canvas.drawCircle(ax, ay, radius300Px, alertFill)
                    canvas.drawCircle(ax, ay, radius300Px, alertRing)
                }
            }
        }

        // In 2D mode, draw car marker flat inside rotated frame; in 3D mode we draw an elevated 3D cursor in Pass 3!
        val (carTileX, carTileY) = projectInTileFrame(lat, lon)
        if (tiltFrac < 0.08f) {
            drawThematicVehicleMarker(canvas, carTileX, carTileY, is3d = false)
        }

        canvas.restore() // end rotation
        canvas.restore() // end groundMatrix

        // ============================================================
        // PASS 2: TRUE 3D EXTRUDED BUILDINGS (PAINTER'S BACK-TO-FRONT)
        // ============================================================
        if (currentTiltDeg > 10f && is3dBuildingsEnabled && zoom >= 15) {
            val (viewLat, viewLon) = tileDoubleToLatLon(viewTx, viewTy, zoom)
            drawExtrudedBuildings3D(
                canvas = canvas,
                w = w,
                h = h,
                viewLat = viewLat,
                viewLon = viewLon,
                pivotX = pivotX,
                pivotY = pivotY,
                scale3d = scale3d,
                metersPerPixel = metersPerPixel,
                isLightMap = isLightMap,
                projectFlat = ::projectFlat
            )
        }

        // ============================================================
        // PASS 3: UPRIGHT SPEED CAMERA BADGES + ELEVATED 3D VEHICLE CURSOR
        // ============================================================
        if (aburraCams.isNotEmpty()) {
            val minCamY = if (tiltFrac > 0.1f) h * 0.15f else 12f
            val badgeR = if (zoom >= 15) 12.5f else 8.5f
            for (cam in aburraCams) {
                // Fast bounding-box reject before matrix projection
                if (abs(cam.lat - lat) > 0.08 || abs(cam.lon - lon) > 0.08) continue
                val (fx, fy) = projectFlat(cam.lat, cam.lon)
                centroidBuf[0] = fx
                centroidBuf[1] = fy
                if (currentTiltDeg > 0.2f) {
                    groundMatrix.mapPoints(centroidBuf)
                }
                val sx = centroidBuf[0]
                val sy = centroidBuf[1]
                if (sx < 16f || sx > w - 16f || sy < minCamY || sy > h - 42f) continue

                // Crisp upright speed-camera badge (red ring + speed limit or white dot)
                canvas.drawCircle(sx, sy + 2f, badgeR, shadowPaint)
                alertFill.color = Color.parseColor("#FFE53935")
                canvas.drawCircle(sx, sy, badgeR, alertFill)
                markerStroke.color = Color.WHITE
                markerStroke.strokeWidth = 2.2f
                canvas.drawCircle(sx, sy, badgeR, markerStroke)
                if (zoom >= 15) {
                    val txt = if (cam.speedLimitKmh > 0) cam.speedLimitKmh.toString() else "📷"
                    canvas.drawText(txt, sx, sy + badgeR * 0.36f, camTextPaint)
                }
            }
        }

        if (tiltFrac >= 0.08f) {
            val (flatCarX, flatCarY) = projectFlat(lat, lon)
            centroidBuf[0] = flatCarX
            centroidBuf[1] = flatCarY
            groundMatrix.mapPoints(centroidBuf)
            val screenCarX = centroidBuf[0]
            val screenCarY = centroidBuf[1]

            // Grounded elliptical shadow directly beneath the 3D navigation cursor
            canvas.save()
            canvas.translate(screenCarX, screenCarY + 4f * tiltFrac)
            canvas.scale(1f, 0.58f)
            canvas.drawCircle(0f, 0f, 22f, shadowPaint)
            canvas.restore()

            drawThematicVehicleMarker(canvas, screenCarX, screenCarY - 3f * tiltFrac, is3d = true)
        }

        // ============================================================
        // PASS 4: 3D ATMOSPHERIC SKY HORIZON & DEPTH HAZE
        // ============================================================
        if (tiltFrac > 0.05f) {
            drawHorizonSkyAndFog(canvas, w, h, tiltFrac, isLightMap)
        }

        if (!anyTileDrawn) {
            labelPaint.color = if (isLightMap) Color.parseColor("#AA1B2A38") else Color.parseColor("#CCFFFFFF")
            canvas.drawText(
                if (hasGpsFix) "Cargando mapa 3D en vivo…" else "Esperando GPS / Hotspot…",
                w * 0.5f,
                h * 0.84f,
                labelPaint
            )
        }
    }

    private fun drawExtrudedBuildings3D(
        canvas: Canvas,
        w: Float,
        h: Float,
        viewLat: Double,
        viewLon: Double,
        pivotX: Float,
        pivotY: Float,
        scale3d: Float,
        metersPerPixel: Float,
        isLightMap: Boolean,
        projectFlat: (Double, Double) -> Pair<Float, Float>
    ) {
        val buildings = buildingStore.getBuildingsAround(viewLat, viewLon) { invalidate() }
        if (buildings.isEmpty()) return

        visibleBuildings.clear()
        val minY = h * 0.14f
        val maxY = h + 60f
        val tiltRatio = (currentTiltDeg / MAX_TILT_DEG).coerceIn(0f, 1f)

        for (b in buildings) {
            val (fx, fy) = projectFlat(b.centerLat, b.centerLon)
            centroidBuf[0] = fx
            centroidBuf[1] = fy
            groundMatrix.mapPoints(centroidBuf)
            val sx = centroidBuf[0]
            val sy = centroidBuf[1]
            if (sx < -65f || sx > w + 65f || sy < minY || sy > maxY) continue

            // Convert building real-world meters -> visual extruded pixels
            val rawH = (b.heightMeters / metersPerPixel) * 1.15f * tiltRatio
            val heightPx = rawH.coerceIn(7f * tiltRatio, 58f)
            visibleBuildings.add(DrawableBuilding(b, sy, heightPx))
        }
        if (visibleBuildings.isEmpty()) return

        // Painter's Algorithm: draw furthest (smallest screen Y) first, closest last!
        visibleBuildings.sortBy { it.sortY }

        // Theme-matched architectural 3D palette
        val wallBaseR: Int
        val wallBaseG: Int
        val wallBaseB: Int
        val roofBaseR: Int
        val roofBaseG: Int
        val roofBaseB: Int
        val edgeBaseColor: Int

        when {
            christmasMode && !isLightMap -> {
                wallBaseR = 26; wallBaseG = 46; wallBaseB = 66
                roofBaseR = 224; roofBaseG = 240; roofBaseB = 252 // Snowy winter rooftops!
                edgeBaseColor = Color.parseColor("#AA90CAF9")
            }
            christmasMode && isLightMap -> {
                wallBaseR = 196; wallBaseG = 212; wallBaseB = 226
                roofBaseR = 248; roofBaseG = 252; roofBaseB = 255 // Frosted bright snowy rooftops!
                edgeBaseColor = Color.parseColor("#8864829A")
            }
            themeId == DriveThemeId.HALO && !isLightMap -> {
                wallBaseR = 23; wallBaseG = 44; wallBaseB = 64
                roofBaseR = 38; roofBaseG = 72; roofBaseB = 102
                edgeBaseColor = Color.parseColor("#9938BDF8") // UNSC holographic cyan rooftop trim!
            }
            themeId == DriveThemeId.SNOOPY && isLightMap -> {
                wallBaseR = 228; wallBaseG = 216; wallBaseB = 194
                roofBaseR = 217; roofBaseG = 98; roofBaseB = 80 // Warm Peanuts terracotta roofs!
                edgeBaseColor = Color.parseColor("#88332B24")
            }
            isLightMap -> {
                wallBaseR = 204; wallBaseG = 214; wallBaseB = 226
                roofBaseR = 240; roofBaseG = 246; roofBaseB = 252
                edgeBaseColor = Color.parseColor("#667C8FA6")
            }
            else -> {
                wallBaseR = 24; wallBaseG = 38; wallBaseB = 50
                roofBaseR = 38; roofBaseG = 58; roofBaseB = 74
                edgeBaseColor = Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            }
        }

        val edgeR = Color.red(edgeBaseColor)
        val edgeG = Color.green(edgeBaseColor)
        val edgeB = Color.blue(edgeBaseColor)

        for (item in visibleBuildings) {
            val b = item.building
            val n = b.lats.size.coerceAtMost(12)
            if (n < 3) continue

            // Fade smoothly near the distant horizon so buildings materialize naturally out of the mist
            val depthAlpha = ((item.sortY - minY) / (h * 0.22f)).coerceIn(0.18f, 1f)
            val wallAlpha = (212 * depthAlpha).toInt()
            val roofAlpha = (228 * depthAlpha).toInt()
            val edgeAlpha = (Color.alpha(edgeBaseColor) * depthAlpha).toInt()

            for (i in 0 until n) {
                val (fx, fy) = projectFlat(b.lats[i], b.lons[i])
                rawPtsBuf[i * 2] = fx
                rawPtsBuf[i * 2 + 1] = fy
            }

            groundMatrix.mapPoints(groundPtsBuf, 0, rawPtsBuf, 0, n)
            computeRoofMatrix(pivotX, pivotY, currentTiltDeg, scale3d, item.heightPx)
            roofMatrix.mapPoints(roofPtsBuf, 0, rawPtsBuf, 0, n)

            // 1. Draw shaded vertical walls
            for (i in 0 until n) {
                val j = (i + 1) % n
                val gx0 = groundPtsBuf[i * 2]
                val gy0 = groundPtsBuf[i * 2 + 1]
                val gx1 = groundPtsBuf[j * 2]
                val gy1 = groundPtsBuf[j * 2 + 1]
                val rx0 = roofPtsBuf[i * 2]
                val ry0 = roofPtsBuf[i * 2 + 1]
                val rx1 = roofPtsBuf[j * 2]
                val ry1 = roofPtsBuf[j * 2 + 1]

                // Directional architectural lighting based on wall orientation
                val angle = atan2((gy1 - gy0).toDouble(), (gx1 - gx0).toDouble())
                val lightFactor = (0.76 + 0.34 * cos(angle - 0.85)).toFloat()

                wallPaint.color = Color.argb(
                    wallAlpha,
                    (wallBaseR * lightFactor).toInt().coerceIn(0, 255),
                    (wallBaseG * lightFactor).toInt().coerceIn(0, 255),
                    (wallBaseB * lightFactor).toInt().coerceIn(0, 255)
                )

                polyPath.reset()
                polyPath.moveTo(gx0, gy0)
                polyPath.lineTo(gx1, gy1)
                polyPath.lineTo(rx1, ry1)
                polyPath.lineTo(rx0, ry0)
                polyPath.close()
                canvas.drawPath(polyPath, wallPaint)
            }

            // 2. Draw crisp rooftop polygon + architectural rim highlight
            polyPath.reset()
            polyPath.moveTo(roofPtsBuf[0], roofPtsBuf[1])
            for (i in 1 until n) {
                polyPath.lineTo(roofPtsBuf[i * 2], roofPtsBuf[i * 2 + 1])
            }
            polyPath.close()

            roofPaint.color = Color.argb(roofAlpha, roofBaseR, roofBaseG, roofBaseB)
            canvas.drawPath(polyPath, roofPaint)

            roofEdgePaint.color = Color.argb(edgeAlpha, edgeR, edgeG, edgeB)
            canvas.drawPath(polyPath, roofEdgePaint)
        }
    }

    private fun drawHorizonSkyAndFog(
        canvas: Canvas,
        w: Float,
        h: Float,
        tiltFrac: Float,
        isLightMap: Boolean
    ) {
        val skyH = h * (0.28f * tiltFrac)
        val key = "${themeId.key}_${isLightMap}_${christmasMode}_${w.toInt()}_${skyH.toInt()}"
        if (cachedHorizonKey != key || cachedHorizonW != w.toInt() || cachedHorizonH != skyH.toInt()) {
            cachedHorizonKey = key
            cachedHorizonW = w.toInt()
            cachedHorizonH = skyH.toInt()

            val colors = when {
                isLightMap -> intArrayOf(
                    Color.parseColor("#F59ACCF0"),
                    Color.parseColor("#B8D4ECFA"),
                    Color.parseColor("#00D4ECFA")
                )
                christmasMode -> intArrayOf(
                    Color.parseColor("#F5081426"),
                    Color.parseColor("#BE132A46"),
                    Color.parseColor("#00132A46")
                )
                themeId == DriveThemeId.HALLOWEEN -> intArrayOf(
                    Color.parseColor("#F5120A24"),
                    Color.parseColor("#BD241542"),
                    Color.parseColor("#00241542")
                )
                else -> intArrayOf(
                    Color.parseColor("#F508111B"),
                    Color.parseColor("#BD112233"),
                    Color.parseColor("#00112233")
                )
            }
            horizonPaint.shader = LinearGradient(
                0f, 0f, 0f, skyH.coerceAtLeast(1f),
                colors,
                floatArrayOf(0f, 0.44f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        canvas.drawRect(0f, 0f, w, skyH, horizonPaint)

        // Subtle atmospheric horizon glow line + faint stars on dark sky
        if (!isLightMap && tiltFrac > 0.45f) {
            starPaint.color = Color.argb((120 * tiltFrac).toInt(), 215, 238, 255)
            val starCoords = floatArrayOf(0.14f, 0.22f, 0.28f, 0.16f, 0.43f, 0.26f, 0.61f, 0.14f, 0.77f, 0.24f, 0.88f, 0.18f)
            var i = 0
            while (i < starCoords.size) {
                canvas.drawCircle(w * starCoords[i], skyH * starCoords[i + 1], 1.5f, starPaint)
                i += 2
            }
        }
    }

    private fun drawThematicVehicleMarker(canvas: Canvas, x: Float, y: Float, is3d: Boolean) {
        canvas.save()
        canvas.translate(x, y)
        // In 3D mode (outside rotated tile frame), point UP when headingUp or along bearingDeg when North-Up!
        val markerAngle = if (is3d) {
            if (headingUp && !isUserPanned) 0f else bearingDeg
        } else {
            bearingDeg
        }
        canvas.rotate(markerAngle)
        if (is3d) {
            // Subtle perspective foreshortening on the floating 3D puck
            canvas.scale(1.12f, 0.92f)
        }

        if (christmasMode) {
            markerFill.color = Color.parseColor("#88FFD54F")
            canvas.drawCircle(-22f, 22f, 3.8f, markerFill)
            canvas.drawCircle(-30f, 27f, 2.7f, markerFill)
            canvas.drawCircle(-37f, 29f, 2.0f, markerFill)
            markerFill.color = Color.parseColor("#AAFFE082")
            canvas.drawCircle(-16f, 17f, 4.5f, markerFill)

            markerFill.color = Color.parseColor("#FFE53935")
            canvas.drawRoundRect(-23f, 7f, -9f, 16f, 3f, 3f, markerFill)
            markerStroke.color = Color.parseColor("#FFFFD54F")
            markerStroke.strokeWidth = 2.0f
            canvas.drawLine(-25f, 18f, -8f, 18f, markerStroke)

            markerFill.color = Color.parseColor("#FFFFCA28")
            canvas.drawCircle(16f, -13f, 4.2f, markerFill)
            canvas.drawCircle(19f, -18f, 2.6f, markerFill)
            markerStroke.color = Color.parseColor("#FFFFE082")
            markerStroke.strokeWidth = 1.6f
            canvas.drawLine(19f, -20f, 22f, -24f, markerStroke)
            canvas.drawLine(18f, -20f, 15f, -24f, markerStroke)
        }

        when (themeId) {
            DriveThemeId.HALO -> {
                markerFill.color = Color.parseColor("#3838BDF8")
                canvas.drawCircle(0f, 0f, 26f, markerFill)
                markerStroke.color = Color.parseColor("#CC38BDF8")
                markerStroke.strokeWidth = 2.3f
                canvas.drawCircle(0f, 0f, 20f, markerStroke)

                arrowPath.reset()
                arrowPath.moveTo(0f, -16f)
                arrowPath.lineTo(12f, 11f)
                arrowPath.lineTo(0f, 5f)
                arrowPath.lineTo(-12f, 11f)
                arrowPath.close()
                markerFill.color = Color.parseColor("#FFF5A623")
                canvas.drawPath(arrowPath, markerFill)
                markerStroke.color = Color.WHITE
                markerStroke.strokeWidth = 2.4f
                canvas.drawPath(arrowPath, markerStroke)
            }
            DriveThemeId.SNOOPY -> {
                markerFill.color = Color.parseColor("#FFFDF5")
                canvas.drawCircle(0f, 0f, 19f, markerFill)
                markerStroke.color = Color.parseColor("#1D1B18")
                markerStroke.strokeWidth = 3f
                canvas.drawCircle(0f, 0f, 19f, markerStroke)

                arrowPath.reset()
                arrowPath.moveTo(0f, -13f)
                arrowPath.lineTo(10f, 10f)
                arrowPath.lineTo(0f, 5f)
                arrowPath.lineTo(-10f, 10f)
                arrowPath.close()
                markerFill.color = Color.parseColor("#D93829")
                canvas.drawPath(arrowPath, markerFill)
                markerStroke.strokeWidth = 2f
                canvas.drawPath(arrowPath, markerStroke)
            }
            else -> {
                markerFill.color = Color.argb(72, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                canvas.drawCircle(0f, 0f, 24f, markerFill)

                arrowPath.reset()
                arrowPath.moveTo(0f, -16f)
                arrowPath.lineTo(12f, 12f)
                arrowPath.lineTo(0f, 6f)
                arrowPath.lineTo(-12f, 12f)
                arrowPath.close()
                markerFill.color = accentColor
                canvas.drawPath(arrowPath, markerFill)
                markerStroke.color = Color.WHITE
                markerStroke.strokeWidth = 2.8f
                canvas.drawPath(arrowPath, markerStroke)
            }
        }
        canvas.restore()
    }

    /**
     * Pre-downloads map tiles around the current GPS location (zooms 13..16) into disk cache
     * so the 2D/3D map runs 100% offline in your daily city area.
     */
    fun downloadCurrentZoneOffline(
        onProgress: (done: Int, total: Int) -> Unit,
        onComplete: (downloaded: Int) -> Unit
    ) {
        val provider = resolvedProviderKey()
        val cLat = lat
        val cLon = lon
        offlineExecutor.execute {
            val jobs = ArrayList<Triple<Int, Int, Int>>()
            val zoomRadii = listOf(13 to 1, 14 to 2, 15 to 3, 16 to 4)
            for ((z, rad) in zoomRadii) {
                val (txD, tyD) = latLonToTileDouble(cLat, cLon, z)
                val cx = floor(txD).toInt()
                val cy = floor(tyD).toInt()
                val maxT = (1 shl z) - 1
                for (dx in -rad..rad) {
                    for (dy in -rad..rad) {
                        val tx = cx + dx
                        val ty = cy + dy
                        if (tx in 0..maxT && ty in 0..maxT) {
                            jobs.add(Triple(z, tx, ty))
                        }
                    }
                }
            }
            val total = jobs.size
            var done = 0
            var ok = 0
            for ((z, x, y) in jobs) {
                val file = tileFile(provider, z, x, y)
                if (file.exists() && file.length() > 200) {
                    ok++
                } else {
                    if (downloadTile(provider, z, x, y, file) != null) {
                        ok++
                    }
                    try {
                        Thread.sleep(45L)
                    } catch (_: InterruptedException) {
                    }
                }
                done++
                if (done % 6 == 0 || done == total) {
                    val d = done
                    mainHandler.post { onProgress(d, total) }
                }
            }
            mainHandler.post {
                invalidate()
                onComplete(ok)
            }
        }
    }

    private fun latLonToTileDouble(latDeg: Double, lonDeg: Double, z: Int): Pair<Double, Double> {
        val n = 2.0.pow(z.toDouble())
        val x = (lonDeg + 180.0) / 360.0 * n
        val latRad = Math.toRadians(latDeg.coerceIn(-85.0, 85.0))
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return x to y
    }

    private fun tileDoubleToLatLon(tx: Double, ty: Double, z: Int): Pair<Double, Double> {
        val n = 2.0.pow(z.toDouble())
        val lonDeg = tx / n * 360.0 - 180.0
        val latRad = atan(0.5 * (exp(PI * (1.0 - 2.0 * ty / n)) - exp(-PI * (1.0 - 2.0 * ty / n))))
        return Math.toDegrees(latRad) to lonDeg
    }

    private fun tileFile(provider: String, z: Int, x: Int, y: Int): File {
        val bucket = if (provider == "sat") "sat" else "osm"
        val dir = File(tileRootDir, bucket).apply { mkdirs() }
        return File(dir, "${z}_${x}_${y}.png")
    }

    private fun tileUrl(provider: String, z: Int, x: Int, y: Int): String = when (provider) {
        "sat" -> "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x"
        else -> "https://tile.openstreetmap.org/$z/$x/$y.png"
    }

    private fun getOrFetchTile(provider: String, z: Int, x: Int, y: Int): Bitmap? {
        val bucket = if (provider == "sat") "sat" else "osm"
        val key = "${bucket}_${z}_${x}_${y}"
        memCache.get(key)?.let { return it }

        if (inFlightKeys.add(key)) {
            tileExecutor.execute {
                val diskFile = tileFile(provider, z, x, y)
                var bmp: Bitmap? = null
                if (diskFile.exists()) {
                    bmp = try {
                        BitmapFactory.decodeFile(diskFile.absolutePath)
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (bmp == null) {
                    bmp = downloadTile(provider, z, x, y, diskFile)
                }
                if (bmp != null) {
                    memCache.put(key, bmp)
                    mainHandler.post { invalidate() }
                }
                inFlightKeys.remove(key)
            }
        }
        return null
    }

    private fun downloadTile(provider: String, z: Int, x: Int, y: Int, targetFile: File): Bitmap? {
        return try {
            val conn = (URL(tileUrl(provider, z, x, y)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "NeonDriveCar/6.0 (Android Automotive 3D)")
            }
            if (conn.responseCode == 200) {
                val bytes = conn.inputStream.use { it.readBytes() }
                conn.disconnect()
                try {
                    FileOutputStream(targetFile).use { it.write(bytes) }
                } catch (_: Throwable) {
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val MAX_TILT_DEG = 50f
        private const val CAMERA_Z_UNITS = -20f

        private val tileExecutor = Executors.newFixedThreadPool(3)
        private val offlineExecutor = Executors.newSingleThreadExecutor()
        private val inFlightKeys = Collections.synchronizedSet(HashSet<String>())
        private val memCache = object : LruCache<String, Bitmap>(36) {
            override fun sizeOf(key: String, value: Bitmap): Int = 1
        }
    }
}

package com.neondrive.car.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.neondrive.car.NeonDriveApp
import com.neondrive.car.R
import com.neondrive.car.gps.CarGpsManager
import com.neondrive.car.gps.GpsSnapshot
import com.neondrive.car.maps.MapsLauncher
import com.neondrive.car.media.BluetoothMediaController
import com.neondrive.car.media.MediaCommand
import com.neondrive.car.media.RadioCommand
import com.neondrive.car.media.TopwayRadioController
import com.neondrive.car.theme.DriveThemeId
import com.neondrive.car.theme.ThemeManager
import com.neondrive.car.ui.MainActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CarDockOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isCollapsed = false
    private var isTempHiddenForHome = false
    private var lastAutoWakeLaunchMs = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndTheme()
            mainHandler.postDelayed(this, 15_000L)
        }
    }

    private val gpsListener: (GpsSnapshot) -> Unit = { snap ->
        mainHandler.post { renderDockSpeed(snap) }
    }

    // Detects Topway ACC wake / screen-on after car standby sleep to auto-open NeonDrive
    private val wakeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val prefs = NeonDriveApp.instance.prefs
            if (!prefs.autoOpenAppOnBoot) return
            val now = System.currentTimeMillis()
            if (now - lastAutoWakeLaunchMs < 5000L) return
            lastAutoWakeLaunchMs = now
            if (!NeonDriveApp.isMainUiVisible) {
                try {
                    val open = Intent(this@CarDockOverlayService, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        )
                    }
                    startActivity(open)
                } catch (_: Throwable) {
                }
            }
        }
    }
    private var wakeReceiverRegistered = false

    // View refs
    private var dockExpandedContainer: LinearLayout? = null
    private var dockCollapsedHandle: LinearLayout? = null
    private var tvDockClock: TextView? = null
    private var tvDockSpeed: TextView? = null
    private var tvDockThemeBadge: TextView? = null
    private var btnDockMaps: ImageButton? = null
    private var dockDivider1: View? = null
    private var btnDockPrev: ImageButton? = null
    private var btnDockPlayPause: ImageButton? = null
    private var btnDockNext: ImageButton? = null
    private var btnDockVolDown: TextView? = null
    private var btnDockVolUp: TextView? = null
    private var btnDockHome: ImageButton? = null
    private var btnDockCollapse: ImageButton? = null
    private var ivExpandArrow: ImageView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        if (CarGpsManager.hasLocationPermission(this)) {
            CarGpsManager.start(this)
        }
        CarGpsManager.addListener(gpsListener)

        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction("com.tw.action.ACC_ON")
                addAction("com.ts.action.ACC_ON")
            }
            registerReceiver(wakeReceiver, filter)
            wakeReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_THEME -> {
                ensureOverlayAttached()
                applyTheme()
            }
            ACTION_SET_TEMP_HIDDEN -> {
                isTempHiddenForHome = intent.getBooleanExtra(EXTRA_HIDDEN, false)
                ensureOverlayAttached()
                updateVisibility()
            }
            else -> {
                isTempHiddenForHome = NeonDriveApp.isMainUiVisible
                ensureOverlayAttached()
                applyTheme()
                updateVisibility()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(clockRunnable)
        CarGpsManager.removeListener(gpsListener)
        if (wakeReceiverRegistered) {
            try {
                unregisterReceiver(wakeReceiver)
            } catch (_: Throwable) {
            }
            wakeReceiverRegistered = false
        }
        removeOverlay()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.overlay_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }

        val openHomeIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 100, openHomeIntent, flags)

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_home_grid)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(getString(R.string.overlay_notification_text))
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        startForeground(NOTIFICATION_ID, notification)
    }

    private fun ensureOverlayAttached() {
        if (rootView != null) return
        if (!canDrawOverlays(this)) return

        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_car_dock, null)

        dockExpandedContainer = view.findViewById(R.id.dockExpandedContainer)
        dockCollapsedHandle = view.findViewById(R.id.dockCollapsedHandle)
        tvDockClock = view.findViewById(R.id.tvDockClock)
        tvDockSpeed = view.findViewById(R.id.tvDockSpeed)
        tvDockThemeBadge = view.findViewById(R.id.tvDockThemeBadge)
        btnDockMaps = view.findViewById(R.id.btnDockMaps)
        dockDivider1 = view.findViewById(R.id.dockDivider1)
        btnDockPrev = view.findViewById(R.id.btnDockPrev)
        btnDockPlayPause = view.findViewById(R.id.btnDockPlayPause)
        btnDockNext = view.findViewById(R.id.btnDockNext)
        btnDockVolDown = view.findViewById(R.id.btnDockVolDown)
        btnDockVolUp = view.findViewById(R.id.btnDockVolUp)
        btnDockHome = view.findViewById(R.id.btnDockHome)
        btnDockCollapse = view.findViewById(R.id.btnDockCollapse)
        ivExpandArrow = view.findViewById(R.id.ivExpandArrow)

        bindActions()

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            x = 0
            y = 0
        }

        try {
            windowManager?.addView(view, params)
            rootView = view
            layoutParams = params
            applyTheme()
            updateClockAndTheme()
            renderDockSpeed(CarGpsManager.snapshot)
            mainHandler.removeCallbacks(clockRunnable)
            mainHandler.post(clockRunnable)
        } catch (_: Throwable) {
            rootView = null
            layoutParams = null
        }
    }

    private fun bindActions() {
        btnDockMaps?.setOnClickListener { v ->
            pulse(v)
            MapsLauncher.openGoogleMaps(this)
        }

        btnDockPrev?.setOnClickListener { v ->
            pulse(v)
            if (NeonDriveApp.instance.prefs.activeAudioSource == "fm") {
                TopwayRadioController.sendRadioCommand(this, RadioCommand.PREV_STATION)
            } else {
                BluetoothMediaController.sendCommand(this, MediaCommand.PREVIOUS)
            }
        }

        btnDockPlayPause?.setOnClickListener { v ->
            pulse(v)
            if (NeonDriveApp.instance.prefs.activeAudioSource == "fm") {
                TopwayRadioController.sendRadioCommand(this, RadioCommand.TOGGLE_MUTE)
            } else {
                BluetoothMediaController.sendCommand(this, MediaCommand.PLAY_PAUSE)
            }
        }

        btnDockNext?.setOnClickListener { v ->
            pulse(v)
            if (NeonDriveApp.instance.prefs.activeAudioSource == "fm") {
                TopwayRadioController.sendRadioCommand(this, RadioCommand.NEXT_STATION)
            } else {
                BluetoothMediaController.sendCommand(this, MediaCommand.NEXT)
            }
        }

        btnDockVolDown?.setOnClickListener { v ->
            pulse(v)
            BluetoothMediaController.adjustVolume(this, raise = false)
        }

        btnDockVolUp?.setOnClickListener { v ->
            pulse(v)
            BluetoothMediaController.adjustVolume(this, raise = true)
        }

        btnDockHome?.setOnClickListener { v ->
            pulse(v)
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            }
            startActivity(intent)
        }

        btnDockCollapse?.setOnClickListener {
            setCollapsed(true)
        }

        dockCollapsedHandle?.setOnClickListener {
            setCollapsed(false)
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        isCollapsed = collapsed
        dockExpandedContainer?.visibility = if (collapsed) View.GONE else View.VISIBLE
        dockCollapsedHandle?.visibility = if (collapsed) View.VISIBLE else View.GONE

        val params = layoutParams ?: return
        val view = rootView ?: return
        params.height = if (collapsed) {
            WindowManager.LayoutParams.WRAP_CONTENT
        } else {
            WindowManager.LayoutParams.MATCH_PARENT
        }
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun updateVisibility() {
        val view = rootView ?: return
        val params = layoutParams ?: return
        val shouldShow = NeonDriveApp.instance.prefs.overlayEnabled && !isTempHiddenForHome
        view.visibility = if (shouldShow) View.VISIBLE else View.GONE
        if (shouldShow) {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.height = if (isCollapsed) {
                WindowManager.LayoutParams.WRAP_CONTENT
            } else {
                WindowManager.LayoutParams.MATCH_PARENT
            }
        } else {
            params.width = 0
            params.height = 0
        }
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (_: Throwable) {
        }
    }

    private fun updateClockAndTheme() {
        tvDockClock?.text = timeFormat.format(Date())
        applyTheme()
    }

    private fun renderDockSpeed(snap: GpsSnapshot) {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)
        val speedView = tvDockSpeed ?: return
        val badgeView = tvDockThemeBadge ?: return

        val nearby = snap.nearbyAlert
        if (nearby != null) {
            speedView.visibility = View.VISIBLE
            badgeView.visibility = View.GONE
            speedView.text = "${nearby.alert.emoji}${nearby.distanceMeters}m"
            speedView.background = ThemeManager.makePillButton(
                this,
                fillColor = Color.parseColor("#E6D93829"),
                strokeColor = Color.parseColor("#FFFFD54F"),
                strokeDp = 1.1f,
                cornerDp = 8f
            )
            speedView.setTextColor(Color.WHITE)
            return
        }

        if (prefs.showSpeedOnOverlay && snap.hasPermission) {
            speedView.visibility = View.VISIBLE
            badgeView.visibility = View.GONE
            val limit = prefs.speedLimitKmh
            val over = limit > 0 && snap.speedKmh > limit
            speedView.text = "${snap.speedKmh} km/h"
            speedView.background = ThemeManager.makePillButton(
                this,
                fillColor = if (over) Color.parseColor("#E6FF3B30") else palette.buttonBg,
                strokeColor = if (over) Color.parseColor("#FFFFD54F") else palette.tileStroke,
                strokeDp = 1f,
                cornerDp = 8f
            )
            speedView.setTextColor(if (over) Color.WHITE else palette.textPrimary)
        } else {
            speedView.visibility = View.GONE
            badgeView.visibility = View.VISIBLE
            badgeView.text = if (prefs.christmasOverlayEnabled) "🎄" else palette.badgeSymbol
            badgeView.setTextColor(palette.accentPrimary)
        }
    }

    private fun applyTheme() {
        val prefs = NeonDriveApp.instance.prefs
        val palette = ThemeManager.resolve(prefs.themeId)

        val xmasOverlay = prefs.christmasOverlayEnabled
        dockExpandedContainer?.background = ThemeManager.makeDockDrawable(
            this,
            palette,
            prefs.sidebarOpacityPercent,
            cornerDp = 20f
        ).apply {
            if (xmasOverlay) {
                setStroke(ThemeManager.dp(this@CarDockOverlayService, 1.8f), Color.parseColor("#CCE53935"))
            }
        }

        dockCollapsedHandle?.background = ThemeManager.makeDockDrawable(
            this,
            palette,
            prefs.sidebarOpacityPercent,
            cornerDp = 12f
        )

        tvDockClock?.setTextColor(palette.textPrimary)
        renderDockSpeed(CarGpsManager.snapshot)

        dockDivider1?.setBackgroundColor(palette.cardStroke)

        val isSnoopy = palette.resolvedId == DriveThemeId.SNOOPY
        val isHalo = palette.resolvedId == DriveThemeId.HALO
        val hasCustomKit = isSnoopy || isHalo

        btnDockMaps?.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_map_pin
            isHalo -> R.drawable.ic_halo_map_pin
            else -> R.drawable.ic_maps
        })
        btnDockMaps?.background = ThemeManager.makePillButton(
            this,
            fillColor = if (isSnoopy) palette.dockActiveBg else if (isHalo) palette.buttonBg else palette.mapsButtonBg,
            strokeColor = if (isSnoopy) palette.dockActiveStroke else palette.mapsButtonStroke,
            strokeDp = if (hasCustomKit || palette.mapsButtonStroke != Color.TRANSPARENT) 1.3f else 0f,
            cornerDp = 12f
        )
        if (hasCustomKit) btnDockMaps?.clearColorFilter() else btnDockMaps?.setColorFilter(palette.mapsButtonText)

        val sideStrokeDp = if (isSnoopy) 1.5f else 1.2f
        val mediaBtnBg = {
            ThemeManager.makePillButton(
                this,
                fillColor = palette.mediaSideBg,
                strokeColor = palette.mediaSideStroke,
                strokeDp = sideStrokeDp,
                cornerDp = 11f
            )
        }
        val dockPad = ThemeManager.dp(this, if (isHalo) 5f else 8f)
        btnDockPrev?.setPadding(dockPad, dockPad, dockPad, dockPad)
        btnDockPrev?.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_prev
            isHalo -> R.drawable.ic_halo_prev
            else -> R.drawable.ic_prev
        })
        btnDockPrev?.background = mediaBtnBg()
        if (hasCustomKit) btnDockPrev?.clearColorFilter() else btnDockPrev?.setColorFilter(palette.mediaSideTint)

        btnDockPlayPause?.setPadding(dockPad, dockPad, dockPad, dockPad)
        btnDockPlayPause?.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_pause
            isHalo -> R.drawable.ic_halo_pause
            else -> R.drawable.ic_pause_clean
        })
        btnDockPlayPause?.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.playButtonBg,
            strokeColor = palette.playButtonStroke,
            strokeDp = if (palette.playButtonStroke != Color.TRANSPARENT) 1.5f else 0f,
            cornerDp = 12f
        )
        if (isHalo) btnDockPlayPause?.clearColorFilter() else btnDockPlayPause?.setColorFilter(palette.playButtonTint)

        btnDockNext?.setPadding(dockPad, dockPad, dockPad, dockPad)
        btnDockNext?.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_next
            isHalo -> R.drawable.ic_halo_next
            else -> R.drawable.ic_next
        })
        btnDockNext?.background = mediaBtnBg()
        if (hasCustomKit) btnDockNext?.clearColorFilter() else btnDockNext?.setColorFilter(palette.mediaSideTint)

        btnDockVolDown?.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.buttonBg,
            strokeColor = palette.buttonStroke,
            strokeDp = 1f,
            cornerDp = 9f
        )
        btnDockVolDown?.setTextColor(palette.textPrimary)

        btnDockVolUp?.background = ThemeManager.makePillButton(
            this,
            fillColor = palette.buttonBg,
            strokeColor = palette.buttonStroke,
            strokeDp = 1f,
            cornerDp = 9f
        )
        btnDockVolUp?.setTextColor(palette.textPrimary)

        btnDockHome?.setPadding(dockPad, dockPad, dockPad, dockPad)
        btnDockHome?.setImageResource(when {
            isSnoopy -> R.drawable.ic_snoopy_profile
            isHalo -> R.drawable.ic_halo_spartan
            else -> R.drawable.ic_home_grid
        })
        btnDockHome?.background = ThemeManager.makePillButton(
            this,
            fillColor = if (isHalo) palette.dockActiveBg else palette.buttonBg,
            strokeColor = if (isHalo) palette.dockActiveStroke else palette.btButtonStroke,
            strokeDp = 1.4f,
            cornerDp = 12f
        )
        if (hasCustomKit) btnDockHome?.clearColorFilter() else btnDockHome?.setColorFilter(palette.buttonIconTint)

        btnDockCollapse?.setColorFilter(palette.textSecondary)
        ivExpandArrow?.setColorFilter(palette.textPrimary)
    }

    private fun pulse(v: View) {
        v.animate().cancel()
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
    }

    private fun removeOverlay() {
        val view = rootView
        if (view != null) {
            try {
                windowManager?.removeView(view)
            } catch (_: Throwable) {
            }
        }
        rootView = null
        layoutParams = null
    }

    companion object {
        private const val CHANNEL_ID = "neondrive_overlay_channel"
        private const val NOTIFICATION_ID = 7701

        const val ACTION_START = "com.neondrive.car.OVERLAY_START"
        const val ACTION_STOP = "com.neondrive.car.OVERLAY_STOP"
        const val ACTION_REFRESH_THEME = "com.neondrive.car.OVERLAY_REFRESH_THEME"
        const val ACTION_SET_TEMP_HIDDEN = "com.neondrive.car.OVERLAY_TEMP_HIDDEN"
        const val EXTRA_HIDDEN = "extra_hidden"

        fun canDrawOverlays(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Settings.canDrawOverlays(context)
            } else {
                true
            }
        }

        fun startIfPermitted(context: Context) {
            if (!NeonDriveApp.instance.prefs.overlayEnabled) return
            if (!canDrawOverlays(context)) return
            val intent = Intent(context, CarDockOverlayService::class.java).apply {
                action = ACTION_START
            }
            startServiceCompat(context, intent)
        }

        fun refreshTheme(context: Context) {
            if (!canDrawOverlays(context) || !NeonDriveApp.instance.prefs.overlayEnabled) return
            val intent = Intent(context, CarDockOverlayService::class.java).apply {
                action = ACTION_REFRESH_THEME
            }
            startServiceCompat(context, intent)
        }

        fun setTempHiddenForHome(context: Context, hidden: Boolean) {
            if (!canDrawOverlays(context) || !NeonDriveApp.instance.prefs.overlayEnabled) return
            val intent = Intent(context, CarDockOverlayService::class.java).apply {
                action = ACTION_SET_TEMP_HIDDEN
                putExtra(EXTRA_HIDDEN, hidden)
            }
            startServiceCompat(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CarDockOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.stopService(intent)
        }

        private fun startServiceCompat(context: Context, intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }
    }
}

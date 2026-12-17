package com.neondrive.car.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import com.neondrive.car.NeonDriveApp

enum class BtControlStrategy(
    val key: String,
    val label: String,
    val description: String
) {
    AUTO(
        "auto",
        "Automático (Recomendado)",
        "Usa MediaSession si existe o tecla multimedia Android estándar"
    ),
    AUDIO_MANAGER(
        "audio_manager",
        "Tecla Multimedia Android (AudioManager)",
        "Envía KeyEvent directo al sistema de audio (muy estable en Android 8–11)"
    ),
    MEDIA_BUTTON_BROADCAST(
        "media_broadcast",
        "Broadcast MEDIA_BUTTON global",
        "Envía broadcast estándar para apps Bluetooth que escuchan botones externos"
    ),
    TOPWAY_BROADCAST(
        "topway_broadcast",
        "Topway TW2 / T3L Especial",
        "Envía intents internos de radios Topway (TW2/T3L) + paquetes BT detectados"
    ),
    MEDIA_SESSION(
        "media_session",
        "Sesión Multimedia (Acceso Notificaciones)",
        "Controla directamente la sesión multimedia activa y lee título de canción"
    );

    companion object {
        fun fromKey(key: String?): BtControlStrategy =
            values().firstOrNull { it.key == key } ?: AUTO
    }
}

enum class MediaCommand {
    PREVIOUS,
    PLAY_PAUSE,
    NEXT
}

object BluetoothMediaController {

    private val KNOWN_BT_PACKAGES = listOf(
        "com.tw.btmusic",
        "com.tw.bt",
        "com.ts.bt",
        "com.syu.bt",
        "com.goodocom.gocsdk",
        "com.nwd.bt",
        "com.qf.bt",
        "com.forfan.bt",
        "com.car.btmusic",
        "com.microntek.bluetooth",
        "com.ts.MainUI"
    )

    private val KNOWN_FM_RADIO_PACKAGES = listOf(
        "com.tw.radio",
        "com.tw.fmradio",
        "com.ts.radio",
        "com.syu.radio",
        "com.qf.radio",
        "com.nwd.radio",
        "com.forfan.radio",
        "com.xyauto.radio",
        "com.jitu.radio",
        "com.microntek.radio",
        "com.autochips.fmradio",
        "com.car.radio",
        "com.android.fmradio",
        "com.caf.fmradio"
    )

    fun sendCommand(
        context: Context,
        command: MediaCommand,
        overrideStrategy: BtControlStrategy? = null
    ) {
        val strategy = overrideStrategy ?: NeonDriveApp.instance.prefs.btStrategy
        when (strategy) {
            BtControlStrategy.AUTO -> sendAuto(context, command)
            BtControlStrategy.AUDIO_MANAGER -> sendViaAudioManager(context, command)
            BtControlStrategy.MEDIA_BUTTON_BROADCAST -> sendViaMediaButtonBroadcast(context, command)
            BtControlStrategy.TOPWAY_BROADCAST -> sendViaTopwayBroadcast(context, command)
            BtControlStrategy.MEDIA_SESSION -> {
                val handled = MediaStateBus.dispatchViaActiveSession(command)
                if (!handled) {
                    sendViaAudioManager(context, command)
                }
            }
        }
    }

    private fun sendAuto(context: Context, command: MediaCommand) {
        // Prefer active MediaSession if Notification Listener is enabled and attached
        if (MediaStateBus.dispatchViaActiveSession(command)) {
            return
        }
        // Standard Android media key via AudioManager (widely forwarded by Topway MCU)
        sendViaAudioManager(context, command)
    }

    private fun sendViaAudioManager(context: Context, command: MediaCommand) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val keyCode = toKeyCode(command)
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun sendViaMediaButtonBroadcast(context: Context, command: MediaCommand) {
        val keyCode = toKeyCode(command)
        val now = SystemClock.uptimeMillis()

        val down = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        }
        val up = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0))
        }
        context.sendBroadcast(down)
        context.sendBroadcast(up)
    }

    private fun sendViaTopwayBroadcast(context: Context, command: MediaCommand) {
        val typeValue = when (command) {
            MediaCommand.NEXT -> "next"
            MediaCommand.PREVIOUS -> "prev"
            MediaCommand.PLAY_PAUSE -> "pp"
        }

        // 1. Topway / Unisound car voice-bridge broadcast used on many TW2/T3L units
        try {
            val topwayIntent = Intent("com.unisound.unicar.broadcast.action").apply {
                putExtra("type", typeValue)
            }
            context.sendBroadcast(topwayIntent)
        } catch (_: Throwable) {
        }

        // 2. Targeted ACTION_MEDIA_BUTTON to detected Topway BT packages (e.g. com.tw.bt / com.tw.btmusic)
        val keyCode = toKeyCode(command)
        val now = SystemClock.uptimeMillis()
        val btPackages = detectInstalledBtPackages(context)
        for (pkg in btPackages) {
            try {
                val down = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    setPackage(pkg)
                    putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                }
                val up = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    setPackage(pkg)
                    putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0))
                }
                context.sendBroadcast(down)
                context.sendBroadcast(up)
            } catch (_: Throwable) {
            }
        }
    }

    fun adjustVolume(context: Context, raise: Boolean) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val dir = if (raise) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
    }

    fun detectInstalledBtPackages(context: Context): List<String> {
        val pm = context.packageManager
        val found = LinkedHashSet<String>()

        // Check known Topway / Chinese head unit BT packages first
        for (pkg in KNOWN_BT_PACKAGES) {
            if (isPackageInstalled(pm, pkg)) {
                found.add(pkg)
            }
        }

        // Scan launchable apps for bluetooth / btmusic keywords
        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(launcherIntent, 0)
            for (info in activities) {
                val pkg = info.activityInfo.packageName
                val label = info.loadLabel(pm).toString().lowercase()
                val pLow = pkg.lowercase()
                if (pLow.contains("btmusic") ||
                    pLow.contains(".bt") ||
                    pLow.contains("bluetooth") ||
                    label.contains("bluetooth") ||
                    label.contains("bt music") ||
                    label.contains("música bt")
                ) {
                    found.add(pkg)
                }
            }
        } catch (_: Throwable) {
        }

        return found.toList()
    }

    fun launchBluetoothApp(context: Context): Boolean {
        val pm = context.packageManager
        val preferred = NeonDriveApp.instance.prefs.customBtPackage
        val candidates = buildList {
            if (preferred.isNotBlank()) add(preferred)
            addAll(detectInstalledBtPackages(context))
        }

        for (pkg in candidates) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return true
            }
        }

        // Fallback: open Android Bluetooth settings
        return try {
            val btSettings = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(btSettings)
            true
        } catch (_: Throwable) {
            Toast.makeText(context, "No se encontró la app de Bluetooth del radio", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun detectInstalledRadioPackages(context: Context): List<String> {
        val pm = context.packageManager
        val found = LinkedHashSet<String>()

        for (pkg in KNOWN_FM_RADIO_PACKAGES) {
            if (isPackageInstalled(pm, pkg)) {
                found.add(pkg)
            }
        }

        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = pm.queryIntentActivities(launcherIntent, 0)
            for (info in activities) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName) continue
                val label = info.loadLabel(pm).toString().lowercase()
                val pLow = pkg.lowercase()
                val isBt = pLow.contains("btmusic") || pLow.contains("bluetooth") || label.contains("bluetooth")
                if (!isBt && (
                        pLow.contains(".radio") ||
                            pLow.contains("fmradio") ||
                            pLow.contains("tuner") ||
                            label == "radio" ||
                            label.contains("radio fm") ||
                            label.contains("fm radio") ||
                            label.contains("fm/am") ||
                            label.contains("emisora")
                        )
                ) {
                    found.add(pkg)
                }
            }
        } catch (_: Throwable) {
        }

        return found.toList()
    }

    fun launchFmRadioApp(context: Context): Boolean {
        val pm = context.packageManager
        val preferred = NeonDriveApp.instance.prefs.customRadioPackage
        val candidates = buildList {
            if (preferred.isNotBlank()) add(preferred)
            addAll(detectInstalledRadioPackages(context))
        }

        for (pkg in candidates) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(launch)
                    return true
                } catch (_: Throwable) {
                }
            }
        }

        // Topway TW2 / Allwinner fallback explicit broadcast / action
        val topwayActions = listOf(
            "com.tw.radio.action.MAIN",
            "com.tw.action.OPEN_RADIO",
            "android.intent.action.FM_RADIO"
        )
        for (act in topwayActions) {
            try {
                val intent = Intent(act).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(pm) != null) {
                    context.startActivity(intent)
                    return true
                }
            } catch (_: Throwable) {
            }
        }

        return false
    }

    private fun isPackageInstalled(pm: PackageManager, pkg: String): Boolean {
        return try {
            pm.getPackageInfo(pkg, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun toKeyCode(command: MediaCommand): Int = when (command) {
        MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        MediaCommand.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
    }
}

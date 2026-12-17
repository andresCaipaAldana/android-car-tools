package com.neondrive.car.media

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.KeyEvent
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class RadioCommand {
    PREV_STATION,
    NEXT_STATION,
    TOGGLE_MUTE,
    ACTIVATE_FM_SOURCE,
    ACTIVATE_BT_SOURCE
}

data class RadioTunerState(
    val frequencyLabel: String = "Radio FM del carro",
    val stationExtra: String = "Control Topway TW2 / Emisoras",
    val hasLiveFrequency: Boolean = false,
    val twUtilAvailable: Boolean = false,
    val hardwareFocusIsRadio: Boolean = false,
    val isMuted: Boolean = false
)

/**
 * Multi-layer FM/AM Radio tuner controller tailored for Topway TW2-X (Allwinner T3L) Android head units:
 * 1. Reflection-safe bridge to Topway's native android.tw.john.TWUtil (reads live FM frequency on msg 1025,
 *    hardware audio focus on msg 769, and dispatches native MCU key/source commands on 513 & 40465).
 * 2. Topway Unisound broadcast bridge (com.unisound.unicar.broadcast.action).
 * 3. Targeted ACTION_MEDIA_BUTTON to detected radio packages (com.tw.radio, etc.) + AudioManager fallback.
 */
object TopwayRadioController {

    private const val TW_CMD_KEY_PRESS = 513          // 0x0201
    private const val TW_CTX_AUDIO_FOCUS = 769        // 0x0301
    private const val TW_CTX_RADIO_DATA = 1025        // 0x0401
    private const val TW_CMD_AUDIO_FOCUS = 40465      // 0x9E11

    private const val TW_KEY_NEXT = 22
    private const val TW_KEY_PREV = 23
    private const val TW_KEY_RADIO = 33
    private const val TW_AUDIO_FOCUS_RADIO = 1
    private const val TW_AUDIO_FOCUS_BT = 8

    private val listeners = CopyOnWriteArrayList<(RadioTunerState) -> Unit>()

    @Volatile
    var state: RadioTunerState = RadioTunerState()
        private set

    private var twUtilInstance: Any? = null
    private var twWriteMethod: Method? = null
    private var initialized = false

    private val twHandler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                TW_CTX_RADIO_DATA -> {
                    val freqVal = msg.arg2
                    val freqStr = when {
                        freqVal in 8700..10850 -> String.format(Locale.US, "FM %.1f MHz", freqVal / 100.0)
                        freqVal in 520..1720 -> "AM $freqVal kHz"
                        else -> null
                    }
                    val rds = (msg.obj as? String)?.trim().orEmpty()
                    if (freqStr != null) {
                        publish(
                            state.copy(
                                frequencyLabel = freqStr,
                                stationExtra = rds.ifBlank { "Sintonizador Topway FM/AM en vivo" },
                                hasLiveFrequency = true,
                                twUtilAvailable = true
                            )
                        )
                    }
                }
                TW_CTX_AUDIO_FOCUS -> {
                    val isRadio = msg.arg1 == TW_AUDIO_FOCUS_RADIO
                    publish(
                        state.copy(
                            hardwareFocusIsRadio = isRadio,
                            twUtilAvailable = true
                        )
                    )
                }
            }
        }
    }

    fun initIfSupported() {
        if (initialized) return
        initialized = true
        try {
            val clazz = Class.forName("android.tw.john.TWUtil")
            val ctor = clazz.getConstructor()
            val instance = ctor.newInstance()
            val openMethod = clazz.getMethod("open", ShortArray::class.java)
            val addHandlerMethod = clazz.getMethod("addHandler", String::class.java, Handler::class.java)
            val startMethod = clazz.getMethod("start")
            val writeMethod = clazz.getMethod(
                "write",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )

            val contexts = shortArrayOf(
                TW_CTX_RADIO_DATA.toShort(),
                TW_CTX_AUDIO_FOCUS.toShort(),
                TW_CMD_KEY_PRESS.toShort()
            )
            val rc = (openMethod.invoke(instance, contexts) as? Int) ?: -1
            if (rc == 0) {
                addHandlerMethod.invoke(instance, "NeonDriveRadio", twHandler)
                startMethod.invoke(instance)
                twUtilInstance = instance
                twWriteMethod = writeMethod
                publish(
                    state.copy(
                        twUtilAvailable = true,
                        stationExtra = "Puente Topway TW2 conectado ✓"
                    )
                )
            }
        } catch (_: Throwable) {
            // Non-Topway device or sandboxed emulator: gracefully fall back to standard broadcasts
            twUtilInstance = null
            twWriteMethod = null
        }
    }

    fun addListener(listener: (RadioTunerState) -> Unit) {
        listeners.add(listener)
        listener(state)
    }

    fun removeListener(listener: (RadioTunerState) -> Unit) {
        listeners.remove(listener)
    }

    fun sendRadioCommand(context: Context, command: RadioCommand) {
        initIfSupported()
        when (command) {
            RadioCommand.PREV_STATION -> {
                sendTwWrite(TW_CMD_KEY_PRESS, TW_KEY_PREV, 0)
                sendUnisoundBroadcast(context, "prev")
                sendRadioMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            }
            RadioCommand.NEXT_STATION -> {
                sendTwWrite(TW_CMD_KEY_PRESS, TW_KEY_NEXT, 0)
                sendUnisoundBroadcast(context, "next")
                sendRadioMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            }
            RadioCommand.TOGGLE_MUTE -> {
                toggleSystemMute(context)
            }
            RadioCommand.ACTIVATE_FM_SOURCE -> {
                sendTwWrite(TW_CMD_AUDIO_FOCUS, TW_AUDIO_FOCUS_RADIO, 0)
                sendTwWrite(TW_CMD_KEY_PRESS, TW_KEY_RADIO, 0)
            }
            RadioCommand.ACTIVATE_BT_SOURCE -> {
                sendTwWrite(TW_CMD_AUDIO_FOCUS, TW_AUDIO_FOCUS_BT, 0)
            }
        }
    }

    private fun sendTwWrite(what: Int, arg1: Int, arg2: Int): Boolean {
        val inst = twUtilInstance ?: return false
        val method = twWriteMethod ?: return false
        return try {
            method.invoke(inst, what, arg1, arg2)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendUnisoundBroadcast(context: Context, type: String) {
        try {
            val intent = Intent("com.unisound.unicar.broadcast.action").apply {
                putExtra("type", type)
            }
            context.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    private fun sendRadioMediaKey(context: Context, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        // 1. Targeted broadcast to installed FM Radio packages (e.g. com.tw.radio)
        val radioPkgs = BluetoothMediaController.detectInstalledRadioPackages(context)
        for (pkg in radioPkgs) {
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

        // 2. Standard AudioManager media key dispatch (picked up by Topway MCU when FM Radio holds focus)
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (_: Throwable) {
        }
    }

    private fun toggleSystemMute(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val nextMuted = !state.isMuted
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_TOGGLE_MUTE,
                    AudioManager.FLAG_SHOW_UI
                )
            } else {
                @Suppress("DEPRECATION")
                am.setStreamMute(AudioManager.STREAM_MUSIC, nextMuted)
            }
            publish(state.copy(isMuted = nextMuted))
        } catch (_: Throwable) {
        }
    }

    private fun publish(newState: RadioTunerState) {
        state = newState
        for (l in listeners) {
            l(newState)
        }
    }
}

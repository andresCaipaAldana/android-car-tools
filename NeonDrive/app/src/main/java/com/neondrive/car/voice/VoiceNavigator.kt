package com.neondrive.car.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.neondrive.car.NeonDriveApp
import java.io.File
import java.util.Locale

enum class VoicePersona(
    val key: String,
    val label: String,
    val badge: String,
    val pitch: Float,
    val rate: Float
) {
    UNSC_AI(
        "unsc",
        "IA Táctica UNSC (estilo Cortana)",
        "🛡 IA UNSC",
        pitch = 1.12f,
        rate = 1.03f
    ),
    JARVIS_AI(
        "jarvis",
        "Asistente Elegante (estilo Jarvis)",
        "🤖 IA Elegante",
        pitch = 0.80f,
        rate = 0.95f
    ),
    SNOOPY_COMIC(
        "snoopy",
        "Snoopy & Woodstock (alegre)",
        "🐾 Snoopy",
        pitch = 1.18f,
        rate = 1.04f
    ),
    STANDARD(
        "standard",
        "CarPlay Estándar (Español Latino)",
        "🎙 Estándar",
        pitch = 1.0f,
        rate = 1.0f
    ),
    MUTED(
        "muted",
        "Silencio (sin voz)",
        "🔇 Silencio",
        pitch = 1.0f,
        rate = 1.0f
    );

    companion object {
        fun fromKey(key: String?): VoicePersona =
            values().firstOrNull { it.key == key } ?: UNSC_AI
    }
}

/**
 * Spanish-Latin navigation voice engine with selectable personas + custom MP3/WAV clip folder support.
 * Custom clips placed in `/Android/data/com.neondrive.car/files/voices/` (e.g. inicio.mp3, derecha.mp3,
 * izquierda.mp3, fotomulta.mp3, exceso.mp3, llegaste.mp3) are played automatically when present!
 */
object VoiceNavigator {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        ensureCustomVoicesFolder(ctx)
        if (tts != null) return

        tts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                ttsReady = true
                configureSpanishLatinVoice()
            }
        }
    }

    fun getCustomVoicesDir(context: Context): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "voices").apply { mkdirs() }
    }

    private fun ensureCustomVoicesFolder(context: Context) {
        try {
            val dir = getCustomVoicesDir(context)
            val readme = File(dir, "LEEME_VOCES.txt")
            if (!readme.exists()) {
                readme.writeText(
                    """
                    Carpeta de clips de voz personalizados para NeonDrive v4.0
                    Copia aqui archivos .mp3 o .wav cortos con estos nombres exactos:
                      - inicio.mp3      (al iniciar una ruta)
                      - derecha.mp3     (giro a la derecha)
                      - izquierda.mp3   (giro a la izquierda)
                      - recto.mp3       (continuar recto)
                      - rotonda.mp3     (glorieta / rotonda)
                      - fotomulta.mp3   (alerta GPS a 300 m)
                      - exceso.mp3      (exceso de velocidad)
                      - llegaste.mp3    (al llegar al destino)
                    Si un archivo no existe, NeonDrive usara la personalidad de voz TTS seleccionada.
                    """.trimIndent()
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun configureSpanishLatinVoice() {
        val engine = tts ?: return
        val preferredLocales = listOf(
            Locale("es", "CO"),
            Locale("es", "MX"),
            Locale("es", "US"),
            Locale("es", "419"),
            Locale("es", "ES")
        )
        for (loc in preferredLocales) {
            val res = engine.setLanguage(loc)
            if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                break
            }
        }
        applyPersonaTone()
    }

    fun applyPersonaTone() {
        val engine = tts ?: return
        val persona = currentPersona()
        engine.setPitch(persona.pitch)
        engine.setSpeechRate(persona.rate)
    }

    fun currentPersona(): VoicePersona =
        VoicePersona.fromKey(NeonDriveApp.instance.prefs.voicePersonaKey)

    fun announceRouteStarted(destinationName: String, distKm: Float, durationMin: Int) {
        val persona = currentPersona()
        if (persona == VoicePersona.MUTED) return

        val distText = if (distKm < 1f) "${(distKm * 1000).toInt()} metros" else String.format(Locale("es", "CO"), "%.1f kilómetros", distKm)
        val cleanDest = destinationName.take(36)

        val phrase = when (persona) {
            VoicePersona.UNSC_AI ->
                "Sistemas de navegación en línea, Spartan. Ruta hacia $cleanDest trazada: $distText, aproximadamente $durationMin minutos."
            VoicePersona.JARVIS_AI ->
                "Señor, he calculado la ruta hacia $cleanDest. Distancia total de $distText, tiempo estimado $durationMin minutos."
            VoicePersona.SNOOPY_COMIC -> {
                playChirpMelody()
                "¡Vamos rumbo a $cleanDest! Son $distText y unos $durationMin minutos."
            }
            VoicePersona.STANDARD ->
                "Iniciando ruta hacia $cleanDest. $distText, $durationMin minutos."
            VoicePersona.MUTED -> return
        }

        if (!playCustomClip("inicio")) {
            speak(phrase)
        }
    }

    fun announceManeuver(instructionEs: String, distanceMeters: Int, clipKey: String) {
        val persona = currentPersona()
        if (persona == VoicePersona.MUTED) return

        val distPart = when {
            distanceMeters <= 45 -> "Ahora, "
            distanceMeters < 1000 -> "En ${(distanceMeters / 10) * 10} metros, "
            else -> String.format(Locale("es", "CO"), "En %.1f kilómetros, ", distanceMeters / 1000f)
        }

        val prefix = when (persona) {
            VoicePersona.UNSC_AI -> if (distanceMeters <= 120) "Atención Spartan. " else ""
            VoicePersona.JARVIS_AI -> if (distanceMeters <= 120) "Señor, " else ""
            VoicePersona.SNOOPY_COMIC -> ""
            VoicePersona.STANDARD -> ""
            VoicePersona.MUTED -> return
        }

        if (playCustomClip(clipKey)) {
            return
        }
        speak("$prefix$distPart$instructionEs")
    }

    fun announceArrival(destinationName: String) {
        val persona = currentPersona()
        if (persona == VoicePersona.MUTED) return

        if (playCustomClip("llegaste")) return

        val phrase = when (persona) {
            VoicePersona.UNSC_AI -> "Objetivo alcanzado, Spartan. Has llegado a $destinationName."
            VoicePersona.JARVIS_AI -> "Hemos llegado sin contratiempos a $destinationName, señor."
            VoicePersona.SNOOPY_COMIC -> {
                playChirpMelody()
                "¡Llegamos a $destinationName! Buen viaje."
            }
            VoicePersona.STANDARD -> "Has llegado a tu destino: $destinationName."
            VoicePersona.MUTED -> return
        }
        speak(phrase)
    }

    fun announceGpsAlert(alertLabel: String, distanceMeters: Int) {
        val persona = currentPersona()
        if (persona == VoicePersona.MUTED) return

        if (playCustomClip("fotomulta")) return

        val phrase = when (persona) {
            VoicePersona.UNSC_AI -> "Alerta táctica: $alertLabel detectada a $distanceMeters metros."
            VoicePersona.JARVIS_AI -> "Precaución, señor: $alertLabel a $distanceMeters metros."
            VoicePersona.SNOOPY_COMIC -> {
                playChirpMelody()
                "¡Ojo! $alertLabel a $distanceMeters metros."
            }
            VoicePersona.STANDARD -> "Precaución, $alertLabel a $distanceMeters metros."
            VoicePersona.MUTED -> return
        }
        speak(phrase)
    }

    fun testCurrentVoice() {
        val persona = currentPersona()
        if (persona == VoicePersona.MUTED) return
        val sample = when (persona) {
            VoicePersona.UNSC_AI -> "Sistemas tácticos en línea, Spartan. Navegación lista en tu Ford Fiesta."
            VoicePersona.JARVIS_AI -> "Buenas, señor. Todos los sistemas de navegación y telemetría están listos."
            VoicePersona.SNOOPY_COMIC -> {
                playChirpMelody()
                "¡Hola! Snoopy y Woodstock listos para la carretera."
            }
            VoicePersona.STANDARD -> "Voz de navegación en español latino lista."
            VoicePersona.MUTED -> return
        }
        speak(sample)
    }

    fun speak(text: String) {
        val engine = tts ?: return
        if (!ttsReady || currentPersona() == VoicePersona.MUTED) return
        applyPersonaTone()
        try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nd_${System.currentTimeMillis()}")
        } catch (_: Throwable) {
        }
    }

    private fun playCustomClip(baseName: String): Boolean {
        val ctx = appContext ?: return false
        val dir = getCustomVoicesDir(ctx)
        val file = listOf("mp3", "wav", "ogg")
            .map { File(dir, "$baseName.$it") }
            .firstOrNull { it.exists() && it.length() > 100 }
            ?: return false

        return try {
            mediaPlayer?.release()
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnCompletionListener { it.release() }
                prepare()
                start()
            }
            mediaPlayer = mp
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun playChirpMelody() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 160)
            mainHandler.postDelayed({
                try {
                    tg.release()
                } catch (_: Throwable) {
                }
            }, 240L)
        } catch (_: Throwable) {
        }
    }
}

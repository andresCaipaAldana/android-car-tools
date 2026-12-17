package com.ytmrs.car.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import com.ytmrs.car.data.YtmLibraryStore

/**
 * Hardware Audio FX chain attached directly to MediaPlayer's audioSessionId:
 * - Multi-band Equalizer with car-tuned presets (`Car Hi-Fi`, `Bass Boost`, `Rock`, `Pop`, `Vocal`, `Flat`, `Custom`)
 * - Hardware BassBoost (0..1000)
 * - LoudnessEnhancer (0..900 mB) to give clean headroom on aftermarket head units without clipping
 */
class CarAudioFxManager(private val store: YtmLibraryStore) {

    data class BandInfo(
        val index: Int,
        val centerHz: Int,
        val levelMb: Int,
        val minMb: Int,
        val maxMb: Int
    ) {
        val label: String
            get() = if (centerHz >= 1000) {
                val khz = centerHz / 1000.0
                if (khz % 1.0 == 0.0) "${khz.toInt()}k" else String.format("%.1fk", khz)
            } else {
                "$centerHz"
            }
    }

    companion object {
        val PRESETS = listOf("Car Hi-Fi", "Bass Boost", "Rock", "Pop", "Vocal", "Flat", "Custom")

        // Relative curve across normalized band positions [0.0 .. 1.0] in millibels (100 mB = 1 dB)
        fun curveForPreset(name: String, normalizedPos: Float): Int = when (name) {
            "Car Hi-Fi" -> when {
                normalizedPos < 0.2f -> 360   // +3.6 dB sub/low punch for car door speakers
                normalizedPos < 0.45f -> 180  // +1.8 dB warmth
                normalizedPos < 0.65f -> 50   // +0.5 dB clean mids
                normalizedPos < 0.85f -> 220  // +2.2 dB vocal & snare presence
                else -> 340                   // +3.4 dB crisp airy treble
            }
            "Bass Boost" -> when {
                normalizedPos < 0.25f -> 600
                normalizedPos < 0.45f -> 350
                normalizedPos < 0.7f -> 0
                else -> 120
            }
            "Rock" -> when {
                normalizedPos < 0.2f -> 450
                normalizedPos < 0.45f -> 150
                normalizedPos < 0.65f -> -120
                normalizedPos < 0.85f -> 280
                else -> 460
            }
            "Pop" -> when {
                normalizedPos < 0.2f -> 180
                normalizedPos < 0.45f -> 260
                normalizedPos < 0.65f -> 220
                normalizedPos < 0.85f -> 180
                else -> 260
            }
            "Vocal" -> when {
                normalizedPos < 0.2f -> -150
                normalizedPos < 0.45f -> 120
                normalizedPos < 0.65f -> 380
                normalizedPos < 0.85f -> 320
                else -> 100
            }
            else -> 0 // Flat
        }
    }

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null
    private var currentSessionId: Int = 0

    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (audioSessionId == currentSessionId && equalizer != null) {
            applyFromStore()
            return
        }
        release()
        currentSessionId = audioSessionId
        runCatching {
            equalizer = Equalizer(0, audioSessionId)
        }
        runCatching {
            bassBoost = BassBoost(0, audioSessionId)
        }
        runCatching {
            loudness = LoudnessEnhancer(audioSessionId)
        }
        applyFromStore()
    }

    fun applyFromStore() {
        val enabled = store.eqEnabled
        val preset = store.eqPresetName

        runCatching {
            val eq = equalizer ?: return@runCatching
            eq.enabled = enabled
            if (enabled) {
                val count = eq.numberOfBands.toInt().coerceAtLeast(1)
                val range = eq.bandLevelRange
                val minMb = range[0].toInt()
                val maxMb = range[1].toInt()
                val custom = store.getCustomEqBands()

                for (i in 0 until count) {
                    val norm = if (count > 1) i.toFloat() / (count - 1).toFloat() else 0.5f
                    val targetMb = if (preset == "Custom" && i < custom.size) {
                        custom[i]
                    } else {
                        curveForPreset(preset, norm)
                    }
                    eq.setBandLevel(i.toShort(), targetMb.coerceIn(minMb, maxMb).toShort())
                }
            }
        }

        runCatching {
            val bb = bassBoost ?: return@runCatching
            val str = if (enabled) store.bassBoostStrength.coerceIn(0, 1000) else 0
            bb.enabled = enabled && str > 0
            if (bb.strengthSupported) {
                bb.setStrength(str.toShort())
            }
        }

        runCatching {
            val le = loudness ?: return@runCatching
            val gain = if (enabled) store.loudnessGainMb.coerceIn(0, 900) else 0
            le.enabled = enabled && gain > 0
            le.setTargetGain(gain)
        }
    }

    fun getBands(): List<BandInfo> {
        val eq = equalizer
        if (eq != null) {
            val out = mutableListOf<BandInfo>()
            runCatching {
                val count = eq.numberOfBands.toInt()
                val range = eq.bandLevelRange
                val minMb = range[0].toInt()
                val maxMb = range[1].toInt()
                for (i in 0 until count) {
                    out.add(
                        BandInfo(
                            index = i,
                            centerHz = eq.getCenterFreq(i.toShort()) / 1000,
                            levelMb = eq.getBandLevel(i.toShort()).toInt(),
                            minMb = minMb,
                            maxMb = maxMb
                        )
                    )
                }
            }
            if (out.isNotEmpty()) return out
        }
        // Fallback preview bands when no track is playing yet
        val defaultFreqs = listOf(60, 230, 910, 3600, 14000)
        val preset = store.eqPresetName
        val custom = store.getCustomEqBands()
        return defaultFreqs.mapIndexed { idx, hz ->
            val norm = idx.toFloat() / (defaultFreqs.size - 1).toFloat()
            val lvl = if (preset == "Custom" && idx < custom.size) custom[idx] else curveForPreset(preset, norm)
            BandInfo(idx, hz, lvl, -1200, 1200)
        }
    }

    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        val bands = getBands().map { if (it.index == bandIndex) levelMb else it.levelMb }
        store.eqPresetName = "Custom"
        store.setCustomEqBands(bands)
        applyFromStore()
    }

    fun selectPreset(name: String) {
        store.eqPresetName = name
        when (name) {
            "Car Hi-Fi" -> {
                store.bassBoostStrength = 280
                store.loudnessGainMb = 250
            }
            "Bass Boost" -> {
                store.bassBoostStrength = 650
                store.loudnessGainMb = 300
            }
            "Rock" -> {
                store.bassBoostStrength = 350
                store.loudnessGainMb = 200
            }
            "Pop" -> {
                store.bassBoostStrength = 200
                store.loudnessGainMb = 200
            }
            "Vocal" -> {
                store.bassBoostStrength = 0
                store.loudnessGainMb = 250
            }
            "Flat" -> {
                store.bassBoostStrength = 0
                store.loudnessGainMb = 0
            }
        }
        applyFromStore()
    }

    fun release() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { loudness?.release() }
        equalizer = null
        bassBoost = null
        loudness = null
        currentSessionId = 0
    }
}

package com.ytmrs.car.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import com.ytmrs.car.data.YtmLibraryStore
import com.ytmrs.car.player.CarAudioFxManager
import com.ytmrs.car.theme.YtmFonts
import java.util.Locale

/**
 * 1:1 ytm-rs Equalizer & Hi-Fi Audio Quality modal (inspired by features.webp):
 * - Hi-Fi Opus 48 kHz (~160 kbps) priority toggle
 * - Hardware EQ enable toggle + Car presets (`Car Hi-Fi`, `Bass Boost`, `Rock`, `Pop`, `Vocal`, `Flat`)
 * - Interactive band sliders with live dB values + Bass Boost & Loudness sliders
 */
object EqualizerDialog {

    fun show(
        context: Context,
        store: YtmLibraryStore,
        fx: CarAudioFxManager,
        onSettingsChanged: () -> Unit
    ) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val density = context.resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 19, 28))
                cornerRadius = 16f * density
                setStroke(dp(1), Color.argb(45, 255, 255, 255))
            }
        }

        // Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(context).apply {
            text = "Audio Hi-Fi & Ecualizador"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiBold(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(context).apply {
            text = YtmFonts.Icon.X
            typeface = YtmFonts.lucide(context)
            textSize = 17f
            setTextColor(Color.rgb(190, 185, 200))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(header)

        // Hi-Fi Opus 48 kHz Toggle Card
        val hifiCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = pill(Color.argb(32, 255, 48, 72), 12f * density)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        }
        val hifiCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hifiCol.addView(TextView(context).apply {
            text = "Modo Hi-Fi (Opus 48 kHz ~160 kbps)"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiBold(context)
        })
        hifiCol.addView(TextView(context).apply {
            text = "Prioriza el stream gratuito de mayor fidelidad de YouTube Music (fallback automático a AAC 128k)."
            textSize = 11.5f
            setTextColor(Color.rgb(190, 184, 202))
            typeface = YtmFonts.uiRegular(context)
        })
        hifiCard.addView(hifiCol)

        val hifiSwitch = Switch(context).apply {
            isChecked = store.hifiOpusEnabled
            setOnCheckedChangeListener { _, checked ->
                store.hifiOpusEnabled = checked
                onSettingsChanged()
            }
        }
        hifiCard.addView(hifiSwitch)
        root.addView(hifiCard)

        // EQ Enable Row + Presets
        val eqHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        }
        eqHeaderRow.addView(TextView(context).apply {
            text = "Ecualizador para Carro"
            textSize = 14.5f
            setTextColor(Color.WHITE)
            typeface = YtmFonts.uiBold(context)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val eqSwitch = Switch(context).apply {
            isChecked = store.eqEnabled
            setOnCheckedChangeListener { _, checked ->
                store.eqEnabled = checked
                fx.applyFromStore()
                onSettingsChanged()
            }
        }
        eqHeaderRow.addView(eqSwitch)
        root.addView(eqHeaderRow)

        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
                bottomMargin = dp(10)
            }
        }
        val presetRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        presetScroll.addView(presetRow)
        root.addView(presetScroll)

        // Dynamic EQ Bands Container
        val bandsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(bandsContainer)

        // Bass Boost & Loudness Enhancer Rows
        val extraContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        root.addView(extraContainer)

        fun rebuildControls() {
            presetRow.removeAllViews()
            val curPreset = store.eqPresetName
            for (name in CarAudioFxManager.PRESETS) {
                val active = curPreset == name
                presetRow.addView(TextView(context).apply {
                    text = name
                    textSize = 12f
                    typeface = if (active) YtmFonts.uiBold(context) else YtmFonts.uiMedium(context)
                    setTextColor(if (active) Color.rgb(16, 14, 22) else Color.rgb(230, 226, 238))
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    background = pill(if (active) Color.WHITE else Color.argb(30, 255, 255, 255), 14f * density)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener {
                        fx.selectPreset(name)
                        rebuildControls()
                        onSettingsChanged()
                    }
                })
            }

            bandsContainer.removeAllViews()
            val bands = fx.getBands()
            for (band in bands) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32))
                }
                row.addView(TextView(context).apply {
                    text = "${band.label} Hz"
                    textSize = 11.5f
                    setTextColor(Color.rgb(185, 180, 198))
                    typeface = YtmFonts.uiSemiBold(context)
                    layoutParams = LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT)
                })
                val valTv = TextView(context).apply {
                    text = String.format(Locale.US, "%+.1f dB", band.levelMb / 100.0)
                    textSize = 11.5f
                    setTextColor(Color.WHITE)
                    typeface = YtmFonts.uiMedium(context)
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val span = (band.maxMb - band.minMb).coerceAtLeast(100)
                val slider = SeekBar(context).apply {
                    max = span
                    progress = (band.levelMb - band.minMb).coerceIn(0, span)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(255, 58, 92))
                    thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            if (fromUser) {
                                val mb = band.minMb + p
                                valTv.text = String.format(Locale.US, "%+.1f dB", mb / 100.0)
                                fx.setBandLevel(band.index, mb)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {
                            onSettingsChanged()
                        }
                    })
                }
                row.addView(slider)
                row.addView(valTv)
                bandsContainer.addView(row)
            }

            extraContainer.removeAllViews()
            extraContainer.addView(buildSliderRow(context, "Bass Boost", store.bassBoostStrength, 1000, "${store.bassBoostStrength / 10}%", density) { v ->
                store.bassBoostStrength = v
                fx.applyFromStore()
                "${v / 10}%"
            })
            extraContainer.addView(buildSliderRow(context, "Ganancia", store.loudnessGainMb, 900, String.format(Locale.US, "+%.1f dB", store.loudnessGainMb / 100.0), density) { v ->
                store.loudnessGainMb = v
                fx.applyFromStore()
                String.format(Locale.US, "+%.1f dB", v / 100.0)
            })
        }

        rebuildControls()

        val scroll = ScrollView(context).apply { addView(root) }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout((context.resources.displayMetrics.widthPixels * 0.72f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
    }

    private fun buildSliderRow(
        context: Context,
        label: String,
        current: Int,
        maxVal: Int,
        initialText: String,
        density: Float,
        onChange: (Int) -> String
    ): LinearLayout {
        val dp = { v: Int -> (v * density).toInt() }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34))
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(Color.rgb(210, 205, 222))
            typeface = YtmFonts.uiSemiBold(context)
            layoutParams = LinearLayout.LayoutParams(dp(80), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        val valTv = TextView(context).apply {
            text = initialText
            textSize = 11.5f
            setTextColor(Color.rgb(255, 110, 130))
            typeface = YtmFonts.uiBold(context)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val slider = SeekBar(context).apply {
            max = maxVal
            progress = current.coerceIn(0, maxVal)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(255, 88, 112))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) valTv.text = onChange(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        row.addView(slider)
        row.addView(valTv)
        return row
    }

    private fun pill(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }
}

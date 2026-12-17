package com.ytmrs.car.ui.views

import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import com.ytmrs.car.model.LyricSyncKind
import com.ytmrs.car.model.YtmLyricLine
import com.ytmrs.car.model.YtmLyrics
import com.ytmrs.car.theme.YtmFonts
import com.ytmrs.car.theme.YtmThemePreset
import kotlin.math.abs
import kotlin.math.sin

/**
 * 1:1 Karaoke Word-by-Word & Line-Synced Lyrics Renderer ported from ytm-rs/src/ui/karaoke.rs:
 * - Word-synced songs fill each word progressively letter-by-letter from left to right with a subtle
 *   upward word-rise (`-3dp`) and soft white glow!
 * - Multi-step depth fade on past & upcoming lines matching Apple Music / Better Lyrics themes.
 * - Animated 3-dot (`• • •`) pulse indicator during instrumental breaks (> 5s gaps).
 * - Touch scroll + tap any line to seek directly to that lyric!
 */
class KaraokeLyricsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class WordBox(
        val text: String,
        val x: Float,
        val baselineY: Float,
        val width: Float,
        val startMs: Int,
        val durMs: Int
    )

    private data class LaidOutLine(
        val lineIndex: Int,
        val line: YtmLyricLine,
        val topY: Float,
        val height: Float,
        val wrappedRows: List<String>,
        val wordBoxes: List<WordBox>
    )

    var onSeekRequested: ((Int) -> Unit)? = null

    private val activePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val dimPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 255, 255, 255)
    }
    private val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 225, 222, 234)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var lyrics: YtmLyrics? = null
    private var statusMessage: String = "Selecciona una canción para ver la letra"
    private var preset: YtmThemePreset? = null
    private var positionMs: Int = 0
    private var isPlaying: Boolean = false

    private var laidOut: List<LaidOutLine> = emptyList()
    private var totalContentHeight = 0f
    private var lastLayoutWidth = 0

    private var scrollYPos = 0f
    private var targetScrollY = 0f
    private var manualScrollUntilMs = 0L

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            val maxScroll = (totalContentHeight - height * 0.45f).coerceAtLeast(0f)
            scrollYPos = (scrollYPos + distanceY).coerceIn(0f, maxScroll)
            targetScrollY = scrollYPos
            manualScrollUntilMs = System.currentTimeMillis() + 4000L
            invalidate()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val lyr = lyrics ?: return false
            if (lyr.syncKind == LyricSyncKind.PLAIN) return false
            val tappedContentY = e.y + scrollYPos
            val hit = laidOut.firstOrNull { tappedContentY in it.topY..(it.topY + it.height) }
            if (hit != null) {
                manualScrollUntilMs = 0L
                onSeekRequested?.invoke(hit.line.startMs)
                return true
            }
            return false
        }
    })

    fun setTheme(theme: YtmThemePreset, fontFamilyOverride: String) {
        preset = theme
        val faceName = if (fontFamilyOverride.isNotBlank() && fontFamilyOverride != "Theme") {
            fontFamilyOverride
        } else {
            theme.lyricsFont
        }
        val boldFace = YtmFonts.uiBold(context, faceName)
        activePaint.typeface = boldFace
        dimPaint.typeface = boldFace
        badgePaint.typeface = YtmFonts.uiMedium(context, "Inter")
        lastLayoutWidth = 0
        invalidate()
    }

    fun setLyrics(newLyrics: YtmLyrics?, emptyText: String = "Sin letra disponible para esta canción") {
        lyrics = newLyrics
        statusMessage = emptyText
        scrollYPos = 0f
        targetScrollY = 0f
        manualScrollUntilMs = 0L
        lastLayoutWidth = 0
        invalidate()
    }

    fun setLoading() {
        lyrics = null
        statusMessage = "Buscando letra sincronizada…"
        lastLayoutWidth = 0
        invalidate()
    }

    fun updatePlayback(posMs: Int, playing: Boolean) {
        positionMs = posMs
        isPlaying = playing
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean =
        gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 20 || h <= 20) return

        val density = resources.displayMetrics.density
        val lyr = lyrics
        if (lyr == null || lyr.lines.isEmpty()) {
            badgePaint.textSize = 16f * density
            badgePaint.color = Color.argb(165, 235, 232, 242)
            val tw = badgePaint.measureText(statusMessage)
            canvas.drawText(statusMessage, ((w - tw) * 0.5f).coerceAtLeast(16f), h * 0.48f, badgePaint)
            return
        }

        val fontPx = 25f * density
        activePaint.textSize = fontPx
        dimPaint.textSize = fontPx
        badgePaint.textSize = 11.5f * density

        if (w != lastLayoutWidth || laidOut.isEmpty()) {
            rebuildLayout(w, h, density, fontPx, lyr)
            lastLayoutWidth = w
        }

        val isSynced = lyr.syncKind != LyricSyncKind.PLAIN
        val activeIdx = if (isSynced) findActiveLineIndex(lyr.lines, positionMs) else -1

        // Auto-anchor active line at 38% height (matching apple-music.json anchor: 0.40)
        if (isSynced && activeIdx >= 0 && System.currentTimeMillis() > manualScrollUntilMs) {
            val activeLayout = laidOut.getOrNull(activeIdx)
            if (activeLayout != null) {
                val anchorY = h * 0.36f
                val maxScroll = (totalContentHeight - h * 0.45f).coerceAtLeast(0f)
                targetScrollY = (activeLayout.topY - anchorY).coerceIn(0f, maxScroll)
            }
        }
        // Smooth spring easing toward targetScrollY
        val diff = targetScrollY - scrollYPos
        if (abs(diff) > 0.6f) {
            scrollYPos += diff * 0.16f
            postInvalidateOnAnimation()
        } else {
            scrollYPos = targetScrollY
        }

        val baseDimAlpha = ((preset?.lyricsDimAlpha ?: 0.26f) * 255f).toInt().coerceIn(38, 130)
        val align = preset?.lyricsAlign ?: "left"
        val sidePad = 20f * density

        canvas.save()
        canvas.translate(0f, -scrollYPos)

        val visibleTop = scrollYPos - 80f * density
        val visibleBottom = scrollYPos + h + 80f * density

        for (item in laidOut) {
            if (item.topY + item.height < visibleTop || item.topY > visibleBottom) continue

            val dist = if (activeIdx >= 0) abs(item.lineIndex - activeIdx) else 0
            val isPast = activeIdx >= 0 && item.lineIndex < activeIdx
            val isCurrent = !isSynced || item.lineIndex == activeIdx

            if (item.line.instrumental) {
                drawInstrumentalDots(canvas, item, w.toFloat(), sidePad, align, density, isCurrent, positionMs)
                continue
            }

            if (!isSynced) {
                // Plain unsynced lyrics: crisp, readable white text
                activePaint.clearShadowLayer()
                activePaint.color = Color.argb(228, 246, 244, 250)
                var rowY = item.topY + fontPx
                for (row in item.wrappedRows) {
                    val x = alignedX(row, w.toFloat(), sidePad, align, activePaint)
                    canvas.drawText(row, x, rowY, activePaint)
                    rowY += fontPx * 1.34f
                }
                continue
            }

            if (isCurrent) {
                if (item.wordBoxes.isNotEmpty() && lyr.syncKind == LyricSyncKind.WORD) {
                    drawWordSyncedLine(canvas, item, density, baseDimAlpha)
                } else {
                    // Active line-synced highlight with subtle glow
                    activePaint.color = Color.WHITE
                    activePaint.setShadowLayer(10f * density, 0f, 0f, Color.argb(95, 255, 255, 255))
                    var rowY = item.topY + fontPx
                    for (row in item.wrappedRows) {
                        val x = alignedX(row, w.toFloat(), sidePad, align, activePaint)
                        canvas.drawText(row, x, rowY, activePaint)
                        rowY += fontPx * 1.34f
                    }
                    activePaint.clearShadowLayer()
                }
            } else {
                // Multi-step depth fade matching Apple Music / ytm-rs
                val stepAlpha = when {
                    isPast -> (baseDimAlpha * 0.72f).toInt()
                    dist == 1 -> (baseDimAlpha * 1.45f).toInt()
                    dist == 2 -> (baseDimAlpha * 1.15f).toInt()
                    dist == 3 -> (baseDimAlpha * 0.90f).toInt()
                    else -> (baseDimAlpha * 0.68f).toInt()
                }.coerceIn(26, 175)
                dimPaint.color = Color.argb(stepAlpha, 245, 243, 250)
                var rowY = item.topY + fontPx
                for (row in item.wrappedRows) {
                    val x = alignedX(row, w.toFloat(), sidePad, align, dimPaint)
                    canvas.drawText(row, x, rowY, dimPaint)
                    rowY += fontPx * 1.34f
                }
            }
        }

        // Source provider pill at the end of lyrics ("Fuente: Better Lyrics • Karaoke")
        val footerY = totalContentHeight - 18f * density
        val syncBadge = when (lyr.syncKind) {
            LyricSyncKind.WORD -> "Karaoke palabra por palabra"
            LyricSyncKind.LINE -> "Sincronizada por línea"
            LyricSyncKind.PLAIN -> "Texto completo"
        }
        badgePaint.color = Color.argb(120, 225, 220, 235)
        canvas.drawText("Fuente: ${lyr.providerName} • $syncBadge", sidePad, footerY, badgePaint)

        canvas.restore()

        if (isPlaying && isSynced) {
            postInvalidateDelayed(33L)
        }
    }

    private fun drawWordSyncedLine(
        canvas: Canvas,
        item: LaidOutLine,
        density: Float,
        baseDimAlpha: Int
    ) {
        val riseMaxPx = 2.8f * density
        dimPaint.color = Color.argb((baseDimAlpha * 1.35f).toInt().coerceIn(55, 145), 255, 255, 255)
        activePaint.color = Color.WHITE
        activePaint.setShadowLayer(9f * density, 0f, 0f, Color.argb(105, 255, 255, 255))

        for (wb in item.wordBoxes) {
            val progress = when {
                positionMs <= wb.startMs -> 0f
                wb.durMs <= 0 || positionMs >= wb.startMs + wb.durMs -> 1f
                else -> ((positionMs - wb.startMs).toFloat() / wb.durMs.toFloat()).coerceIn(0f, 1f)
            }
            val rise = riseMaxPx * minOf(progress * 1.6f, 1f)
            val y = wb.baselineY - rise

            if (progress <= 0f) {
                canvas.drawText(wb.text, wb.x, wb.baselineY, dimPaint)
            } else if (progress >= 1f) {
                canvas.drawText(wb.text, wb.x, y, activePaint)
            } else {
                // Draw unsung base word first, then clip left-to-right progressive white fill!
                canvas.drawText(wb.text, wb.x, y, dimPaint)
                canvas.save()
                val fillRight = wb.x + wb.width * progress
                canvas.clipRect(wb.x - 2f, y - activePaint.textSize * 1.2f, fillRight, y + activePaint.textSize * 0.45f)
                canvas.drawText(wb.text, wb.x, y, activePaint)
                canvas.restore()
            }
        }
        activePaint.clearShadowLayer()
    }

    private fun drawInstrumentalDots(
        canvas: Canvas,
        item: LaidOutLine,
        viewW: Float,
        sidePad: Float,
        align: String,
        density: Float,
        isCurrent: Boolean,
        posMs: Int
    ) {
        val dotR = 4.5f * density
        val gap = 16f * density
        val totalW = gap * 2f + dotR * 2f
        val startX = when (align) {
            "center" -> (viewW - totalW) * 0.5f + dotR
            "right" -> viewW - sidePad - totalW + dotR
            else -> sidePad + dotR
        }
        val cy = item.topY + item.height * 0.42f
        val progress = if (isCurrent && item.line.durMs > 0) {
            ((posMs - item.line.startMs).toFloat() / item.line.durMs.toFloat()).coerceIn(0f, 1f)
        } else 0f

        for (i in 0..2) {
            val threshold = i / 3f
            val lit = isCurrent && progress >= threshold
            val pulse = if (isCurrent) (0.85f + 0.22f * sin((posMs / 240.0 + i * 0.9)).toFloat()) else 0.8f
            dotPaint.color = if (lit) Color.argb(235, 255, 255, 255) else Color.argb(75, 255, 255, 255)
            canvas.drawCircle(startX + i * gap, cy, dotR * pulse, dotPaint)
        }
    }

    private fun rebuildLayout(viewW: Int, viewH: Int, density: Float, fontPx: Float, lyr: YtmLyrics) {
        val sidePad = 20f * density
        val maxLineW = (viewW - sidePad * 2f).coerceAtLeast(80f)
        val lineGap = 22f * density
        val rowStep = fontPx * 1.34f
        val align = preset?.lyricsAlign ?: "left"

        val out = ArrayList<LaidOutLine>(lyr.lines.size)
        var curY = viewH * 0.24f

        for ((idx, line) in lyr.lines.withIndex()) {
            if (line.instrumental) {
                val h = 34f * density
                out.add(LaidOutLine(idx, line, curY, h, emptyList(), emptyList()))
                curY += h + lineGap * 0.7f
                continue
            }

            if (line.words.isNotEmpty() && lyr.syncKind == LyricSyncKind.WORD) {
                // Layout individual timed words across wrapped rows
                val rows = mutableListOf<MutableList<Pair<com.ytmrs.car.model.YtmLyricWord, Float>>>()
                var currentRow = mutableListOf<Pair<com.ytmrs.car.model.YtmLyricWord, Float>>()
                var rowW = 0f
                val spaceW = activePaint.measureText(" ")

                val hasEmbeddedSpaces = line.words.any { it.text.endsWith(" ") || it.text.startsWith(" ") }
                for ((wIdx, word) in line.words.withIndex()) {
                    val tokenStr = if (!hasEmbeddedSpaces && wIdx < line.words.lastIndex && !word.text.endsWith(" ") && !word.text.endsWith("-")) {
                        "${word.text} "
                    } else {
                        word.text
                    }
                    val ww = activePaint.measureText(tokenStr)
                    if (currentRow.isNotEmpty() && rowW + ww > maxLineW && (currentRow.last().first.text.endsWith(" ") || tokenStr.startsWith(" "))) {
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                        rowW = 0f
                    }
                    currentRow.add(word.copy(text = tokenStr) to ww)
                    rowW += ww + (if (ww <= 0f) spaceW else 0f)
                }
                if (currentRow.isNotEmpty()) rows.add(currentRow)

                val boxes = mutableListOf<WordBox>()
                val rowStrings = mutableListOf<String>()
                var baseline = curY + fontPx
                for (r in rows) {
                    val totalRowW = r.sumOf { it.second.toDouble() }.toFloat()
                    var x = when (align) {
                        "center" -> ((viewW - totalRowW) * 0.5f).coerceAtLeast(sidePad)
                        "right" -> (viewW - sidePad - totalRowW).coerceAtLeast(sidePad)
                        else -> sidePad
                    }
                    val sb = StringBuilder()
                    for ((wObj, ww) in r) {
                        boxes.add(WordBox(wObj.text, x, baseline, ww, wObj.startMs, wObj.durMs))
                        sb.append(wObj.text)
                        x += ww
                    }
                    rowStrings.add(sb.toString().trimEnd())
                    baseline += rowStep
                }
                val h = rows.size * rowStep
                out.add(LaidOutLine(idx, line, curY, h, rowStrings, boxes))
                curY += h + lineGap
            } else {
                val wrapped = wrapPlainText(line.text, maxLineW, activePaint)
                val h = wrapped.size.coerceAtLeast(1) * rowStep
                out.add(LaidOutLine(idx, line, curY, h, wrapped, emptyList()))
                curY += h + lineGap
            }
        }
        totalContentHeight = curY + viewH * 0.42f
        laidOut = out
    }

    private fun wrapPlainText(text: String, maxW: Float, paint: TextPaint): List<String> {
        if (text.isBlank()) return listOf("")
        val words = text.split(' ')
        val lines = mutableListOf<String>()
        val cur = StringBuilder()
        for (word in words) {
            val test = if (cur.isEmpty()) word else "$cur $word"
            if (cur.isNotEmpty() && paint.measureText(test) > maxW) {
                lines.add(cur.toString())
                cur.setLength(0)
                cur.append(word)
            } else {
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(word)
            }
        }
        if (cur.isNotEmpty()) lines.add(cur.toString())
        return lines
    }

    private fun alignedX(text: String, viewW: Float, sidePad: Float, align: String, paint: TextPaint): Float {
        if (align == "left") return sidePad
        val tw = paint.measureText(text)
        return when (align) {
            "center" -> ((viewW - tw) * 0.5f).coerceAtLeast(sidePad)
            "right" -> (viewW - sidePad - tw).coerceAtLeast(sidePad)
            else -> sidePad
        }
    }

    private fun findActiveLineIndex(lines: List<YtmLyricLine>, posMs: Int): Int {
        var active = 0
        for (i in lines.indices) {
            if (posMs >= lines[i].startMs - 120) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}

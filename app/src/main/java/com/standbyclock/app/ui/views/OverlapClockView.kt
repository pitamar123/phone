package com.standbyclock.app.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.standbyclock.app.R
import com.standbyclock.app.model.ClockFontStyle
import com.standbyclock.app.model.ClockFormatter
import com.standbyclock.app.model.ClockTheme
import com.standbyclock.app.model.ClockTimeParts
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Custom OLED clock view rendering giant, ultra-rounded, playfully overlapping translucent digits
 * with big luminous colon circles overlapping the digit edges via PorterDuff.Mode.SCREEN,
 * matching the bedside clock reference screenshot.
 */
class OverlapClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var theme: ClockTheme = ClockTheme.OCEAN
    private var fontStyle: ClockFontStyle = ClockFontStyle.BUBBLE
    private var use24Hour: Boolean = false
    private var compactMode: Boolean = false
    private var albumPrimaryColor: Int? = null
    private var albumSecondaryColor: Int? = null
    private var dimAlpha: Float = 1f
    private var overrideTime: ClockTimeParts? = null

    private val fontBubble: Typeface? by lazy {
        ResourcesCompat.getFont(context, R.font.clock_baloo_extrabold)
    }
    private val fontPlayful: Typeface? by lazy {
        ResourcesCompat.getFont(context, R.font.clock_fredoka_bold)
    }
    private val fontRounded: Typeface? by lazy {
        ResourcesCompat.getFont(context, R.font.clock_nunito_black)
    }

    private val digitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.LEFT
    }

    private val screenXfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val colonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = screenXfermode
    }

    private var pulseEnabled = true

    private val frameTicker = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE) {
                invalidate()
                postDelayed(this, 33L)
            }
        }
    }

    init {
        setWillNotDraw(false)
    }

    fun configure(
        theme: ClockTheme,
        fontStyle: ClockFontStyle,
        use24Hour: Boolean,
        compact: Boolean = false,
        dimmed: Boolean = false,
        albumPrimary: Int? = null,
        albumSecondary: Int? = null
    ) {
        this.theme = theme
        this.fontStyle = fontStyle
        this.use24Hour = use24Hour
        this.compactMode = compact
        this.dimAlpha = if (dimmed) 0.45f else 1f
        this.albumPrimaryColor = albumPrimary
        this.albumSecondaryColor = albumSecondary
        invalidate()
    }

    fun setPreviewTime(hourText: String?, minuteText: String?) {
        overrideTime = if (hourText != null && minuteText != null) {
            ClockTimeParts(hourText, minuteText, "")
        } else {
            null
        }
        invalidate()
    }

    fun setPulseEnabled(enabled: Boolean) {
        pulseEnabled = enabled
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(frameTicker)
        post(frameTicker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTicker)
        super.onDetachedFromWindow()
    }

    private fun resolveTypeface(): Typeface {
        return when (fontStyle) {
            ClockFontStyle.BUBBLE -> fontBubble
            ClockFontStyle.PLAYFUL -> fontPlayful
            ClockFontStyle.ROUNDED -> fontRounded
        } ?: Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        if (availW <= 0f || availH <= 0f) return

        val timeParts = overrideTime ?: run {
            val cal = Calendar.getInstance()
            ClockFormatter.formatTime(
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                use24Hour
            )
        }

        val hours = timeParts.hourText.toCharArray()
        val minutes = timeParts.minuteText.toCharArray()
        val allDigits = hours + minutes
        val hourCount = hours.size

        digitPaint.typeface = resolveTypeface()
        digitPaint.xfermode = screenXfermode

        val refSize = 200f
        digitPaint.textSize = refSize

        // Tight sculptural overlap matching Picture 1 (e.g. "3:25")
        val overlapRatio = when (fontStyle) {
            ClockFontStyle.BUBBLE -> 0.165f
            ClockFontStyle.PLAYFUL -> 0.15f
            ClockFontStyle.ROUNDED -> 0.125f
        }
        // Very tight colon gap so the two luminous dots overlap the edges of hour & minute digits
        val colonGapRatio = 0.012f

        val refGlyphRects = Array(allDigits.size) { Rect() }
        var refTotalW = 0f
        var refMaxH = 1f

        for (i in allDigits.indices) {
            val s = allDigits[i].toString()
            digitPaint.getTextBounds(s, 0, 1, refGlyphRects[i])
            val gw = refGlyphRects[i].width().toFloat().coerceAtLeast(refSize * 0.36f)
            val gh = refGlyphRects[i].height().toFloat().coerceAtLeast(refSize * 0.5f)
            if (gh > refMaxH) refMaxH = gh
            refTotalW += gw
            if (i < allDigits.size - 1) {
                refTotalW += if (i == hourCount - 1) {
                    refSize * colonGapRatio
                } else {
                    -gw * overlapRatio
                }
            }
        }

        val widthFill = if (compactMode) 0.94f else 0.94f
        val heightFill = if (compactMode) 0.88f else 0.89f
        val scaleByW = (availW * widthFill) / refTotalW.coerceAtLeast(1f)
        val scaleByH = (availH * heightFill) / refMaxH.coerceAtLeast(1f)
        val finalScale = min(scaleByW, scaleByH)
        val finalTextSize = (refSize * finalScale).coerceAtLeast(24f)

        digitPaint.textSize = finalTextSize

        val glyphRects = Array(allDigits.size) { Rect() }
        val glyphWidths = FloatArray(allDigits.size)
        var totalW = 0f
        var maxH = 0f
        for (i in allDigits.indices) {
            val s = allDigits[i].toString()
            digitPaint.getTextBounds(s, 0, 1, glyphRects[i])
            val gw = glyphRects[i].width().toFloat().coerceAtLeast(finalTextSize * 0.36f)
            val gh = glyphRects[i].height().toFloat()
            glyphWidths[i] = gw
            if (gh > maxH) maxH = gh
            totalW += gw
            if (i < allDigits.size - 1) {
                totalW += if (i == hourCount - 1) {
                    finalTextSize * colonGapRatio
                } else {
                    -gw * overlapRatio
                }
            }
        }

        val startX = paddingLeft + (availW - totalW) / 2f
        val centerY = paddingTop + availH / 2f

        val palette = ClockFormatter.resolvePalette(theme, albumPrimaryColor, albumSecondaryColor)

        val yStaggerFractions = if (allDigits.size == 3) {
            floatArrayOf(0.018f, -0.020f, 0.016f)
        } else {
            floatArrayOf(-0.018f, 0.020f, -0.018f, 0.018f)
        }
        val tiltDegrees = if (allDigits.size == 3) {
            floatArrayOf(-1.8f, 1.5f, -1.2f)
        } else {
            floatArrayOf(-1.5f, 1.2f, -1.2f, 1.5f)
        }

        val layerId = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)

        var cursorX = startX
        var colonCenterX = startX + totalW / 2f

        for (i in allDigits.indices) {
            val digitChar = allDigits[i].toString()
            val rect = glyphRects[i]
            val gw = glyphWidths[i]
            val color = palette.digitColors[i % palette.digitColors.size]

            val alphaInt = (244 * dimAlpha).toInt().coerceIn(40, 255)
            digitPaint.color = (color and 0x00FFFFFF) or (alphaInt shl 24)

            val glyphMidY = (rect.top + rect.bottom) / 2f
            val staggerY = maxH * yStaggerFractions[i % yStaggerFractions.size]
            val drawX = cursorX - rect.left
            val drawY = centerY - glyphMidY + staggerY

            val pivotX = cursorX + gw / 2f
            val pivotY = centerY + staggerY

            canvas.save()
            canvas.rotate(tiltDegrees[i % tiltDegrees.size], pivotX, pivotY)
            canvas.drawText(digitChar, drawX, drawY, digitPaint)
            canvas.restore()

            if (i == hourCount - 1) {
                val gap = finalTextSize * colonGapRatio
                colonCenterX = cursorX + gw + gap / 2f
                cursorX += gw + gap
            } else {
                cursorX += gw * (1f - overlapRatio)
            }
        }

        // Big luminous circular colon dots overlapping adjacent digit curves (Picture 1)
        val dotRadius = (maxH * 0.132f).coerceAtLeast(6f)
        val dotOffsetY = maxH * 0.228f
        val pulse = if (pulseEnabled) {
            val t = (SystemClock.uptimeMillis() % 2000L) / 2000.0
            (0.78f + 0.22f * (0.5f + 0.5f * sin(t * 2.0 * PI).toFloat()))
        } else {
            1f
        }
        val colonAlpha = (246 * pulse * dimAlpha).toInt().coerceIn(45, 255)
        colonPaint.color = (palette.colonColor and 0x00FFFFFF) or (colonAlpha shl 24)

        canvas.drawCircle(colonCenterX, centerY - dotOffsetY, dotRadius, colonPaint)
        canvas.drawCircle(colonCenterX, centerY + dotOffsetY, dotRadius, colonPaint)

        canvas.restoreToCount(layerId)
    }
}

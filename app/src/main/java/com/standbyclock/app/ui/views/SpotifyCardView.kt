package com.standbyclock.app.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.standbyclock.app.R
import com.standbyclock.app.media.MediaLogic
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.NowPlayingState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Custom fallback artwork view featuring a sleek dark soundwave inspired by the Arctic Monkeys AM
 * aesthetic from the user's reference screenshot when album art is unavailable or in Demo mode.
 */
class WaveformArtView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var accentColor: Int = Color.WHITE
    private var animateWave: Boolean = true
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0A1112.toInt()
        style = Paint.Style.FILL
    }
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val wavePath = Path()
    private val rect = RectF()

    private val ticker = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE && animateWave) {
                invalidate()
                postDelayed(this, 40L)
            }
        }
    }

    fun setAnimated(playing: Boolean, accent: Int? = null) {
        animateWave = playing
        accentColor = accent ?: Color.WHITE
        removeCallbacks(ticker)
        if (playing && isAttachedToWindow) post(ticker)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animateWave) post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        rect.set(0f, 0f, w, h)
        canvas.drawRect(rect, bgPaint)

        wavePaint.strokeWidth = (w * 0.017f).coerceAtLeast(3f)
        wavePaint.color = 0xF0FFFFFF.toInt()
        wavePath.reset()

        val phase = if (animateWave) (SystemClock.uptimeMillis() / 360.0) else 0.0
        val midY = h * 0.5f
        val maxAmp = h * 0.22f
        val steps = 160

        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = t * w
            // Dual-lobe AM-style modulated envelope
            val lobe = abs(sin(t * PI)).toFloat()
            val centerDip = 0.28f + 0.72f * abs(sin((t - 0.5f) * PI * 2.0)).toFloat()
            val envelope = lobe * centerDip
            val carrier = sin(t * 22.0 * PI + phase).toFloat()
            val y = midY + carrier * maxAmp * envelope
            if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
        canvas.drawPath(wavePath, wavePaint)
    }
}

/**
 * Animated 3-bar Spotify green equalizer indicator.
 */
class MiniEqualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var playing: Boolean = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1ED760.toInt()
        style = Paint.Style.FILL
    }
    private val barRect = RectF()
    private val ticker = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE && playing) {
                invalidate()
                postDelayed(this, 60L)
            }
        }
    }

    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        removeCallbacks(ticker)
        if (playing && isAttachedToWindow) post(ticker)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playing) post(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barW = w / 5f
        val gap = barW * 0.75f
        val t = SystemClock.uptimeMillis() / 160.0
        val heights = if (playing) {
            floatArrayOf(
                0.35f + 0.65f * (0.5f + 0.5f * sin(t).toFloat()),
                0.35f + 0.65f * (0.5f + 0.5f * sin(t * 1.45 + 1.4).toFloat()),
                0.35f + 0.65f * (0.5f + 0.5f * sin(t * 1.15 + 2.8).toFloat())
            )
        } else {
            floatArrayOf(0.28f, 0.28f, 0.28f)
        }

        val totalW = barW * 3 + gap * 2
        var x = (w - totalW) / 2f
        for (frac in heights) {
            val bh = h * frac
            barRect.set(x, h - bh, x + barW, h)
            canvas.drawRoundRect(barRect, barW / 2f, barW / 2f, paint)
            x += barW + gap
        }
    }
}

/**
 * Sleek thin live progress bar for the currently playing Spotify track.
 */
class TrackProgressBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var fraction: Float = 0f
    private var fillColor: Int = 0xFF1ED760.toInt()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x33FFFFFF
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    fun setProgress(progress: Float, accent: Int = 0xFF1ED760.toInt()) {
        fraction = progress.coerceIn(0f, 1f)
        fillColor = accent
        fillPaint.color = fillColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        val fillW = (w * fraction).coerceAtLeast(if (fraction > 0f) h else 0f)
        if (fillW > 0f) {
            rect.set(0f, 0f, fillW, h)
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
    }
}

/**
 * Spotify Now Playing card inspired by Spotify's MiniPlayer (Screenshot 2):
 * Rounded square album artwork with dynamic ambient backdrop glow, crisp bold title & artist,
 * live equalizer badge, progress bar, and tactile playback buttons.
 */
class SpotifyCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class StyleMode { SPLIT_PANEL, SPOTIFY_FOCUS }

    private var styleMode: StyleMode = StyleMode.SPLIT_PANEL
    private var currentState: NowPlayingState = NowPlayingState()

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_semibold) }

    private val glowOverlay: View
    private val rootContainer: LinearLayout
    private val artFrame: FrameLayout
    private val artImage: ImageView
    private val waveformFallback: WaveformArtView
    private val infoContainer: LinearLayout
    private val badgeRow: LinearLayout
    private val spotifyIcon: ImageView
    private val equalizerView: MiniEqualizerView
    private val sourceLabel: TextView
    private val titleText: TextView
    private val artistText: TextView
    private val progressBar: TrackProgressBar
    private val timeRow: LinearLayout
    private val elapsedText: TextView
    private val durationText: TextView
    private val controlsRow: LinearLayout
    private val prevButton: ImageButton
    private val playPauseButton: ImageButton
    private val nextButton: ImageButton

    private val progressTicker = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE && currentState.isActive) {
                updateProgressViews()
                postDelayed(this, 250L)
            }
        }
    }

    init {
        background = createCardBackground(0xFF12161E.toInt(), 0x26FFFFFF)
        clipChildren = true
        clipToPadding = true

        glowOverlay = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            alpha = 0.28f
        }
        addView(glowOverlay)

        rootContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(rootContainer)

        // Square rounded album art container
        artFrame = FrameLayout(context).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(18).toFloat())
                }
            }
        }
        waveformFallback = WaveformArtView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        artImage = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = GONE
        }
        artFrame.addView(waveformFallback)
        artFrame.addView(artImage)

        infoContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }

        badgeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        spotifyIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_spotify_badge)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(6)
            }
        }
        sourceLabel = TextView(context).apply {
            text = "SPOTIFY"
            setTextColor(0xFF1ED760.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            letterSpacing = 0.1f
        }
        equalizerView = MiniEqualizerView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(12)).apply {
                marginStart = dp(8)
            }
        }
        badgeRow.addView(spotifyIcon)
        badgeRow.addView(sourceLabel)
        badgeRow.addView(equalizerView)

        titleText = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSingleLine = true
            isSelected = true
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }

        artistText = TextView(context).apply {
            setTextColor(0xFFB3BAC6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }

        progressBar = TrackProgressBar(context).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply {
                topMargin = dp(10)
            }
        }

        timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        }
        elapsedText = TextView(context).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        durationText = TextView(context).apply {
            setTextColor(0x88FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            gravity = Gravity.END
        }
        timeRow.addView(elapsedText)
        timeRow.addView(durationText)

        controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

        prevButton = createControlButton(R.drawable.ic_skip_prev, dp(40), filled = false) {
            MediaRepository.skipPrevious()
        }
        playPauseButton = createControlButton(R.drawable.ic_play, dp(46), filled = true) {
            MediaRepository.togglePlayPause()
        }
        nextButton = createControlButton(R.drawable.ic_skip_next, dp(40), filled = false) {
            MediaRepository.skipNext()
        }

        controlsRow.addView(prevButton)
        controlsRow.addView(
            View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(14), 1) }
        )
        controlsRow.addView(playPauseButton)
        controlsRow.addView(
            View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(14), 1) }
        )
        controlsRow.addView(nextButton)

        infoContainer.addView(badgeRow)
        infoContainer.addView(
            titleText,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )
        infoContainer.addView(
            artistText,
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            }
        )
        infoContainer.addView(progressBar)
        infoContainer.addView(timeRow)
        infoContainer.addView(controlsRow)

        applyStyleMode(StyleMode.SPLIT_PANEL)
    }

    fun applyStyleMode(mode: StyleMode) {
        styleMode = mode
        rootContainer.removeAllViews()
        if (mode == StyleMode.SPOTIFY_FOCUS) {
            rootContainer.orientation = LinearLayout.HORIZONTAL
            rootContainer.gravity = Gravity.CENTER_VERTICAL
            rootContainer.setPadding(dp(26), dp(22), dp(26), dp(22))

            val artParams = LinearLayout.LayoutParams(dp(220), dp(220)).apply {
                marginEnd = dp(28)
            }
            rootContainer.addView(artFrame, artParams)

            val infoParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            rootContainer.addView(infoContainer, infoParams)

            titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            artistText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            controlsRow.gravity = Gravity.START
        } else {
            rootContainer.orientation = LinearLayout.VERTICAL
            rootContainer.gravity = Gravity.CENTER_HORIZONTAL
            rootContainer.setPadding(dp(16), dp(14), dp(16), dp(12))

            val artParams = LinearLayout.LayoutParams(dp(142), dp(142)).apply {
                bottomMargin = dp(10)
            }
            rootContainer.addView(artFrame, artParams)

            val infoParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            rootContainer.addView(infoContainer, infoParams)

            titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            artistText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            controlsRow.gravity = Gravity.CENTER
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Dynamically size square artwork to fit comfortably on any phone height
        if (styleMode == StyleMode.SPOTIFY_FOCUS) {
            val artSide = (h - dp(56)).coerceIn(dp(140), dp(250))
            val lp = artFrame.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && lp.width != artSide) {
                lp.width = artSide
                lp.height = artSide
                artFrame.layoutParams = lp
            }
        } else {
            val artSide = ((h * 0.44f).toInt()).coerceIn(dp(84), dp(170))
            val lp = artFrame.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && lp.width != artSide) {
                lp.width = artSide
                lp.height = artSide
                artFrame.layoutParams = lp
            }
        }
    }

    fun bind(state: NowPlayingState, dimmed: Boolean) {
        currentState = state
        alpha = if (dimmed) 0.55f else 1f

        if (!state.isActive) {
            equalizerView.setPlaying(false)
            waveformFallback.setAnimated(false)
            removeCallbacks(progressTicker)
            return
        }

        titleText.text = state.title.ifBlank { "Now Playing" }
        artistText.text = state.artist.ifBlank { state.album.ifBlank { "Spotify" } }
        sourceLabel.text = when {
            state.isDemo -> "SPOTIFY • PREVIEW"
            state.isSpotify -> "SPOTIFY"
            else -> "NOW PLAYING"
        }
        spotifyIcon.visibility = if (state.isSpotify) VISIBLE else GONE
        equalizerView.setPlaying(state.isPlaying)
        playPauseButton.setImageResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)

        val art: Bitmap? = state.albumArt
        if (art != null && !art.isRecycled) {
            artImage.setImageBitmap(art)
            artImage.visibility = VISIBLE
            waveformFallback.visibility = GONE
            waveformFallback.setAnimated(false)
        } else {
            artImage.visibility = GONE
            waveformFallback.visibility = VISIBLE
            waveformFallback.setAnimated(state.isPlaying, state.accentPrimary)
        }

        val glowColor = state.accentPrimary ?: if (state.isSpotify) 0xFF1ED760.toInt() else 0xFF00D8FF.toInt()
        glowOverlay.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                (glowColor and 0x00FFFFFF) or 0x66000000,
                0x00000000
            )
        ).apply {
            cornerRadius = dp(24).toFloat()
        }

        updateProgressViews()
        removeCallbacks(progressTicker)
        if (isAttachedToWindow) post(progressTicker)
    }

    private fun updateProgressViews() {
        val now = SystemClock.elapsedRealtime()
        val accent = if (currentState.isSpotify) 0xFF1ED760.toInt() else (currentState.accentPrimary ?: 0xFF00D8FF.toInt())
        progressBar.setProgress(currentState.progressFraction(now), accent)
        if (currentState.durationMs > 0L) {
            timeRow.visibility = VISIBLE
            elapsedText.text = MediaLogic.formatDuration(currentState.estimatedPositionMs(now))
            durationText.text = MediaLogic.formatDuration(currentState.durationMs)
        } else {
            timeRow.visibility = GONE
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (currentState.isActive) post(progressTicker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(progressTicker)
        super.onDetachedFromWindow()
    }

    private fun createControlButton(
        iconRes: Int,
        sizePx: Int,
        filled: Boolean,
        onClick: () -> Unit
    ): ImageButton {
        return ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (sizePx * 0.24f).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (filled) 0x2EFFFFFF else 0x14FFFFFF)
                if (filled) setStroke(dp(1), 0x40FFFFFF)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun createCardBackground(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}

/**
 * Compact floating Now Playing pill shown at the bottom in Clock-Only mode when Spotify is playing.
 */
class CompactSpotifyPillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_semibold) }

    private val artThumb: ImageView
    private val fallbackWave: WaveformArtView
    private val titleView: TextView
    private val artistView: TextView
    private val eqView: MiniEqualizerView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(28).toFloat()
            setColor(0xD8121721.toInt())
            setStroke(dp(1), 0x33FFFFFF)
        }

        val thumbFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                }
            }
        }
        fallbackWave = WaveformArtView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        artThumb = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = GONE
        }
        thumbFrame.addView(fallbackWave)
        thumbFrame.addView(artThumb)
        addView(thumbFrame)

        val textCol = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(12)
            }
        }
        titleView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            maxLines = 1
            maxWidth = dp(200)
            ellipsize = TextUtils.TruncateAt.END
        }
        artistView = TextView(context).apply {
            setTextColor(0xFFB3BAC6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            maxLines = 1
            maxWidth = dp(200)
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView)
        textCol.addView(artistView)
        addView(textCol)

        eqView = MiniEqualizerView(context).apply {
            layoutParams = LayoutParams(dp(16), dp(12))
        }
        addView(eqView)
    }

    fun bind(state: NowPlayingState) {
        titleView.text = state.title
        artistView.text = state.artist
        eqView.setPlaying(state.isPlaying)
        val bmp = state.albumArt
        if (bmp != null && !bmp.isRecycled) {
            artThumb.setImageBitmap(bmp)
            artThumb.visibility = VISIBLE
            fallbackWave.visibility = GONE
        } else {
            artThumb.visibility = GONE
            fallbackWave.visibility = VISIBLE
            fallbackWave.setAnimated(state.isPlaying)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}

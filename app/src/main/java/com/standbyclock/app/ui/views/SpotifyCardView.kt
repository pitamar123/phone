package com.standbyclock.app.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.NowPlayingState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Fallback soundwave artwork inspired by the Arctic Monkeys AM cover from the user's screenshot.
 */
class WaveformArtView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var animateWave: Boolean = true
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF070C0D.toInt()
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

    fun setAnimated(playing: Boolean) {
        animateWave = playing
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

        wavePaint.strokeWidth = (w * 0.019f).coerceAtLeast(3f)
        wavePaint.color = 0xF5FFFFFF.toInt()
        wavePath.reset()

        val phase = if (animateWave) (SystemClock.uptimeMillis() / 360.0) else 0.0
        val midY = h * 0.5f
        val maxAmp = h * 0.24f
        val steps = 160

        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = t * w
            val lobe = abs(sin(t * PI)).toFloat()
            val centerDip = 0.24f + 0.76f * abs(sin((t - 0.5f) * PI * 2.0)).toFloat()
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
 * Slim Spotify progress bar tucked at the bottom edge of the MiniPlayer card.
 */
class TrackProgressBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var fraction: Float = 0f
    private var fillColor: Int = 0xFF1ED760.toInt()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x24FFFFFF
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
 * Clean Spotify Web MiniPlayer card matching Screenshot 2 (`open.spotify.com`):
 * - Prominent rounded-square album art on dark `#121212` surface
 * - Bold white song title + soft silver artist + Spotify green checkmark/live badge underneath
 * - Tapping the card reveals sleek auto-hiding playback controls (or opens Spotify Connect if unlinked)
 */
class SpotifyCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    enum class StyleMode { SPLIT_PANEL, SPOTIFY_FOCUS }

    var onConnectSpotifyRequested: (() -> Unit)? = null

    private var styleMode: StyleMode = StyleMode.SPLIT_PANEL
    private var currentState: NowPlayingState = NowPlayingState()
    private var isSpotifyLinked: Boolean = false

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_semibold) }

    private val ambientWash: View
    private val contentLayout: LinearLayout
    private val artWrapper: FrameLayout
    private val artFrame: FrameLayout
    private val artImage: ImageView
    private val waveformFallback: WaveformArtView
    private val controlsOverlay: LinearLayout
    private val prevButton: ImageButton
    private val playPauseButton: ImageButton
    private val nextButton: ImageButton

    private val footerContainer: LinearLayout
    private val footerRow: LinearLayout
    private val statusIconSlot: FrameLayout
    private val checkIcon: ImageView
    private val equalizerView: MiniEqualizerView
    private val textCol: LinearLayout
    private val titleText: TextView
    private val subtitleText: TextView
    private val progressBar: TrackProgressBar

    private val hideControlsRunnable = Runnable {
        controlsOverlay.animate().alpha(0f).setDuration(220L).withEndAction {
            controlsOverlay.visibility = GONE
        }.start()
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (isAttachedToWindow && visibility == VISIBLE && currentState.isActive && currentState.isPlaying) {
                updateProgressView()
                postDelayed(this, 250L)
            }
        }
    }

    init {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(0xFF121212.toInt())
            setStroke(dp(1), 0x1AFFFFFF)
        }
        clipChildren = true
        clipToPadding = true

        ambientWash = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            alpha = 0.20f
        }
        addView(ambientWash)

        contentLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(contentLayout)

        artWrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        artFrame = FrameLayout(context).apply {
            layoutParams = LayoutParams(dp(160), dp(160), Gravity.CENTER)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat())
                }
            }
            setOnClickListener { handleCardTap() }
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

        // Sleek glass controls revealed ONLY on tap (auto-hides so card matches Picture 2 cleanly!)
        controlsOverlay = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = GONE
            alpha = 0f
            setBackgroundColor(0x99000000.toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        prevButton = createControlButton(R.drawable.ic_skip_prev, dp(42), filled = false) {
            MediaRepository.skipPrevious()
            resetControlsHideTimer()
        }
        playPauseButton = createControlButton(R.drawable.ic_play, dp(52), filled = true) {
            MediaRepository.togglePlayPause()
            resetControlsHideTimer()
        }
        nextButton = createControlButton(R.drawable.ic_skip_next, dp(42), filled = false) {
            MediaRepository.skipNext()
            resetControlsHideTimer()
        }
        controlsOverlay.addView(prevButton)
        controlsOverlay.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(12), 1) })
        controlsOverlay.addView(playPauseButton)
        controlsOverlay.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(12), 1) })
        controlsOverlay.addView(nextButton)
        artFrame.addView(controlsOverlay)

        artWrapper.addView(artFrame)

        // Footer matching Screenshot 2: Green Spotify circle icon + Bold song title & soft gray artist
        footerContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
            setOnClickListener { handleCardTap() }
        }

        footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        statusIconSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginEnd = dp(10)
            }
        }
        checkIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_spotify_check)
            layoutParams = LayoutParams(dp(24), dp(24), Gravity.CENTER)
        }
        equalizerView = MiniEqualizerView(context).apply {
            layoutParams = LayoutParams(dp(18), dp(14), Gravity.CENTER)
            visibility = GONE
        }
        statusIconSlot.addView(checkIcon)
        statusIconSlot.addView(equalizerView)

        textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        titleText = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
            isSingleLine = true
            isSelected = true
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }

        subtitleText = TextView(context).apply {
            setTextColor(0xFFA7A7A7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }

        textCol.addView(titleText)
        textCol.addView(subtitleText)

        footerRow.addView(statusIconSlot)
        footerRow.addView(textCol)
        footerContainer.addView(footerRow)

        progressBar = TrackProgressBar(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3)
            ).apply {
                topMargin = dp(8)
            }
            visibility = GONE
        }
        footerContainer.addView(progressBar)

        applyStyleMode(StyleMode.SPLIT_PANEL)
    }

    fun applyStyleMode(mode: StyleMode) {
        styleMode = mode
        contentLayout.removeAllViews()
        if (mode == StyleMode.SPOTIFY_FOCUS) {
            contentLayout.orientation = LinearLayout.HORIZONTAL
            contentLayout.gravity = Gravity.CENTER_VERTICAL
            contentLayout.setPadding(dp(24), dp(20), dp(26), dp(20))

            artWrapper.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(24)
            }
            footerContainer.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f)
            titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            subtitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        } else {
            contentLayout.orientation = LinearLayout.VERTICAL
            contentLayout.gravity = Gravity.CENTER_HORIZONTAL
            contentLayout.setPadding(dp(14), dp(14), dp(14), dp(12))

            artWrapper.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            footerContainer.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(10)
            }
            titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            subtitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        contentLayout.addView(artWrapper)
        contentLayout.addView(footerContainer)
        post { resizeArtSquare() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { resizeArtSquare() }
    }

    private fun resizeArtSquare() {
        val aw = artWrapper.width
        val ah = artWrapper.height
        if (aw <= 0 || ah <= 0) return
        val side = min(aw, ah).coerceAtLeast(dp(72))
        val lp = artFrame.layoutParams as? LayoutParams
        if (lp != null && (lp.width != side || lp.height != side)) {
            lp.width = side
            lp.height = side
            artFrame.layoutParams = lp
        }
    }

    private var hasSyncError: Boolean = false

    fun bind(
        state: NowPlayingState,
        spotifyConnected: Boolean,
        dimmed: Boolean,
        syncMessage: String = "",
        syncError: Boolean = false
    ) {
        currentState = state
        isSpotifyLinked = spotifyConnected
        hasSyncError = syncError
        alpha = if (dimmed) 0.52f else 1f

        if (!state.isActive) {
            artImage.visibility = GONE
            waveformFallback.visibility = VISIBLE
            waveformFallback.setAnimated(false)
            checkIcon.visibility = VISIBLE
            equalizerView.visibility = GONE
            equalizerView.setPlaying(false)
            progressBar.visibility = GONE

            if (spotifyConnected) {
                titleText.text = if (syncError) "Spotify Sync Issue" else "Syncing Spotify…"
                subtitleText.text = syncMessage.ifBlank { "Play any song on Brave or any device" }
                subtitleText.maxLines = 2
            } else {
                titleText.text = "Connect Spotify"
                subtitleText.text = "Tap to sync Brave & all devices"
                subtitleText.maxLines = 1
            }
            removeCallbacks(progressTicker)
            return
        }

        subtitleText.maxLines = 1
        titleText.text = state.title.ifBlank { "Spotify" }

        val artistPart = state.artist.ifBlank { state.album.ifBlank { "Spotify" } }
        val statusSuffix = when {
            state.isDemo -> " • Preview"
            state.isPlaying && state.deviceName.isNotBlank() -> " • ${state.deviceName}"
            state.isLastPlayed -> " • Last played"
            else -> ""
        }
        subtitleText.text = artistPart + statusSuffix

        if (state.isPlaying) {
            checkIcon.visibility = GONE
            equalizerView.visibility = VISIBLE
            equalizerView.setPlaying(true)
        } else {
            equalizerView.setPlaying(false)
            equalizerView.visibility = GONE
            checkIcon.visibility = VISIBLE
        }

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
            waveformFallback.setAnimated(state.isPlaying)
        }

        val glowColor = state.accentPrimary ?: 0xFF1ED760.toInt()
        ambientWash.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                (glowColor and 0x00FFFFFF) or 0x55000000,
                0x00000000
            )
        ).apply {
            cornerRadius = dp(22).toFloat()
        }

        if (state.isPlaying && state.durationMs > 0L) {
            progressBar.visibility = VISIBLE
            updateProgressView()
            removeCallbacks(progressTicker)
            if (isAttachedToWindow) post(progressTicker)
        } else {
            progressBar.visibility = GONE
            removeCallbacks(progressTicker)
        }
    }

    private fun handleCardTap() {
        if (!currentState.isActive) {
            onConnectSpotifyRequested?.invoke()
            return
        }
        if (controlsOverlay.visibility == VISIBLE && controlsOverlay.alpha > 0.5f) {
            removeCallbacks(hideControlsRunnable)
            hideControlsRunnable.run()
        } else {
            controlsOverlay.visibility = VISIBLE
            controlsOverlay.animate().alpha(1f).setDuration(160L).start()
            resetControlsHideTimer()
        }
    }

    private fun resetControlsHideTimer() {
        removeCallbacks(hideControlsRunnable)
        postDelayed(hideControlsRunnable, 3500L)
    }

    private fun updateProgressView() {
        val now = SystemClock.elapsedRealtime()
        progressBar.setProgress(currentState.progressFraction(now), 0xFF1ED760.toInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (currentState.isActive && currentState.isPlaying) post(progressTicker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(progressTicker)
        removeCallbacks(hideControlsRunnable)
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
                setColor(if (filled) 0xFF1ED760.toInt() else 0x33FFFFFF)
            }
            if (filled) setColorFilter(0xFF06130B.toInt())
            setOnClickListener { onClick() }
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
 * Compact floating Now Playing pill shown in Clock-Only mode when Spotify has a track.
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
            setColor(0xE0121212.toInt())
            setStroke(dp(1), 0x26FFFFFF)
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
            maxWidth = dp(210)
            ellipsize = TextUtils.TruncateAt.END
        }
        artistView = TextView(context).apply {
            setTextColor(0xFFA7A7A7.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            maxLines = 1
            maxWidth = dp(210)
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
        artistView.text = if (state.isLastPlayed) "${state.artist} • Last played" else state.artist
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

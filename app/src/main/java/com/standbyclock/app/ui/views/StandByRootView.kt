package com.standbyclock.app.ui.views

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.standbyclock.app.R
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.NowPlayingState
import com.standbyclock.app.model.ClockFontStyle
import com.standbyclock.app.model.ClockFormatter
import com.standbyclock.app.model.ClockTheme
import com.standbyclock.app.model.DisplayLayoutMode
import com.standbyclock.app.model.StandByConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.abs

/**
 * Shared full-screen OLED StandBy display mounted by both StandByActivity and StandByDreamService.
 * Combines the giant overlapping clock (Screenshot 1), adaptive Spotify MiniPlayer (Screenshot 2),
 * next alarm indicator, charging battery badge, OLED burn-in shift, and swipe/tap controls.
 */
class StandByRootView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onDismissRequested: (() -> Unit)? = null

    private var scope: CoroutineScope? = null
    private var currentConfig: StandByConfig = StandByPreferences.config.value
    private var currentMedia: NowPlayingState = MediaRepository.nowPlaying.value
    private var burnInStep = 0

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_semibold) }

    // Main content stage (shifts slightly every minute for OLED burn-in protection)
    private val contentStage: FrameLayout
    private val mainRow: LinearLayout
    private val clockView: OverlapClockView
    private val cornerClockView: OverlapClockView
    private val spotifyCard: SpotifyCardView
    private val compactPill: CompactSpotifyPillView

    // Corner indicators matching Screenshot 1
    private val batteryContainer: LinearLayout
    private val batteryBoltIcon: ImageView
    private val batteryText: TextView

    private val alarmContainer: LinearLayout
    private val alarmIcon: ImageView
    private val alarmText: TextView

    // Transient feedback toast + quick HUD bar shown on tap
    private val feedbackPill: TextView
    private val hudBar: LinearLayout
    private val themeBtn: TextView
    private val fontBtn: TextView
    private val layoutBtn: TextView
    private val dimBtn: TextView
    private val closeBtn: TextView

    private val hideHudRunnable = Runnable {
        hudBar.animate().alpha(0f).setDuration(260L).withEndAction {
            hudBar.visibility = GONE
        }.start()
    }

    private val hideFeedbackRunnable = Runnable {
        feedbackPill.animate().alpha(0f).setDuration(260L).withEndAction {
            feedbackPill.visibility = GONE
        }.start()
    }

    private val burnInRunnable = object : Runnable {
        override fun run() {
            if (isAttachedToWindow) {
                if (currentConfig.burnInProtection) {
                    burnInStep++
                    val (dx, dy) = ClockFormatter.computeBurnInShift(burnInStep, dp(8).toFloat())
                    contentStage.animate().translationX(dx).translationY(dy).setDuration(900L).start()
                } else {
                    contentStage.translationX = 0f
                    contentStage.translationY = 0f
                }
                refreshAlarmIndicator()
                postDelayed(this, 60_000L)
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            updateBatteryFromIntent(intent)
        }
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                toggleHud()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val threshold = dp(48)
                return when {
                    abs(dy) > abs(dx) && abs(dy) > threshold -> {
                        // Swipe up/down cycles color themes
                        cycleTheme()
                        true
                    }
                    abs(dx) > abs(dy) && abs(dx) > threshold -> {
                        // Swipe left/right cycles layout mode
                        cycleLayoutMode()
                        true
                    }
                    else -> false
                }
            }
        }
    )

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true
        isFocusable = true

        contentStage = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(contentStage)

        mainRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(18), dp(22), dp(26))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        contentStage.addView(mainRow)

        clockView = OverlapClockView(context)
        spotifyCard = SpotifyCardView(context)

        mainRow.addView(clockView)
        mainRow.addView(spotifyCard)

        // Compact corner clock used during SPOTIFY_FOCUS mode
        cornerClockView = OverlapClockView(context).apply {
            visibility = GONE
            layoutParams = LayoutParams(dp(128), dp(54), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(14)
                marginStart = dp(20)
            }
        }
        contentStage.addView(cornerClockView)

        // Compact floating pill used during CLOCK_ONLY mode when Spotify is playing
        compactPill = CompactSpotifyPillView(context).apply {
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(14)
            }
            setOnClickListener {
                StandByPreferences.update(context) { it.copy(layoutMode = DisplayLayoutMode.AUTO_SPLIT) }
                showFeedback("Split View")
            }
        }
        contentStage.addView(compactPill)

        // Bottom-left charging battery indicator
        batteryContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply {
                marginStart = dp(24)
                bottomMargin = dp(14)
            }
        }
        batteryBoltIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_bolt)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(4)
            }
        }
        batteryText = TextView(context).apply {
            setTextColor(0xBBFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT_BOLD
        }
        batteryContainer.addView(batteryBoltIcon)
        batteryContainer.addView(batteryText)
        contentStage.addView(batteryContainer)

        // Bottom-right next alarm indicator (matching Screenshot 1: red icon + 8:00 AM!)
        alarmContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                marginEnd = dp(24)
                bottomMargin = dp(14)
            }
        }
        alarmIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_alarm)
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply {
                marginEnd = dp(5)
            }
        }
        alarmText = TextView(context).apply {
            setTextColor(0xE8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
        }
        alarmContainer.addView(alarmIcon)
        alarmContainer.addView(alarmText)
        contentStage.addView(alarmContainer)

        // Transient swipe feedback pill
        feedbackPill = TextView(context).apply {
            visibility = GONE
            alpha = 0f
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(0xCC161C28.toInt())
                setStroke(dp(1), 0x40FFFFFF)
            }
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(18)
            }
        }
        addView(feedbackPill)

        // Auto-fading quick HUD bar shown on single tap
        hudBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = GONE
            alpha = 0f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(0xE6111622.toInt())
                setStroke(dp(1), 0x38FFFFFF)
            }
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(16)
            }
        }

        themeBtn = createHudChip("Theme") { cycleTheme(); resetHudTimer() }
        fontBtn = createHudChip("Font") { cycleFont(); resetHudTimer() }
        layoutBtn = createHudChip("Layout") { cycleLayoutMode(); resetHudTimer() }
        dimBtn = createHudChip("Dim") { toggleNightDim(); resetHudTimer() }
        closeBtn = createHudChip("Exit", accent = true) { onDismissRequested?.invoke() }

        hudBar.addView(themeBtn)
        hudBar.addView(fontBtn)
        hudBar.addView(layoutBtn)
        hudBar.addView(dimBtn)
        hudBar.addView(closeBtn)
        addView(hudBar)

        renderState()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        StandByPreferences.init(context)

        val batteryIntent = context.registerReceiver(
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        updateBatteryFromIntent(batteryIntent)
        refreshAlarmIndicator()

        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                combine(StandByPreferences.config, MediaRepository.nowPlaying) { cfg, media ->
                    cfg to media
                }.collect { (cfg, media) ->
                    currentConfig = cfg
                    currentMedia = media
                    renderState()
                }
            }
        }

        removeCallbacks(burnInRunnable)
        postDelayed(burnInRunnable, 60_000L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(burnInRunnable)
        removeCallbacks(hideHudRunnable)
        removeCallbacks(hideFeedbackRunnable)
        scope?.cancel()
        scope = null
        try {
            context.unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        super.onDetachedFromWindow()
    }

    private fun renderState() {
        val cfg = currentConfig
        val media = currentMedia
        val hasMusic = media.isActive

        clockView.configure(
            theme = cfg.theme,
            fontStyle = cfg.fontStyle,
            use24Hour = cfg.use24Hour,
            compact = hasMusic && cfg.layoutMode == DisplayLayoutMode.AUTO_SPLIT,
            dimmed = cfg.nightDimEnabled,
            albumPrimary = media.accentPrimary,
            albumSecondary = media.accentSecondary
        )

        cornerClockView.configure(
            theme = cfg.theme,
            fontStyle = cfg.fontStyle,
            use24Hour = cfg.use24Hour,
            compact = true,
            dimmed = cfg.nightDimEnabled,
            albumPrimary = media.accentPrimary,
            albumSecondary = media.accentSecondary
        )

        val effectiveMode = when {
            !hasMusic -> DisplayLayoutMode.CLOCK_ONLY
            else -> cfg.layoutMode
        }

        when (effectiveMode) {
            DisplayLayoutMode.CLOCK_ONLY -> {
                mainRow.setPadding(dp(18), dp(14), dp(18), dp(28))
                clockView.visibility = VISIBLE
                clockView.layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT
                )
                spotifyCard.visibility = GONE
                cornerClockView.visibility = GONE

                if (hasMusic) {
                    compactPill.visibility = VISIBLE
                    compactPill.bind(media)
                } else {
                    compactPill.visibility = GONE
                }
            }

            DisplayLayoutMode.AUTO_SPLIT -> {
                mainRow.setPadding(dp(20), dp(16), dp(22), dp(34))
                clockView.visibility = VISIBLE
                clockView.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LayoutParams.MATCH_PARENT,
                    1.28f
                ).apply {
                    marginEnd = dp(16)
                }
                spotifyCard.visibility = VISIBLE
                spotifyCard.applyStyleMode(SpotifyCardView.StyleMode.SPLIT_PANEL)
                spotifyCard.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LayoutParams.MATCH_PARENT,
                    0.92f
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(6)
                }
                spotifyCard.bind(media, cfg.nightDimEnabled)
                cornerClockView.visibility = GONE
                compactPill.visibility = GONE
            }

            DisplayLayoutMode.SPOTIFY_FOCUS -> {
                mainRow.setPadding(dp(24), dp(64), dp(24), dp(38))
                clockView.visibility = GONE
                spotifyCard.visibility = VISIBLE
                spotifyCard.applyStyleMode(SpotifyCardView.StyleMode.SPOTIFY_FOCUS)
                spotifyCard.layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT
                )
                spotifyCard.bind(media, cfg.nightDimEnabled)
                cornerClockView.visibility = VISIBLE
                compactPill.visibility = GONE
            }
        }

        // Update HUD button labels
        themeBtn.text = cfg.theme.label
        fontBtn.text = cfg.fontStyle.label
        layoutBtn.text = cfg.layoutMode.label
        dimBtn.text = if (cfg.nightDimEnabled) "Bright" else "Dim"

        batteryContainer.visibility = if (cfg.showBatteryBadge) VISIBLE else GONE
        batteryContainer.alpha = if (cfg.nightDimEnabled) 0.45f else 0.85f
        alarmContainer.alpha = if (cfg.nightDimEnabled) 0.5f else 0.92f
        refreshAlarmIndicator()
    }

    private fun updateBatteryFromIntent(intent: Intent?) {
        if (intent == null) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        if (level >= 0) {
            val pct = (level * 100) / scale
            batteryText.text = "$pct%"
            batteryBoltIcon.visibility = if (charging) VISIBLE else GONE
        }
    }

    private fun refreshAlarmIndicator() {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val nextAlarm = am?.nextAlarmClock
        if (nextAlarm != null && nextAlarm.triggerTime > 0L) {
            val cal = Calendar.getInstance().apply { timeInMillis = nextAlarm.triggerTime }
            alarmText.text = ClockFormatter.formatAlarmTime(
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                currentConfig.use24Hour
            )
            alarmContainer.visibility = VISIBLE
        } else {
            alarmContainer.visibility = GONE
        }
    }

    private fun toggleHud() {
        if (hudBar.visibility == VISIBLE && hudBar.alpha > 0.5f) {
            removeCallbacks(hideHudRunnable)
            hideHudRunnable.run()
        } else {
            hudBar.visibility = VISIBLE
            hudBar.animate().alpha(1f).setDuration(180L).start()
            resetHudTimer()
        }
    }

    private fun resetHudTimer() {
        removeCallbacks(hideHudRunnable)
        postDelayed(hideHudRunnable, 4200L)
    }

    private fun cycleTheme() {
        val next = ClockTheme.next(currentConfig.theme)
        StandByPreferences.update(context) { it.copy(theme = next) }
        showFeedback("Theme: ${next.label}")
    }

    private fun cycleFont() {
        val next = ClockFontStyle.next(currentConfig.fontStyle)
        StandByPreferences.update(context) { it.copy(fontStyle = next) }
        showFeedback("Style: ${next.label}")
    }

    private fun cycleLayoutMode() {
        val next = DisplayLayoutMode.next(currentConfig.layoutMode)
        StandByPreferences.update(context) { it.copy(layoutMode = next) }
        showFeedback("Layout: ${next.label}")
    }

    private fun toggleNightDim() {
        val next = !currentConfig.nightDimEnabled
        StandByPreferences.update(context) { it.copy(nightDimEnabled = next) }
        showFeedback(if (next) "Night Dim On" else "Full Brightness")
    }

    private fun showFeedback(message: String) {
        feedbackPill.text = message
        feedbackPill.visibility = VISIBLE
        feedbackPill.animate().alpha(1f).setDuration(150L).start()
        removeCallbacks(hideFeedbackRunnable)
        postDelayed(hideFeedbackRunnable, 1600L)
    }

    private fun createHudChip(label: String, accent: Boolean = false, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(if (accent) 0xFFFF6B6B.toInt() else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(if (accent) 0x26FF453A else 0x1AFFFFFF)
            }
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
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

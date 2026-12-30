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
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.standbyclock.app.R
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.ListenBrainzClient
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.NowPlayingState
import com.standbyclock.app.media.SpotifyAuthManager
import com.standbyclock.app.media.SpotifyAuthStatus
import com.standbyclock.app.media.SpotifyWebApiClient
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
 * Container that guarantees its child always lays out in horizontal landscape dimensions.
 * If the host window is portrait (e.g. Android DreamService when Auto-Rotate is off),
 * it swaps width/height and rotates the child 90 degrees cleanly so touch + rendering stay landscape.
 */
class ForcedLandscapeFrame @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    private var rotatingPortrait = false

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        rotatingPortrait = h > w && w > 0 && h > 0

        val childWSpec = if (rotatingPortrait) {
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        } else {
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        }
        val childHSpec = if (rotatingPortrait) {
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
        } else {
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        }

        for (i in 0 until childCount) {
            getChildAt(i).measure(childWSpec, childHSpec)
        }
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (rotatingPortrait) {
                val cw = h
                val ch = w
                val left = (w - cw) / 2
                val top = (h - ch) / 2
                child.layout(left, top, left + cw, top + ch)
                child.pivotX = cw / 2f
                child.pivotY = ch / 2f
                child.rotation = 90f
            } else {
                child.rotation = 0f
                child.layout(0, 0, w, h)
            }
        }
    }
}

/**
 * Shared always-horizontal OLED StandBy display mounted by MainActivity, StandByActivity,
 * and StandByDreamService.
 * Combines the giant overlapping clock (Picture 1) and the always-visible Spotify MiniPlayer
 * (Picture 2) showing either the current song on Brave/any device or the last Spotify song played.
 */
class StandByRootView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onDismissRequested: (() -> Unit)? = null
    var onSettingsRequested: (() -> Unit)? = null
    var showExitButtonInHud: Boolean = false

    private var scope: CoroutineScope? = null
    private var currentConfig: StandByConfig = StandByPreferences.config.value
    private var currentMedia: NowPlayingState = MediaRepository.nowPlaying.value
    private var currentAuth: SpotifyAuthStatus = SpotifyAuthManager.status.value
    private var currentLbConnected: Boolean = false
    private var currentSyncMessage: String = ""
    private var currentSyncError: Boolean = false
    private var burnInStep = 0

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(context, R.font.ui_rubik_semibold) }

    private val landscapeHost: ForcedLandscapeFrame
    private val innerRoot: FrameLayout
    private val contentStage: FrameLayout
    private val mainRow: LinearLayout
    private val clockColumn: FrameLayout
    private val clockView: OverlapClockView
    private val cornerClockView: OverlapClockView
    private val spotifyCard: SpotifyCardView
    private val compactPill: CompactSpotifyPillView

    private val batteryContainer: LinearLayout
    private val batteryBoltIcon: ImageView
    private val batteryText: TextView

    private val alarmContainer: LinearLayout
    private val alarmIcon: ImageView
    private val alarmText: TextView

    private val feedbackPill: TextView
    private val hudBar: LinearLayout
    private val themeBtn: TextView
    private val fontBtn: TextView
    private val layoutBtn: TextView
    private val dimBtn: TextView
    private val settingsBtn: TextView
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
                    val (dx, dy) = ClockFormatter.computeBurnInShift(burnInStep, dp(7).toFloat())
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
                        cycleTheme()
                        true
                    }
                    abs(dx) > abs(dy) && abs(dx) > threshold -> {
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

        landscapeHost = ForcedLandscapeFrame(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(landscapeHost)

        innerRoot = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        landscapeHost.addView(innerRoot)

        contentStage = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        innerRoot.addView(contentStage)

        mainRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(14), dp(20), dp(20))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        contentStage.addView(mainRow)

        clockColumn = FrameLayout(context).apply {
            isClickable = true
            isFocusable = true
            setOnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
                true
            }
        }

        clockView = OverlapClockView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        clockColumn.addView(clockView)

        // Red alarm icon + time tucked in bottom-right of the clock (exact Picture 1 placement!)
        alarmContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                marginEnd = dp(16)
                bottomMargin = dp(6)
            }
        }
        alarmIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_alarm)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(5)
            }
        }
        alarmText = TextView(context).apply {
            setTextColor(0xE8FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
        }
        alarmContainer.addView(alarmIcon)
        alarmContainer.addView(alarmText)
        clockColumn.addView(alarmContainer)

        // Subtle charging % indicator tucked in bottom-left of the clock
        batteryContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            ).apply {
                marginStart = dp(14)
                bottomMargin = dp(6)
            }
        }
        batteryBoltIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_bolt)
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                marginEnd = dp(4)
            }
        }
        batteryText = TextView(context).apply {
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT_BOLD
        }
        batteryContainer.addView(batteryBoltIcon)
        batteryContainer.addView(batteryText)
        clockColumn.addView(batteryContainer)

        spotifyCard = SpotifyCardView(context).apply {
            onConnectSpotifyRequested = { onSettingsRequested?.invoke() }
        }

        mainRow.addView(clockColumn)
        mainRow.addView(spotifyCard)

        // Compact corner clock for SPOTIFY_FOCUS mode
        cornerClockView = OverlapClockView(context).apply {
            visibility = GONE
            layoutParams = LayoutParams(dp(128), dp(52), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(12)
                marginStart = dp(18)
            }
            setOnClickListener { toggleHud() }
        }
        contentStage.addView(cornerClockView)

        // Floating pill for CLOCK_ONLY mode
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
                topMargin = dp(16)
            }
        }
        innerRoot.addView(feedbackPill)

        hudBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = GONE
            alpha = 0f
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(0xEB111622.toInt())
                setStroke(dp(1), 0x38FFFFFF)
            }
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(14)
            }
        }

        themeBtn = createHudChip("Theme") { cycleTheme(); resetHudTimer() }
        fontBtn = createHudChip("Font") { cycleFont(); resetHudTimer() }
        layoutBtn = createHudChip("Layout") { cycleLayoutMode(); resetHudTimer() }
        dimBtn = createHudChip("Dim") { toggleNightDim(); resetHudTimer() }
        settingsBtn = createHudChip("Spotify / Settings", greenAccent = true) {
            removeCallbacks(hideHudRunnable)
            hideHudRunnable.run()
            onSettingsRequested?.invoke()
        }
        closeBtn = createHudChip("Exit", redAccent = true) { onDismissRequested?.invoke() }

        hudBar.addView(themeBtn)
        hudBar.addView(fontBtn)
        hudBar.addView(layoutBtn)
        hudBar.addView(dimBtn)
        hudBar.addView(settingsBtn)
        hudBar.addView(closeBtn)
        innerRoot.addView(hudBar)

        renderState()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        StandByPreferences.init(context)
        ListenBrainzClient.init(context)
        SpotifyAuthManager.init(context)
        ListenBrainzClient.startPolling(context)
        SpotifyWebApiClient.startPolling(context)

        val batteryIntent = context.registerReceiver(
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        updateBatteryFromIntent(batteryIntent)
        refreshAlarmIndicator()

        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { s ->
            s.launch {
                combine(
                    StandByPreferences.config,
                    MediaRepository.nowPlaying,
                    SpotifyAuthManager.status,
                    ListenBrainzClient.username,
                    combine(ListenBrainzClient.syncStatus, SpotifyWebApiClient.syncStatus) { lb, sp -> lb to sp }
                ) { cfg, media, auth, lbUser, (lbSync, spSync) ->
                    currentConfig = cfg
                    currentMedia = media
                    currentAuth = auth
                    currentLbConnected = lbUser.isNotBlank()
                    val activeSync = if (lbUser.isNotBlank()) lbSync else spSync
                    currentSyncMessage = activeSync.message
                    currentSyncError = activeSync.isError
                }.collect {
                    renderState()
                }
            }
        }

        removeCallbacks(burnInRunnable)
        postDelayed(burnInRunnable, 60_000L)
    }

    override fun onDetachedFromWindow() {
        ListenBrainzClient.stopPolling()
        SpotifyWebApiClient.stopPolling()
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
        val linked = currentAuth.isConnected || currentLbConnected

        closeBtn.visibility = if (showExitButtonInHud) VISIBLE else GONE
        settingsBtn.visibility = if (onSettingsRequested != null) VISIBLE else GONE

        clockView.configure(
            theme = cfg.theme,
            fontStyle = cfg.fontStyle,
            use24Hour = cfg.use24Hour,
            compact = cfg.layoutMode == DisplayLayoutMode.AUTO_SPLIT,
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

        when (cfg.layoutMode) {
            DisplayLayoutMode.AUTO_SPLIT -> {
                // ALWAYS show giant overlapping clock (Picture 1) + Spotify MiniPlayer card (Picture 2)!
                mainRow.setPadding(dp(18), dp(14), dp(20), dp(14))
                clockColumn.visibility = VISIBLE
                clockColumn.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LayoutParams.MATCH_PARENT,
                    1.38f
                ).apply {
                    marginEnd = dp(16)
                }
                spotifyCard.visibility = VISIBLE
                spotifyCard.applyStyleMode(SpotifyCardView.StyleMode.SPLIT_PANEL)
                spotifyCard.layoutParams = LinearLayout.LayoutParams(
                    0,
                    LayoutParams.MATCH_PARENT,
                    0.82f
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                }
                spotifyCard.bind(media, linked, cfg.nightDimEnabled, currentSyncMessage, currentSyncError)
                cornerClockView.visibility = GONE
                compactPill.visibility = GONE
            }

            DisplayLayoutMode.SPOTIFY_FOCUS -> {
                mainRow.setPadding(dp(24), dp(62), dp(24), dp(24))
                clockColumn.visibility = GONE
                spotifyCard.visibility = VISIBLE
                spotifyCard.applyStyleMode(SpotifyCardView.StyleMode.SPOTIFY_FOCUS)
                spotifyCard.layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT
                )
                spotifyCard.bind(media, linked, cfg.nightDimEnabled, currentSyncMessage, currentSyncError)
                cornerClockView.visibility = VISIBLE
                compactPill.visibility = GONE
            }

            DisplayLayoutMode.CLOCK_ONLY -> {
                mainRow.setPadding(dp(14), dp(10), dp(14), dp(18))
                clockColumn.visibility = VISIBLE
                clockColumn.layoutParams = LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT
                )
                spotifyCard.visibility = GONE
                cornerClockView.visibility = GONE

                if (media.isActive) {
                    compactPill.visibility = VISIBLE
                    compactPill.bind(media)
                } else {
                    compactPill.visibility = GONE
                }
            }
        }

        themeBtn.text = cfg.theme.label
        fontBtn.text = cfg.fontStyle.label
        layoutBtn.text = when (cfg.layoutMode) {
            DisplayLayoutMode.AUTO_SPLIT -> "Split"
            DisplayLayoutMode.SPOTIFY_FOCUS -> "Spotify"
            DisplayLayoutMode.CLOCK_ONLY -> "Clock"
        }
        dimBtn.text = if (cfg.nightDimEnabled) "Bright" else "Dim"

        batteryContainer.visibility = if (cfg.showBatteryBadge) VISIBLE else GONE
        batteryContainer.alpha = if (cfg.nightDimEnabled) 0.45f else 0.80f
        alarmContainer.alpha = if (cfg.nightDimEnabled) 0.50f else 0.94f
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
        postDelayed(hideHudRunnable, 4500L)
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

    private fun createHudChip(
        label: String,
        greenAccent: Boolean = false,
        redAccent: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(
                when {
                    greenAccent -> 0xFF1ED760.toInt()
                    redAccent -> 0xFFFF6B6B.toInt()
                    else -> Color.WHITE
                }
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(
                    when {
                        greenAccent -> 0x221ED760
                        redAccent -> 0x26FF453A
                        else -> 0x1AFFFFFF
                    }
                )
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

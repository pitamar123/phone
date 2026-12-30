package com.standbyclock.app.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.res.ResourcesCompat
import com.standbyclock.app.R
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.NowPlayingState
import com.standbyclock.app.media.SpotifyBroadcastManager
import com.standbyclock.app.model.ClockFontStyle
import com.standbyclock.app.model.ClockTheme
import com.standbyclock.app.model.DisplayLayoutMode
import com.standbyclock.app.model.StandByConfig
import com.standbyclock.app.ui.views.OverlapClockView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Companion setup & customization screen.
 * Zero sensitive Android permissions: connects to Spotify via Spotify's built-in
 * "Device Broadcast Status" and launches automatically while charging via Android Screen Saver.
 */
class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(this, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(this, R.font.ui_rubik_semibold) }

    private lateinit var previewClock: OverlapClockView
    private lateinit var previewSpotifyBadge: TextView
    private lateinit var spotifyStatusBadge: TextView
    private lateinit var demoSwitch: SwitchCompat
    private lateinit var use24hSwitch: SwitchCompat
    private lateinit var nightDimSwitch: SwitchCompat
    private lateinit var autoCloseSwitch: SwitchCompat
    private lateinit var burnInSwitch: SwitchCompat

    private val themeButtons = mutableMapOf<ClockTheme, TextView>()
    private val fontButtons = mutableMapOf<ClockFontStyle, TextView>()
    private val layoutButtons = mutableMapOf<DisplayLayoutMode, TextView>()

    private var updatingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandByPreferences.init(this)
        SpotifyBroadcastManager.register(this)

        setContentView(buildRootLayout())

        uiScope.launch {
            combine(
                StandByPreferences.config,
                MediaRepository.nowPlaying,
                MediaRepository.demoEnabled
            ) { cfg, media, demo -> Triple(cfg, media, demo) }.collect { (cfg, media, demo) ->
                updatingUi = true
                renderConfig(cfg, media, demo)
                updatingUi = false
            }
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun buildRootLayout(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFF0A0D14.toInt())
            isFillViewport = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(36))
        }
        scroll.addView(container)

        // Header
        container.addView(
            TextView(this).apply {
                text = "StandBy Clock"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        container.addView(
            TextView(this).apply {
                text = "OLED bedside clock + live Spotify display while charging"
                setTextColor(0xFF8F9BB3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(18)
                }
            }
        )

        // Live OLED Phone Preview Card
        val previewCard = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.BLACK)
                setStroke(dp(2), 0xFF232C3D.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(176)
            ).apply {
                bottomMargin = dp(14)
            }
            setOnClickListener { launchStandBy() }
        }

        previewClock = OverlapClockView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(dp(12), dp(12), dp(12), dp(26))
            }
        }
        previewCard.addView(previewClock)

        previewSpotifyBadge = TextView(this).apply {
            text = "Tap to launch landscape fullscreen"
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(10)
            }
        }
        previewCard.addView(previewSpotifyBadge)
        container.addView(previewCard)

        // Launch CTA button
        val launchBtn = TextView(this).apply {
            text = "Launch Bedside Clock Now"
            gravity = Gravity.CENTER
            setTextColor(0xFF041016.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(20), dp(15), dp(20), dp(15))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFF00DCFF.toInt(), 0xFF1ED760.toInt())
            ).apply {
                cornerRadius = dp(18).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(22)
            }
            setOnClickListener { launchStandBy() }
        }
        container.addView(launchBtn)

        // Setup Section
        container.addView(sectionHeader("QUICK 2-STEP SETUP"))

        // 1. Spotify Device Broadcast Status Card
        val (spotifyCard, statusView) = createActionCard(
            title = "1. Turn On Spotify Broadcast",
            subtitle = "In Spotify: Profile → Settings and privacy → Apps and devices (or Playback) → turn ON \"Device Broadcast Status\". Then play a song and it appears automatically!",
            actionLabel = "Open Spotify"
        ) {
            openSpotifyApp()
        }
        spotifyStatusBadge = statusView
        container.addView(spotifyCard)

        // 2. Android Charging Screen Saver Card
        val (dreamCard, dreamBadge) = createActionCard(
            title = "2. Set as Charging Screen Saver",
            subtitle = "Pick \"StandBy Clock\" and choose \"While charging\". On Samsung phones you can also create a Routine (If: Charging → Then: Open StandBy Clock) for instant launch!",
            actionLabel = "Screen Saver Settings"
        ) {
            openDreamSettings()
        }
        dreamBadge.text = "CHARGING MODE"
        dreamBadge.setTextColor(0xFF00DCFF.toInt())
        container.addView(dreamCard)

        // Customization Section
        container.addView(sectionHeader("CLOCK COLOR THEME"))
        val themeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ClockTheme.entries.forEach { theme ->
            val chip = createSelectableChip(theme.label, theme.primaryColor) {
                StandByPreferences.update(this) { it.copy(theme = theme) }
            }
            themeButtons[theme] = chip
            themeRow.addView(chip)
        }
        themeScroll.addView(themeRow)
        container.addView(themeScroll)

        // Clock Style & Layout
        container.addView(sectionHeader("CLOCK FONT & LAYOUT"))
        val styleCard = createCardContainer()
        styleCard.addView(subLabel("Digit Style"))
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(14)
            }
        }
        ClockFontStyle.entries.forEach { style ->
            val chip = createSelectableChip(style.label, 0xFF00DCFF.toInt()) {
                StandByPreferences.update(this) { it.copy(fontStyle = style) }
            }
            fontButtons[style] = chip
            fontRow.addView(chip)
        }
        styleCard.addView(fontRow)

        styleCard.addView(subLabel("Spotify Layout Mode"))
        val layoutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        DisplayLayoutMode.entries.forEach { mode ->
            val chip = createSelectableChip(mode.label, 0xFF1ED760.toInt()) {
                StandByPreferences.update(this) { it.copy(layoutMode = mode) }
            }
            layoutButtons[mode] = chip
            layoutRow.addView(chip)
        }
        styleCard.addView(layoutRow)
        container.addView(styleCard)

        // Options Toggles
        container.addView(sectionHeader("PREFERENCES"))
        val optionsCard = createCardContainer()

        demoSwitch = addToggleRow(
            optionsCard,
            "Demo Spotify Track",
            "Preview the Spotify MiniPlayer (\"R U Mine?\") even when nothing is playing"
        ) { checked ->
            MediaRepository.setDemoEnabled(checked)
        }
        use24hSwitch = addToggleRow(
            optionsCard,
            "24-Hour Clock",
            "Show 15:25 instead of 3:25"
        ) { checked ->
            StandByPreferences.update(this) { it.copy(use24Hour = checked) }
        }
        nightDimSwitch = addToggleRow(
            optionsCard,
            "Night Mode Dimming",
            "Soften brightness for pitch-dark bedrooms"
        ) { checked ->
            StandByPreferences.update(this) { it.copy(nightDimEnabled = checked) }
        }
        autoCloseSwitch = addToggleRow(
            optionsCard,
            "Auto-Close When Unplugged",
            "Dismiss the clock automatically when you unplug your phone"
        ) { checked ->
            StandByPreferences.update(this) { it.copy(autoCloseOnUnplug = checked) }
        }
        burnInSwitch = addToggleRow(
            optionsCard,
            "OLED Burn-In Protection",
            "Gently shifts pixels every minute while charging overnight"
        ) { checked ->
            StandByPreferences.update(this) { it.copy(burnInProtection = checked) }
        }
        container.addView(optionsCard)

        // Gesture Tips footer
        container.addView(
            TextView(this).apply {
                text = "Bedside Tips: Swipe up/down to switch clock colors • Swipe left/right to switch Clock / Split / Spotify Focus • Tap once for quick controls"
                setTextColor(0xFF6B778F.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
        )

        return scroll
    }

    private fun renderConfig(
        cfg: StandByConfig,
        media: NowPlayingState,
        demoOn: Boolean
    ) {
        previewClock.configure(
            theme = cfg.theme,
            fontStyle = cfg.fontStyle,
            use24Hour = cfg.use24Hour,
            compact = false,
            dimmed = cfg.nightDimEnabled,
            albumPrimary = media.accentPrimary,
            albumSecondary = media.accentSecondary
        )
        previewSpotifyBadge.text = if (media.isActive && media.title.isNotBlank()) {
            "♫ Playing: ${media.title} • Tap preview to launch"
        } else {
            "Tap preview to launch fullscreen bedside clock"
        }

        if (media.isActive && !media.isDemo) {
            spotifyStatusBadge.text = "✓ RECEIVING SPOTIFY"
            spotifyStatusBadge.setTextColor(0xFF1ED760.toInt())
        } else {
            spotifyStatusBadge.text = "1 TOGGLE IN SPOTIFY"
            spotifyStatusBadge.setTextColor(0xFF1ED760.toInt())
        }

        demoSwitch.isChecked = demoOn
        use24hSwitch.isChecked = cfg.use24Hour
        nightDimSwitch.isChecked = cfg.nightDimEnabled
        autoCloseSwitch.isChecked = cfg.autoCloseOnUnplug
        burnInSwitch.isChecked = cfg.burnInProtection

        themeButtons.forEach { (theme, view) ->
            styleChip(view, selected = theme == cfg.theme, accent = theme.primaryColor)
        }
        fontButtons.forEach { (style, view) ->
            styleChip(view, selected = style == cfg.fontStyle, accent = 0xFF00DCFF.toInt())
        }
        layoutButtons.forEach { (mode, view) ->
            styleChip(view, selected = mode == cfg.layoutMode, accent = 0xFF1ED760.toInt())
        }
    }

    private fun launchStandBy() {
        startActivity(StandByActivity.createLaunchIntent(this, byCharger = false))
    }

    private fun openSpotifyApp() {
        val launchIntent = packageManager.getLaunchIntentForPackage("com.spotify.music")
            ?: packageManager.getLaunchIntentForPackage("com.spotify.lite")
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun openDreamSettings() {
        try {
            startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }
    }

    private fun sectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextColor(0xFF6F7E9B.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        }
    }

    private fun subLabel(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextColor(0xFFB3BED4.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
        }
    }

    private fun createCardContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(0xFF141923.toInt())
                setStroke(dp(1), 0xFF232C3D.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
    }

    private fun createActionCard(
        title: String,
        subtitle: String,
        actionLabel: String,
        onAction: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val card = createCardContainer()
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
        }
        topRow.addView(titleView)
        topRow.addView(statusBadge)
        card.addView(topRow)

        card.addView(
            TextView(this).apply {
                text = subtitle
                setTextColor(0xFF96A2B8.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(10)
                }
            }
        )

        val btn = createPillButton(actionLabel, onAction)
        card.addView(btn)
        return card to statusBadge
    }

    private fun createPillButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0xFF222B3B.toInt())
                setStroke(dp(1), 0xFF33415C.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun createSelectableChip(label: String, accentColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(9), dp(14), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            styleChip(this, selected = false, accent = accentColor)
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(view: TextView, selected: Boolean, accent: Int) {
        view.setTextColor(if (selected) 0xFF061017.toInt() else 0xFFD0D9E8.toInt())
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            if (selected) {
                setColor(accent)
            } else {
                setColor(0xFF1D2433.toInt())
                setStroke(dp(1), 0xFF2D374D.toInt())
            }
        }
    }

    private fun addToggleRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        onToggle: (Boolean) -> Unit
    ): SwitchCompat {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }
        textCol.addView(
            TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        textCol.addView(
            TextView(this).apply {
                text = subtitle
                setTextColor(0xFF8B97AD.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
            }
        )
        val sw = SwitchCompat(this).apply {
            setOnCheckedChangeListener { _, isChecked ->
                if (!updatingUi) onToggle(isChecked)
            }
        }
        row.addView(textCol)
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}

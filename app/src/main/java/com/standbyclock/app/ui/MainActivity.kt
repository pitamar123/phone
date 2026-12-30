package com.standbyclock.app.ui

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.standbyclock.app.R
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.ListenBrainzClient
import com.standbyclock.app.media.MediaRepository
import com.standbyclock.app.media.SpotifyAuthManager
import com.standbyclock.app.media.SpotifyPkce
import com.standbyclock.app.media.SpotifyWebApiClient
import com.standbyclock.app.model.ClockFontStyle
import com.standbyclock.app.model.ClockTheme
import com.standbyclock.app.model.DisplayLayoutMode
import com.standbyclock.app.model.StandByConfig
import com.standbyclock.app.ui.views.StandByRootView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Always-horizontal fullscreen StandBy Clock experience.
 * Supports:
 * - Free Spotify Sync via ListenBrainz (no Spotify Premium, no API key, works with Brave & all devices!)
 * - Optional Spotify Premium Direct Web API PKCE (with cross-device playback controls)
 */
class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val rubikBold: Typeface? by lazy { ResourcesCompat.getFont(this, R.font.ui_rubik_bold) }
    private val rubikSemiBold: Typeface? by lazy { ResourcesCompat.getFont(this, R.font.ui_rubik_semibold) }

    private var wasChargingOnStart: Boolean = false
    private lateinit var standByView: StandByRootView
    private lateinit var settingsOverlay: FrameLayout

    // Free ListenBrainz Spotify Sync controls
    private lateinit var lbUsernameInput: EditText
    private lateinit var lbStatusText: TextView
    private lateinit var lbClearBtn: TextView

    // Optional Spotify Premium Web API controls
    private lateinit var clientIdInput: EditText
    private lateinit var spotifyAuthStatusText: TextView
    private lateinit var connectBtn: TextView
    private lateinit var disconnectBtn: TextView
    private lateinit var refreshBtn: TextView

    private lateinit var demoSwitch: SwitchCompat
    private lateinit var use24hSwitch: SwitchCompat
    private lateinit var nightDimSwitch: SwitchCompat
    private lateinit var autoCloseSwitch: SwitchCompat
    private lateinit var burnInSwitch: SwitchCompat

    private val themeButtons = mutableMapOf<ClockTheme, TextView>()
    private val fontButtons = mutableMapOf<ClockFontStyle, TextView>()
    private val layoutButtons = mutableMapOf<DisplayLayoutMode, TextView>()
    private var updatingUi = false

    private val powerDisconnectedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_POWER_DISCONNECTED &&
                wasChargingOnStart &&
                StandByPreferences.config.value.autoCloseOnUnplug &&
                settingsOverlay.visibility != View.VISIBLE
            ) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandByPreferences.init(this)
        ListenBrainzClient.init(this)
        SpotifyAuthManager.init(this)

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        configureWindowForBedside()
        wasChargingOnStart = isCurrentlyCharging()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        standByView = StandByRootView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            showExitButtonInHud = false
            onSettingsRequested = { openSettingsOverlay() }
            onDismissRequested = { finish() }
        }
        root.addView(standByView)

        settingsOverlay = buildSettingsOverlay()
        root.addView(settingsOverlay)

        setContentView(root)
        enterImmersiveMode()

        uiScope.launch {
            combine(
                StandByPreferences.config,
                SpotifyAuthManager.status,
                MediaRepository.demoEnabled,
                combine(ListenBrainzClient.username, ListenBrainzClient.syncStatus) { u, s -> u to s },
                SpotifyWebApiClient.syncStatus
            ) { cfg, auth, demo, (lbUser, lbSync), spSync ->
                updatingUi = true
                renderSettingsOverlay(
                    cfg = cfg,
                    lbUser = lbUser,
                    lbSyncMsg = lbSync.message,
                    lbSyncErr = lbSync.isError,
                    spotifyConnected = auth.isConnected,
                    authError = auth.lastError,
                    spSyncMsg = spSync.message,
                    spSyncErr = spSync.isError,
                    demoOn = demo
                )
                updatingUi = false
            }.collect { }
        }

        handlePossibleOAuthIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePossibleOAuthIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (isCurrentlyCharging()) wasChargingOnStart = true
        val filter = IntentFilter(Intent.ACTION_POWER_DISCONNECTED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerDisconnectedReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(powerDisconnectedReceiver, filter)
        }
    }

    override fun onStop() {
        try {
            unregisterReceiver(powerDisconnectedReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && settingsOverlay.visibility != View.VISIBLE) {
            enterImmersiveMode()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (settingsOverlay.visibility == View.VISIBLE) {
            closeSettingsOverlay()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    private fun handlePossibleOAuthIntent(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme == "standbyclock" && data.host == "callback") {
            SpotifyAuthManager.handleRedirectUri(this, data) { success, message ->
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                if (success) {
                    MediaRepository.setDemoEnabled(false)
                    SpotifyWebApiClient.triggerImmediateRefresh()
                    closeSettingsOverlay()
                } else {
                    openSettingsOverlay()
                }
            }
        }
    }

    private fun buildSettingsOverlay(): FrameLayout {
        val backdrop = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(0xD9000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(24), dp(14), dp(24), dp(14))
            isClickable = true
            setOnClickListener { closeSettingsOverlay() }
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(0xFF10141D.toInt())
                setStroke(dp(1), 0xFF263044.toInt())
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(20), dp(14), dp(20), dp(14))
            isClickable = true
        }
        backdrop.addView(panel)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        header.addView(
            TextView(this).apply {
                text = "StandBy Clock Settings"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        header.addView(
            createButton("Done", filledColor = 0xFF00DCFF.toInt(), textColor = 0xFF051218.toInt()) {
                closeSettingsOverlay()
            }
        )
        panel.addView(header)

        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        panel.addView(columns)

        val leftScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.08f).apply {
                marginEnd = dp(14)
            }
        }
        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        leftScroll.addView(leftCol)
        columns.addView(leftScroll)

        val rightScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rightScroll.addView(rightCol)
        columns.addView(rightScroll)

        // === PRIMARY CARD: FREE SPOTIFY SYNC (NO PREMIUM NEEDED!) ===
        val lbCard = createSectionCard(highlightGreen = true)
        lbCard.addView(
            TextView(this).apply {
                text = "Free Spotify Sync (Brave & All Devices)"
                setTextColor(0xFF1ED760.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        lbStatusText = TextView(this).apply {
            setTextColor(0xFFB5C0D4.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        }
        lbCard.addView(lbStatusText)

        lbCard.addView(
            TextView(this).apply {
                text = "Works on Spotify Free (no Premium or API key needed):\n1. Tap button below → create free ListenBrainz account → click Connect Spotify.\n2. Type your ListenBrainz username below & tap Save."
                setTextColor(0xFF8F9BB3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
        )

        lbCard.addView(
            createButton("Open ListenBrainz → Connect Spotify", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
                openUrlInBrowser("https://listenbrainz.org/settings/music-services/details/")
            }.apply {
                (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(8)
            }
        )

        lbUsernameInput = EditText(this).apply {
            hint = "Enter ListenBrainz username"
            setHintTextColor(0xFF64708A.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setText(ListenBrainzClient.username.value)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0xFF0A0D14.toInt())
                setStroke(dp(1), 0xFF2D384F.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        lbCard.addView(lbUsernameInput)

        val lbBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lbBtnRow.addView(
            createButton("Save & Sync", filledColor = 0xFF1ED760.toInt(), textColor = 0xFF06140B.toInt()) {
                val u = lbUsernameInput.text.toString().trim()
                if (u.isBlank()) {
                    Toast.makeText(this, "Enter your ListenBrainz username first", Toast.LENGTH_SHORT).show()
                    return@createButton
                }
                SpotifyAuthManager.disconnect(this)
                MediaRepository.setDemoEnabled(false)
                ListenBrainzClient.setUsername(this, u)
                Toast.makeText(this, "Syncing Spotify via ListenBrainz ($u)…", Toast.LENGTH_SHORT).show()
                closeSettingsOverlay()
            }
        )
        lbBtnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        lbBtnRow.addView(
            createButton("Refresh", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
                ListenBrainzClient.triggerImmediateRefresh()
                Toast.makeText(this, "Refreshing…", Toast.LENGTH_SHORT).show()
            }
        )
        lbBtnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        lbClearBtn = createButton("Clear", filledColor = 0x33FF453A, textColor = 0xFFFF7A70.toInt()) {
            lbUsernameInput.setText("")
            ListenBrainzClient.setUsername(this, "")
        }
        lbBtnRow.addView(lbClearBtn)
        lbCard.addView(lbBtnRow)
        leftCol.addView(lbCard)

        // Charging Screen Saver shortcut card
        val chargeCard = createSectionCard()
        chargeCard.addView(
            TextView(this).apply {
                text = "Auto-Open While Charging"
                setTextColor(0xFF00DCFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        chargeCard.addView(
            TextView(this).apply {
                text = "Pick \"StandBy Clock\" → \"While charging\" in Android Screen Saver (or Samsung Routine: If Charging → Open StandBy Clock)."
                setTextColor(0xFF8F9BB3.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = rubikSemiBold ?: Typeface.DEFAULT
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(8)
                }
            }
        )
        chargeCard.addView(
            createButton("Open Screen Saver Settings", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
                try {
                    startActivity(Intent(Settings.ACTION_DREAM_SETTINGS))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                }
            }
        )
        leftCol.addView(chargeCard)

        // === OPTIONAL SECONDARY CARD: SPOTIFY PREMIUM DIRECT API ===
        val spotifyCard = createSectionCard()
        spotifyCard.addView(
            TextView(this).apply {
                text = "Spotify Premium Direct API (Optional)"
                setTextColor(0xFF9BA8C0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        spotifyAuthStatusText = TextView(this).apply {
            setTextColor(0xFF8F9BB3.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
                bottomMargin = dp(6)
            }
        }
        spotifyCard.addView(spotifyAuthStatusText)

        val helperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        helperRow.addView(
            createButton("Dashboard", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
                openUrlInBrowser("https://developer.spotify.com/dashboard")
            }
        )
        helperRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        helperRow.addView(
            createButton("Copy URI", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Spotify Redirect URI", SpotifyPkce.REDIRECT_URI))
                Toast.makeText(this, "Copied: ${SpotifyPkce.REDIRECT_URI}", Toast.LENGTH_SHORT).show()
            }
        )
        spotifyCard.addView(helperRow)

        clientIdInput = EditText(this).apply {
            hint = "Spotify Client ID (Premium required)"
            setHintTextColor(0xFF64708A.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = rubikSemiBold ?: Typeface.DEFAULT
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            setText(SpotifyAuthManager.getClientId(this@MainActivity))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(0xFF0A0D14.toInt())
                setStroke(dp(1), 0xFF2D384F.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        spotifyCard.addView(clientIdInput)

        val authActionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        connectBtn = createButton("Connect", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
            val cid = clientIdInput.text.toString().trim()
            if (cid.length < 16) {
                Toast.makeText(this, "Paste your Spotify Client ID first", Toast.LENGTH_SHORT).show()
                return@createButton
            }
            val url = SpotifyAuthManager.startAuthorizationUrl(this, cid)
            openUrlInBrowser(url)
        }
        refreshBtn = createButton("Refresh", filledColor = 0xFF212B3D.toInt(), textColor = Color.WHITE) {
            SpotifyWebApiClient.triggerImmediateRefresh()
        }
        disconnectBtn = createButton("Disconnect", filledColor = 0x33FF453A, textColor = 0xFFFF7A70.toInt()) {
            SpotifyAuthManager.disconnect(this)
            Toast.makeText(this, "Disconnected Spotify API", Toast.LENGTH_SHORT).show()
        }
        authActionRow.addView(connectBtn)
        authActionRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        authActionRow.addView(refreshBtn)
        authActionRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        authActionRow.addView(disconnectBtn)
        spotifyCard.addView(authActionRow)
        leftCol.addView(spotifyCard)

        // === RIGHT COLUMN: Clock Theme, Style, Layout, Toggles ===
        val lookCard = createSectionCard()
        lookCard.addView(subTitle("Clock Color Theme"))
        val themeScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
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
        lookCard.addView(themeScroll)

        lookCard.addView(subTitle("Digit Style"))
        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(10)
            }
        }
        ClockFontStyle.entries.forEach { style ->
            val chip = createSelectableChip(style.label, 0xFF00DCFF.toInt()) {
                StandByPreferences.update(this) { it.copy(fontStyle = style) }
            }
            fontButtons[style] = chip
            fontRow.addView(chip)
        }
        lookCard.addView(fontRow)

        lookCard.addView(subTitle("Layout Mode"))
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
        lookCard.addView(layoutRow)
        rightCol.addView(lookCard)

        val prefCard = createSectionCard()
        demoSwitch = addToggleRow(prefCard, "Demo Track Preview", "Show \"R U Mine?\" while testing") {
            MediaRepository.setDemoEnabled(it)
        }
        use24hSwitch = addToggleRow(prefCard, "24-Hour Clock", "Show 15:25 instead of 3:25") { checked ->
            StandByPreferences.update(this) { it.copy(use24Hour = checked) }
        }
        nightDimSwitch = addToggleRow(prefCard, "Night Mode Dim", "Lower brightness for dark rooms") { checked ->
            StandByPreferences.update(this) { it.copy(nightDimEnabled = checked) }
        }
        autoCloseSwitch = addToggleRow(prefCard, "Auto-Close on Unplug", "Close when charger disconnects") { checked ->
            StandByPreferences.update(this) { it.copy(autoCloseOnUnplug = checked) }
        }
        burnInSwitch = addToggleRow(prefCard, "OLED Burn-In Shift", "Subtle pixel shift every minute") { checked ->
            StandByPreferences.update(this) { it.copy(burnInProtection = checked) }
        }
        rightCol.addView(prefCard)

        return backdrop
    }

    private fun renderSettingsOverlay(
        cfg: StandByConfig,
        lbUser: String,
        lbSyncMsg: String,
        lbSyncErr: Boolean,
        spotifyConnected: Boolean,
        authError: String?,
        spSyncMsg: String,
        spSyncErr: Boolean,
        demoOn: Boolean
    ) {
        lbStatusText.text = when {
            lbUser.isNotBlank() && lbSyncErr && lbSyncMsg.isNotBlank() -> lbSyncMsg
            lbUser.isNotBlank() && lbSyncMsg.isNotBlank() -> "✓ $lbSyncMsg"
            lbUser.isNotBlank() -> "✓ Connected as $lbUser — syncing Spotify live & last played…"
            else -> "Recommended for Spotify Free — shows current & last played song from Brave or any device."
        }
        lbStatusText.setTextColor(
            when {
                lbUser.isNotBlank() && lbSyncErr -> 0xFFFF6B6B.toInt()
                lbUser.isNotBlank() -> 0xFF1ED760.toInt()
                else -> 0xFFB5C0D4.toInt()
            }
        )
        lbClearBtn.visibility = if (lbUser.isNotBlank()) View.VISIBLE else View.GONE

        spotifyAuthStatusText.text = when {
            !authError.isNullOrBlank() -> "Error: $authError"
            spotifyConnected && spSyncErr && spSyncMsg.isNotBlank() -> spSyncMsg
            spotifyConnected && spSyncMsg.isNotBlank() -> "✓ $spSyncMsg"
            spotifyConnected -> "✓ Connected (requires Spotify Premium)"
            else -> "Requires Spotify Premium (Spotify blocks Web API on Free accounts)."
        }
        spotifyAuthStatusText.setTextColor(
            when {
                !authError.isNullOrBlank() || (spotifyConnected && spSyncErr) -> 0xFFFF6B6B.toInt()
                spotifyConnected -> 0xFF1ED760.toInt()
                else -> 0xFF8F9BB3.toInt()
            }
        )
        refreshBtn.visibility = if (spotifyConnected) View.VISIBLE else View.GONE
        disconnectBtn.visibility = if (spotifyConnected) View.VISIBLE else View.GONE
        connectBtn.text = if (spotifyConnected) "Reconnect" else "Connect"

        demoSwitch.isChecked = demoOn
        use24hSwitch.isChecked = cfg.use24Hour
        nightDimSwitch.isChecked = cfg.nightDimEnabled
        autoCloseSwitch.isChecked = cfg.autoCloseOnUnplug
        burnInSwitch.isChecked = cfg.burnInProtection

        themeButtons.forEach { (t, v) -> styleChip(v, t == cfg.theme, t.primaryColor) }
        fontButtons.forEach { (f, v) -> styleChip(v, f == cfg.fontStyle, 0xFF00DCFF.toInt()) }
        layoutButtons.forEach { (m, v) -> styleChip(v, m == cfg.layoutMode, 0xFF1ED760.toInt()) }
    }

    private fun openSettingsOverlay() {
        val savedLb = ListenBrainzClient.username.value
        if (lbUsernameInput.text.isNullOrBlank() && savedLb.isNotBlank()) {
            lbUsernameInput.setText(savedLb)
        }
        val savedCid = SpotifyAuthManager.getClientId(this)
        if (clientIdInput.text.isNullOrBlank() && savedCid.isNotBlank()) {
            clientIdInput.setText(savedCid)
        }
        settingsOverlay.visibility = View.VISIBLE
        settingsOverlay.alpha = 0f
        settingsOverlay.animate().alpha(1f).setDuration(180L).start()
    }

    private fun closeSettingsOverlay() {
        settingsOverlay.animate().alpha(0f).setDuration(160L).withEndAction {
            settingsOverlay.visibility = View.GONE
            enterImmersiveMode()
        }.start()
    }

    private fun openUrlInBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open browser", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isCurrentlyCharging(): Boolean {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun configureWindowForBedside() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun createSectionCard(highlightGreen: Boolean = false): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(0xFF171D29.toInt())
                setStroke(dp(1), if (highlightGreen) 0xFF1ED760.toInt() else 0xFF263044.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
    }

    private fun subTitle(label: String): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(0xFFB5C0D4.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
        }
    }

    private fun createButton(label: String, filledColor: Int, textColor: Int, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(filledColor)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            styleChip(this, false, accentColor)
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(view: TextView, selected: Boolean, accent: Int) {
        view.setTextColor(if (selected) 0xFF061017.toInt() else 0xFFD0D9E8.toInt())
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            if (selected) {
                setColor(accent)
            } else {
                setColor(0xFF1F2736.toInt())
                setStroke(dp(1), 0xFF303B52.toInt())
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
            setPadding(0, dp(5), 0, dp(5))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        textCol.addView(
            TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = rubikBold ?: Typeface.DEFAULT_BOLD
            }
        )
        textCol.addView(
            TextView(this).apply {
                text = subtitle
                setTextColor(0xFF8B97AD.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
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

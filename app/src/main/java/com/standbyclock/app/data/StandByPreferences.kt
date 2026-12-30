package com.standbyclock.app.data

import android.content.Context
import android.content.SharedPreferences
import com.standbyclock.app.model.ClockFontStyle
import com.standbyclock.app.model.ClockTheme
import com.standbyclock.app.model.DisplayLayoutMode
import com.standbyclock.app.model.StandByConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object StandByPreferences {
    private const val PREFS_NAME = "standby_clock_prefs"
    private const val KEY_THEME = "theme"
    private const val KEY_FONT = "font"
    private const val KEY_LAYOUT = "layout"
    private const val KEY_24H = "use_24h"
    private const val KEY_NIGHT_DIM = "night_dim"
    private const val KEY_AUTO_LAUNCH = "auto_launch_on_charge"
    private const val KEY_AUTO_CLOSE = "auto_close_on_unplug"
    private const val KEY_SPOTIFY_ONLY = "spotify_only"
    private const val KEY_BURN_IN = "burn_in_protection"
    private const val KEY_SHOW_BATTERY = "show_battery"

    private var prefs: SharedPreferences? = null
    private val _config = MutableStateFlow(StandByConfig())
    val config: StateFlow<StandByConfig> = _config.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _config.value = readFromPrefs()
        }
    }

    private fun ensurePrefs(context: Context): SharedPreferences {
        init(context)
        return prefs!!
    }

    private fun readFromPrefs(): StandByConfig {
        val p = prefs ?: return StandByConfig()
        return StandByConfig(
            theme = ClockTheme.fromId(p.getString(KEY_THEME, ClockTheme.OCEAN.id)),
            fontStyle = ClockFontStyle.fromId(p.getString(KEY_FONT, ClockFontStyle.BUBBLE.id)),
            layoutMode = DisplayLayoutMode.fromId(p.getString(KEY_LAYOUT, DisplayLayoutMode.AUTO_SPLIT.id)),
            use24Hour = p.getBoolean(KEY_24H, false),
            nightDimEnabled = p.getBoolean(KEY_NIGHT_DIM, false),
            autoLaunchOnCharge = p.getBoolean(KEY_AUTO_LAUNCH, false),
            autoCloseOnUnplug = p.getBoolean(KEY_AUTO_CLOSE, true),
            spotifyOnly = p.getBoolean(KEY_SPOTIFY_ONLY, false),
            burnInProtection = p.getBoolean(KEY_BURN_IN, true),
            showBatteryBadge = p.getBoolean(KEY_SHOW_BATTERY, true)
        )
    }

    fun update(context: Context, transform: (StandByConfig) -> StandByConfig) {
        val p = ensurePrefs(context)
        val updated = transform(_config.value)
        _config.value = updated
        p.edit()
            .putString(KEY_THEME, updated.theme.id)
            .putString(KEY_FONT, updated.fontStyle.id)
            .putString(KEY_LAYOUT, updated.layoutMode.id)
            .putBoolean(KEY_24H, updated.use24Hour)
            .putBoolean(KEY_NIGHT_DIM, updated.nightDimEnabled)
            .putBoolean(KEY_AUTO_LAUNCH, updated.autoLaunchOnCharge)
            .putBoolean(KEY_AUTO_CLOSE, updated.autoCloseOnUnplug)
            .putBoolean(KEY_SPOTIFY_ONLY, updated.spotifyOnly)
            .putBoolean(KEY_BURN_IN, updated.burnInProtection)
            .putBoolean(KEY_SHOW_BATTERY, updated.showBatteryBadge)
            .apply()
    }
}

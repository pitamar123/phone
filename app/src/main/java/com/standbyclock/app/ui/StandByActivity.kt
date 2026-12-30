package com.standbyclock.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.ui.views.StandByRootView

/**
 * Full-screen landscape OLED StandBy bedside clock activity.
 * Displays over the lock screen, keeps screen awake while charging, and closes cleanly on unplug.
 */
class StandByActivity : AppCompatActivity() {

    private var launchedByCharger: Boolean = false

    private val powerDisconnectedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_POWER_DISCONNECTED &&
                launchedByCharger &&
                StandByPreferences.config.value.autoCloseOnUnplug
            ) {
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandByPreferences.init(this)
        launchedByCharger = intent?.getBooleanExtra(EXTRA_LAUNCHED_BY_CHARGER, false) == true

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        configureWindowForBedside()

        val rootView = StandByRootView(this).apply {
            onDismissRequested = { finish() }
        }
        setContentView(rootView)
        enterImmersiveMode()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_LAUNCHED_BY_CHARGER, false)) {
            launchedByCharger = true
        }
    }

    override fun onStart() {
        super.onStart()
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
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

    companion object {
        const val EXTRA_LAUNCHED_BY_CHARGER = "extra_launched_by_charger"

        fun createLaunchIntent(context: Context, byCharger: Boolean): Intent {
            return Intent(context, StandByActivity::class.java).apply {
                putExtra(EXTRA_LAUNCHED_BY_CHARGER, byCharger)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
        }
    }
}

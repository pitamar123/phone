package com.standbyclock.app.dream

import android.service.dreams.DreamService
import android.view.View
import android.view.WindowManager
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.SpotifyBroadcastManager
import com.standbyclock.app.ui.views.StandByRootView

/**
 * Native Android Screen Saver (DreamService).
 * When selected in Settings -> Display -> Screen Saver -> "While charging",
 * Android launches this automatically whenever the phone charges, with zero special permissions.
 */
class StandByDreamService : DreamService() {

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        StandByPreferences.init(this)
        SpotifyBroadcastManager.register(this)

        isInteractive = true
        isFullscreen = true
        isScreenBright = !StandByPreferences.config.value.nightDimEnabled

        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val rootView = StandByRootView(this).apply {
            onDismissRequested = { finish() }
        }
        setContentView(rootView)

        @Suppress("DEPRECATION")
        window?.decorView?.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }
}

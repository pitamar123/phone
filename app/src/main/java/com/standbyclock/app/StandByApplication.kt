package com.standbyclock.app

import android.app.Application
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.media.SpotifyBroadcastManager

class StandByApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StandByPreferences.init(this)
        SpotifyBroadcastManager.register(this)
    }
}

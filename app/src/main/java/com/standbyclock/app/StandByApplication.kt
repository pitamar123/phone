package com.standbyclock.app

import android.app.Application
import com.standbyclock.app.data.StandByPreferences

class StandByApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        StandByPreferences.init(this)
    }
}

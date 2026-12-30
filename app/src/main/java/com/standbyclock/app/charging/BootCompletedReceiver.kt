package com.standbyclock.app.charging

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.standbyclock.app.data.StandByPreferences

/**
 * Restarts ChargingMonitorService after device reboot if user enabled instant auto-launch.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED ||
            intent?.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            StandByPreferences.init(context)
            if (StandByPreferences.config.value.autoLaunchOnCharge) {
                ChargingMonitorService.syncState(context)
            }
        }
    }
}

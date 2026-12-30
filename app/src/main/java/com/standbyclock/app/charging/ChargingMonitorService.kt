package com.standbyclock.app.charging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.standbyclock.app.R
import com.standbyclock.app.data.StandByPreferences
import com.standbyclock.app.ui.MainActivity
import com.standbyclock.app.ui.StandByActivity

/**
 * Optional lightweight foreground service that listens for ACTION_POWER_CONNECTED so
 * StandByActivity launches immediately the instant the charging cable or wireless dock connects.
 */
class ChargingMonitorService : Service() {

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_POWER_CONNECTED &&
                StandByPreferences.config.value.autoLaunchOnCharge
            ) {
                try {
                    context.startActivity(StandByActivity.createLaunchIntent(context, byCharger = true))
                } catch (_: Exception) {
                    // May require SYSTEM_ALERT_WINDOW on Android 10+
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        StandByPreferences.init(this)
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(powerReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!StandByPreferences.config.value.autoLaunchOnCharge) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(powerReceiver)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.charging_channel_name),
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = getString(R.string.charging_channel_desc)
            setShowBadge(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_clock)
            .setContentTitle(getString(R.string.charging_notif_title))
            .setContentText(getString(R.string.charging_notif_text))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "standby_charging_monitor"
        private const val NOTIF_ID = 4201

        fun syncState(context: Context) {
            StandByPreferences.init(context)
            val enabled = StandByPreferences.config.value.autoLaunchOnCharge
            val intent = Intent(context, ChargingMonitorService::class.java)
            if (enabled) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (_: Exception) {
                }
            } else {
                context.stopService(intent)
            }
        }
    }
}

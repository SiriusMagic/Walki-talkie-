package com.zirakusa.walkie.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.zirakusa.walkie.MainActivity
import com.zirakusa.walkie.R

/**
 * Keeps the process (and so the radio) alive with the screen off, with a fixed notification while the radio is on.
 * Started only from the app's screen; «Apagar» in the notification turns the radio off.
 */
class RadioService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !Radio.on) { Radio.stop(); stopSelf(); return START_NOT_STICKY }
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        runCatching { ServiceCompat.startForeground(this, ID, notification(), type) }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notify_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RadioService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_radio)
            .setContentTitle(getString(R.string.notify_title, Radio.channel)).setContentText(getString(R.string.notify_text))
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.radio_off), stop).build()).build()
    }

    companion object {
        private const val ID = 7
        private const val CHANNEL = "radio"
        private const val STOP = "com.zirakusa.walkie.STOP"
        fun start(context: Context) = context.startService(Intent(context, RadioService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, RadioService::class.java))
    }
}

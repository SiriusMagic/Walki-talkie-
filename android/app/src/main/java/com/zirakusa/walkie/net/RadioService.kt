package com.zirakusa.walkie.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.zirakusa.walkie.MainActivity
import com.zirakusa.walkie.R

/**
 * Keeps the process (and so the radio) alive with the screen off, with a fixed notification while the radio is on.
 * Started only from the app's screen; «Apagar» in the notification turns the radio off. During a call it also holds
 * the microphone (so the call goes on with the screen off). It also shows the incoming call (ring, Accept/Decline)
 * and Arka's requests that the person must confirm on the phone.
 */
class RadioService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            DECLINE -> { Radio.hangup(); if (Radio.on) foreground(false); return START_NOT_STICKY }
            CALL_ON -> { foreground(true); return START_NOT_STICKY }
            CALL_OFF -> { if (Radio.on) foreground(false); return START_NOT_STICKY }
        }
        if (intent?.action == STOP || !Radio.on) { Radio.stop(); stopSelf(); return START_NOT_STICKY }
        foreground(false)
        return START_NOT_STICKY
    }

    /** [call]: also the microphone type, so Android keeps the call's microphone with the screen off. */
    private fun foreground(call: Boolean) {
        val device = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val mic = if (call && Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val withMic = runCatching { ServiceCompat.startForeground(this, ID, notification(), device or mic) }
        if (call) Radio.micKept(withMic.isSuccess || mic == 0)
        if (withMic.isFailure) runCatching { ServiceCompat.startForeground(this, ID, notification(), device) }.onFailure { stopSelf() }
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
        private const val RING_ID = 8
        private const val ASK_ID = 9
        private const val CHANNEL = "radio"
        private const val CALLS = "calls"
        private const val ASKS = "confirm"
        private const val STOP = "com.zirakusa.walkie.STOP"
        private const val DECLINE = "com.zirakusa.walkie.DECLINE"
        private const val CALL_ON = "com.zirakusa.walkie.CALL_ON"
        private const val CALL_OFF = "com.zirakusa.walkie.CALL_OFF"
        const val ACCEPT = "com.zirakusa.walkie.ACCEPT"
        const val TOKEN = "token"

        fun start(context: Context) = context.startService(Intent(context, RadioService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, RadioService::class.java))

        /** Adds or removes the microphone from the service while a call goes on (only while the radio is on). */
        fun callMode(context: Context, on: Boolean) {
            if (Radio.on) runCatching { context.startService(Intent(context, RadioService::class.java).setAction(if (on) CALL_ON else CALL_OFF)) }
        }

        /**
         * Rings for an incoming call from [who]; null stops it. «Aceptar» opens the app with [token], the one-time secret
         * of this call ([OneTimeToken]): only this immutable PendingIntent carries it, so no other app can accept.
         */
        fun ring(context: Context, who: String?, token: String? = null) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (who == null) { manager.cancel(RING_ID); return }
            manager.createNotificationChannel(NotificationChannel(CALLS, context.getString(R.string.notify_calls),
                NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
                enableVibration(true)
            })
            val accept = PendingIntent.getActivity(context, 2, Intent(context, MainActivity::class.java).setAction(ACCEPT)
                .putExtra(TOKEN, token), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val decline = PendingIntent.getService(context, 4, Intent(context, RadioService::class.java).setAction(DECLINE),
                PendingIntent.FLAG_IMMUTABLE)
            manager.notify(RING_ID, Notification.Builder(context, CALLS).setSmallIcon(R.drawable.ic_radio)
                .setContentTitle(context.getString(R.string.ring_title, who)).setContentText(context.getString(R.string.ring_text))
                .setCategory(Notification.CATEGORY_CALL).setOngoing(true).setContentIntent(open)
                .setTimeoutAfter(CallBook.RING_MS)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.decline), decline).build())
                .addAction(Notification.Action.Builder(null, context.getString(R.string.accept), accept).build()).build())
        }

        /**
         * Tells the person that Arka asked something only they can allow: [title] (a call, opening «quién puede
         * llamarme», a favourite) or deleting the history of [forget] (0 = all). Tapping opens the app, where the
         * question waits. Both null: remove it.
         */
        fun ask(context: Context, title: String?, forget: Int?) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (title == null && forget == null) { manager.cancel(ASK_ID); return }
            manager.createNotificationChannel(NotificationChannel(ASKS, context.getString(R.string.notify_asks),
                NotificationManager.IMPORTANCE_HIGH))
            val text = title ?: if (forget == 0) context.getString(R.string.ask_forget_all)
                else context.getString(R.string.ask_forget_channel, forget)
            val open = PendingIntent.getActivity(context, 5, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.notify(ASK_ID, Notification.Builder(context, ASKS).setSmallIcon(R.drawable.ic_radio)
                .setContentTitle(text).setContentText(context.getString(R.string.ask_open)).setContentIntent(open)
                .setAutoCancel(true).setTimeoutAfter(60_000).build())
        }
    }
}

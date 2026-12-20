package com.multiaudio.editor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * Foreground service of the Batch Audio Converter. It keeps the conversion running when the app is left
 * (Home screen, screen off), shows the progress in a notification and has a Stop button there.
 */
class ConvertService : Service() {

    private var wake: PowerManager.WakeLock? = null
    private var lastPct = -1
    private var lastDone = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            ConvertEngine.cancel()
            return START_NOT_STICKY
        }
        createChannel()
        val first = buildNotification("Starting the conversion...", 0, 0, 0)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, first)
        }
        if (!ConvertEngine.pending) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MultiAudioEditor:convert").apply {
                setReferenceCounted(false)
                acquire(6L * 60 * 60 * 1000)
            }
        } catch (_: Exception) {
        }

        ConvertEngine.onTick = {
            val done = ConvertEngine.finishedCount
            val pct = (ConvertEngine.progress * 100).toInt()
            if (pct != lastPct || done != lastDone) {
                lastPct = pct
                lastDone = done
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(
                    NOTIFICATION_ID,
                    buildNotification("Converted audios: $done of ${ConvertEngine.total}", pct, done, ConvertEngine.total)
                )
            }
        }
        ConvertEngine.onFinished = { text ->
            ConvertEngine.onTick = null
            ConvertEngine.onFinished = null
            releaseWake()
            stopForeground(STOP_FOREGROUND_REMOVE)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID + 1, doneNotification(text))
            stopSelf()
        }
        ConvertEngine.launch(applicationContext)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        ConvertEngine.onTick = null
        ConvertEngine.onFinished = null
        if (ConvertEngine.running) ConvertEngine.cancel()
        releaseWake()
        super.onDestroy()
    }

    private fun releaseWake() {
        try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        wake = null
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Audio conversion", NotificationManager.IMPORTANCE_LOW))
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        PendingIntent.FLAG_IMMUTABLE
    )

    private fun buildNotification(text: String, pct: Int, done: Int, total: Int): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ConvertService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop", stop
        ).build()
        val b = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Converting audios ($pct%)")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(action)
        if (total > 0) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private fun doneNotification(text: String): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Multi Audio Editor")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()

    companion object {
        const val ACTION_STOP = "com.multiaudio.editor.CONVERT_STOP"
        private const val CHANNEL_ID = "converting"
        private const val NOTIFICATION_ID = 4712
    }
}

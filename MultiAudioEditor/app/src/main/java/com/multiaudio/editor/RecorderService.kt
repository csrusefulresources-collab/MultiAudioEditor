package com.multiaudio.editor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.multiaudio.editor.audio.RecorderEngine

/**
 * Foreground service that keeps the recording alive (screen off / other app in front).
 * Android requires it for the microphone and for internal-audio capture (media projection).
 */
class RecorderService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cfg = RecorderEngine.pendingConfig
        if (cfg == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val needProj = RecorderEngine.needsProjection(cfg.source, cfg.live)
        createChannel()
        val n = buildNotification()
        when {
            Build.VERSION.SDK_INT >= 30 -> {
                var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (needProj) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                startForeground(NOTIFICATION_ID, n, type)
            }
            Build.VERSION.SDK_INT == 29 -> {
                val type = if (needProj) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
                startForeground(NOTIFICATION_ID, n, type)
            }
            else -> startForeground(NOTIFICATION_ID, n)
        }

        RecorderEngine.onEnded = {
            RecorderEngine.onEnded = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }

        var proj: MediaProjection? = null
        if (needProj) {
            try {
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val data = RecorderEngine.projData
                if (data != null) {
                    proj = mgr.getMediaProjection(RecorderEngine.projResultCode, data)
                    // Android 14 requires a callback to be registered before capturing
                    proj?.registerCallback(object : MediaProjection.Callback() {
                        override fun onStop() { RecorderEngine.onProjectionStopped(cfg.source) }
                    }, Handler(Looper.getMainLooper()))
                }
            } catch (t: Throwable) {
                ErrorLog.log("Recorder: media projection", t)
            }
        }
        val err = RecorderEngine.begin(applicationContext, cfg, proj)
        RecorderEngine.pendingConfig = null
        RecorderEngine.projData = null
        if (err != null) {
            RecorderEngine.error = err
            ErrorLog.action("Recorder", "start failed: $err")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            ErrorLog.action("Recorder", "started source=${cfg.source.name} rate=${cfg.sampleRate} live=${cfg.live} mode=${cfg.liveMode.name}")
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        RecorderEngine.onEnded = null
        if (RecorderEngine.state != com.multiaudio.editor.audio.RecState.IDLE) RecorderEngine.requestStop()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Recording", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Multi Audio Editor")
            .setContentText("Recording is in progress")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 4711
    }
}

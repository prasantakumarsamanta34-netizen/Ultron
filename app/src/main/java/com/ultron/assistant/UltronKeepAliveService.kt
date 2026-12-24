package com.ultron.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Tiny foreground service (type: microphone). Without it Android 12+ silences the microphone as
 * soon as Ultron goes to the background, so voice commands would stop working after Ultron opens
 * WhatsApp / YouTube / Settings. It holds no logic; the Live session itself stays in UltronLiveClient.
 */
class UltronKeepAliveService : Service() {

    companion object {
        private const val CHANNEL_ID = "ultron_live"
        private const val NOTIFICATION_ID = 4711

        fun start(context: Context) {
            try {
                val app = context.applicationContext
                val intent = Intent(app, UltronKeepAliveService::class.java)
                app.startForegroundService(intent)
            } catch (_: Exception) {
                // Never let this break the voice session (e.g. app not allowed to start it right now).
            }
        }

        fun stop(context: Context) {
            try {
                val app = context.applicationContext
                app.stopService(Intent(app, UltronKeepAliveService::class.java))
            } catch (_: Exception) { }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ultron voice session", NotificationManager.IMPORTANCE_LOW)
            )
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Ultron is listening")
                .setContentText("Voice assistant session is active")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }
}

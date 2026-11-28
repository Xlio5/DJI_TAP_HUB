package com.tunnathub.app.guard.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.tunnathub.app.MainActivity
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.model.NetworkResult
import com.tunnathub.app.guard.model.RadioResult
import com.tunnathub.app.guard.settings.GuardPreferences
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class GuardService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val pendingOperations = AtomicInteger()

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_ID, "RC Guard 操作", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trigger = intent?.getStringExtra(EXTRA_TRIGGER)?.takeIf(String::isNotBlank) ?: "unknown"
        pendingOperations.incrementAndGet()
        startForeground(NOTIFICATION_ID, buildNotification("正在应用：$trigger"))
        executor.execute {
            try {
                GuardRuntimeFactory.create(applicationContext).apply(trigger)
            } catch (failure: Exception) {
                GuardPreferences(applicationContext).saveLastReport(
                    GuardRunReport(
                        trigger,
                        System.currentTimeMillis(),
                        RadioResult(false, "serviceFailure=$failure"),
                        NetworkResult(false, "serviceFailure=$failure")
                    )
                )
            } finally {
                if (pendingOperations.decrementAndGet() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("RC Guard")
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_TRIGGER = "trigger"
        private const val CHANNEL_ID = "rc_guard_operations"
        private const val NOTIFICATION_ID = 701
    }
}

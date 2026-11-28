package com.tunnathub.app.guard.runtime

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

data class ScheduledGuardRun(val trigger: String, val delayMs: Long, val requestCode: Int)

object GuardRetryPlan {
    val bootRuns = listOf(
        ScheduledGuardRun("boot", 0L, 0),
        ScheduledGuardRun("retry-60", 60_000L, 60),
        ScheduledGuardRun("retry-180", 180_000L, 180)
    )
}

object GuardScheduler {
    const val ACTION_RETRY = "com.tunnathub.app.guard.RETRY"

    fun onBoot(context: Context) {
        GuardRetryPlan.bootRuns.forEach { run ->
            if (run.delayMs == 0L) applyNow(context, run.trigger) else schedule(context, run)
        }
    }

    fun applyNow(context: Context, trigger: String) {
        val intent = Intent(context, GuardService::class.java)
            .putExtra(GuardService.EXTRA_TRIGGER, trigger)
        context.startForegroundService(intent)
    }

    private fun schedule(context: Context, run: ScheduledGuardRun) {
        val retryIntent = Intent(context, GuardRetryReceiver::class.java)
            .setAction(ACTION_RETRY)
            .putExtra(GuardService.EXTRA_TRIGGER, run.trigger)
        val operation = PendingIntent.getBroadcast(
            context,
            run.requestCode,
            retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarms = context.getSystemService(AlarmManager::class.java)
        alarms.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + run.delayMs,
            operation
        )
    }
}

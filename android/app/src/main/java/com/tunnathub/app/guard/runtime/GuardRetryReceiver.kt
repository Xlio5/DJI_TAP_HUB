package com.tunnathub.app.guard.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class GuardRetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != GuardScheduler.ACTION_RETRY) return
        GuardScheduler.applyNow(
            context.applicationContext,
            intent.getStringExtra(GuardService.EXTRA_TRIGGER) ?: "retry"
        )
    }
}

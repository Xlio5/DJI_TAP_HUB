package com.tunnathub.app.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import com.tunnathub.app.rc.DussRcSubscription

/** Vendor framework checks the client process name, as in the reference app. */
class DussRcService : Service() {
    private var subscription: DussRcSubscription? = null
    override fun onBind(intent: Intent?): IBinder {
        if (subscription == null) subscription = DussRcSubscription { sample ->
            sendBroadcast(Intent("$packageName.DUSS_RC").setPackage(packageName)
                .putExtra("at", sample.timestampMs).putExtra("focus", sample.focus)
                .putExtra("rth", sample.rth).putExtra("aircraft", sample.aircraft)
                .putExtra("c1", sample.c1).putExtra("c2", sample.c2).putExtra("c3", sample.c3)
                .putExtra("mode", sample.mode).putExtra("dial", sample.dial))
        }.also { it.start() }
        return Binder()
    }
    override fun onDestroy() { subscription?.close(); super.onDestroy() }
}

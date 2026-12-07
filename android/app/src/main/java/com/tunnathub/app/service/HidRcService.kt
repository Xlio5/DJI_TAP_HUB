package com.tunnathub.app.service

import android.app.*
import android.content.Intent
import android.content.*
import androidx.core.content.ContextCompat
import android.os.IBinder
import com.tunnathub.app.MainActivity
import com.tunnathub.app.RcInputMode
import com.tunnathub.app.rc.*
import com.tunnathub.app.util.AppLog
import java.net.DatagramSocket

/** Local USB input remains available when the external V3s/VPN link is absent. */
class HidRcService : Service() {
    private var runtime: RcFusionRuntime? = null
    private var dussBound = false
    private var dussReceived = false
    private val dussConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {}
        override fun onServiceDisconnected(name: ComponentName?) {}
    }
    private val dussReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent) {
            if (!dussReceived) {
                dussReceived = true
                AppLog.i("DussRc", "Supplement reached HID publisher")
            }
            fun bit(name: String) = intent.getIntExtra(name, 0)
            HidLocalControls.updateDuss(RcInputSample(source = "duss", axes = List(6) { 0 },
                timestampMs = intent.getLongExtra("at", 0), focus = bit("focus"), rth = bit("rth"),
                aircraft = bit("aircraft"), c1 = bit("c1"), c2 = bit("c2"), c3 = bit("c3"),
                mode = intent.getStringExtra("mode") ?: "?", dial = bit("dial")))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "hid_rc_input"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "USB HID 遥控输入", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1501, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        startForeground(1501, Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("USB HID 遥控采集中")
            .setContentText("本地显示六轴，V3s 连通后回传")
            .setContentIntent(open).setOngoing(true).build())
        if (RcInputMode.fromPreferences(this) != RcInputMode.ANDROID_HID) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (runtime == null) {
            ContextCompat.registerReceiver(this, dussReceiver, IntentFilter("$packageName.DUSS_RC"),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            dussBound = bindService(Intent(this, DussRcService::class.java), dussConnection, BIND_AUTO_CREATE)
            val socket = DatagramSocket()
            val transport = RcMsgTransport(socket,
                onLocalData = { TunNatVpnService.fusedRcDataState.value = it },
                shouldForward = {
                    TunNatVpnService.isRunning && TunNatVpnService.bindSocketToVpn(socket)
                })
            runtime = RcFusionRuntime(
                geteventReaderFactory = { UsbHidRcReader(applicationContext, it) },
                port40007ReaderFactory = {
                    Port40007RcReader(Tcp40007PacketSource(), it, geteventOwnsCameraButtons = false)
                },
                transport = transport,
                primaryOnly = true,
                onSourceStats = { TunNatVpnService.fusedRcSourceStatsState.value = it },
                onError = { source, error -> AppLog.w("UsbHid", "$source: ${error.message}") }
            ).also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (dussBound) unbindService(dussConnection)
        runCatching { unregisterReceiver(dussReceiver) }
        HidLocalControls.releaseKeys()
        runtime?.close()
        runtime = null
        super.onDestroy()
    }
}

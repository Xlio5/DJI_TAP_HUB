package com.tunnathub.app.rc

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import com.tunnathub.app.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

class UsbHidRcReader(
    private val context: Context,
    private val onSample: (RcInputSample) -> Unit
) : RcReader {
    override suspend fun run(): Unit = withContext(Dispatchers.IO) {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val device = manager.deviceList.values.firstOrNull {
            it.vendorId == 0x2ca3 && it.productId == 0x1501
        } ?: throw IllegalStateException("未发现内置 HID 2CA3:1501")
        if (!manager.hasPermission(device)) {
            // Poll permission state; no exported receiver or extra grant path is needed.
            val now = System.currentTimeMillis()
            if (now >= nextPermissionRequestMs) {
                nextPermissionRequestMs = now + 30_000L
                val intent = Intent("com.tunnathub.app.HID_PERMISSION").setPackage(context.packageName)
                manager.requestPermission(device, PendingIntent.getBroadcast(context, 1501, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                AppLog.i("UsbHid", "等待内置 HID USB 授权")
            }
            while (isActive && !manager.hasPermission(device)) {
                if (!manager.deviceList.containsKey(device.deviceName)) return@withContext
                delay(250L)
            }
            if (!isActive) return@withContext
        }
        check(device.interfaceCount > 0) { "HID 无接口" }
        val intf = device.getInterface(0)
        val endpoints = (0 until intf.endpointCount).map(intf::getEndpoint)
            .filter { it.direction == UsbConstants.USB_DIR_IN }
        val endpoint = endpoints.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_INT }
            ?: endpoints.firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            ?: throw IllegalStateException("HID 无输入端点")
        val connection = manager.openDevice(device) ?: throw IllegalStateException("HID 打开失败")
        var claimed = false
        val request = UsbRequest()
        try {
            claimed = connection.claimInterface(intf, true)
            check(claimed) { "HID 接口被占用或接管失败" }
            check(request.initialize(connection, endpoint)) { "HID request 初始化失败" }
            AppLog.i("UsbHid", "已接管 2CA3:1501 interface=${intf.id} endpoint=${endpoint.address}")
            val buffer = ByteBuffer.allocate(64)
            while (isActive) {
                buffer.clear()
                check(request.queue(buffer)) { "HID queue 失败" }
                // Keep one request outstanding across timeouts; cancellation is bounded by 250ms.
                var completed: UsbRequest? = null
                while (isActive && completed == null) {
                    try { completed = connection.requestWait(250L) }
                    catch (_: TimeoutException) { continue }
                    if (completed == null) throw IllegalStateException("HID 设备已断开")
                }
                if (!isActive) break
                if (completed == request) {
                    UsbHidReport.parse(buffer.array(), buffer.position(), System.currentTimeMillis())
                        ?.let { onSample(HidLocalControls.merge(it)) }
                }
            }
        } finally {
            runCatching { request.cancel() }
            runCatching { request.close() }
            if (claimed) runCatching { connection.releaseInterface(intf) }
            connection.close()
            AppLog.i("UsbHid", "HID 接口已释放")
        }
    }

    companion object {
        @Volatile private var nextPermissionRequestMs = 0L
    }
}

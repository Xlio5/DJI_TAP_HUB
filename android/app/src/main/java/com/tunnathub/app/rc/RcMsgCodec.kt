package com.tunnathub.app.rc

import com.tunnathub.app.RcMsg
import com.tunnathub.app.util.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 将 Android 融合后的 RC 状态编码为原有 RCM1 兼容消息。 */
object RcMsgCodec {
    private const val FLAG_GETEVENT_FRESH = 1
    private const val FLAG_40007_FRESH = 2
    private const val FLAG_ANDROID_FUSED = 4

    @JvmStatic
    fun encode(
        sample: RcInputSample,
        seq: Int,
        geteventFresh: Boolean,
        port40007Fresh: Boolean
    ): ByteArray {
        val raw = sample.axes.normalizedAxes()
        // ch7-16 扩展通道默认 1000 (与 V3s 回传一致; 1500 会导致双源交替时通道条闪动)
        val channels = if (sample.source.startsWith("usb-hid")) HidLocalControls.channels(sample)
            else List(16) { idx -> if (idx < raw.size) rawToUs(raw[idx]) else 1000 }
        val buf = ByteBuffer.allocate(RcMsg.LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(RcMsg.MAGIC)
        buf.putShort(1)
        buf.putShort(RcMsg.LENGTH.toShort())
        buf.putInt(seq)
        buf.putLong(sample.timestampMs * 1000L)
        channels.forEach { buf.putShort(it.toShort()) }
        raw.forEach { buf.putShort(it.toShort()) }
        val buttons = buttonBits(sample)
        // 诊断: 确认 L1~R3 (bit 15-20) 编码状态
        if (buttons and 0x3F0000 != 0) {
            AppLog.i("RcCodec", "l1=%d l2=%d l3=%d r1=%d r2=%d r3=%d buttons=0x%08x".format(
                sample.l1, sample.l2, sample.l3, sample.r1, sample.r2, sample.r3, buttons))
        }
        buf.putInt(buttons)
        buf.put(modeByte(sample.mode))
        buf.put(sample.dial.coerceIn(0, 255).toByte())
        var flags = FLAG_ANDROID_FUSED
        if (geteventFresh) flags = flags or FLAG_GETEVENT_FRESH
        if (port40007Fresh) flags = flags or FLAG_40007_FRESH
        buf.putShort(flags.toShort())
        return buf.array()
    }

    @JvmStatic
    fun decodeLocal(packet: ByteArray): RcMsg.Data? = RcMsg.parse(packet)

    @JvmStatic
    fun rawToUs(value: Int): Int =
        (1500 + value.coerceIn(-660, 660) * 500 / 660).coerceIn(1000, 2000)

    @JvmStatic
    fun buttonBits(sample: RcInputSample): Int =
        ((sample.btn and 1) shl 0) or
            ((sample.stop and 1) shl 1) or
            ((sample.focus and 1) shl 2) or
            ((sample.shot and 1) shl 3) or
            ((sample.rec and 1) shl 4) or
            ((sample.rth and 1) shl 5) or
            ((sample.c1 and 1) shl 6) or
            ((sample.c2 and 1) shl 7) or
            ((sample.c3 and 1) shl 8) or
            ((sample.up and 1) shl 9) or
            ((sample.down and 1) shl 10) or
            ((sample.left and 1) shl 11) or
            ((sample.right and 1) shl 12) or
            ((sample.aircraft and 1) shl 13) or
            ((sample.back and 1) shl 14) or
            // L1~R3 (bit 15-20): getevent KEY_F1..F6 原始按键状态 → 固件 SRC_LR 6 档互斥自锁
            ((sample.l1 and 1) shl 15) or
            ((sample.l2 and 1) shl 16) or
            ((sample.l3 and 1) shl 17) or
            ((sample.r1 and 1) shl 18) or
            ((sample.r2 and 1) shl 19) or
            ((sample.r3 and 1) shl 20)

    private fun modeByte(mode: String): Byte =
        when (mode.firstOrNull()) {
            'S', 'N', 'F' -> mode.first().code.toByte()
            else -> '?'.code.toByte()
        }

}

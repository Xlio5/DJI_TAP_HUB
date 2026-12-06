package com.tunnathub.app.rc

/** RC Plus 2 2CA3:1501 report 02; raw slots -> RH, RV, LV, LH, dial1, dial2. */
object UsbHidReport {
    fun parse(bytes: ByteArray, length: Int, timestampMs: Long): RcInputSample? {
        if (length < 18 || length > bytes.size || bytes[0].toInt() != 2) return null
        val raw = List(6) { i ->
            (bytes[4 + i * 2].toInt() and 255) or
                ((bytes[5 + i * 2].toInt() and 255) shl 8)
        }
        if (raw.all { it == 0 }) return null
        // Standard stick span is about 1024 +/- 660. Keep the project's +/-660 scale.
        val order = intArrayOf(2, 3, 1, 0, 4, 5)
        val buttons = bytes[16].toInt() and 15
        val direction = bytes[17].toInt() and 31
        fun b(bit: Int) = (buttons shr bit) and 1
        fun d(bit: Int) = (direction shr bit) and 1
        return RcInputSample(source = "usb-hid",
            axes = order.map { (raw[it] - 1024).coerceIn(-660, 660) },
            stop = b(0), back = b(1), rec = b(2), shot = b(3),
            up = d(0), down = d(1), left = d(2), right = d(3), btn = d(4),
            timestampMs = timestampMs)
    }
}

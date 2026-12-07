package com.tunnathub.app.rc

/** DJI command 06/AE payload. USB retains ownership of overlapping controls. */
object DussRcReport {
    fun parse(data: ByteArray, now: Long): RcInputSample? {
        if (data.size < 17) return null
        var bits = 0
        for (i in 0..3) bits = bits or ((data[i].toInt() and 255) shl (8 * i))
        fun bit(i: Int) = (bits ushr i) and 1
        return RcInputSample(source = "duss", axes = List(6) { 0 },
            rth = bit(5), focus = bit(7), aircraft = bit(10),
            c1 = bit(18), c2 = bit(19), c3 = bit(20),
            mode = when ((bits ushr 16) and 3) { 0 -> "S"; 1 -> "N"; 2 -> "F"; else -> "?" },
            dial = data[4].toInt() and 255, timestampMs = now)
    }

    fun supplement(hid: RcInputSample, duss: RcInputSample?, now: Long): RcInputSample {
        if (duss == null || now - duss.timestampMs !in 0..1000) return hid
        return hid.copy(focus = duss.focus, rth = duss.rth, aircraft = duss.aircraft,
            c1 = duss.c1, c2 = duss.c2, c3 = duss.c3, mode = duss.mode, dial = duss.dial)
    }
}

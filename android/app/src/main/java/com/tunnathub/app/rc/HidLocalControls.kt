package com.tunnathub.app.rc

/** Reference controller sends F1..F6 as Android key events, not USB report bits. */
object HidLocalControls {
    @Volatile private var duss: RcInputSample? = null
    fun updateDuss(sample: RcInputSample) { duss = sample }
    fun supplement(sample: RcInputSample, now: Long): RcInputSample =
        DussRcReport.supplement(sample, duss, now)
    @Volatile private var keys = 0
    @Volatile var leftPosition: Int = 1
        private set
    @Volatile var rightPosition: Int = 1
        private set

    @Synchronized fun key(code: Int, pressed: Boolean): Boolean {
        if (code !in 131..136) return false
        val index = code - 131
        keys = if (pressed) keys or (1 shl index) else keys and (1 shl index).inv()
        if (pressed) {
            if (index < 3) leftPosition = index else rightPosition = index - 3
        }
        return true
    }

    fun merge(sample: RcInputSample): RcInputSample {
        val mask = keys
        fun bit(i: Int) = (mask shr i) and 1
        return sample.copy(l1 = bit(0), l2 = bit(1), l3 = bit(2),
            r1 = bit(3), r2 = bit(4), r3 = bit(5))
    }

    @Synchronized fun releaseKeys() { keys = 0; duss = null }

    /** Standalone HID channel assignment; switch positions latch on F1..F6 DOWN. */
    fun channels(sample: RcInputSample): List<Int> {
        fun pwm(value: Int) = if (value != 0) 2000 else 1000
        return sample.axes.map(RcMsgCodec::rawToUs) + listOf(
            1000 + leftPosition * 500, 1000 + rightPosition * 500,
            pwm(sample.rec), pwm(sample.shot), pwm(sample.stop), pwm(sample.back),
            pwm(sample.up), pwm(sample.down), pwm(sample.left), pwm(sample.right))
    }
}

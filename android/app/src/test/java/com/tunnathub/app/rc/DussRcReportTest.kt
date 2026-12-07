package com.tunnathub.app.rc

import org.junit.Assert.*
import org.junit.Test

class DussRcReportTest {
    @Test fun rejectsShortPayload() { assertNull(DussRcReport.parse(ByteArray(16), 1)) }

    @Test fun decodesSupplementAndPreservesHidOwnership() {
        val bytes = ByteArray(17)
        val mask = (1 shl 5) or (1 shl 7) or (1 shl 8) or (1 shl 18) or (1 shl 20)
        for (i in 0..3) bytes[i] = (mask ushr (8 * i)).toByte()
        val supplement = DussRcReport.parse(bytes, 100)!!
        val hid = RcInputSample.axes("usb-hid", listOf(100, 200, 0, 0, 0, 0), 110)
        val result = DussRcReport.supplement(hid, supplement, 110)
        assertEquals(hid.axes, result.axes)
        assertEquals(0, result.rec)
        assertEquals(1, result.focus)
        assertEquals(1, result.rth)
        assertEquals(1, result.c1)
        assertEquals(1, result.c3)
        assertEquals(0, DussRcReport.supplement(hid, supplement, 1200).c1)
    }
}

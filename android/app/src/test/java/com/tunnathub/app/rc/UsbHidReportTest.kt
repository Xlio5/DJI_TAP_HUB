package com.tunnathub.app.rc

import com.tunnathub.app.RcInputMode
import org.junit.Assert.*
import org.junit.Test

class UsbHidReportTest {
    private fun report(vararg values: Int): ByteArray = ByteArray(18).also { b ->
        b[0] = 2
        values.forEachIndexed { i, value ->
            b[4 + 2 * i] = value.toByte()
            b[5 + 2 * i] = (value shr 8).toByte()
        }
    }

    @Test fun decodesLittleEndianAndReordersAxesToProjectOrder() {
        val frame = report(1124, 1224, 1324, 1424, 924, 824)
        assertEquals(listOf(300, 400, 200, 100, -100, -200), UsbHidReport.parse(frame, 18, 42)!!.axes)
        assertEquals(42L, UsbHidReport.parse(frame, 18, 42)!!.timestampMs)
    }

    @Test fun rejectsTruncationWrongReportIdAndUninitializedFrame() {
        val frame = report(1024, 1024, 1024, 1024, 1024, 1024)
        assertNull(UsbHidReport.parse(frame, 17, 0))
        assertNull(UsbHidReport.parse(frame, 19, 0))
        assertNull(UsbHidReport.parse(frame.copyOf().also { it[0] = 1 }, 18, 0))
        assertNull(UsbHidReport.parse(report(0, 0, 0, 0, 0, 0), 18, 0))
    }

    @Test fun centeredAndFullTravelUseExisting660Scale() {
        val frame = report(1024, 1024, 1684, 364, 2047, 1)
        assertEquals(listOf(660, -660, 0, 0, 660, -660), UsbHidReport.parse(frame, 18, 0)!!.axes)
    }

    @Test fun hidAxesDoNotErase40007CameraButtons() {
        val hid = UsbHidReport.parse(report(1024, 1024, 1324, 1024, 1024, 1024), 18, 1000)!!
        val buttons = RcInputSample(source = "40007", axes = List(6) { 0 }, rec = 1, shot = 1, timestampMs = 1000)
        val fused = RcFusionEngine.fuse(hid, buttons, 1100)
        assertEquals(300, fused.axes[0])
        assertEquals(1, fused.rec)
        assertEquals(1, fused.shot)
        assertEquals("usb-hid+40007", fused.source)
        assertFalse(RcFusionEngine.isFresh(hid, 1301, RcFusionEngine.primaryFreshMs(hid)))
    }

    @Test fun hidUsesAndroidOutputWithoutRequiringNewFirmwareMode() {
        val mode = RcInputMode.fromPref("android_hid")
        assertEquals(RcInputMode.ANDROID_HID, mode)
        assertTrue(mode.usesAndroidFusion)
        assertFalse(mode.usesV3sRcMsg)
        assertEquals("android_fusion", mode.firmwareMode)
    }
}

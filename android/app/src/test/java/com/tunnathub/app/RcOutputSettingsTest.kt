package com.tunnathub.app

import org.junit.Assert.*
import org.junit.Test

class RcOutputSettingsTest {
    @Test fun runsLegacyMainBasedInputModeRegressionTests() {
        RcInputModeTest.main(emptyArray())
    }

    @Test fun preservesEverySupportedSerialFormat() {
        for (bits in 5..8) for (parity in listOf("none", "even", "odd")) for (stop in 1..2) {
            val settings = RcOutputSettings(dataBits = bits, parity = parity, stopBits = stop)
            assertNull(settings.validationError())
            assertEquals(settings, RcOutputSettings.fromFields(settings.fields()))
        }
    }

    @Test fun defaultsAndInvalidValuesUseSafeSerialSettings() {
        val defaults = RcOutputSettings.fromFields(emptyMap())
        assertEquals(8, defaults.dataBits)
        assertEquals("none", defaults.parity)
        assertEquals(1, defaults.stopBits)
        assertEquals(false, defaults.uart2UdpEnabled)
        assertEquals("115200", defaults.uart2UdpBaud)
        assertEquals("10.0.0.2", defaults.uart2UdpHost)
        assertEquals("14550", defaults.uart2UdpPort)
        assertEquals(defaults, RcOutputSettings.fromFields(mapOf("data_bits" to 9, "parity" to "bad", "stop_bits" to 3)))
    }

    @Test fun customSerialAndBridgeFieldsSurviveChannelOnlySave() {
        val fields = mapOf<String, Any>("data_bits" to 7, "parity" to "even", "stop_bits" to 2,
            "uart2_udp_enabled" to true, "uart2_udp_baud" to 57600,
            "uart2_udp_host" to "192.168.1.42", "uart2_udp_port" to 15000)
        val loaded = RcOutputSettings.fromFields(fields)
        val saved = loaded.fields()
        assertEquals(fields, saved)
        assertEquals(loaded, RcOutputSettings.fromFields(saved))
    }

    @Test fun validatesBridgeDestinationAndSerialNumbers() {
        assertNotNull(RcOutputSettings(uart2UdpPort = "65536").validationError())
        assertNotNull(RcOutputSettings(uart2UdpBaud = "0").validationError())
        assertNotNull(RcOutputSettings(uart2UdpHost = "").validationError())
        assertNull(RcOutputSettings().validationError())
    }

    @Test fun uart2BaudMatchesBackendRangeForValidationAndLoading() {
        for (baud in listOf("9600", "115200", "4000000")) {
            val settings = RcOutputSettings(uart2UdpBaud = baud)
            assertNull(baud, settings.validationError())
            assertEquals(baud, RcOutputSettings.fromFields(mapOf("uart2_udp_baud" to baud.toInt())).uart2UdpBaud)
        }
        for (baud in listOf("0", "1", "9599", "4000001", "2147483648", "-9600", "auto", "")) {
            assertNotNull(baud, RcOutputSettings(uart2UdpBaud = baud).validationError())
            assertEquals(baud, "115200", RcOutputSettings.fromFields(mapOf("uart2_udp_baud" to baud)).uart2UdpBaud)
        }
    }

    @Test fun uart2HostRequiresStrictNumericIpv4ForValidationAndLoading() {
        for (host in listOf("0.0.0.0", "10.0.0.2", "192.168.1.42", "255.255.255.255")) {
            assertNull(host, RcOutputSettings(uart2UdpHost = host).validationError())
            assertEquals(host, RcOutputSettings.fromFields(mapOf("uart2_udp_host" to host)).uart2UdpHost)
        }
        for (host in listOf("", "localhost", "host\"name", "::1", "256.0.0.1", "1.2.3", "1.2.3.4.5",
            "01.2.3.4", "1.2.3.04", "+1.2.3.4", "1..3.4", " 1.2.3.4", "1.2.3.4 ", "1.2.3.4\n")) {
            assertNotNull(host, RcOutputSettings(uart2UdpHost = host).validationError())
            assertEquals(host, "10.0.0.2", RcOutputSettings.fromFields(mapOf("uart2_udp_host" to host)).uart2UdpHost)
        }
    }

    @Test fun defaultInputAndSavedSelections() {
        assertEquals(RcInputMode.V3S_ADB, RcInputMode.fromPref(null))
        assertEquals(RcInputMode.V3S_ADB, RcInputMode.fromPref("bad"))
        RcInputMode.values().forEach { assertEquals(it, RcInputMode.fromPref(it.prefValue)) }
        assertEquals(RcInputMode.V3S_SERIAL, RcInputMode.fromPref("v3s_rcmsg"))
    }
}

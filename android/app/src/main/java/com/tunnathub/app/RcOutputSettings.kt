package com.tunnathub.app

import org.json.JSONObject

/** Flat /api/rc/output fields shared by all save paths. */
data class RcOutputSettings(
    val dataBits: Int = 8,
    val parity: String = "none",
    val stopBits: Int = 1,
    val uart2UdpEnabled: Boolean = false,
    val uart2UdpBaud: String = "115200",
    val uart2UdpHost: String = "10.0.0.2",
    val uart2UdpPort: String = "14550"
) {
    fun validationError(): String? = when {
        dataBits !in 5..8 || parity !in listOf("none", "even", "odd") || stopBits !in 1..2 -> "串口格式无效"
        uart2UdpBaud.toIntOrNull()?.let { it in 9600..4000000 } != true -> "UART2 波特率须为 9600–4000000"
        !isNumericIpv4(uart2UdpHost) -> "UDP 目标地址须为数字 IPv4"
        uart2UdpPort.toIntOrNull()?.let { it in 1..65535 } != true -> "UDP 端口须为 1–65535"
        else -> null
    }

    fun fields(): Map<String, Any> = mapOf(
        "data_bits" to dataBits, "parity" to parity, "stop_bits" to stopBits,
        "uart2_udp_enabled" to uart2UdpEnabled, "uart2_udp_baud" to uart2UdpBaud.toInt(),
        "uart2_udp_host" to uart2UdpHost, "uart2_udp_port" to uart2UdpPort.toInt()
    )

    fun mergeIntoJson(body: String): String = JSONObject(body).also { json ->
        fields().forEach { (key, value) -> json.put(key, value) }
    }.toString()

    companion object {
        // Match inet_pton(AF_INET): four decimal octets, no leading zeros or whitespace.
        private fun isNumericIpv4(host: String): Boolean {
            val octets = host.split('.')
            return octets.size == 4 && octets.all { octet ->
                octet.isNotEmpty() && octet.length <= 3 &&
                    (octet.length == 1 || octet[0] != '0') &&
                    octet.all { it in '0'..'9' } && octet.toInt() in 0..255
            }
        }

        fun fromJson(text: String): RcOutputSettings {
            val json = JSONObject(text)
            return fromFields(json.keys().asSequence().associateWith { json.get(it) })
        }

        fun fromFields(fields: Map<String, Any>): RcOutputSettings {
            fun number(key: String, default: Int, valid: (Int) -> Boolean): Int =
                fields[key]?.toString()?.toIntOrNull()?.takeIf(valid) ?: default
            return RcOutputSettings(
                dataBits = number("data_bits", 8) { it in 5..8 },
                parity = (fields["parity"] as? String)?.takeIf { it in listOf("none", "even", "odd") } ?: "none",
                stopBits = number("stop_bits", 1) { it in 1..2 },
                uart2UdpEnabled = fields["uart2_udp_enabled"] == true,
                uart2UdpBaud = number("uart2_udp_baud", 115200) { it in 9600..4000000 }.toString(),
                uart2UdpHost = (fields["uart2_udp_host"] as? String)?.takeIf { isNumericIpv4(it) } ?: "10.0.0.2",
                uart2UdpPort = number("uart2_udp_port", 14550) { it in 1..65535 }.toString()
            )
        }
    }
}

package com.tunnathub.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val settingsMuted = Color(0xFF94A3B8)

/** Settings-only controls matching the existing compact RC configuration rows. */
@Composable
fun RcOutputSettingsEditor(
    mode: String, inputMode: RcInputMode,
    settings: RcOutputSettings, onChange: (RcOutputSettings) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mode == "sbus_custom") {
            SettingsChoices("数据位", (5..8).map { it.toString() to it.toString() }, settings.dataBits.toString()) {
                onChange(settings.copy(dataBits = it.toInt()))
            }
            SettingsChoices("校验位", listOf("none" to "无", "even" to "偶校验", "odd" to "奇校验"), settings.parity) {
                onChange(settings.copy(parity = it))
            }
            SettingsChoices("停止位", listOf("1" to "1", "2" to "2"), settings.stopBits.toString()) {
                onChange(settings.copy(stopBits = it.toInt()))
            }
            if (settings.dataBits < 8) Text("数据位不足 8 位可能截断协议数据", color = Color(0xFFF59E0B), fontSize = 9.sp)
        }
        if (inputMode == RcInputMode.V3S_ADB) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)
                .background(Color(0xFF111827), RoundedCornerShape(8.dp))
                .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(8.dp))
                .padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("串口2 · UDP 透传", color = Color(0xFFE2E8F0), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    SettingsOption("关闭", !settings.uart2UdpEnabled) { onChange(settings.copy(uart2UdpEnabled = false)) }
                    Spacer(Modifier.width(6.dp))
                    SettingsOption("开启", settings.uart2UdpEnabled) { onChange(settings.copy(uart2UdpEnabled = true)) }
                }
                Text("USB 虚拟网卡 · 单向发送", fontSize = 9.sp, color = Color(0xFF64748B))
                if (settings.uart2UdpEnabled) {
                    SettingsInput("波特率", settings.uart2UdpBaud, KeyboardType.Number) { onChange(settings.copy(uart2UdpBaud = it)) }
                    SettingsInput("目标 IP", settings.uart2UdpHost, KeyboardType.Decimal) { onChange(settings.copy(uart2UdpHost = it)) }
                    SettingsInput("目标端口", settings.uart2UdpPort, KeyboardType.Number) { onChange(settings.copy(uart2UdpPort = it)) }
                }
            }
        }
        settings.validationError()?.let { Text(it, color = Color(0xFFF59E0B), fontSize = 9.sp) }
    }
}

@Composable
private fun SettingsChoices(label: String, values: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = settingsMuted, fontSize = 11.sp, modifier = Modifier.width(44.dp))
        values.forEach { (value, title) -> SettingsOption(title, selected == value) { onSelect(value) } }
    }
}

@Composable
private fun SettingsOption(title: String, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) Color(0xFF0EA5E9) else Color(0xFF1E293B), shape = RoundedCornerShape(6.dp)) {
        Text(title, fontSize = 10.sp, color = if (selected) Color.Black else settingsMuted,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
    }
}

@Composable
private fun SettingsInput(label: String, value: String, keyboard: KeyboardType, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, color = settingsMuted, modifier = Modifier.width(52.dp))
        Box(Modifier.weight(1f).height(28.dp).background(Color(0xFF0F172A), RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(fontSize = 11.sp, color = Color(0xFFE2E8F0)),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard), modifier = Modifier.fillMaxWidth())
        }
    }
}

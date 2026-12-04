package com.tunnathub.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun PowerPanel() {
    val scope = rememberCoroutineScope()
    var automatic by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("正在读取 V3s 供电状态") }

    suspend fun request(body: String? = null): JSONObject = withContext(Dispatchers.IO) {
        val conn = URL("http://192.168.144.66:8080/api/power").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 3000
            conn.readTimeout = 5000
            if (body != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "HTTP $code：$text" }
            JSONObject(text)
        } finally { conn.disconnect() }
    }

    fun refresh(body: String? = null) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (body != null) check(request(body).getBoolean("ok"))
                val state = request()
                automatic = state.getBoolean("auto_on")
                enabled = state.getBoolean("enabled")
                ready = state.getBoolean("ready")
                message = if (ready) "PF6 PWR_EN：${if (enabled) "已开启" else "已关闭"}" else "PF6 不可用，请检查固件与引脚复用"
            } catch (e: Exception) {
                ready = false
                message = "读取或操作失败：${e.message}"
            } finally { busy = false }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("外部图传供电")
            Text(message)
            Text("启动模式：${if (automatic) "上电自动开启" else "手动开启"}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = ready && !busy, onClick = { refresh("{\"auto_on\":true}") }) { Text("上电自动开启") }
                OutlinedButton(enabled = ready && !busy, onClick = { refresh("{\"auto_on\":false}") }) { Text("手动开启") }
            }
            Text("模式在 V3s 保存，下次启动生效；当前供电可单独控制。")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = ready && !busy, onClick = { refresh("{\"enabled\":${!enabled}}") }) {
                    Text(if (enabled) "关闭供电" else "开启供电")
                }
                OutlinedButton(enabled = !busy, onClick = { refresh() }) { Text("刷新") }
            }
        }
    }
}

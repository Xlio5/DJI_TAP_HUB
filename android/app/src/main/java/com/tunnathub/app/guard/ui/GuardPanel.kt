package com.tunnathub.app.guard.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun GuardPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val viewModel = remember(context.applicationContext) { GuardViewModel(context.applicationContext) }
    val state by viewModel.state.collectAsState()
    DisposableEffect(viewModel) { onDispose(viewModel::close) }
    LaunchedEffect(viewModel) { viewModel.refresh() }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF111C2E),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("RC Guard", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text("危险控制首次默认关闭。保存后立即应用，开机还会在 0/60/180 秒重新读取设置。", color = Color(0xFF94A3B8), fontSize = 10.sp)
            GuardToggleRow("关闭 DJI 射频", state.editedDesired.radioDisabled, state.busy) {
                viewModel.edit(it, state.editedDesired.networkBlocked)
            }
            GuardToggleRow("阻断 DJI 公网", state.editedDesired.networkBlocked, state.busy) {
                viewModel.edit(state.editedDesired.radioDisabled, it)
            }
            Text(
                "已保存：射频=${if (state.savedDesired.radioDisabled) "关闭" else "开启"}，公网=${if (state.savedDesired.networkBlocked) "阻断" else "放行"}",
                color = Color(0xFFCBD5E1), fontSize = 10.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = viewModel::saveAndApply,
                    enabled = state.canSubmit,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9))
                ) { Text(if (state.busy) "处理中…" else "保存并应用", fontSize = 11.sp) }
                OutlinedButton(onClick = viewModel::refresh, enabled = !state.busy) { Text("刷新状态", fontSize = 11.sp) }
                OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                    Text("无障碍悬浮层", fontSize = 11.sp)
                }
            }
            HorizontalDivider(color = Color(0xFF26364D))
            GuardStatus("射频观察", state.radioObserved)
            GuardStatus("网络观察", state.networkObserved)
            GuardStatus("电源", state.powerSummary)
            state.lastReport?.let { report ->
                GuardStatus("最近触发", "${report.trigger} @ ${report.startedAtEpochMs}")
                GuardStatus("射频结果", "${if (report.radioResult.success) "成功" else "失败"}：${report.radioResult.detail}")
                GuardStatus("网络结果", "${if (report.networkResult.success) "成功" else "失败"}：${report.networkResult.detail}")
            }
            if (state.message.isNotBlank()) Text(state.message, color = Color(0xFFFBBF24), fontSize = 10.sp)
        }
    }
}

@Composable
private fun GuardToggleRow(label: String, checked: Boolean, busy: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), color = Color(0xFFE2E8F0), fontSize = 11.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = !busy)
    }
}

@Composable
private fun GuardStatus(label: String, detail: String) {
    Column {
        Text(label, color = Color(0xFF94A3B8), fontSize = 9.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(detail, color = Color(0xFFCBD5E1), fontSize = 9.sp, maxLines = 5)
    }
}

package com.tunnathub.app.guard.ui

import android.content.Context
import com.tunnathub.app.guard.core.NetworkController
import com.tunnathub.app.guard.core.PackageDjiUidResolver
import com.tunnathub.app.guard.core.PowerTelemetryReader
import com.tunnathub.app.guard.core.RadioController
import com.tunnathub.app.guard.core.RootChannelTransport
import com.tunnathub.app.guard.core.SysfsPowerValueSource
import com.tunnathub.app.guard.model.GuardDesiredState
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.runtime.GuardScheduler
import com.tunnathub.app.guard.settings.GuardPreferences
import com.tunnathub.app.guard.settings.GuardStateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class GuardUiState(
    val savedDesired: GuardDesiredState,
    val editedDesired: GuardDesiredState,
    val busy: Boolean = false,
    val lastReport: GuardRunReport? = null,
    val radioObserved: String = "未读取",
    val networkObserved: String = "未读取",
    val powerSummary: String = "未读取",
    val message: String = ""
) {
    val canSubmit: Boolean get() = !busy

    fun edit(radioDisabled: Boolean, networkBlocked: Boolean) = copy(
        editedDesired = GuardDesiredState(radioDisabled, networkBlocked)
    )

    fun beginOperation() = copy(busy = true, message = "")

    fun savedSuccessfully() = copy(
        savedDesired = editedDesired,
        busy = true,
        message = "设置已保存，正在应用并等待实测结果"
    )

    fun operationFailed(detail: String) = copy(busy = false, message = detail)

    fun withReport(report: GuardRunReport?) = copy(lastReport = report)

    companion object {
        fun fromSaved(desired: GuardDesiredState) = GuardUiState(desired, desired)
    }
}

private data class GuardSnapshot(
    val desired: GuardDesiredState,
    val report: GuardRunReport?,
    val radio: String,
    val network: String,
    val power: String
)

class GuardViewModel(
    private val context: Context,
    private val store: GuardStateStore = GuardPreferences(context)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(GuardUiState.fromSaved(store.loadDesired()))
    val state: StateFlow<GuardUiState> = mutableState.asStateFlow()

    fun edit(radioDisabled: Boolean, networkBlocked: Boolean) {
        if (mutableState.value.busy) return
        mutableState.value = mutableState.value.edit(radioDisabled, networkBlocked)
    }

    fun saveAndApply() {
        val current = mutableState.value
        if (!current.canSubmit) return
        mutableState.value = current.beginOperation()
        scope.launch {
            val previousReportTime = store.loadLastReport()?.startedAtEpochMs ?: Long.MIN_VALUE
            val saveResult = runCatching {
                withContext(Dispatchers.IO) { store.saveDesired(current.editedDesired) }
            }
            if (saveResult.isFailure) {
                mutableState.value = mutableState.value.operationFailed("保存失败：${saveResult.exceptionOrNull()}")
                return@launch
            }
            mutableState.value = mutableState.value.savedSuccessfully()
            val startResult = runCatching { GuardScheduler.applyNow(context, "manual") }
            if (startResult.isFailure) {
                mutableState.value = mutableState.value.operationFailed(
                    "设置已保存，但启动应用失败：${startResult.exceptionOrNull()}"
                )
                return@launch
            }
            val completed = withTimeoutOrNull(20_000L) {
                while (true) {
                    val report = withContext(Dispatchers.IO) { store.loadLastReport() }
                    if (report != null && report.trigger == "manual" &&
                        report.startedAtEpochMs > previousReportTime) {
                        return@withTimeoutOrNull report
                    }
                    delay(250L)
                }
            }
            if (completed == null) {
                mutableState.value = mutableState.value.operationFailed(
                    "设置已保存，但 20 秒内未收到应用完成结果"
                )
                return@launch
            }
            runCatching { withContext(Dispatchers.IO) { readSnapshot() } }
                .onSuccess(::showSnapshot)
                .onFailure {
                    mutableState.value = mutableState.value.operationFailed("设置已保存，但启动应用失败：$it")
                }
        }
    }

    fun refresh() {
        if (mutableState.value.busy) return
        mutableState.value = mutableState.value.beginOperation()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { readSnapshot() } }
                .onSuccess { snapshot ->
                    showSnapshot(snapshot)
                }
                .onFailure {
                    mutableState.value = mutableState.value.operationFailed("刷新失败：$it")
                }
        }
    }

    fun close() = scope.cancel()

    private fun showSnapshot(snapshot: GuardSnapshot) {
        mutableState.value = GuardUiState(
            savedDesired = snapshot.desired,
            editedDesired = snapshot.desired,
            busy = false,
            lastReport = snapshot.report,
            radioObserved = snapshot.radio,
            networkObserved = snapshot.network,
            powerSummary = snapshot.power,
            message = "状态已刷新"
        )
    }

    private fun readSnapshot(): GuardSnapshot {
        val desired = store.loadDesired()
        val report = store.loadLastReport()
        val radio = RadioController(RootChannelTransport()).readStateResult().format()
        val network = if (desired.networkBlocked) {
            val uids = PackageDjiUidResolver(context).resolveUids()
            NetworkController(RootChannelTransport()).readStatus(uids).format()
        } else {
            report?.networkResult?.detail ?: "期望未阻断，尚无应用记录"
        }
        val power = PowerTelemetryReader(SysfsPowerValueSource()).read().let {
            "${it.capacityText()}  ${it.voltageText()}  ${it.currentText()}  ${it.powerText()}  ${it.temperatureText()}"
        }
        return GuardSnapshot(desired, report, radio, network, power)
    }
}

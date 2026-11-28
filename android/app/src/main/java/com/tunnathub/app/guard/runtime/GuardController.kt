package com.tunnathub.app.guard.runtime

import com.tunnathub.app.guard.core.CommandResult
import com.tunnathub.app.guard.core.DjiUidResolver
import com.tunnathub.app.guard.core.NetworkControl
import com.tunnathub.app.guard.core.RadioControl
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.model.NetworkResult
import com.tunnathub.app.guard.model.RadioResult
import com.tunnathub.app.guard.settings.GuardStateStore

class GuardController(
    private val store: GuardStateStore,
    private val radio: RadioControl,
    private val network: NetworkControl,
    private val uidResolver: DjiUidResolver,
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun apply(trigger: String): GuardRunReport {
        val startedAtEpochMs = clock()
        val desired = store.loadDesired()
        val radioResult = runCatching { radio.setDisabled(desired.radioDisabled) }
            .fold({ it.toRadioResult() }) { RadioResult(false, it.toString()) }
        val networkResult = runCatching {
            network.setBlocked(uidResolver.resolveUids(), desired.networkBlocked)
        }.fold({ it.toNetworkResult() }) { NetworkResult(false, it.toString()) }
        return GuardRunReport(
            trigger = trigger,
            startedAtEpochMs = startedAtEpochMs,
            radioResult = radioResult,
            networkResult = networkResult
        ).also(store::saveLastReport)
    }

    private fun CommandResult.toRadioResult() = RadioResult(isSuccess, format())
    private fun CommandResult.toNetworkResult() = NetworkResult(isSuccess, format())
}

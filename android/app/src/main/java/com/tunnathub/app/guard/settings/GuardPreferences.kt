package com.tunnathub.app.guard.settings

import android.content.Context
import android.content.SharedPreferences
import com.tunnathub.app.guard.model.GuardDesiredState
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.model.NetworkResult
import com.tunnathub.app.guard.model.RadioResult

interface GuardStateStore {
    fun loadDesired(): GuardDesiredState
    fun saveDesired(desired: GuardDesiredState)
    fun loadLastReport(): GuardRunReport?
    fun saveLastReport(report: GuardRunReport)
}

class GuardPreferences(private val preferences: SharedPreferences) : GuardStateStore {
    constructor(context: Context) : this(
        context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    )

    override fun loadDesired(): GuardDesiredState = GuardDesiredState(
        radioDisabled = preferences.getBoolean(KEY_RADIO_DISABLED, false),
        networkBlocked = preferences.getBoolean(KEY_NETWORK_BLOCKED, false)
    )

    override fun saveDesired(desired: GuardDesiredState) {
        val saved = preferences.edit()
            .putBoolean(KEY_RADIO_DISABLED, desired.radioDisabled)
            .putBoolean(KEY_NETWORK_BLOCKED, desired.networkBlocked)
            .commit()
        check(saved) { "无法持久化 RC Guard 设置" }
    }

    override fun loadLastReport(): GuardRunReport? {
        if (!REPORT_KEYS.all(preferences::contains)) return null

        return GuardRunReport(
            trigger = preferences.getString(KEY_REPORT_TRIGGER, null).orEmpty(),
            startedAtEpochMs = preferences.getLong(KEY_REPORT_STARTED_AT, 0L),
            radioResult = RadioResult(
                success = preferences.getBoolean(KEY_REPORT_RADIO_SUCCESS, false),
                detail = preferences.getString(KEY_REPORT_RADIO_DETAIL, null).orEmpty()
            ),
            networkResult = NetworkResult(
                success = preferences.getBoolean(KEY_REPORT_NETWORK_SUCCESS, false),
                detail = preferences.getString(KEY_REPORT_NETWORK_DETAIL, null).orEmpty()
            )
        )
    }

    override fun saveLastReport(report: GuardRunReport) {
        preferences.edit()
            .putString(KEY_REPORT_TRIGGER, report.trigger)
            .putLong(KEY_REPORT_STARTED_AT, report.startedAtEpochMs)
            .putBoolean(KEY_REPORT_RADIO_SUCCESS, report.radioResult.success)
            .putString(KEY_REPORT_RADIO_DETAIL, report.radioResult.detail)
            .putBoolean(KEY_REPORT_NETWORK_SUCCESS, report.networkResult.success)
            .putString(KEY_REPORT_NETWORK_DETAIL, report.networkResult.detail)
            .apply()
    }

    private companion object {
        const val FILE_NAME = "rc_guard"
        const val KEY_RADIO_DISABLED = "radio_disabled"
        const val KEY_NETWORK_BLOCKED = "network_blocked"
        const val KEY_REPORT_TRIGGER = "last_report_trigger"
        const val KEY_REPORT_STARTED_AT = "last_report_started_at_epoch_ms"
        const val KEY_REPORT_RADIO_SUCCESS = "last_report_radio_success"
        const val KEY_REPORT_RADIO_DETAIL = "last_report_radio_detail"
        const val KEY_REPORT_NETWORK_SUCCESS = "last_report_network_success"
        const val KEY_REPORT_NETWORK_DETAIL = "last_report_network_detail"

        val REPORT_KEYS = listOf(
            KEY_REPORT_TRIGGER,
            KEY_REPORT_STARTED_AT,
            KEY_REPORT_RADIO_SUCCESS,
            KEY_REPORT_RADIO_DETAIL,
            KEY_REPORT_NETWORK_SUCCESS,
            KEY_REPORT_NETWORK_DETAIL
        )
    }
}

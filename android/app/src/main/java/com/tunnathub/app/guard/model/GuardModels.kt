package com.tunnathub.app.guard.model

data class GuardDesiredState(
    val radioDisabled: Boolean,
    val networkBlocked: Boolean
)

data class RadioResult(
    val success: Boolean,
    val detail: String
)

data class NetworkResult(
    val success: Boolean,
    val detail: String
)

data class GuardRunReport(
    val trigger: String,
    val startedAtEpochMs: Long,
    val radioResult: RadioResult,
    val networkResult: NetworkResult
)

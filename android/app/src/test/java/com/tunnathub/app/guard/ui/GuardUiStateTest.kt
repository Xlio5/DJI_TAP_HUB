package com.tunnathub.app.guard.ui

import com.tunnathub.app.guard.model.GuardDesiredState
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.model.NetworkResult
import com.tunnathub.app.guard.model.RadioResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardUiStateTest {
    @Test
    fun editsDoNotChangeSavedStateUntilSaveCompletes() {
        val initial = GuardUiState.fromSaved(GuardDesiredState(false, false))
        val edited = initial.edit(radioDisabled = true, networkBlocked = false)
        val running = edited.beginOperation()
        val saved = running.savedSuccessfully()

        assertEquals(GuardDesiredState(false, false), edited.savedDesired)
        assertEquals(GuardDesiredState(true, false), edited.editedDesired)
        assertTrue(running.busy)
        assertFalse(running.canSubmit)
        assertEquals(GuardDesiredState(true, false), saved.savedDesired)
        assertTrue(saved.busy)
        assertFalse(saved.canSubmit)
    }

    @Test
    fun reportKeepsRadioAndNetworkFailuresSeparate() {
        val report = GuardRunReport(
            "manual",
            42L,
            RadioResult(false, "GPIO still high"),
            NetworkResult(false, "IPv6 chain missing")
        )

        val state = GuardUiState.fromSaved(GuardDesiredState(false, false)).withReport(report)

        assertEquals("GPIO still high", state.lastReport?.radioResult?.detail)
        assertEquals("IPv6 chain missing", state.lastReport?.networkResult?.detail)
    }
}

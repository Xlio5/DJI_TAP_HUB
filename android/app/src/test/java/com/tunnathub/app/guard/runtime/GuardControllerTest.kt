package com.tunnathub.app.guard.runtime

import com.tunnathub.app.guard.core.CommandResult
import com.tunnathub.app.guard.core.DjiUidResolver
import com.tunnathub.app.guard.core.NetworkControl
import com.tunnathub.app.guard.core.RadioControl
import com.tunnathub.app.guard.model.GuardDesiredState
import com.tunnathub.app.guard.model.GuardRunReport
import com.tunnathub.app.guard.settings.GuardStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.SortedSet
import java.util.TreeSet

class GuardControllerTest {
    @Test
    fun reportTimestampCapturesOperationStart() {
        var now = 100L
        val controller = GuardController(
            FakeStore(GuardDesiredState(false, false)),
            RadioControl {
                now = 999L
                CommandResult.success("radio", "ok")
            },
            RecordingNetwork(),
            FixedUids(),
            clock = { now }
        )

        assertEquals(100L, controller.apply("manual").startedAtEpochMs)
    }

    @Test
    fun everyApplyReloadsDesiredStateAndSavesIndependentResults() {
        val store = FakeStore(GuardDesiredState(false, false))
        val radio = RecordingRadio()
        val network = RecordingNetwork()
        val controller = GuardController(store, radio, network, FixedUids(), clock = { 1234L })

        val first = controller.apply("boot")
        store.desired = GuardDesiredState(true, true)
        network.next = CommandResult.failure("network", 1, "IPv6 failed")
        val second = controller.apply("retry-60")

        assertEquals(listOf(false, true), radio.requests)
        assertEquals(listOf(false, true), network.requests)
        assertTrue(first.radioResult.success)
        assertTrue(first.networkResult.success)
        assertTrue(second.radioResult.success)
        assertFalse(second.networkResult.success)
        assertEquals("retry-60", store.reports.last().trigger)
    }

    private class FakeStore(var desired: GuardDesiredState) : GuardStateStore {
        val reports = mutableListOf<GuardRunReport>()
        override fun loadDesired() = desired
        override fun saveDesired(desired: GuardDesiredState) { this.desired = desired }
        override fun loadLastReport(): GuardRunReport? = reports.lastOrNull()
        override fun saveLastReport(report: GuardRunReport) { reports += report }
    }

    private class RecordingRadio : RadioControl {
        val requests = mutableListOf<Boolean>()
        override fun setDisabled(disabled: Boolean): CommandResult {
            requests += disabled
            return CommandResult.success("radio", "observed")
        }
    }

    private class RecordingNetwork : NetworkControl {
        val requests = mutableListOf<Boolean>()
        var next: CommandResult = CommandResult.success("network", "observed")
        override fun setBlocked(requestedUids: Collection<Int>, blocked: Boolean): CommandResult {
            requests += blocked
            return next
        }
    }

    private class FixedUids : DjiUidResolver {
        override fun resolveUids(): SortedSet<Int> = TreeSet(listOf(0, 1000, 10123))
    }
}

package com.tunnathub.app.guard.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class GuardSchedulerTest {
    @Test
    fun bootPlanContainsImmediateSixtyAndOneEightySecondRuns() {
        assertEquals(
            listOf(
                ScheduledGuardRun("boot", 0L, 0),
                ScheduledGuardRun("retry-60", 60_000L, 60),
                ScheduledGuardRun("retry-180", 180_000L, 180)
            ),
            GuardRetryPlan.bootRuns
        )
    }
}

package com.longbridge.nsh.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiWindowStageTrackerTest {

    @Test
    fun `protects in-flight Stage transition during grace period and minimizes late planar windows once Stage is active`() {
        var nowMs = 10_000L
        val tracker = MultiWindowStageTracker(
            transitionGraceMs = 1_500L,
            dockRestoreDebounceMs = 450L,
            clockMs = { nowMs },
        )

        assertEquals(PlanarStageConflictAction.NONE, tracker.onPlanarWindowStarted())

        // 1. Stage open requested: inside 1500ms grace period
        tracker.onStageOpenRequested()
        assertTrue(tracker.isStageLogicalOpen)
        assertTrue(tracker.isInTransitionGrace)
        assertFalse(tracker.isStageBackgrounded)

        nowMs += 300L
        // Planar window firing onStart mid-transition does NOT kill the opening Stage
        assertEquals(PlanarStageConflictAction.NONE, tracker.onPlanarWindowStarted())
        assertFalse(tracker.shouldRestoreWorkspaceOnDockIntent())

        // 2. Stage Activity enters onStart: active Stage minimizes any intruding planar window
        nowMs += 200L
        tracker.onStageActivityStarted()
        assertTrue(tracker.isStageActivityStarted)
        assertFalse(tracker.isInTransitionGrace)
        assertEquals(PlanarStageConflictAction.MINIMIZE_PLANAR_FOR_ACTIVE_STAGE, tracker.onPlanarWindowStarted())
        assertFalse(tracker.shouldRestoreWorkspaceOnDockIntent())
    }

    @Test
    fun `detects backgrounded Stage wake-up conflict and debounces rapid Dock restore intents`() {
        var nowMs = 50_000L
        val tracker = MultiWindowStageTracker(
            transitionGraceMs = 1_500L,
            dockRestoreDebounceMs = 500L,
            clockMs = { nowMs },
        )

        // Enter Stage -> user presses Home (Stage stops without closing) -> user taps app icon on Dock
        tracker.onStageOpenRequested()
        nowMs += 100L
        tracker.onStageActivityStarted()
        nowMs += 5_000L
        tracker.onStageActivityStopped()

        assertTrue(tracker.isStageLogicalOpen)
        assertFalse(tracker.isStageActivityStarted)
        assertTrue(tracker.isStageBackgrounded)

        // Planar window waking up while Stage sits suspended in background resolves conflict by closing Stage & restoring workspace
        assertEquals(
            PlanarStageConflictAction.CLOSE_BACKGROUNDED_STAGE_AND_RESTORE_WINDOWS,
            tracker.onPlanarWindowStarted(),
        )

        tracker.onStageClosed()
        assertFalse(tracker.isStageLogicalOpen)
        assertEquals(PlanarStageConflictAction.NONE, tracker.onPlanarWindowStarted())

        // Dock restore debounce: first intent passes, second within 200ms is debounced, third after 600ms passes
        assertTrue(tracker.shouldRestoreWorkspaceOnDockIntent())
        nowMs += 200L
        assertFalse(tracker.shouldRestoreWorkspaceOnDockIntent())
        nowMs += 400L
        assertTrue(tracker.shouldRestoreWorkspaceOnDockIntent())
    }
}

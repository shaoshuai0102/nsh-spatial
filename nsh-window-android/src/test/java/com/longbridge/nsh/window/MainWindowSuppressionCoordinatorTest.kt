package com.longbridge.nsh.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainWindowSuppressionCoordinatorTest {

    @Test
    fun `default hideMainWhileOpen false never suppresses or restores main window`() {
        val coordinator = MainWindowSuppressionCoordinator()

        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("inspector", hideMainWhileOpen = false),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)
        assertEquals(0, coordinator.activeSuppressionCount)

        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("inspector"),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)
    }

    @Test
    fun `opens and closes single hideMainWhileOpen window idempotently including async configure flip`() {
        val coordinator = MainWindowSuppressionCoordinator()

        // 1. Mount first without spec (default false), then async configure flips to true
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("canvas3d", hideMainWhileOpen = false),
        )
        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("canvas3d", hideMainWhileOpen = true),
        )
        assertTrue(coordinator.shouldSuppressMainWindow)
        assertTrue(coordinator.isMainHiddenBySuppression)
        assertEquals(setOf("canvas3d"), coordinator.activeSuppressingKeys)

        // Repeated update for the same key is idempotent
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("canvas3d", hideMainWhileOpen = true),
        )

        // Closing restores main once; duplicate close (e.g. closeWindow + onDestroy) is idempotent
        assertEquals(
            MainWindowVisibilityAction.RESTORE_MAIN,
            coordinator.onWindowClosed("canvas3d"),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("canvas3d"),
        )

        // Dynamic flip true -> false while open also restores main cleanly
        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("viewer", hideMainWhileOpen = true),
        )
        assertEquals(
            MainWindowVisibilityAction.RESTORE_MAIN,
            coordinator.onWindowOpenedOrUpdated("viewer", hideMainWhileOpen = false),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
    }

    @Test
    fun `switching consecutively between two hideMainWhileOpen windows keeps main hidden until both close`() {
        val coordinator = MainWindowSuppressionCoordinator()

        // Open A (suppressing) -> minimize main
        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("wall-a", hideMainWhileOpen = true),
        )
        // Open unrelated non-suppressing window -> no-op
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("notes", hideMainWhileOpen = false),
        )
        // Open B (suppressing) while A is still open -> stays hidden without re-minimizing
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("cinema-b", hideMainWhileOpen = true),
        )
        assertEquals(setOf("wall-a", "cinema-b"), coordinator.activeSuppressingKeys)

        // Close A -> B is still open, so main MUST stay hidden
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("wall-a"),
        )
        assertTrue(coordinator.shouldSuppressMainWindow)
        assertTrue(coordinator.isMainHiddenBySuppression)

        // Close non-suppressing window -> no-op
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("notes"),
        )

        // Close B -> last suppressing window closed, restore main
        assertEquals(
            MainWindowVisibilityAction.RESTORE_MAIN,
            coordinator.onWindowClosed("cinema-b"),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)
    }

    @Test
    fun `entering and exiting Stage while hideMainWhileOpen window stays open preserves suppression and restores on final close`() {
        val coordinator = MainWindowSuppressionCoordinator()

        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("cinema-2d", hideMainWhileOpen = true),
        )

        // Enter Full Space Stage directly from the suppressing window
        coordinator.onStageEntered()
        assertTrue(coordinator.isStageActive)
        assertTrue(coordinator.shouldSuppressMainWindow)

        // Exit Stage while cinema-2d is still logically open -> planar restore keeps main hidden
        assertFalse(coordinator.onStageExited())
        assertFalse(coordinator.isStageActive)
        assertTrue(coordinator.shouldSuppressMainWindow)
        assertTrue(coordinator.isMainHiddenBySuppression)

        // Closing cinema-2d afterwards restores main reliably
        assertEquals(
            MainWindowVisibilityAction.RESTORE_MAIN,
            coordinator.onWindowClosed("cinema-2d"),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)
    }

    @Test
    fun `closing hideMainWhileOpen window during Stage never restores main mid-Stage and restores normally on Stage exit`() {
        val coordinator = MainWindowSuppressionCoordinator()

        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("cinema-2d", hideMainWhileOpen = true),
        )
        coordinator.onStageEntered()

        // Suppressing window closes while Stage is active: must NOT restore main behind Stage!
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("cinema-2d"),
        )
        assertFalse(coordinator.shouldSuppressMainWindow)
        assertFalse(coordinator.isMainHiddenBySuppression)

        // Exiting Stage now allows normal full planar workspace (including main) restoration
        assertTrue(coordinator.onStageExited())
        assertFalse(coordinator.isStageActive)
        assertFalse(coordinator.shouldSuppressMainWindow)
    }

    @Test
    fun `system forced destroy recovery restores main and ignores main key or blank keys`() {
        val coordinator = MainWindowSuppressionCoordinator()

        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated(WindowRegistry.MAIN_KEY, hideMainWhileOpen = true),
        )
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowOpenedOrUpdated("   ", hideMainWhileOpen = true),
        )

        assertEquals(
            MainWindowVisibilityAction.MINIMIZE_MAIN,
            coordinator.onWindowOpenedOrUpdated("floating-wall", hideMainWhileOpen = true),
        )

        // System close button triggers Activity.onDestroy -> onWindowClosed restores main immediately
        assertEquals(
            MainWindowVisibilityAction.RESTORE_MAIN,
            coordinator.onWindowClosed("floating-wall"),
        )
        // Subsequent JS-side unmount -> closeWindow is a safe no-op
        assertEquals(
            MainWindowVisibilityAction.NONE,
            coordinator.onWindowClosed("floating-wall"),
        )
    }
}

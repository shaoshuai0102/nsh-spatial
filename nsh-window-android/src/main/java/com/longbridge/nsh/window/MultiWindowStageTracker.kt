package com.longbridge.nsh.window

import android.os.SystemClock

/**
 * Resolution action when a planar 2D workspace window starts or wakes up while an immersive
 * Full Space `Stage` session is logically open.
 */
enum class PlanarStageConflictAction {
    /** No conflict: either no Stage is open, or Stage launch is still inside its initial grace window. */
    NONE,
    /** Stage is actively running in foreground; hide/minimize the intruding planar window. */
    MINIMIZE_PLANAR_FOR_ACTIVE_STAGE,
    /** Stage was backgrounded/suspended (e.g. Home -> Dock re-entry); close stale Stage and restore planar workspace. */
    CLOSE_BACKGROUNDED_STAGE_AND_RESTORE_WINDOWS,
}

/**
 * Arbitrates lifecycle transitions and wake-up conflicts between multi-window planar workspaces and
 * an exclusive immersive Full Space `Stage`.
 *
 * Solves three real-world spatial OS hazards:
 * 1. **Stage entry transition grace period**: when `openStage()` is requested asynchronously, planar
 *    Activities may briefly fire `onStart`/`onResume` before the Stage Activity starts; those events
 *    must not cancel the in-flight Stage transition.
 * 2. **Backgrounded Stage vs. planar re-entry conflict**: if the user suspends an active Stage via
 *    System Home and then re-launches the app from the Dock, the backgrounded Stage must be closed
 *    and all minimized planar workspace windows restored (`CLOSE_BACKGROUNDED_STAGE_AND_RESTORE_WINDOWS`).
 * 3. **Dock restore debounce**: suppresses duplicate back-to-back launcher restore intents delivered
 *    within [dockRestoreDebounceMs].
 */
class MultiWindowStageTracker @JvmOverloads constructor(
    private val transitionGraceMs: Long = DEFAULT_STAGE_TRANSITION_GRACE_MS,
    private val dockRestoreDebounceMs: Long = DEFAULT_DOCK_RESTORE_DEBOUNCE_MS,
    private val clockMs: () -> Long = { SystemClock.uptimeMillis() },
) {
    companion object {
        const val DEFAULT_STAGE_TRANSITION_GRACE_MS: Long = 1_800L
        const val DEFAULT_DOCK_RESTORE_DEBOUNCE_MS: Long = 450L
    }

    private val lock = Any()
    private var stageLogicalOpen: Boolean = false
    private var stageActivityStarted: Boolean = false
    private var stageEverStartedInSession: Boolean = false
    private var stageOpenRequestedAtMs: Long = 0L
    private var lastDockRestoreAtMs: Long = 0L
    private var hasRestoredFromDock: Boolean = false

    val isStageLogicalOpen: Boolean
        get() = synchronized(lock) { stageLogicalOpen }

    val isStageActivityStarted: Boolean
        get() = synchronized(lock) { stageActivityStarted }

    val isInTransitionGrace: Boolean
        get() = synchronized(lock) { isInTransitionGraceLocked(clockMs()) }

    val isStageBackgrounded: Boolean
        get() = synchronized(lock) {
            val now = clockMs()
            stageLogicalOpen && !stageActivityStarted && !isInTransitionGraceLocked(now)
        }

    fun onStageOpenRequested() {
        synchronized(lock) {
            stageLogicalOpen = true
            stageOpenRequestedAtMs = clockMs()
        }
    }

    fun onStageActivityStarted() {
        synchronized(lock) {
            stageLogicalOpen = true
            stageActivityStarted = true
            stageEverStartedInSession = true
        }
    }

    fun onStageActivityStopped() {
        synchronized(lock) {
            stageActivityStarted = false
        }
    }

    fun onStageClosed() {
        synchronized(lock) {
            stageLogicalOpen = false
            stageActivityStarted = false
            stageEverStartedInSession = false
            stageOpenRequestedAtMs = 0L
        }
    }

    /**
     * Evaluates what action to take when a planar workspace `Activity` enters `onStart`.
     */
    fun onPlanarWindowStarted(): PlanarStageConflictAction = synchronized(lock) {
        if (!stageLogicalOpen) {
            return PlanarStageConflictAction.NONE
        }
        if (stageActivityStarted) {
            return PlanarStageConflictAction.MINIMIZE_PLANAR_FOR_ACTIVE_STAGE
        }
        val now = clockMs()
        if (isInTransitionGraceLocked(now)) {
            return PlanarStageConflictAction.NONE
        }
        return PlanarStageConflictAction.CLOSE_BACKGROUNDED_STAGE_AND_RESTORE_WINDOWS
    }

    /**
     * Evaluates whether an incoming launcher/Dock restore intent should restore planar workspace
     * windows right now (debounced by [dockRestoreDebounceMs] and suppressed while a Stage is
     * actively foregrounded or mid-open-transition).
     */
    fun shouldRestoreWorkspaceOnDockIntent(): Boolean = synchronized(lock) {
        val now = clockMs()
        if (stageActivityStarted || isInTransitionGraceLocked(now)) {
            return false
        }
        if (hasRestoredFromDock && (now - lastDockRestoreAtMs) in 0 until dockRestoreDebounceMs) {
            return false
        }
        hasRestoredFromDock = true
        lastDockRestoreAtMs = now
        return true
    }

    private fun isInTransitionGraceLocked(nowMs: Long): Boolean {
        if (!stageLogicalOpen || stageActivityStarted || stageEverStartedInSession) {
            return false
        }
        val elapsed = nowMs - stageOpenRequestedAtMs
        return elapsed in 0..transitionGraceMs
    }
}

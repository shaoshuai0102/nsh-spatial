package com.longbridge.nsh.window

/**
 * Visibility transition advised by [MainWindowSuppressionCoordinator] for the primary workspace
 * window (`"main"`).
 */
enum class MainWindowVisibilityAction {
    /** No visibility transition required for the primary window. */
    NONE,
    /** Temporarily minimize/hide the primary window while suppressing secondary/media windows are open. */
    MINIMIZE_MAIN,
    /** Restore the primary window because all suppressing windows are closed and no Stage is active. */
    RESTORE_MAIN,
}

/**
 * Pure reference-counted state machine coordinating temporary primary-window suppression while one
 * or more secondary/media windows declare `hideMainWhileOpen = true`, while strictly arbitrating
 * exclusivity with an immersive Full Space `Stage`.
 *
 * Key invariants:
 * 1. **Key-deduplicated reference counting**: tracks active suppressing `windowKey`s in a set, so
 *    repeated `openWindow`/`updateWindow` or duplicate `closeWindow` + `onDestroy` notifications
 *    for the same key are strictly idempotent and never underflow or leak.
 * 2. **Multi-window overlap safety**: opening window B (`hideMainWhileOpen = true`) before closing
 *    window A (`hideMainWhileOpen = true`) keeps the primary window hidden without flicker until
 *    every suppressing window has closed.
 * 3. **Stage exclusivity**: while a Full Space `Stage` is active, opening or closing suppressing
 *    windows updates the tracked key set without prematurely restoring the primary window behind
 *    the Stage; when the Stage exits, [onStageExited] reports whether the primary window should
 *    resume normal planar restoration (`true`) or remain suppressed by still-open suppressing
 *    windows (`false`).
 * 4. **Zero regression for default `false`**: windows with `hideMainWhileOpen = false` never
 *    trigger [MainWindowVisibilityAction.MINIMIZE_MAIN] or [MainWindowVisibilityAction.RESTORE_MAIN].
 */
class MainWindowSuppressionCoordinator {

    private val lock = Any()
    private val suppressingKeys = LinkedHashSet<String>()
    private var stageActive: Boolean = false
    private var mainHiddenBySuppression: Boolean = false

    val activeSuppressingKeys: Set<String>
        get() = synchronized(lock) { LinkedHashSet(suppressingKeys) }

    val activeSuppressionCount: Int
        get() = synchronized(lock) { suppressingKeys.size }

    val shouldSuppressMainWindow: Boolean
        get() = synchronized(lock) { suppressingKeys.isNotEmpty() }

    val isMainHiddenBySuppression: Boolean
        get() = synchronized(lock) { mainHiddenBySuppression }

    val isStageActive: Boolean
        get() = synchronized(lock) { stageActive }

    /**
     * Records a secondary/media window opening or updating its `hideMainWhileOpen` flag.
     */
    fun onWindowOpenedOrUpdated(
        windowKey: String,
        hideMainWhileOpen: Boolean,
    ): MainWindowVisibilityAction {
        if (windowKey.isBlank() || windowKey == WindowRegistry.MAIN_KEY) {
            return MainWindowVisibilityAction.NONE
        }
        synchronized(lock) {
            if (hideMainWhileOpen) {
                suppressingKeys.add(windowKey)
                if (stageActive) {
                    return MainWindowVisibilityAction.NONE
                }
                if (!mainHiddenBySuppression) {
                    mainHiddenBySuppression = true
                    return MainWindowVisibilityAction.MINIMIZE_MAIN
                }
                return MainWindowVisibilityAction.NONE
            } else {
                val removed = suppressingKeys.remove(windowKey)
                if (!removed) {
                    return MainWindowVisibilityAction.NONE
                }
                if (suppressingKeys.isEmpty()) {
                    if (stageActive) {
                        mainHiddenBySuppression = false
                        return MainWindowVisibilityAction.NONE
                    }
                    if (mainHiddenBySuppression) {
                        mainHiddenBySuppression = false
                        return MainWindowVisibilityAction.RESTORE_MAIN
                    }
                }
                return MainWindowVisibilityAction.NONE
            }
        }
    }

    /**
     * Records a secondary/media window closing (either via `WindowRegistry.onRootRemoved` /
     * `PlatformWindowDriver.closeWindow` or via system-initiated `Activity.onDestroy`).
     */
    fun onWindowClosed(windowKey: String): MainWindowVisibilityAction {
        if (windowKey.isBlank() || windowKey == WindowRegistry.MAIN_KEY) {
            return MainWindowVisibilityAction.NONE
        }
        synchronized(lock) {
            val removed = suppressingKeys.remove(windowKey)
            if (!removed) {
                return MainWindowVisibilityAction.NONE
            }
            if (suppressingKeys.isNotEmpty()) {
                return MainWindowVisibilityAction.NONE
            }
            if (stageActive) {
                mainHiddenBySuppression = false
                return MainWindowVisibilityAction.NONE
            }
            if (mainHiddenBySuppression) {
                mainHiddenBySuppression = false
                return MainWindowVisibilityAction.RESTORE_MAIN
            }
            return MainWindowVisibilityAction.NONE
        }
    }

    /**
     * Marks entry into an exclusive Full Space `Stage`. Suppressing keys remain tracked so normal
     * planar restoration resumes accurately upon [onStageExited].
     */
    fun onStageEntered() {
        synchronized(lock) {
            stageActive = true
        }
    }

    /**
     * Marks exit from an exclusive Full Space `Stage`.
     *
     * @return `true` if the primary window should be restored alongside normal planar windows
     *         (no `hideMainWhileOpen` window remains active); `false` if at least one
     *         `hideMainWhileOpen` window is still active and should keep the primary window hidden.
     */
    fun onStageExited(): Boolean = synchronized(lock) {
        stageActive = false
        if (suppressingKeys.isEmpty()) {
            mainHiddenBySuppression = false
            true
        } else {
            mainHiddenBySuppression = true
            false
        }
    }

    /**
     * Notes that the primary window was explicitly restored/focused by user action or fallback
     * safety recovery, clearing [isMainHiddenBySuppression] without discarding tracked keys.
     */
    fun onMainWindowRestoredExternally() {
        synchronized(lock) {
            mainHiddenBySuppression = false
        }
    }

    fun reset() {
        synchronized(lock) {
            suppressingKeys.clear()
            stageActive = false
            mainHiddenBySuppression = false
        }
    }
}

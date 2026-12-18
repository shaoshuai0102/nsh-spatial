package io.nsh.spatial.pico

internal enum class CompanionShowAction {
    /** Container instance already exists in PICO OS; restore visibility without recreating. */
    RESTORE_EXISTING,
    /** Container has not been created yet (or was closed); open directly without calling restore. */
    OPEN_NEW,
}

internal enum class CompanionHideAction {
    /** Container is live (or potentially live); minimize/hide it safely. */
    MINIMIZE_OR_CLOSE,
    /** Container is absent; no-op without issuing failing SDK container calls. */
    SKIP_ABSENT,
}

/**
 * Pure state tracker and launch-path arbiter for PICO companion `WindowContainer`s.
 *
 * Prevents first-open `IllegalStateException: There is no matched window` log spam in
 * `SpatialPack_SpatialContainer` by combining live SDK container presence probes with local
 * open/close bookkeeping.
 */
internal class PicoCompanionWindowTracker {

    private data class CompanionKey(
        val containerId: String,
        val tag: String?,
    )

    private val lock = Any()
    private val openedKeys = LinkedHashSet<CompanionKey>()

    fun resolveShowAction(
        containerId: String,
        tag: String?,
        sdkPresence: PicoSdkContainerCompat.ContainerPresence,
    ): CompanionShowAction = synchronized(lock) {
        val key = CompanionKey(containerId, tag)
        when (sdkPresence) {
            PicoSdkContainerCompat.ContainerPresence.PRESENT -> CompanionShowAction.RESTORE_EXISTING
            PicoSdkContainerCompat.ContainerPresence.ABSENT -> {
                openedKeys.remove(key)
                CompanionShowAction.OPEN_NEW
            }
            PicoSdkContainerCompat.ContainerPresence.UNKNOWN -> {
                if (openedKeys.contains(key)) {
                    CompanionShowAction.RESTORE_EXISTING
                } else {
                    CompanionShowAction.OPEN_NEW
                }
            }
        }
    }

    fun resolveHideAction(
        containerId: String,
        tag: String?,
        sdkPresence: PicoSdkContainerCompat.ContainerPresence,
    ): CompanionHideAction = synchronized(lock) {
        val key = CompanionKey(containerId, tag)
        when (sdkPresence) {
            PicoSdkContainerCompat.ContainerPresence.PRESENT -> CompanionHideAction.MINIMIZE_OR_CLOSE
            PicoSdkContainerCompat.ContainerPresence.ABSENT -> {
                openedKeys.remove(key)
                CompanionHideAction.SKIP_ABSENT
            }
            PicoSdkContainerCompat.ContainerPresence.UNKNOWN -> {
                if (openedKeys.contains(key)) {
                    CompanionHideAction.MINIMIZE_OR_CLOSE
                } else {
                    CompanionHideAction.SKIP_ABSENT
                }
            }
        }
    }

    fun markOpened(containerId: String, tag: String?) {
        if (containerId.isBlank()) return
        synchronized(lock) {
            openedKeys.add(CompanionKey(containerId, tag))
        }
    }

    fun markClosed(containerId: String, tag: String?) {
        if (containerId.isBlank()) return
        synchronized(lock) {
            openedKeys.remove(CompanionKey(containerId, tag))
        }
    }

    fun markContainerClosedAllTags(containerId: String) {
        if (containerId.isBlank()) return
        synchronized(lock) {
            openedKeys.removeAll { it.containerId == containerId }
        }
    }

    fun hasLocalRecord(containerId: String, tag: String?): Boolean = synchronized(lock) {
        openedKeys.contains(CompanionKey(containerId, tag))
    }

    fun clear() {
        synchronized(lock) {
            openedKeys.clear()
        }
    }
}

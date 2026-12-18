package com.longbridge.nsh.window

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pure Android multi-window registry implementing upstream NSH's `docs/dev/window-model.md`
 * contract (`longbridge/nsh` `nsh-platform-android` 1:1 prototype).
 *
 * Key invariants:
 * 1. Recognizes both platform-neutral (`nsh:app-window:<key>`, `nsh:app-media-window:<key>`) and
 *    spatial-compatible (`nsh:window:<key>`, `nsh:media-window:<key>`) modal root tags;
 * 2. Eliminates async `configure` vs `mount` races: [declareWindowSpec] indexes specs by exact `key`
 *    and synchronously refreshes any already-mounted [WindowDescriptor] with the same `key`
 *    (firing [Listener.onWindowUpdated] and [PlatformWindowDriver.updateWindow]);
 * 3. Supports arbitrary `N` concurrent secondary/media windows by default, only evicting same-role
 *    siblings when `descriptor.singletonRoleSlot == true`.
 */
class WindowRegistry {

    interface Listener {
        fun onWindowOpened(descriptor: WindowDescriptor) {}
        fun onWindowUpdated(descriptor: WindowDescriptor) {}
        fun onWindowClosed(descriptor: WindowDescriptor) {}
        fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {}
    }

    internal data class ParsedTag(
        val key: String,
        val defaultRole: WindowRole,
    )

    companion object {
        const val MAIN_KEY: String = "main"
        const val APP_WINDOW_PREFIX: String = "nsh:app-window:"
        const val WINDOW_PREFIX: String = "nsh:window:"
        const val APP_MEDIA_WINDOW_PREFIX: String = "nsh:app-media-window:"
        const val MEDIA_PREFIX: String = "nsh:media-window:"

        @JvmStatic
        fun isWindowTag(tag: String?): Boolean {
            if (tag.isNullOrEmpty()) return false
            return tag.startsWith(APP_WINDOW_PREFIX) ||
                tag.startsWith(WINDOW_PREFIX) ||
                tag.startsWith(APP_MEDIA_WINDOW_PREFIX) ||
                tag.startsWith(MEDIA_PREFIX)
        }

        internal fun parseTag(tag: String?, fallbackNodeId: Int): ParsedTag? {
            if (tag.isNullOrEmpty()) return null
            return when {
                tag.startsWith(APP_MEDIA_WINDOW_PREFIX) -> ParsedTag(
                    key = tag.removePrefix(APP_MEDIA_WINDOW_PREFIX).ifBlank { "media-$fallbackNodeId" },
                    defaultRole = WindowRole.MEDIA_PANEL,
                )
                tag.startsWith(MEDIA_PREFIX) -> ParsedTag(
                    key = tag.removePrefix(MEDIA_PREFIX).ifBlank { "media-$fallbackNodeId" },
                    defaultRole = WindowRole.MEDIA_PANEL,
                )
                tag.startsWith(APP_WINDOW_PREFIX) -> ParsedTag(
                    key = tag.removePrefix(APP_WINDOW_PREFIX).ifBlank { "win-$fallbackNodeId" },
                    defaultRole = WindowRole.SECONDARY,
                )
                tag.startsWith(WINDOW_PREFIX) -> ParsedTag(
                    key = tag.removePrefix(WINDOW_PREFIX).ifBlank { "win-$fallbackNodeId" },
                    defaultRole = WindowRole.SECONDARY,
                )
                else -> null
            }
        }

        private fun isStandaloneWindowRole(role: WindowRole): Boolean =
            role == WindowRole.SECONDARY || role == WindowRole.MEDIA_PANEL
    }

    private val lock = Any()
    private val specsByKey = LinkedHashMap<String, WindowSpec>()
    private val windowsByNodeId = LinkedHashMap<Int, WindowDescriptor>()
    private val activeWindows = ArrayList<WindowDescriptor>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile
    var driver: PlatformWindowDriver? = null

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun findSpec(key: String): WindowSpec? = synchronized(lock) {
        specsByKey[key]
    }

    fun findByKey(windowKey: String): WindowDescriptor? = synchronized(lock) {
        activeWindows.lastOrNull { it.windowKey == windowKey }
    }

    fun findByNodeId(rootNodeId: Int): WindowDescriptor? = synchronized(lock) {
        windowsByNodeId[rootNodeId]
    }

    fun activeWindowsSnapshot(): List<WindowDescriptor> = synchronized(lock) {
        ArrayList(activeWindows)
    }

    fun windowsByNodeIdSnapshot(): Map<Int, WindowDescriptor> = synchronized(lock) {
        LinkedHashMap(windowsByNodeId)
    }

    fun isWindowCapturingDirectionalInput(windowKey: String?): Boolean {
        if (windowKey.isNullOrBlank()) return false
        return synchronized(lock) {
            activeWindows.lastOrNull { it.windowKey == windowKey }?.capturesDirectionalInput
                ?: specsByKey[windowKey]?.capturesDirectionalInput
                ?: false
        }
    }

    fun ensureMainRoot(rootNodeId: Int = 1): WindowDescriptor {
        synchronized(lock) {
            windowsByNodeId[rootNodeId]?.let { return it }
            val spec = specsByKey[MAIN_KEY]
            val main = WindowDescriptor(
                windowKey = MAIN_KEY,
                rootNodeId = rootNodeId,
                role = WindowRole.MAIN,
                title = spec?.title,
                defaultWidthDp = spec?.defaultWidthDp ?: WindowDefaults.MAIN_WIDTH_DP,
                defaultHeightDp = spec?.defaultHeightDp ?: WindowDefaults.MAIN_HEIGHT_DP,
                frostedGlass = spec?.frostedGlass ?: true,
                closeOnEscape = false,
                ownerRootId = rootNodeId,
                capturesDirectionalInput = spec?.capturesDirectionalInput ?: false,
                singletonRoleSlot = false,
                placement = WindowPlacementPolicy.DEFAULT,
                anchorOffsetDp = 0f,
                hideMainWhileOpen = false,
            )
            windowsByNodeId[rootNodeId] = main
            activeWindows.add(main)
            return main
        }
    }

    fun declareWindowSpec(spec: WindowSpec) {
        val updatedDescriptors = ArrayList<Pair<WindowDescriptor, WindowDescriptor>>(2)
        val evictedPairs = ArrayList<Pair<WindowDescriptor, WindowDescriptor>>(2)

        synchronized(lock) {
            specsByKey[spec.key] = spec
            for (i in activeWindows.indices) {
                val existing = activeWindows[i]
                if (existing.windowKey != spec.key) continue
                val refreshed = existing.copy(
                    role = if (existing.role == WindowRole.MAIN) WindowRole.MAIN else spec.role,
                    title = spec.title ?: existing.title,
                    defaultWidthDp = spec.defaultWidthDp,
                    defaultHeightDp = spec.defaultHeightDp,
                    frostedGlass = spec.frostedGlass,
                    capturesDirectionalInput = spec.capturesDirectionalInput,
                    singletonRoleSlot = if (existing.role == WindowRole.MAIN) false else spec.singletonRoleSlot,
                    placement = spec.placement,
                    anchorOffsetDp = spec.anchorOffsetDp,
                    hideMainWhileOpen = if (existing.role == WindowRole.MAIN) false else spec.hideMainWhileOpen,
                )
                if (refreshed != existing) {
                    activeWindows[i] = refreshed
                    windowsByNodeId[existing.rootNodeId] = refreshed
                    updatedDescriptors.add(existing to refreshed)
                }
            }
            for ((_, refreshed) in updatedDescriptors) {
                if (refreshed.singletonRoleSlot && isStandaloneWindowRole(refreshed.role)) {
                    evictSameRoleSiblingsLocked(refreshed, evictedPairs)
                }
            }
        }

        dispatchEvictions(evictedPairs)
        val currentDriver = driver
        for ((previous, refreshed) in updatedDescriptors) {
            if (previous.role != refreshed.role) {
                if (isStandaloneWindowRole(previous.role)) {
                    currentDriver?.closeWindow(previous)
                }
                if (isStandaloneWindowRole(refreshed.role)) {
                    currentDriver?.openWindow(refreshed)
                }
            } else if (isStandaloneWindowRole(refreshed.role)) {
                currentDriver?.updateWindow(refreshed)
            }
            for (l in listeners) {
                l.onWindowUpdated(refreshed)
            }
        }
    }

    @JvmOverloads
    fun onModalRootMounted(
        nodeId: Int,
        nativeId: String?,
        testId: String? = null,
        presentation: Int = 0,
        closeOnEscape: Boolean = true,
        ownerRootId: Int = 1,
    ): WindowDescriptor {
        var opened: WindowDescriptor? = null
        var updated: WindowDescriptor? = null
        var closedPreviousRole: WindowDescriptor? = null
        val evictedPairs = ArrayList<Pair<WindowDescriptor, WindowDescriptor>>(2)
        val resolved: WindowDescriptor

        synchronized(lock) {
            val tag = selectEffectiveTag(nativeId, testId)
            resolved = resolveDescriptorLocked(nodeId, tag, presentation, closeOnEscape, ownerRootId)
            if (resolved.singletonRoleSlot && isStandaloneWindowRole(resolved.role)) {
                evictSameRoleSiblingsLocked(resolved, evictedPairs)
            }
            val previous = windowsByNodeId.put(nodeId, resolved)
            if (previous == null) {
                activeWindows.add(resolved)
                opened = resolved
            } else if (previous != resolved) {
                val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
                if (idx >= 0) activeWindows[idx] = resolved else activeWindows.add(resolved)
                if (previous.role != resolved.role || previous.windowKey != resolved.windowKey) {
                    if (isStandaloneWindowRole(previous.role)) {
                        closedPreviousRole = previous
                    }
                    opened = resolved
                } else {
                    updated = resolved
                }
            }
        }

        dispatchEvictions(evictedPairs)
        val currentDriver = driver
        closedPreviousRole?.let { prev ->
            currentDriver?.closeWindow(prev)
            for (l in listeners) l.onWindowClosed(prev)
        }
        opened?.let { desc ->
            if (isStandaloneWindowRole(desc.role)) {
                currentDriver?.openWindow(desc)
            }
            for (l in listeners) l.onWindowOpened(desc)
        }
        updated?.let { desc ->
            if (isStandaloneWindowRole(desc.role)) {
                currentDriver?.updateWindow(desc)
            }
            for (l in listeners) l.onWindowUpdated(desc)
        }
        return resolved
    }

    fun onModalPropsUpdated(nodeId: Int, nativeId: String?): WindowDescriptor? {
        var opened: WindowDescriptor? = null
        var updated: WindowDescriptor? = null
        var closedPreviousRole: WindowDescriptor? = null
        val evictedPairs = ArrayList<Pair<WindowDescriptor, WindowDescriptor>>(2)
        val result: WindowDescriptor

        synchronized(lock) {
            val existing = windowsByNodeId[nodeId] ?: return null
            // Do not demote an already-promoted standalone window if the outer <Modal> receives an
            // untagged VIEW_PROPS refresh after a child <View nativeID="nsh:app-window:..."> tagged it.
            if (isStandaloneWindowRole(existing.role) && !isWindowTag(nativeId)) {
                return existing
            }
            val candidate = resolveDescriptorLocked(
                nodeId = nodeId,
                nativeId = nativeId,
                presentation = 0,
                closeOnEscape = existing.closeOnEscape,
                ownerRootId = existing.ownerRootId,
            )
            result = candidate
            if (candidate == existing) return existing

            if (candidate.singletonRoleSlot && isStandaloneWindowRole(candidate.role)) {
                evictSameRoleSiblingsLocked(candidate, evictedPairs)
            }
            windowsByNodeId[nodeId] = candidate
            val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
            if (idx >= 0) activeWindows[idx] = candidate else activeWindows.add(candidate)

            if (existing.role != candidate.role || existing.windowKey != candidate.windowKey) {
                if (isStandaloneWindowRole(existing.role)) {
                    closedPreviousRole = existing
                }
                opened = candidate
            } else {
                updated = candidate
            }
        }

        dispatchEvictions(evictedPairs)
        val currentDriver = driver
        closedPreviousRole?.let { prev ->
            currentDriver?.closeWindow(prev)
            for (l in listeners) l.onWindowClosed(prev)
        }
        opened?.let { desc ->
            if (isStandaloneWindowRole(desc.role)) {
                currentDriver?.openWindow(desc)
            }
            for (l in listeners) l.onWindowOpened(desc)
        }
        updated?.let { desc ->
            if (isStandaloneWindowRole(desc.role)) {
                currentDriver?.updateWindow(desc)
            }
            for (l in listeners) l.onWindowUpdated(desc)
        }
        return result
    }

    fun onModalConfigUpdated(nodeId: Int, presentation: Int, closeOnEscape: Boolean): WindowDescriptor? {
        var updated: WindowDescriptor? = null
        synchronized(lock) {
            val existing = windowsByNodeId[nodeId] ?: return null
            val candidate = existing.copy(closeOnEscape = closeOnEscape)
            if (candidate == existing) return existing
            windowsByNodeId[nodeId] = candidate
            val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
            if (idx >= 0) activeWindows[idx] = candidate
            updated = candidate
        }
        updated?.let { desc ->
            if (isStandaloneWindowRole(desc.role)) {
                driver?.updateWindow(desc)
            }
            for (l in listeners) l.onWindowUpdated(desc)
        }
        return updated
    }

    fun onRootRemoved(nodeId: Int): WindowDescriptor? {
        val removed = synchronized(lock) {
            val desc = windowsByNodeId.remove(nodeId) ?: return null
            activeWindows.removeAll { it.rootNodeId == nodeId }
            desc
        }
        if (isStandaloneWindowRole(removed.role)) {
            driver?.closeWindow(removed)
        }
        for (l in listeners) {
            l.onWindowClosed(removed)
        }
        return removed
    }

    private fun selectEffectiveTag(nativeId: String?, testId: String?): String? = when {
        isWindowTag(nativeId) -> nativeId
        isWindowTag(testId) -> testId
        else -> nativeId ?: testId
    }

    private fun evictSameRoleSiblingsLocked(
        replacement: WindowDescriptor,
        outEvicted: MutableList<Pair<WindowDescriptor, WindowDescriptor>>,
    ) {
        val victims = activeWindows.filter {
            it.role == replacement.role &&
                it.windowKey != replacement.windowKey &&
                it.rootNodeId != replacement.rootNodeId
        }
        for (victim in victims) {
            windowsByNodeId.remove(victim.rootNodeId)
            activeWindows.removeAll { it.rootNodeId == victim.rootNodeId }
            outEvicted.add(victim to replacement)
        }
    }

    private fun dispatchEvictions(evictedPairs: List<Pair<WindowDescriptor, WindowDescriptor>>) {
        if (evictedPairs.isEmpty()) return
        val currentDriver = driver
        for ((evicted, replacement) in evictedPairs) {
            for (l in listeners) {
                l.onSingletonSiblingEvicted(evicted, replacement)
            }
            if (isStandaloneWindowRole(evicted.role)) {
                currentDriver?.closeWindow(evicted)
            }
            for (l in listeners) {
                l.onWindowClosed(evicted)
            }
        }
    }

    private fun resolveDescriptorLocked(
        nodeId: Int,
        nativeId: String?,
        @Suppress("UNUSED_PARAMETER") presentation: Int,
        closeOnEscape: Boolean,
        ownerRootId: Int,
    ): WindowDescriptor {
        val parsed = parseTag(nativeId, nodeId)
        if (parsed != null) {
            val spec = specsByKey[parsed.key]
            val role = spec?.role ?: parsed.defaultRole
            return WindowDescriptor(
                windowKey = parsed.key,
                rootNodeId = nodeId,
                role = role,
                title = spec?.title,
                defaultWidthDp = spec?.defaultWidthDp ?: WindowDefaults.defaultWidthForRole(role),
                defaultHeightDp = spec?.defaultHeightDp ?: WindowDefaults.defaultHeightForRole(role),
                frostedGlass = spec?.frostedGlass ?: (role != WindowRole.MEDIA_PANEL && role != WindowRole.POPUP),
                closeOnEscape = closeOnEscape,
                ownerRootId = ownerRootId,
                capturesDirectionalInput = spec?.capturesDirectionalInput ?: false,
                singletonRoleSlot = spec?.singletonRoleSlot ?: false,
                placement = spec?.placement ?: if (role == WindowRole.SECONDARY) {
                    WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT
                } else {
                    WindowPlacementPolicy.DEFAULT
                },
                anchorOffsetDp = spec?.anchorOffsetDp ?: WindowDefaults.ANCHOR_OFFSET_DP,
                hideMainWhileOpen = if (role == WindowRole.MAIN) false else (spec?.hideMainWhileOpen ?: false),
            )
        }
        return WindowDescriptor(
            windowKey = "popup-$nodeId",
            rootNodeId = nodeId,
            role = WindowRole.POPUP,
            defaultWidthDp = WindowDefaults.POPUP_WIDTH_DP,
            defaultHeightDp = WindowDefaults.POPUP_HEIGHT_DP,
            frostedGlass = false,
            closeOnEscape = closeOnEscape,
            ownerRootId = ownerRootId,
            capturesDirectionalInput = false,
            singletonRoleSlot = false,
            placement = WindowPlacementPolicy.DEFAULT,
            anchorOffsetDp = 0f,
            hideMainWhileOpen = false,
        )
    }
}

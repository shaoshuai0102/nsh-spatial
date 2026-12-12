package com.longbridge.nsh.compose.window

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.longbridge.nsh.compose.tree.NodeState

/**
 * Role of an independent window root managed by [AppWindowHost].
 *
 * Aligns directly with upstream NSH's window model (`docs/dev/window-model.md`):
 * - An invisible **app host** owns the single JS context, reactive graph, and quit policy;
 * - Every visible window owns an independent root node tree, viewport dimensions, and close lifecycle;
 * - `"main"` is simply the conventional first window (`rootNodeId = 1`), not a privileged engine owner.
 */
enum class WindowRole {
    /** Conventional primary window (`rootNodeId = 1`). */
    MAIN,
    /** Independent movable/resizable secondary spatial window (e.g. Detail, Actor, Queue). */
    SECONDARY,
    /** Borderless 2D media/cinema window (`enableMaterialBackground = false`). */
    MEDIA_PANEL,
    /** Lightweight transient popup/popover anchored over a parent window (`SpatialPopup` / `Dialog`). */
    POPUP,
}

data class WindowDescriptor(
    val windowKey: String,
    val rootNodeId: Int,
    val role: WindowRole,
    val title: String? = null,
    val defaultWidthDp: Float = 1280f,
    val defaultHeightDp: Float = 800f,
    val frostedGlass: Boolean = true,
    val closeOnEscape: Boolean = true,
    val ownerRootId: Int = 1,
)

/**
 * Vendor-neutral multi-window registry for Android (`longbridge/nsh#5013` design implementation).
 *
 * Maps NSH's primary root and secondary modal/window roots to equal first-class [WindowDescriptor]s:
 * - Standard transient `<Modal>` defaults to [WindowRole.POPUP];
 * - A `<Modal>` tagged with `nativeID = "nsh:window:<key>"` (or registered via `window.configure` host
 *   metadata from `<SpatialWindow>`) promotes cleanly into an independent [WindowRole.SECONDARY] or
 *   [WindowRole.MEDIA_PANEL] window backed by its own `Activity` / `WindowContainer`!
 * - Each window reports its own live `dp` dimensions independently (`Native.resize` for `MAIN`,
 *   `Native.rootSize` for secondary roots) and dispatches `REQUEST_CLOSE` on user close without
 *   terminating the running JS engine.
 */
class AppWindowHost {

    interface Listener {
        fun onWindowOpened(descriptor: WindowDescriptor) {}
        fun onWindowClosed(descriptor: WindowDescriptor) {}
    }

    companion object {
        const val MAIN_KEY = "main"
        const val WINDOW_PREFIX = "nsh:window:"
        const val MEDIA_PREFIX = "nsh:media-window:"
        const val DEFAULT_MAIN_WIDTH_DP = 1240f
        const val DEFAULT_MAIN_HEIGHT_DP = 780f
        const val DEFAULT_SECONDARY_WIDTH_DP = 620f
        const val DEFAULT_SECONDARY_HEIGHT_DP = 780f
        const val DEFAULT_MEDIA_WIDTH_DP = 1440f
        const val DEFAULT_MEDIA_HEIGHT_DP = 810f
    }

    /** Pending metadata pre-declared by TSX `<SpatialWindow id="...">` before the modal root mounts. */
    data class WindowSpec(
        val key: String,
        val role: WindowRole = WindowRole.SECONDARY,
        val title: String? = null,
        val defaultWidthDp: Float = DEFAULT_SECONDARY_WIDTH_DP,
        val defaultHeightDp: Float = DEFAULT_SECONDARY_HEIGHT_DP,
        val frostedGlass: Boolean = true,
    )

    private val specsByKey = ConcurrentMap<String, WindowSpec>()
    @Volatile
    private var lastDeclaredSecondarySpec: WindowSpec? = null
    @Volatile
    private var lastDeclaredMediaSpec: WindowSpec? = null
    val windowsByNodeId = mutableStateMapOf<Int, WindowDescriptor>()
    val activeWindows = mutableStateListOf<WindowDescriptor>()

    var listener: Listener? = null

    fun declareWindowSpec(spec: WindowSpec) {
        specsByKey.put(spec.key, spec)
        when (spec.role) {
            WindowRole.SECONDARY -> lastDeclaredSecondarySpec = spec
            WindowRole.MEDIA_PANEL -> lastDeclaredMediaSpec = spec
            else -> {}
        }
        // Also propagate updated dimensions/title to any already-mounted window descriptor with the same key.
        val idx = activeWindows.indexOfFirst { it.windowKey == spec.key }
        if (idx >= 0) {
            val existing = activeWindows[idx]
            val refreshed = existing.copy(
                title = spec.title ?: existing.title,
                defaultWidthDp = spec.defaultWidthDp,
                defaultHeightDp = spec.defaultHeightDp,
                frostedGlass = spec.frostedGlass,
            )
            if (refreshed != existing) {
                activeWindows[idx] = refreshed
                windowsByNodeId[existing.rootNodeId] = refreshed
            }
        }
    }

    fun findSpec(key: String): WindowSpec? = specsByKey.get(key)

    fun latestSpecForRole(role: WindowRole): WindowSpec? = when (role) {
        WindowRole.SECONDARY -> activeWindows.lastOrNull { it.role == WindowRole.SECONDARY }?.let {
            specsByKey.get(it.windowKey) ?: WindowSpec(
                key = it.windowKey,
                role = it.role,
                title = it.title,
                defaultWidthDp = it.defaultWidthDp,
                defaultHeightDp = it.defaultHeightDp,
                frostedGlass = it.frostedGlass,
            )
        } ?: lastDeclaredSecondarySpec
        WindowRole.MEDIA_PANEL -> activeWindows.lastOrNull { it.role == WindowRole.MEDIA_PANEL }?.let {
            specsByKey.get(it.windowKey) ?: WindowSpec(
                key = it.windowKey,
                role = it.role,
                title = it.title,
                defaultWidthDp = it.defaultWidthDp,
                defaultHeightDp = it.defaultHeightDp,
                frostedGlass = it.frostedGlass,
            )
        } ?: lastDeclaredMediaSpec
        else -> null
    }

    fun ensureMainRoot(rootNodeId: Int) {
        if (windowsByNodeId.containsKey(rootNodeId)) return
        val main = WindowDescriptor(
            windowKey = MAIN_KEY,
            rootNodeId = rootNodeId,
            role = WindowRole.MAIN,
            defaultWidthDp = DEFAULT_MAIN_WIDTH_DP,
            defaultHeightDp = DEFAULT_MAIN_HEIGHT_DP,
            frostedGlass = true,
            closeOnEscape = false,
        )
        windowsByNodeId[rootNodeId] = main
        activeWindows.add(main)
    }

    fun onModalRootMounted(nodeId: Int, node: NodeState, ownerRootId: Int = 1) {
        val tag = node.nativeId ?: node.testId
        val descriptor = resolveDescriptor(nodeId, tag, node.modalPresentation, node.modalCloseOnEscape, ownerRootId)
        val previous = windowsByNodeId.put(nodeId, descriptor)
        if (previous == null) {
            activeWindows.add(descriptor)
            listener?.onWindowOpened(descriptor)
        } else if (previous != descriptor) {
            val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
            if (idx >= 0) activeWindows[idx] = descriptor
            if (previous.role != descriptor.role || previous.windowKey != descriptor.windowKey) {
                listener?.onWindowOpened(descriptor)
            }
        }
    }

    fun onModalPropsUpdated(nodeId: Int, nativeId: String?) {
        val existing = windowsByNodeId[nodeId] ?: return
        val updated = resolveDescriptor(nodeId, nativeId, 0, existing.closeOnEscape, existing.ownerRootId)
        if (updated != existing) {
            windowsByNodeId[nodeId] = updated
            val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
            if (idx >= 0) activeWindows[idx] = updated
            if (existing.role != updated.role || existing.windowKey != updated.windowKey) {
                listener?.onWindowOpened(updated)
            }
        }
    }

    fun onModalConfigUpdated(nodeId: Int, presentation: Int, closeOnEscape: Boolean) {
        val existing = windowsByNodeId[nodeId] ?: return
        val updated = existing.copy(closeOnEscape = closeOnEscape)
        if (updated != existing) {
            windowsByNodeId[nodeId] = updated
            val idx = activeWindows.indexOfFirst { it.rootNodeId == nodeId }
            if (idx >= 0) activeWindows[idx] = updated
        }
    }

    fun onRootRemoved(nodeId: Int) {
        val removed = windowsByNodeId.remove(nodeId) ?: return
        activeWindows.removeAll { it.rootNodeId == nodeId }
        listener?.onWindowClosed(removed)
    }

    fun findByKey(windowKey: String): WindowDescriptor? =
        activeWindows.lastOrNull { it.windowKey == windowKey }

    private fun resolveDescriptor(
        nodeId: Int,
        nativeId: String?,
        presentation: Int,
        closeOnEscape: Boolean,
        ownerRootId: Int,
    ): WindowDescriptor {
        if (nativeId != null && nativeId.startsWith(MEDIA_PREFIX)) {
            val key = nativeId.removePrefix(MEDIA_PREFIX).ifBlank { "media-$nodeId" }
            val spec = specsByKey.get(key)
            return WindowDescriptor(
                windowKey = key,
                rootNodeId = nodeId,
                role = WindowRole.MEDIA_PANEL,
                title = spec?.title,
                defaultWidthDp = spec?.defaultWidthDp ?: 1440f,
                defaultHeightDp = spec?.defaultHeightDp ?: 810f,
                frostedGlass = false,
                closeOnEscape = closeOnEscape,
                ownerRootId = ownerRootId,
            )
        }
        if (nativeId != null && nativeId.startsWith(WINDOW_PREFIX)) {
            val key = nativeId.removePrefix(WINDOW_PREFIX).ifBlank { "win-$nodeId" }
            val spec = specsByKey.get(key)
            return WindowDescriptor(
                windowKey = key,
                rootNodeId = nodeId,
                role = spec?.role ?: WindowRole.SECONDARY,
                title = spec?.title,
                defaultWidthDp = spec?.defaultWidthDp ?: DEFAULT_SECONDARY_WIDTH_DP,
                defaultHeightDp = spec?.defaultHeightDp ?: DEFAULT_SECONDARY_HEIGHT_DP,
                frostedGlass = spec?.frostedGlass ?: true,
                closeOnEscape = closeOnEscape,
                ownerRootId = ownerRootId,
            )
        }
        return WindowDescriptor(
            windowKey = "popup-$nodeId",
            rootNodeId = nodeId,
            role = WindowRole.POPUP,
            defaultWidthDp = 640f,
            defaultHeightDp = 520f,
            frostedGlass = false,
            closeOnEscape = closeOnEscape,
            ownerRootId = ownerRootId,
        )
    }

    private class ConcurrentMap<K, V> {
        private val map = java.util.concurrent.ConcurrentHashMap<K, V>()
        fun put(k: K, v: V) { map[k] = v }
        fun get(k: K): V? = map[k]
    }
}

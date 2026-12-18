package com.longbridge.nsh.compose.window

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.longbridge.nsh.compose.tree.NodeState
import com.longbridge.nsh.window.WindowDefaults
import com.longbridge.nsh.window.WindowRegistry
import com.longbridge.nsh.window.WindowSpec as KernelWindowSpec

typealias WindowRole = com.longbridge.nsh.window.WindowRole
typealias WindowPlacementPolicy = com.longbridge.nsh.window.WindowPlacementPolicy
typealias WindowDescriptor = com.longbridge.nsh.window.WindowDescriptor

/**
 * Compose reactive bridge over `:nsh-window-android`'s pure Android [WindowRegistry].
 *
 * Preserves 100% source compatibility for existing `:nsh-compose-renderer` consumers while
 * delegating all window tag parsing, async `configure` spec resolution, and multi-window slot
 * policies to [WindowRegistry] and mirroring live changes into Compose `SnapshotState` collections.
 */
class AppWindowHost(
    val registry: WindowRegistry = WindowRegistry(),
) {

    interface Listener {
        fun onWindowOpened(descriptor: WindowDescriptor) {}
        fun onWindowUpdated(descriptor: WindowDescriptor) {}
        fun onWindowClosed(descriptor: WindowDescriptor) {}
        fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {}
    }

    companion object {
        const val MAIN_KEY: String = WindowRegistry.MAIN_KEY
        const val APP_WINDOW_PREFIX: String = WindowRegistry.APP_WINDOW_PREFIX
        const val WINDOW_PREFIX: String = WindowRegistry.WINDOW_PREFIX
        const val APP_MEDIA_WINDOW_PREFIX: String = WindowRegistry.APP_MEDIA_WINDOW_PREFIX
        const val MEDIA_PREFIX: String = WindowRegistry.MEDIA_PREFIX
        const val DEFAULT_MAIN_WIDTH_DP: Float = WindowDefaults.MAIN_WIDTH_DP
        const val DEFAULT_MAIN_HEIGHT_DP: Float = WindowDefaults.MAIN_HEIGHT_DP
        const val DEFAULT_SECONDARY_WIDTH_DP: Float = WindowDefaults.SECONDARY_WIDTH_DP
        const val DEFAULT_SECONDARY_HEIGHT_DP: Float = WindowDefaults.SECONDARY_HEIGHT_DP
        const val DEFAULT_MEDIA_WIDTH_DP: Float = WindowDefaults.MEDIA_WIDTH_DP
        const val DEFAULT_MEDIA_HEIGHT_DP: Float = WindowDefaults.MEDIA_HEIGHT_DP
    }

    /** Source-compatible wrapper convertible 1:1 to [com.longbridge.nsh.window.WindowSpec]. */
    data class WindowSpec @JvmOverloads constructor(
        val key: String,
        val role: WindowRole = WindowRole.SECONDARY,
        val title: String? = null,
        val defaultWidthDp: Float = DEFAULT_SECONDARY_WIDTH_DP,
        val defaultHeightDp: Float = DEFAULT_SECONDARY_HEIGHT_DP,
        val frostedGlass: Boolean = role != WindowRole.MEDIA_PANEL && role != WindowRole.POPUP,
        val capturesDirectionalInput: Boolean = false,
        val singletonRoleSlot: Boolean = false,
        val placement: WindowPlacementPolicy = if (role == WindowRole.SECONDARY) {
            WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT
        } else {
            WindowPlacementPolicy.DEFAULT
        },
        val anchorOffsetDp: Float = WindowDefaults.ANCHOR_OFFSET_DP,
        val hideMainWhileOpen: Boolean = false,
    ) {
        fun toKernelSpec(): KernelWindowSpec = KernelWindowSpec(
            key = key,
            role = role,
            title = title,
            defaultWidthDp = defaultWidthDp,
            defaultHeightDp = defaultHeightDp,
            frostedGlass = frostedGlass,
            capturesDirectionalInput = capturesDirectionalInput,
            singletonRoleSlot = singletonRoleSlot,
            placement = placement,
            anchorOffsetDp = anchorOffsetDp,
            hideMainWhileOpen = hideMainWhileOpen,
        )
    }

    val windowsByNodeId = mutableStateMapOf<Int, WindowDescriptor>()
    val activeWindows = mutableStateListOf<WindowDescriptor>()

    var listener: Listener? = null

    init {
        for (desc in registry.activeWindowsSnapshot()) {
            windowsByNodeId[desc.rootNodeId] = desc
            activeWindows.add(desc)
        }
        registry.addListener(object : WindowRegistry.Listener {
            override fun onWindowOpened(descriptor: WindowDescriptor) {
                upsertSnapshotDescriptor(descriptor)
                listener?.onWindowOpened(descriptor)
            }

            override fun onWindowUpdated(descriptor: WindowDescriptor) {
                upsertSnapshotDescriptor(descriptor)
                listener?.onWindowUpdated(descriptor)
            }

            override fun onWindowClosed(descriptor: WindowDescriptor) {
                windowsByNodeId.remove(descriptor.rootNodeId)
                activeWindows.removeAll { it.rootNodeId == descriptor.rootNodeId }
                listener?.onWindowClosed(descriptor)
            }

            override fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {
                listener?.onSingletonSiblingEvicted(evicted, replacement)
            }
        })
    }

    fun declareWindowSpec(spec: WindowSpec) {
        registry.declareWindowSpec(spec.toKernelSpec())
    }

    fun declareWindowSpec(spec: KernelWindowSpec) {
        registry.declareWindowSpec(spec)
    }

    fun findSpec(key: String): KernelWindowSpec? = registry.findSpec(key)

    fun latestSpecForRole(role: WindowRole): KernelWindowSpec? {
        val active = registry.activeWindowsSnapshot().lastOrNull { it.role == role }
        if (active != null) {
            return registry.findSpec(active.windowKey) ?: KernelWindowSpec(
                key = active.windowKey,
                role = active.role,
                title = active.title,
                defaultWidthDp = active.defaultWidthDp,
                defaultHeightDp = active.defaultHeightDp,
                frostedGlass = active.frostedGlass,
                capturesDirectionalInput = active.capturesDirectionalInput,
                singletonRoleSlot = active.singletonRoleSlot,
                placement = active.placement,
                anchorOffsetDp = active.anchorOffsetDp,
                hideMainWhileOpen = active.hideMainWhileOpen,
            )
        }
        return null
    }

    fun ensureMainRoot(rootNodeId: Int) {
        val main = registry.ensureMainRoot(rootNodeId)
        upsertSnapshotDescriptor(main)
    }

    fun onModalRootMounted(nodeId: Int, node: NodeState, ownerRootId: Int = 1) {
        registry.onModalRootMounted(
            nodeId = nodeId,
            nativeId = node.nativeId,
            testId = node.testId,
            presentation = node.modalPresentation,
            closeOnEscape = node.modalCloseOnEscape,
            ownerRootId = ownerRootId,
        )
    }

    fun onModalPropsUpdated(nodeId: Int, nativeId: String?) {
        registry.onModalPropsUpdated(nodeId, nativeId)
    }

    fun onModalConfigUpdated(nodeId: Int, presentation: Int, closeOnEscape: Boolean) {
        registry.onModalConfigUpdated(nodeId, presentation, closeOnEscape)
    }

    fun onRootRemoved(nodeId: Int) {
        registry.onRootRemoved(nodeId)
    }

    fun findByKey(windowKey: String): WindowDescriptor? = registry.findByKey(windowKey)

    private fun upsertSnapshotDescriptor(descriptor: WindowDescriptor) {
        windowsByNodeId[descriptor.rootNodeId] = descriptor
        val idx = activeWindows.indexOfFirst { it.rootNodeId == descriptor.rootNodeId }
        if (idx >= 0) {
            if (activeWindows[idx] != descriptor) {
                activeWindows[idx] = descriptor
            }
        } else {
            activeWindows.add(descriptor)
        }
    }
}

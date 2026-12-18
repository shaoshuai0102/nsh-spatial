package com.longbridge.nsh.window

/**
 * Vendor-neutral, application-agnostic default metrics for NSH Android multi-window hosts.
 */
object WindowDefaults {
    const val MAIN_WIDTH_DP: Float = 1280f
    const val MAIN_HEIGHT_DP: Float = 800f
    const val SECONDARY_WIDTH_DP: Float = 960f
    const val SECONDARY_HEIGHT_DP: Float = 720f
    const val MEDIA_WIDTH_DP: Float = 1440f
    const val MEDIA_HEIGHT_DP: Float = 810f
    const val POPUP_WIDTH_DP: Float = 640f
    const val POPUP_HEIGHT_DP: Float = 520f
    const val ANCHOR_OFFSET_DP: Float = 56f

    @JvmStatic
    fun defaultWidthForRole(role: WindowRole): Float = when (role) {
        WindowRole.MAIN -> MAIN_WIDTH_DP
        WindowRole.SECONDARY -> SECONDARY_WIDTH_DP
        WindowRole.MEDIA_PANEL -> MEDIA_WIDTH_DP
        WindowRole.POPUP -> POPUP_WIDTH_DP
    }

    @JvmStatic
    fun defaultHeightForRole(role: WindowRole): Float = when (role) {
        WindowRole.MAIN -> MAIN_HEIGHT_DP
        WindowRole.SECONDARY -> SECONDARY_HEIGHT_DP
        WindowRole.MEDIA_PANEL -> MEDIA_HEIGHT_DP
        WindowRole.POPUP -> POPUP_HEIGHT_DP
    }
}

/**
 * Role of an independent window root managed by [WindowRegistry].
 *
 * Aligns 1:1 with upstream NSH's multi-window architecture (`docs/dev/window-model.md`):
 * - An invisible **app host** owns the single JS context, reactive signal graph, and quit policy;
 * - Every visible window owns an independent root node tree, viewport dimensions, and close lifecycle;
 * - `"main"` is simply the conventional first window (`rootNodeId = 1`), not a privileged engine owner.
 */
enum class WindowRole {
    /** Conventional primary window (`rootNodeId = 1`). */
    MAIN,
    /** Independent movable/resizable secondary window. */
    SECONDARY,
    /** Borderless 2D media/cinema surface (`frostedGlass = false`). */
    MEDIA_PANEL,
    /** Lightweight transient popup/popover anchored inside an owning parent window. */
    POPUP;

    companion object {
        @JvmStatic
        fun fromWire(raw: String?): WindowRole = when (raw?.trim()?.lowercase()) {
            "main" -> MAIN
            "media", "media_panel", "mediapanel" -> MEDIA_PANEL
            "popup" -> POPUP
            else -> SECONDARY
        }
    }
}

/**
 * Placement hint advising a [PlatformWindowDriver] how a newly opened window should be positioned
 * relative to existing workspace windows.
 */
enum class WindowPlacementPolicy {
    /** Delegate initial placement to the OS / platform window manager. */
    DEFAULT,
    /** Pair cleanly to the right of the primary workspace window separated by `anchorOffsetDp`. */
    SIDE_BY_SIDE_RIGHT,
    /** Center within the user's current workspace / gaze frame. */
    CENTERED,
    /** Free-floating untethered surface. */
    FLOATING;

    companion object {
        @JvmStatic
        fun fromWire(raw: String?, role: WindowRole = WindowRole.SECONDARY): WindowPlacementPolicy =
            when (raw?.trim()?.lowercase()) {
                "side_by_side_right", "right", "side-by-side-right" -> SIDE_BY_SIDE_RIGHT
                "centered", "center" -> CENTERED
                "floating", "float" -> FLOATING
                "default", "system_default", "system-default" -> DEFAULT
                else -> if (role == WindowRole.SECONDARY) SIDE_BY_SIDE_RIGHT else DEFAULT
            }
    }
}

/**
 * Declarative specification for an application window pre-configured via `appWindow.configure`
 * (or legacy `spatial.window.configure`) or native host APIs.
 */
data class WindowSpec @JvmOverloads constructor(
    val key: String,
    val role: WindowRole = WindowRole.SECONDARY,
    val title: String? = null,
    val defaultWidthDp: Float = WindowDefaults.SECONDARY_WIDTH_DP,
    val defaultHeightDp: Float = WindowDefaults.SECONDARY_HEIGHT_DP,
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
)

/**
 * Live mounted window root descriptor tracked by [WindowRegistry].
 */
data class WindowDescriptor @JvmOverloads constructor(
    val windowKey: String,
    val rootNodeId: Int,
    val role: WindowRole,
    val title: String? = null,
    val defaultWidthDp: Float = WindowDefaults.defaultWidthForRole(role),
    val defaultHeightDp: Float = WindowDefaults.defaultHeightForRole(role),
    val frostedGlass: Boolean = role != WindowRole.MEDIA_PANEL && role != WindowRole.POPUP,
    val closeOnEscape: Boolean = role != WindowRole.MAIN,
    val ownerRootId: Int = 1,
    val capturesDirectionalInput: Boolean = false,
    val singletonRoleSlot: Boolean = false,
    val placement: WindowPlacementPolicy = if (role == WindowRole.SECONDARY) {
        WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT
    } else {
        WindowPlacementPolicy.DEFAULT
    },
    val anchorOffsetDp: Float = WindowDefaults.ANCHOR_OFFSET_DP,
    val hideMainWhileOpen: Boolean = false,
)

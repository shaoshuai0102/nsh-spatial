package com.longbridge.nsh.compose.protocol

/**
 * Binary opcodes emitted by `crates/nsh-platform-android/src/encode.rs` (v0.9.0).
 *
 * Kept 1-to-1 with upstream `encode.rs` and `Mounter.java` so upstream protocol diffs remain
 * mechanical to audit and merge.
 */
object MountOpcodes {
    const val CREATE = 0
    const val INSERT = 1
    const val REMOVE = 2
    const val DELETE = 3
    const val FRAME = 4
    const val VIEW_STYLE = 5
    const val TEXT = 6
    const val EVENTS = 7
    const val IMAGE = 8
    const val SCROLL_CONFIG = 9
    const val SCROLL_CONTENT = 10
    const val SCROLL_BY = 11
    const val REFRESHING = 12
    const val DYNAMIC = 13
    const val GESTURES = 14
    const val INPUT = 15
    const val INPUT_VALUE = 16
    const val INPUT_CONTENT = 17
    const val COMMAND = 18
    const val VIEW_PROPS = 19
    const val LAYOUT_ANIMATION = 20
    const val SCREEN_CONFIG = 21
    const val MODAL_CONFIG = 22
    const val NATIVE_PROPS = 23
    const val STICKY_CELLS = 24
    const val SCROLL_BEHAVIOR = 25
    const val LAYOUT_DIRECTION = 26
    const val TRACK_STATES = 27
    const val CANVAS = 28
    const val COMPONENT = 29
    const val COMPONENT_PROPS = 30
    const val OVERFLOW = 31
    const val ACCESSIBILITY_LABEL = 32
    const val APPEARANCE = 33
    const val COMPONENT_PROP_SLOTS = 34
    const val SHADER = 35
    const val SHADER_TRANSITION = 36
    const val SHADER_INPUT = 37
    const val NAV_SHADER = 38
    const val GPU_VIEW = 39
    const val FRAME_CONTENT = 40
    const val FRAME_FROM = 41
}

/** `nsh_core::ViewKind` discriminant values encoded in `CREATE`. */
object NodeKinds {
    const val VIEW = 0
    const val TEXT = 1
    const val IMAGE = 2
    const val SCROLL = 3
    const val INPUT = 4
    const val STACK = 5
    const val SCREEN = 6
    const val MODAL = 7
    const val HEADER_ITEM = 8
    const val WEB = 12
    const val VIDEO = 13
    const val CANVAS = 14
    const val COMPONENT = 15
}

/** `nsh_core::PointerEvents` discriminant values encoded in `VIEW_PROPS`. */
object PointerEventsMode {
    const val AUTO = 0
    const val NONE = 1
    const val BOX_NONE = 2
    const val BOX_ONLY = 3
}

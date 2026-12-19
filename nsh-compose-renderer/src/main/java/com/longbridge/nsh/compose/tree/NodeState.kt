package com.longbridge.nsh.compose.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.longbridge.nsh.compose.protocol.DecodedImage
import com.longbridge.nsh.compose.protocol.DecodedInputConfig
import com.longbridge.nsh.compose.protocol.DecodedScreenConfig
import com.longbridge.nsh.compose.protocol.DecodedScrollBehavior
import com.longbridge.nsh.compose.protocol.DecodedStyle
import com.longbridge.nsh.compose.protocol.DecodedText
import com.longbridge.nsh.compose.protocol.DecodedViewProps
import com.longbridge.nsh.compose.protocol.PointerEventsMode

data class NodeFrame(
    val xDp: Float = 0f,
    val yDp: Float = 0f,
    val widthDp: Float = 0f,
    val heightDp: Float = 0f,
)

/**
 * Fine-grained animated properties updated directly on `Choreographer` frames from
 * `Native.afterBatch` / `Native.tick`.
 *
 * Read inside `Modifier.graphicsLayer {}` lambdas so 60/90/120Hz native animations run entirely in
 * the draw phase without triggering Compose tree recomposition.
 */
class AnimatedLook {
    var boundMask by mutableIntStateOf(0)
    var alpha by mutableFloatStateOf(1f)
    var txDp by mutableFloatStateOf(0f)
    var tyDp by mutableFloatStateOf(0f)
    var scaleX by mutableFloatStateOf(1f)
    var scaleY by mutableFloatStateOf(1f)
    var rotateDeg by mutableFloatStateOf(0f)
    var rotateXDeg by mutableFloatStateOf(0f)
    var rotateYDeg by mutableFloatStateOf(0f)
    var fillArgb by mutableIntStateOf(0)
    var borderColorArgb by mutableIntStateOf(0)
    var textColorArgb by mutableIntStateOf(0)

    fun has(prop: Int): Boolean = (boundMask and (1 shl prop)) != 0

    fun set(prop: Int, value: Float) {
        boundMask = boundMask or (1 shl prop)
        when (prop) {
            0 -> alpha = value.coerceIn(0f, 1f)
            1 -> txDp = value
            2 -> tyDp = value
            3 -> {
                scaleX = value
                scaleY = value
            }
            4 -> scaleX = value
            5 -> scaleY = value
            6 -> rotateDeg = value
            7 -> fillArgb = value.toRawBits()
            8 -> rotateXDeg = value
            9 -> rotateYDeg = value
            11 -> borderColorArgb = value.toRawBits()
            12 -> textColorArgb = value.toRawBits()
        }
    }

    fun reset() {
        boundMask = 0
    }
}

/**
 * Reactive state of one NSH node (`NodeId`).
 *
 * Each property holds its own `SnapshotState` so updating a leaf node's text, style, or frame only
 * invalidates that leaf's Compose scope, matching NSH's zero-diff fine-grained reactivity model.
 */
class NodeState(
    val id: Int,
    val kind: Int,
) {
    var parentId: Int = -1
    val children = mutableStateListOf<Int>()

    var frame by mutableStateOf(NodeFrame())
    var style by mutableStateOf<DecodedStyle?>(null)
    val animated = AnimatedLook()

    var text by mutableStateOf<DecodedText?>(null)
    var image by mutableStateOf<DecodedImage?>(null)
    var viewProps by mutableStateOf<DecodedViewProps?>(null)
    var accessibilityLabel by mutableStateOf<String?>(null)

    val accessibilityDisabled: Boolean
        get() = ((viewProps?.accessibilityState ?: 0) and 1) != 0

    var eventsLow by mutableLongStateOf(0L)
    var eventsHigh by mutableLongStateOf(0L)
    var trackedStates by mutableIntStateOf(0)

    // Scroll state
    var scrollHorizontal by mutableStateOf(false)
    var scrollIndicator by mutableStateOf(true)
    var scrollMirrored by mutableStateOf(false)
    var scrollBehavior by mutableStateOf<DecodedScrollBehavior?>(null)
    var scrollContentWidthDp by mutableFloatStateOf(0f)
    var scrollContentHeightDp by mutableFloatStateOf(0f)
    var scrollTargetTrigger by mutableIntStateOf(0)
    var scrollTargetXDp by mutableFloatStateOf(0f)
    var scrollTargetYDp by mutableFloatStateOf(0f)
    var scrollTargetAnimated by mutableStateOf(false)
    var refreshing by mutableStateOf(false)

    // Stack / Screen / Modal state
    var screenConfig by mutableStateOf<DecodedScreenConfig?>(null)
    var modalAnimation by mutableIntStateOf(0)
    var modalPresentation by mutableIntStateOf(0)
    var modalTranslucent by mutableStateOf(false)
    var modalCloseOnEscape by mutableStateOf(true)

    // Input state
    var inputConfig by mutableStateOf<DecodedInputConfig?>(null)
    var inputValue by mutableStateOf("")
    var inputEventCount by mutableIntStateOf(0)
    var focusTrigger by mutableIntStateOf(0)
    var blurTrigger by mutableIntStateOf(0)

    // Registered Component state (`NshComponent` or Compose Spatial component)
    var componentName by mutableStateOf<String?>(null)
    val componentProps = mutableStateMapOf<String, Any?>()
    var componentPropSlots: Array<String> = emptyArray()

    // 2D vector Canvas drawing state (`NodeKinds.CANVAS` + Choreographer animated slots)
    var canvasCommands: IntArray? = null
        private set
    var canvasObjects: Array<Any?>? = null
        private set
    var canvasVersion by mutableIntStateOf(0)
        private set
    var canvasSlotVersion by mutableIntStateOf(0)
        private set
    val canvasSlots = HashMap<Int, Float>(4)

    // Gesture metadata
    var panAxis by mutableIntStateOf(0)
    var hasPinch by mutableStateOf(false)
    var hasRotation by mutableStateOf(false)

    fun setCanvasDrawing(commands: IntArray, objects: Array<Any?>) {
        canvasCommands = commands
        canvasObjects = objects
        canvasVersion++
    }

    fun setCanvasSlot(slot: Int, value: Float) {
        val prev = canvasSlots[slot]
        if (prev == null || prev != value) {
            canvasSlots[slot] = value
            canvasSlotVersion++
        }
    }

    val pointerEvents: Int
        get() = viewProps?.pointerEvents ?: PointerEventsMode.AUTO

    val nativeId: String?
        get() = viewProps?.nativeId

    val testId: String?
        get() = viewProps?.testId

    /** Whether this node subscribes to raw touch events (`Native.TOUCH = 39`). */
    val wantsTouch: Boolean
        get() = (eventsLow and (1L shl 39)) != 0L

    /** Whether this node subscribes to hover events (`MOUSE_ENTER = 51`, `MOUSE_LEAVE = 52`) or `STATE_HOVERED = 2`. */
    val wantsHover: Boolean
        get() {
            val hoverMask = (1L shl 51) or (1L shl 52)
            if ((eventsLow and hoverMask) != 0L) return true
            return (trackedStates and 2) != 0
        }

    /** Whether this node tracks CSS `:active` pressed state (`STATE_PRESSED = 1`). */
    val wantsPressedState: Boolean
        get() = (trackedStates and 1) != 0

    /** Whether this node actually subscribes to press / long-press pointer callbacks. */
    val handlesPress: Boolean
        get() {
            // PRESS=0, LONG_PRESS=1, PRESS_IN=13, PRESS_OUT=14
            val pressMask = (1L shl 0) or (1L shl 1) or (1L shl 13) or (1L shl 14)
            return (eventsLow and pressMask) != 0L
        }

    /** Whether this node represents an interactive control (for spatial hover decoration & semantics). */
    val isInteractive: Boolean
        get() = handlesPress || viewProps?.accessibilityRole == 1 // Role::Button
}

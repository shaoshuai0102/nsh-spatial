package com.longbridge.nsh.compose.tree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.BatchConsumer
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.DecodedImage
import com.longbridge.nsh.compose.protocol.DecodedInputConfig
import com.longbridge.nsh.compose.protocol.DecodedScreenConfig
import com.longbridge.nsh.compose.protocol.DecodedScrollBehavior
import com.longbridge.nsh.compose.protocol.DecodedStyle
import com.longbridge.nsh.compose.protocol.DecodedText
import com.longbridge.nsh.compose.protocol.DecodedViewProps
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.window.WindowRegistry

/**
 * Owns the live reactive node graph and routes secondary roots (`MODAL` / `spatialWindow:*`) to
 * [AppWindowHost] according to NSH's multi-window root model (`docs/dev/window-model.md`).
 */
class NodeTree(
    val windowHost: AppWindowHost,
    private val jsonParser: (String?) -> Any? = { raw ->
        if (raw == null) null else runCatching { SpatialJniBridge.parseJson(raw) }.getOrDefault(raw)
    },
) : BatchConsumer {

    companion object {
        const val ROOT_ID = 1
        private const val CANVAS_SLOT_BASE = 1000
        private const val COMPONENT_NUMBER = 70000
        private const val COMPONENT_COLOR = 140000
        private const val LAST_LOOK = 12
    }

    private val nodes = HashMap<Int, NodeState>(512)
    val observableNodes = mutableStateMapOf<Int, NodeState>()

    var appearance by mutableIntStateOf(0)
        private set
    var isRtl by mutableStateOf(false)
        private set

    var onCommandCallback: ((DecodedCommand) -> Unit)? = null
    var onComponentAnimatedProp: ((nodeId: Int, propName: String, isColor: Boolean, value: Float) -> Unit)? = null

    init {
        val root = NodeState(ROOT_ID, NodeKinds.VIEW)
        nodes[ROOT_ID] = root
        observableNodes[ROOT_ID] = root
        windowHost.ensureMainRoot(ROOT_ID)
    }

    fun get(id: Int): NodeState? = nodes[id]

    fun clear() {
        val ids = nodes.keys.toList()
        for (id in ids) {
            if (id != ROOT_ID) windowHost.onRootRemoved(id)
        }
        nodes.clear()
        observableNodes.clear()
        val root = NodeState(ROOT_ID, NodeKinds.VIEW)
        nodes[ROOT_ID] = root
        observableNodes[ROOT_ID] = root
        windowHost.ensureMainRoot(ROOT_ID)
    }

    /** Applies `[animating, (viewIdBits, prop, value)*]` from `Native.afterBatch` or `Native.tick`. */
    fun applyAnimationOutputs(outputs: FloatArray) {
        var i = 1
        while (i + 2 < outputs.size) {
            val id = outputs[i].toRawBits()
            val prop = outputs[i + 1].toInt()
            val value = outputs[i + 2]
            i += 3
            val node = nodes[id] ?: continue
            if (prop >= COMPONENT_NUMBER) {
                val isColor = prop >= COMPONENT_COLOR
                val slot = prop - if (isColor) COMPONENT_COLOR else COMPONENT_NUMBER
                if (slot in node.componentPropSlots.indices) {
                    onComponentAnimatedProp?.invoke(id, node.componentPropSlots[slot], isColor, value)
                }
                continue
            }
            if (prop >= CANVAS_SLOT_BASE) {
                node.setCanvasSlot(prop - CANVAS_SLOT_BASE, value)
                continue
            }
            if (prop <= LAST_LOOK) {
                node.animated.set(prop, value)
            }
        }
    }

    // --- BatchConsumer implementation ---

    override fun onCreate(id: Int, kind: Int) {
        val node = NodeState(id, kind)
        nodes[id] = node
        observableNodes[id] = node
    }

    override fun onInsert(parentId: Int, childId: Int, beforeId: Int) {
        val child = nodes[childId] ?: return
        val parent = nodes[parentId] ?: return

        if (child.parentId >= 0 && child.parentId != parentId) {
            nodes[child.parentId]?.children?.remove(childId)
        }
        child.parentId = parentId

        // Modal roots (`NodeKinds.MODAL`) are independent window roots, not inline children of their parent box.
        if (child.kind == NodeKinds.MODAL) {
            val ownerRootId = resolveEnclosingWindowRootId(parentId)
            windowHost.onModalRootMounted(childId, child, ownerRootId)
            return
        }

        parent.children.remove(childId)
        val idx = if (beforeId >= 0) parent.children.indexOf(beforeId) else -1
        if (idx >= 0) parent.children.add(idx, childId)
        else parent.children.add(childId)

        propagateWindowTagToEnclosingModal(child)
    }

    override fun onRemove(id: Int) {
        val node = nodes[id] ?: return
        if (node.kind == NodeKinds.MODAL) {
            windowHost.onRootRemoved(id)
        }
        if (node.parentId >= 0) {
            nodes[node.parentId]?.children?.remove(id)
            node.parentId = -1
        }
    }

    override fun onDelete(id: Int) {
        onRemove(id)
        nodes.remove(id)
        observableNodes.remove(id)
    }

    override fun onFrame(id: Int, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float) {
        val node = nodes[id] ?: return
        node.frame = NodeFrame(xDp, yDp, widthDp, heightDp)
    }

    override fun onStyle(style: DecodedStyle) {
        val node = nodes[style.id] ?: return
        node.style = style
    }

    override fun onText(text: DecodedText) {
        val node = nodes[text.id] ?: return
        node.text = text
    }

    override fun onEvents(id: Int, maskLow: Long, maskHigh: Long) {
        val node = nodes[id] ?: return
        node.eventsLow = maskLow
        node.eventsHigh = maskHigh
    }

    override fun onImage(image: DecodedImage) {
        val node = nodes[image.id] ?: return
        node.image = image
    }

    override fun onScrollConfig(id: Int, horizontal: Boolean, indicator: Boolean, keyboardDismiss: Int, mirrored: Boolean) {
        val node = nodes[id] ?: return
        node.scrollHorizontal = horizontal
        node.scrollIndicator = indicator
        node.scrollMirrored = mirrored
    }

    override fun onScrollBehavior(behavior: DecodedScrollBehavior) {
        val node = nodes[behavior.id] ?: return
        node.scrollBehavior = behavior
    }

    override fun onScrollContent(id: Int, widthDp: Float, heightDp: Float) {
        val node = nodes[id] ?: return
        node.scrollContentWidthDp = widthDp
        node.scrollContentHeightDp = heightDp
    }

    override fun onScrollBy(id: Int, dxDp: Float, dyDp: Float) {
        val node = nodes[id] ?: return
        node.scrollTargetXDp += dxDp
        node.scrollTargetYDp += dyDp
        node.scrollTargetAnimated = false
        node.scrollTargetTrigger++
    }

    override fun onRefreshing(id: Int, refreshing: Boolean) {
        val node = nodes[id] ?: return
        node.refreshing = refreshing
    }

    override fun onStickyCells(id: Int, cellIds: IntArray, startDp: FloatArray, endDp: FloatArray) {}

    override fun onOverflow(id: Int, hasBounds: Boolean, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float) {}

    override fun onTrackStates(id: Int, statesMask: Int) {
        val node = nodes[id] ?: return
        node.trackedStates = statesMask
    }

    override fun onDynamicReset(id: Int, seq: Long) {
        nodes[id]?.animated?.reset()
    }

    override fun onGestures(id: Int, panAxis: Int, pinch: Boolean, rotation: Boolean) {
        val node = nodes[id] ?: return
        node.panAxis = panAxis
        node.hasPinch = pinch
        node.hasRotation = rotation
    }

    /** Returns `[nodeId, parentId, ..., windowRootId]` for native touch bubbling. */
    fun ancestorPath(nodeId: Int): IntArray {
        val path = ArrayList<Int>(16)
        var cur: NodeState? = nodes[nodeId]
        var guard = 0
        while (cur != null && guard < 128) {
            path.add(cur.id)
            if (cur.id == ROOT_ID || cur.kind == NodeKinds.MODAL) break
            cur = if (cur.parentId >= 0) nodes[cur.parentId] else null
            guard++
        }
        return path.toIntArray()
    }

    private fun resolveEnclosingWindowRootId(startNodeId: Int): Int {
        var cur: NodeState? = nodes[startNodeId]
        var guard = 0
        while (cur != null && guard < 128) {
            val desc = windowHost.windowsByNodeId[cur.id]
            if (desc != null && desc.role != com.longbridge.nsh.compose.window.WindowRole.POPUP) {
                return desc.rootNodeId
            }
            cur = if (cur.parentId >= 0) nodes[cur.parentId] else null
            guard++
        }
        return ROOT_ID
    }

    override fun onViewProps(props: DecodedViewProps) {
        val node = nodes[props.id] ?: return
        node.viewProps = props
        node.accessibilityLabel = props.accessibilityLabel
        if (node.kind == NodeKinds.MODAL) {
            windowHost.onModalPropsUpdated(props.id, props.nativeId ?: props.testId)
        } else {
            propagateWindowTagToEnclosingModal(node)
        }
    }

    private fun propagateWindowTagToEnclosingModal(node: NodeState) {
        val tag = listOfNotNull(node.nativeId, node.testId).firstOrNull {
            WindowRegistry.isWindowTag(it)
        } ?: return
        var cur: NodeState? = nodes[node.parentId]
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.kind == NodeKinds.MODAL) {
                windowHost.onModalPropsUpdated(cur.id, tag)
                return
            }
            cur = if (cur.parentId >= 0) nodes[cur.parentId] else null
            depth++
        }
    }

    override fun onAccessibilityLabel(id: Int, label: String?) {
        nodes[id]?.accessibilityLabel = label
    }

    override fun onScreenConfig(config: DecodedScreenConfig) {
        val node = nodes[config.id] ?: return
        node.screenConfig = config
    }

    override fun onModalConfig(id: Int, animation: Int, presentation: Int, translucent: Boolean, closeOnEscape: Boolean) {
        val node = nodes[id] ?: return
        node.modalAnimation = animation
        node.modalPresentation = presentation
        node.modalTranslucent = translucent
        node.modalCloseOnEscape = closeOnEscape
        windowHost.onModalConfigUpdated(id, presentation, closeOnEscape)
    }

    override fun onInputConfig(config: DecodedInputConfig) {
        val node = nodes[config.id] ?: return
        node.inputConfig = config
    }

    override fun onInputValue(id: Int, text: String, eventCount: Int) {
        val node = nodes[id] ?: return
        node.inputValue = text
        node.inputEventCount = eventCount
    }

    override fun onInputContent(id: Int, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float) {}

    override fun onCanvas(id: Int, commands: IntArray, objects: Array<Any?>) {
        val node = nodes[id] ?: return
        node.setCanvasDrawing(commands, objects)
    }

    override fun onComponent(id: Int, name: String) {
        val node = nodes[id] ?: return
        node.componentName = name
    }

    override fun onComponentPropSlots(id: Int, slotNames: Array<String>, seq: Long) {
        val node = nodes[id] ?: return
        node.componentPropSlots = slotNames
    }

    override fun onComponentProps(id: Int, propsJson: List<Pair<String, String?>>, seq: Long) {
        val node = nodes[id] ?: return
        for ((k, raw) in propsJson) {
            if (raw == null || raw == "null") node.componentProps.remove(k)
            else node.componentProps[k] = jsonParser(raw)
        }
    }

    override fun onAppearance(appearance: Int) {
        this.appearance = appearance
    }

    override fun onLayoutDirection(rtl: Boolean) {
        this.isRtl = rtl
    }

    override fun onCommand(cmd: DecodedCommand, seq: Long) {
        if (cmd is DecodedCommand.ScrollTo) {
            nodes[cmd.id]?.let { n ->
                n.scrollTargetXDp = cmd.xDp
                n.scrollTargetYDp = cmd.yDp
                n.scrollTargetAnimated = cmd.animated
                n.scrollTargetTrigger++
            }
        }
        onCommandCallback?.invoke(cmd)
    }
}

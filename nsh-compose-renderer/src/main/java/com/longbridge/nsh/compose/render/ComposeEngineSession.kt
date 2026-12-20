package com.longbridge.nsh.compose.render

import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable
import com.longbridge.nsh.NshComponent
import com.longbridge.nsh.NshView
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.BatchDecoder
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.tree.NodeState
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowRegistry
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates single-owner raw touch (`Native.TOUCH = 39`) dispatch across nested Compose
 * `pointerInput` scopes.
 *
 * In Jetpack Compose, `PointerEventPass.Main` runs bottom-up (deepest child first, then ancestors).
 * Because `Native.touch` already performs capture (`onTouchStartCapture`) and bubble (`onTouchStart`)
 * along `NodeTree.ancestorPath(targetNodeId)` inside `libnsh.so`, allowing multiple `wantsTouch`
 * ancestors to dispatch `Native.touch` for the same pointer causes duplicate DOWN/MOVE streams and
 * leaks active pointer IDs if an inner virtualized node unmounts or a scroll container cancels the
 * scope. [TouchOwnershipRegistry] guarantees:
 * 1. Only the deepest `wantsTouch` node claims a raw pointer ID and dispatches `DOWN/MOVE/UP`;
 * 2. Coroutine cancellation or Composable disposal always releases owned pointers so the caller can
 *    emit `phase = 3 (CANCEL)` and keep `libnsh.so`'s active touch table leak-free (`touches.length == 1`).
 */
class TouchOwnershipRegistry {
    private data class Claim(
        val ownerNodeId: Int,
        val nshPointerId: Int,
    )

    private val claimsByRawPointer = HashMap<Long, Claim>(4)
    private var nextPointerSeq = 1

    @Synchronized
    fun tryClaim(rawPointerId: Long, nodeId: Int): Int {
        val existing = claimsByRawPointer[rawPointerId]
        if (existing != null) {
            return if (existing.ownerNodeId == nodeId) existing.nshPointerId else -1
        }
        val assigned = nextPointerSeq
        nextPointerSeq = if (nextPointerSeq >= 0x3fffffff) 1 else nextPointerSeq + 1
        claimsByRawPointer[rawPointerId] = Claim(ownerNodeId = nodeId, nshPointerId = assigned)
        return assigned
    }

    @Synchronized
    fun ownedPointerId(rawPointerId: Long, nodeId: Int): Int {
        val existing = claimsByRawPointer[rawPointerId] ?: return -1
        return if (existing.ownerNodeId == nodeId) existing.nshPointerId else -1
    }

    @Synchronized
    fun release(rawPointerId: Long, nodeId: Int): Int {
        val existing = claimsByRawPointer[rawPointerId] ?: return -1
        if (existing.ownerNodeId != nodeId) return -1
        claimsByRawPointer.remove(rawPointerId)
        return existing.nshPointerId
    }

    @Synchronized
    fun releaseAllForNode(nodeId: Int): IntArray {
        if (claimsByRawPointer.isEmpty()) return IntArray(0)
        val released = ArrayList<Int>(2)
        val iter = claimsByRawPointer.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.ownerNodeId == nodeId) {
                released.add(entry.value.nshPointerId)
                iter.remove()
            }
        }
        return released.toIntArray()
    }

    @Synchronized
    fun activeCount(): Int = claimsByRawPointer.size

    @Synchronized
    fun clear() {
        claimsByRawPointer.clear()
    }
}

/**
 * First-class Compose component factory (`registerComposeComponent`) allowing spatial extensions
 * (such as a 3D `SpatialView` / `VideoComponent` surface) to render directly in the Compose tree
 * without an `AndroidView` wrapper.
 */
fun interface ComposeComponentFactory {
    @Composable
    fun Render(node: NodeState, emit: (event: String, payload: Any?) -> Unit, reportSize: (widthDp: Float, heightDp: Float) -> Unit)
}

/**
 * Process-wide engine session owning a single NSH JS/Taffy runtime ([NshView] JNI peer),
 * [NodeTree], and [AppWindowHost].
 *
 * Aligns with upstream NSH's multi-window architecture (`docs/dev/window-model.md`): one invisible
 * engine host drives all visible window roots.
 */
class ComposeEngineSession(
    context: Context,
    val windowHost: AppWindowHost = AppWindowHost(),
    val protocolVersion: NshProtocolVersion = SpatialJniBridge.runtimeProtocolVersion(),
    trace: Boolean = false,
) {
    val appContext: Context = context.applicationContext
    init {
        SpatialJniBridge.checkRuntimeProtocol(protocolVersion)
    }

    val windowRegistry: WindowRegistry
        get() = windowHost.registry
    val nshView: NshView = NshView(appContext, trace)
    val tree: NodeTree = NodeTree(windowHost)
    val imageLoader: ComposeImageLoader = ComposeImageLoader { nshView }
    val touchOwnership: TouchOwnershipRegistry = TouchOwnershipRegistry()

    private val composeComponents = ConcurrentHashMap<String, ComposeComponentFactory>()
    private val legacyComponentInstances = ConcurrentHashMap<Int, NshComponent>()

    var onCommand: ((DecodedCommand) -> Unit)? = null
    var onFatalError: ((String) -> Unit)? = null

    init {
        windowRegistry.addListener(object : WindowRegistry.Listener {
            override fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {
                requestCloseWindow(evicted.rootNodeId)
            }
        })
        tree.onCommandCallback = { cmd ->
            when (cmd) {
                is DecodedCommand.ComponentCommand -> {
                    val instance = legacyComponentInstances[cmd.id]
                    if (instance != null) {
                        val args = cmd.argsJson?.let { SpatialJniBridge.parseJson(it) }
                        instance.command(cmd.name, args)
                    }
                }
                is DecodedCommand.Focus, is DecodedCommand.Blur -> {
                    applyFocusBlurCommand(tree, cmd)
                }
                else -> {}
            }
            onCommand?.invoke(cmd)
        }
        tree.onComponentAnimatedProp = { nodeId, propName, isColor, value ->
            val instance = legacyComponentInstances[nodeId]
            if (instance != null) {
                if (isColor) instance.setAnimatedColor(propName, value.toRawBits())
                else instance.setAnimatedNumber(propName, value.toDouble())
            }
        }
        nshView.setSpatialSink(object : NshView.SpatialSink {
            override fun onSubmit(ops: ByteArray, objects: Array<Any?>, seq: Long) {
                BatchDecoder.decode(ops, objects, seq, tree, protocolVersion)
            }

            override fun onAnimationOutputs(outputs: FloatArray) {
                tree.applyAnimationOutputs(outputs)
            }

            override fun onAppStopped() {
                touchOwnership.clear()
                destroyAllLegacyComponents()
                tree.clear()
            }

            override fun onError(message: String) {
                onFatalError?.invoke(message)
            }

            override fun resolveNativeView(nodeId: Int): View? =
                legacyComponentInstances[nodeId]?.view()

            override fun onComponentRegistered(name: String, factory: NshComponent.Factory) {
                // Registered on NshView; resolved lazily by ComposeNodeRenderer when mounted.
            }
        })

        val dm = appContext.resources.displayMetrics
        SpatialJniBridge.publishEnvironment(
            nshView,
            appContext,
            dm.density,
            appContext.resources.configuration.fontScale,
            true,
            1, // Pad / wide spatial planar idiom
            0, // Resumed
        )
    }

    fun registerComposeComponent(name: String, factory: ComposeComponentFactory) {
        composeComponents[name] = factory
    }

    fun findComposeComponent(name: String): ComposeComponentFactory? = composeComponents[name]

    fun getOrCreateLegacyComponent(nodeId: Int, name: String): NshComponent? {
        legacyComponentInstances[nodeId]?.let { return it }
        val factory = nshView.findComponentFactory(name) ?: return null
        val created = factory.create(SpatialJniBridge.newComponentContext(nshView, nodeId))
        legacyComponentInstances[nodeId] = created
        return created
    }

    fun releaseLegacyComponent(nodeId: Int) {
        legacyComponentInstances.remove(nodeId)?.let { runCatching { it.destroy() } }
    }

    private fun destroyAllLegacyComponents() {
        val all = legacyComponentInstances.values.toList()
        legacyComponentInstances.clear()
        for (c in all) runCatching { c.destroy() }
    }

    /** Reports a window root's live dimensions in dp to Taffy (`Native.resize` or `Native.rootSize`). */
    fun reportWindowBounds(rootNodeId: Int, widthDp: Float, heightDp: Float) {
        if (widthDp <= 0f || heightDp <= 0f) return
        if (rootNodeId == NodeTree.ROOT_ID) {
            SpatialJniBridge.resizeMain(nshView, widthDp, heightDp)
        } else {
            SpatialJniBridge.resizeRoot(nshView, rootNodeId, widthDp, heightDp, 0f, 0f, 0f, 0f)
        }
    }

    /** Dispatches a user close action on a secondary window root without terminating the app engine. */
    fun requestCloseWindow(rootNodeId: Int) {
        if (rootNodeId == NodeTree.ROOT_ID) return
        SpatialJniBridge.dispatchEvent(nshView, rootNodeId, SpatialJniBridge.EVENT_REQUEST_CLOSE, 0f, 0f, 0)
    }

    fun emitComponentEvent(nodeId: Int, eventName: String, payload: Any?) {
        val json = payload?.let { SpatialJniBridge.stringifyJson(it) }
        SpatialJniBridge.emitComponentEvent(nshView, nodeId, eventName, json)
    }

    fun reportComponentSize(nodeId: Int, widthDp: Float, heightDp: Float) {
        SpatialJniBridge.reportComponentSize(nshView, nodeId, widthDp, heightDp)
    }

    fun destroy() {
        touchOwnership.clear()
        destroyAllLegacyComponents()
        nshView.destroy()
    }
}

internal fun applyFocusBlurCommand(tree: NodeTree, cmd: DecodedCommand) {
    when (cmd) {
        is DecodedCommand.Focus -> tree.get(cmd.id)?.let { it.focusTrigger++ }
        is DecodedCommand.Blur -> tree.get(cmd.id)?.let { it.blurTrigger++ }
        else -> {}
    }
}

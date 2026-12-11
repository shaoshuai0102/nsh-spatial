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
import java.util.concurrent.ConcurrentHashMap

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
    val protocolVersion: NshProtocolVersion = NshProtocolVersion.V0_9_0,
    trace: Boolean = false,
) {
    val appContext: Context = context.applicationContext
    val nshView: NshView = NshView(appContext, trace)
    val tree: NodeTree = NodeTree(windowHost)
    val imageLoader: ComposeImageLoader = ComposeImageLoader { nshView }

    private val composeComponents = ConcurrentHashMap<String, ComposeComponentFactory>()
    private val legacyComponentInstances = ConcurrentHashMap<Int, NshComponent>()

    var onCommand: ((DecodedCommand) -> Unit)? = null
    var onFatalError: ((String) -> Unit)? = null

    init {
        tree.onCommandCallback = { cmd ->
            if (cmd is DecodedCommand.ComponentCommand) {
                val instance = legacyComponentInstances[cmd.id]
                if (instance != null) {
                    val args = cmd.argsJson?.let { SpatialJniBridge.parseJson(it) }
                    instance.command(cmd.name, args)
                }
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
        destroyAllLegacyComponents()
        nshView.destroy()
    }
}

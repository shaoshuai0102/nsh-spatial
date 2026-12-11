package io.nsh.spatial.pico

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.render.ComposeEngineSession
import com.longbridge.nsh.compose.render.LocalSpatialDecorator
import com.longbridge.nsh.compose.render.NshWindowRootSurface
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.compose.window.WindowDescriptor
import com.longbridge.nsh.compose.window.WindowRole
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture
import com.pico.spatial.core.ecs.resource.VideoMaterial
import com.pico.spatial.core.ecs.video.DisplayMode
import com.pico.spatial.core.ecs.video.VideoDimensionMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Slider
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.design.windows.SpatialPopup
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.LocalSpatialContainerRecenterManager
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.SpatialContainerRecenterListener
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.resize.WindowContainerConstraintsScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

data class SpatialToolbarItem(
    val id: String,
    val label: String,
    val selected: Boolean = false,
    val badge: String? = null,
)

/**
 * Top-level PICO OS 6.3+ runtime connecting `:nsh-compose-renderer` ([ComposeEngineSession]) to
 * PICO Spatial SDK's multi-window `WindowContainer`s, floating `Toolbar` ornament, `SpatialPopup`,
 * and Full Space `Stage` (2D Curved IMAX Cinema & 180°/360° SBS VR video).
 */
class PicoSpatialRuntime(
    context: Context,
    protocolVersion: NshProtocolVersion = NshProtocolVersion.V0_9_0,
    trace: Boolean = false,
) {
    companion object {
        private const val TAG = "PicoSpatialRuntime"
        const val SECONDARY_CONTAINER_ID = "nsh_secondary_window"
        const val MEDIA_CONTAINER_ID = "nsh_media_window"
        const val STAGE_CONTAINER_ID = "nsh_immersive_stage"
        const val EXTRA_WINDOW_KEY = "nsh_window_key"
    }

    val session: ComposeEngineSession = ComposeEngineSession(context, protocolVersion = protocolVersion, trace = trace)
    val stageController: PicoStageVideoController = PicoStageVideoController()
    val toolbarItems = mutableStateListOf<SpatialToolbarItem>()
    val activeDialogs = mutableStateListOf<DecodedCommand.Dialog>()

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile
    private var primaryNavigator: SpatialNavigator? = null

    init {
        installHostCapabilitiesAndHandlers()
        session.onCommand = { cmd ->
            when (cmd) {
                is DecodedCommand.Dialog -> {
                    activeDialogs.removeAll { it.dialogId == cmd.dialogId }
                    activeDialogs.add(cmd)
                }
                is DecodedCommand.CloseDialog -> {
                    activeDialogs.removeAll { it.dialogId == cmd.dialogId }
                }
                else -> {}
            }
        }
        session.windowHost.listener = object : AppWindowHost.Listener {
            override fun onWindowOpened(descriptor: WindowDescriptor) {
                val nav = primaryNavigator ?: return
                when (descriptor.role) {
                    WindowRole.SECONDARY -> {
                        nav.openWindowContainer(
                            id = SECONDARY_CONTAINER_ID,
                            tag = descriptor.windowKey,
                            bundle = Bundle().apply { putString(EXTRA_WINDOW_KEY, descriptor.windowKey) },
                        )
                    }
                    WindowRole.MEDIA_PANEL -> {
                        nav.openWindowContainer(
                            id = MEDIA_CONTAINER_ID,
                            tag = descriptor.windowKey,
                            bundle = Bundle().apply { putString(EXTRA_WINDOW_KEY, descriptor.windowKey) },
                        )
                    }
                    else -> {}
                }
            }

            override fun onWindowClosed(descriptor: WindowDescriptor) {
                val nav = primaryNavigator ?: return
                when (descriptor.role) {
                    WindowRole.SECONDARY -> nav.closeWindowContainer(SECONDARY_CONTAINER_ID, descriptor.windowKey)
                    WindowRole.MEDIA_PANEL -> nav.closeWindowContainer(MEDIA_CONTAINER_ID, descriptor.windowKey)
                    else -> {}
                }
            }
        }
    }

    /** Merges spatial capabilities (`spatial=1`, `multiWindow=1`, `vrStage=1`) into `host.params`. */
    fun buildSpatialCapabilities(extra: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val merged = LinkedHashMap<String, Any?>()
        merged.putAll(extra)
        merged["spatial"] = 1
        merged["picoSpatial"] = 1
        merged["multiWindow"] = 1
        merged["vrStage"] = 1
        return merged
    }

    fun openImmersiveStage(props: Map<*, *> = emptyMap<String, Any?>()) {
        stageController.updateFromProps(props)
        val nav = primaryNavigator ?: return
        mainScope.launch {
            val style = if (stageController.projectionMode == SpatialProjectionMode.CINEMA_2D &&
                stageController.immersionPercent in 1..99
            ) {
                StageStyle.Progressive
            } else {
                StageStyle.Full
            }
            runCatching {
                nav.openStage(STAGE_CONTAINER_ID, style)
                stageController.isStageActive = true
            }.onFailure { e ->
                Log.e(TAG, "Failed to open Stage", e)
            }
        }
    }

    fun closeImmersiveStage() {
        val nav = primaryNavigator
        stageController.detachSurface()
        stageController.isStageActive = false
        if (nav != null) {
            mainScope.launch {
                runCatching { nav.closeStage() }
            }
        }
        session.nshView.send("spatial.stage.event", mapOf("action" to "closed"))
    }

    internal fun attachNavigator(navigator: SpatialNavigator) {
        primaryNavigator = navigator
    }

    private fun installHostCapabilitiesAndHandlers() {
        val nsh = session.nshView

        // 1. Pre-configure secondary spatial window specs (`<SpatialWindow id="..." width=... height=...>`)
        nsh.handle("spatial.window.configure") { data, reply ->
            val map = data as? Map<*, *>
            if (map != null) {
                val key = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: "secondary"
                val roleStr = (map["role"] as? String) ?: "secondary"
                val role = if (roleStr == "media") WindowRole.MEDIA_PANEL else WindowRole.SECONDARY
                val w = (map["width"] as? Number)?.toFloat() ?: if (role == WindowRole.MEDIA_PANEL) 1440f else 960f
                val h = (map["height"] as? Number)?.toFloat() ?: if (role == WindowRole.MEDIA_PANEL) 810f else 780f
                val glass = (map["frostedGlass"] as? Boolean) ?: (role != WindowRole.MEDIA_PANEL)
                val title = map["title"] as? String
                session.windowHost.declareWindowSpec(
                    AppWindowHost.WindowSpec(
                        key = key,
                        role = role,
                        title = title,
                        defaultWidthDp = w,
                        defaultHeightDp = h,
                        frostedGlass = glass,
                    )
                )
            }
            reply.resolve(true)
        }

        // 2. Programmatically close a secondary spatial window by key
        nsh.handle("spatial.window.close") { data, reply ->
            val key = (data as? Map<*, *>)?.get("id") as? String
            if (key != null) {
                session.windowHost.findByKey(key)?.let { desc ->
                    session.requestCloseWindow(desc.rootNodeId)
                }
            }
            reply.resolve(true)
        }

        // 3. Configure floating bottom PICO Design `Toolbar` ornament outside main glass window
        nsh.handle("spatial.toolbar.set") { data, reply ->
            val map = data as? Map<*, *>
            val rawItems = map?.get("items") as? List<*>
            toolbarItems.clear()
            if (rawItems != null) {
                for (entry in rawItems) {
                    val item = entry as? Map<*, *> ?: continue
                    val id = item["id"] as? String ?: continue
                    val label = item["label"] as? String ?: id
                    val selected = item["selected"] as? Boolean ?: false
                    val badge = item["badge"] as? String
                    toolbarItems.add(SpatialToolbarItem(id, label, selected, badge))
                }
            }
            reply.resolve(true)
        }

        // 4. Full Space Stage (2D Curved IMAX Theater & 180°/360° SBS VR Video)
        nsh.handle("spatial.stage.open") { data, reply ->
            val props = (data as? Map<*, *>) ?: emptyMap<String, Any?>()
            openImmersiveStage(props)
            reply.resolve(true)
        }

        nsh.handle("spatial.stage.update") { data, reply ->
            val props = (data as? Map<*, *>) ?: emptyMap<String, Any?>()
            stageController.updateFromProps(props)
            reply.resolve(true)
        }

        nsh.handle("spatial.stage.close") { _, reply ->
            closeImmersiveStage()
            reply.resolve(true)
        }

        stageController.onHudEvent = { action, value ->
            nsh.send("spatial.stage.event", mapOf("action" to action, "value" to value))
        }
    }
}

/**
 * Mounts an entire NSH multi-window spatial application into PICO OS 6's [SpatialAppScope].
 *
 * Call inside `Application.onCreate()` via `launch { mountNshSpatialApp(runtime) }`.
 */
fun SpatialAppScope.mountNshSpatialApp(runtime: PicoSpatialRuntime) {
    // 1. Primary Frosted-Glass Planar Window (`ROOT_ID = 1`) + Floating PICO `Toolbar` Ornament + Popups
    DefaultWindowContainer {
        val rootModifier = Modifier
            .windowConstraints(minWidth = 720.dp, minHeight = 520.dp)
            .fillMaxSize()
        val navigator = LocalSpatialNavigator.current
        LaunchedEffect(navigator) {
            runtime.attachNavigator(navigator)
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme {
                Box(modifier = rootModifier) {
                    NshWindowRootSurface(
                        session = runtime.session,
                        rootNodeId = NodeTree.ROOT_ID,
                        isFrostedGlassWindow = true,
                    )

                    // Floating PICO Design Toolbar ornament anchored outside bottom center of main window
                    if (runtime.toolbarItems.isNotEmpty()) {
                        Toolbar(cornerSize = 24.dp) {
                            for (item in runtime.toolbarItems) {
                                Button(
                                    onClick = {
                                        runtime.session.nshView.send(
                                            "spatial.toolbar.select",
                                            mapOf("id" to item.id)
                                        )
                                    },
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                ) {
                                    val title = if (!item.badge.isNullOrEmpty()) "${item.label} · ${item.badge}" else item.label
                                    Text(
                                        text = if (item.selected) "● $title" else title,
                                        fontSize = 15.sp,
                                    )
                                }
                            }
                        }
                    }

                    // Transient Popups (`WindowRole.POPUP`) rendered as real floating PICO `SpatialPopup`s!
                    val popups = runtime.session.windowHost.activeWindows.filter { it.role == WindowRole.POPUP }
                    for (popup in popups) {
                        SpatialPopup(
                            onDismissRequest = {
                                if (popup.closeOnEscape) {
                                    runtime.session.requestCloseWindow(popup.rootNodeId)
                                }
                            },
                            disableMaterialBackground = false,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(popup.defaultWidthDp.dp)
                                    .height(popup.defaultHeightDp.dp)
                            ) {
                                NshWindowRootSurface(
                                    session = runtime.session,
                                    rootNodeId = popup.rootNodeId,
                                    isFrostedGlassWindow = true,
                                )
                            }
                        }
                    }

                    // Native system alert dialogs
                    val dialog = runtime.activeDialogs.lastOrNull()
                    if (dialog != null) {
                        val dialogTitle = dialog.title ?: ""
                        val dialogMsg = dialog.message
                        val confirmLabel = dialog.buttonTexts.firstOrNull() ?: "OK"
                        AlertDialog(
                            onDismissRequest = {
                                if (dialog.cancelable) runtime.activeDialogs.remove(dialog)
                            },
                            title = { Text(text = dialogTitle) },
                            content = {
                                if (!dialogMsg.isNullOrEmpty()) {
                                    Text(text = dialogMsg)
                                }
                            },
                            buttons = {
                                Button(onClick = { runtime.activeDialogs.remove(dialog) }) {
                                    Text(text = confirmLabel)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // 2. Independent Movable Secondary Frosted-Glass Windows (`<SpatialWindow id="detail" />`)
    WindowContainer(
        id = PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
        form = Form.Planar,
        resizeType = ContainerResizeType.ContentMinSize,
        defaultSize = WindowContainerSize(width = 960.dp, height = 780.dp),
        enableMaterialBackground = true,
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(runtime = runtime, windowKey = windowKey, frostedGlass = true)
    }

    // 3. Independent Borderless 2D Floating Media Window (`<SpatialWindow id="player" role="media" />`)
    WindowContainer(
        id = PicoSpatialRuntime.MEDIA_CONTAINER_ID,
        form = Form.Planar,
        resizeType = ContainerResizeType.ContentMinSize,
        defaultSize = WindowContainerSize(width = 1440.dp, height = 810.dp),
        enableMaterialBackground = false,
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(runtime = runtime, windowKey = windowKey, frostedGlass = false)
    }

    // 4. Full Space Immersive Stage (180°/360° SBS 8K VR Dome & 2D Curved IMAX Cinema + Floating HUD)
    Stage(id = PicoSpatialRuntime.STAGE_CONTAINER_ID) {
        PicoTheme {
            ImmersiveVideoStageScene(runtime = runtime)
        }
    }
}

@Composable
private fun WindowContainerConstraintsScope.SecondarySpatialWindowContent(
    runtime: PicoSpatialRuntime,
    windowKey: String?,
    frostedGlass: Boolean,
) {
    val rootModifier = Modifier
        .windowConstraints(minWidth = 480.dp, minHeight = 360.dp)
        .fillMaxSize()
    val navigator = LocalSpatialNavigator.current
    val descriptor = if (windowKey != null) {
        runtime.session.windowHost.activeWindows.lastOrNull { it.windowKey == windowKey }
    } else {
        runtime.session.windowHost.activeWindows.lastOrNull {
            it.role == if (frostedGlass) WindowRole.SECONDARY else WindowRole.MEDIA_PANEL
        }
    }

    // If TSX unmounted the modal root, close the PICO WindowContainer cleanly.
    LaunchedEffect(descriptor) {
        if (descriptor == null) {
            runCatching { navigator.closeWindowContainer() }
        }
    }

    if (descriptor != null) {
        // Notify TSX if user closes this independent spatial window from system window bar
        DisposableEffect(descriptor.rootNodeId) {
            onDispose {
                runtime.session.requestCloseWindow(descriptor.rootNodeId)
            }
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme {
                Box(modifier = rootModifier) {
                    NshWindowRootSurface(
                        session = runtime.session,
                        rootNodeId = descriptor.rootNodeId,
                        isFrostedGlassWindow = frostedGlass,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImmersiveVideoStageScene(runtime: PicoSpatialRuntime) {
    val ctrl = runtime.stageController
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val recenterMgr = LocalSpatialContainerRecenterManager.current

    DisposableEffect(recenterMgr) {
        val listener = object : SpatialContainerRecenterListener {
            override fun onRecenter() {
                ctrl.triggerRecenter()
            }
        }
        runCatching { recenterMgr.register(listener) }
        onDispose {
            runCatching { recenterMgr.unregister(listener) }
            ctrl.detachSurface()
        }
    }

    val mode = ctrl.projectionMode
    val aspect = ctrl.aspectRatio
    val recenterGen = ctrl.recenterGeneration

    val videoEntity = remember(mode, aspect, recenterGen) { Entity() }
    val hudEntity = remember { Entity() }
    val surfaceHolder = remember(mode) { SurfaceRenderTexture().apply { toGlobal() } }

    DisposableEffect(videoEntity, surfaceHolder) {
        onDispose {
            ctrl.detachSurface()
            runCatching { videoEntity.destroy() }
        }
    }

    // Ergonomic floating HUD positioned ~1.55m forward and ~15° below eye level
    val hudAttachment = attachmentPanelComponent(size = panelSize(760.dp, 220.dp)) {
        StageFloatingHud(
            controller = ctrl,
            onExitStage = {
                runtime.closeImmersiveStage()
                scope.launch { runCatching { navigator.closeStage() } }
            }
        )
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
    ) { content, _ ->
        val mesh = when (mode) {
            SpatialProjectionMode.VR_180_SBS -> SpatialVideoMeshes.create180Hemisphere(radiusMeters = 6.0f)
            SpatialProjectionMode.VR_360_SBS,
            SpatialProjectionMode.VR_360_MONO -> MeshResource.createSphere(6.5f)
            SpatialProjectionMode.CINEMA_2D -> {
                val widthM = 4.4f
                val heightM = (widthM / aspect.coerceIn(0.5f, 3.0f))
                SpatialVideoMeshes.createCurvedCinemaScreen(
                    widthMeters = widthM,
                    heightMeters = heightM,
                    distanceMeters = 3.6f,
                )
            }
        }

        val dimMode = when (mode) {
            SpatialProjectionMode.VR_180_SBS,
            SpatialProjectionMode.VR_360_SBS -> VideoDimensionMode.SIDE_BY_SIDE
            else -> VideoDimensionMode.MONO
        }
        val culling = when (mode) {
            SpatialProjectionMode.VR_360_SBS,
            SpatialProjectionMode.VR_360_MONO -> MaterialCullingMode.FRONT
            else -> MaterialCullingMode.BACK // Our custom 180° & curved meshes already wind inward toward origin!
        }

        val videoMaterial = VideoMaterial(
            BlendingMode.OPAQUE,
            dimMode,
            culling,
            Color4.BLACK,
        )

        if (surfaceHolder.valid) {
            videoMaterial.bindSurfaceRenderTexture(surfaceHolder)
            surfaceHolder.acquireSurface()?.let { surface ->
                ctrl.attachSurface(surface)
            }
        }

        val videoComponent = VideoComponent(mesh, videoMaterial).apply {
            if (dimMode == VideoDimensionMode.SIDE_BY_SIDE) {
                setDisplayMode(DisplayMode.STEREO)
            }
        }
        val videoTransform = TransformComponent().apply {
            setPosition(Vector3(0f, 1.5f, 0f)) // Eye-level origin in Stage (feet-centered reference frame)
        }
        videoEntity.components[TransformComponent::class.java] = videoTransform
        videoEntity.components[VideoComponent::class.java] = videoComponent
        content.addEntity(videoEntity)

        // Mount floating playback & subtitle HUD panel comfortably below center gaze
        val hudTransform = TransformComponent().apply {
            setPosition(Vector3(0f, 1.08f, -1.55f))
        }
        hudEntity.components[TransformComponent::class.java] = hudTransform
        hudEntity.components.set(hudAttachment)
        content.addEntity(hudEntity)
    }
}

@Composable
private fun StageFloatingHud(
    controller: PicoStageVideoController,
    onExitStage: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom,
    ) {
        // Stereo-comfortable subtitle cue placed at ~1.55m convergence plane above HUD bar
        if (controller.subtitleCue.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xB80A0A0E))
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    text = controller.subtitleCue,
                    color = Color.White,
                    fontSize = 20.sp,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        if (!controller.hudVisible) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .backgroundMaterial(enable = true, style = Material.Thin)
                    .spatialHoverEffect()
                    .clickable { controller.hudVisible = true }
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("显示播控", color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
            }
            return@Column
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .backgroundMaterial(enable = true, style = Material.Regular)
                .padding(horizontal = 22.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = controller.title.ifBlank {
                        when (controller.projectionMode) {
                            SpatialProjectionMode.VR_180_SBS -> "180° 3D VR"
                            SpatialProjectionMode.VR_360_SBS -> "360° 3D VR"
                            SpatialProjectionMode.VR_360_MONO -> "360° VR"
                            SpatialProjectionMode.CINEMA_2D -> "空间巨幕影院"
                        }
                    },
                    color = Color.White,
                    fontSize = 16.sp,
                    maxLines = 1,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        val next = when (controller.projectionMode) {
                            SpatialProjectionMode.CINEMA_2D -> SpatialProjectionMode.VR_180_SBS
                            SpatialProjectionMode.VR_180_SBS -> SpatialProjectionMode.VR_360_SBS
                            else -> SpatialProjectionMode.CINEMA_2D
                        }
                        controller.projectionMode = next
                        controller.onHudEvent?.invoke("modeChange", next.name)
                    }) {
                        Text(
                            when (controller.projectionMode) {
                                SpatialProjectionMode.VR_180_SBS -> "180° SBS"
                                SpatialProjectionMode.VR_360_SBS -> "360° SBS"
                                SpatialProjectionMode.VR_360_MONO -> "360°"
                                SpatialProjectionMode.CINEMA_2D -> "2D 巨幕"
                            },
                            fontSize = 13.sp,
                        )
                    }
                    Button(onClick = { controller.hudVisible = false }) {
                        Text("隐藏", fontSize = 13.sp)
                    }
                    Button(onClick = onExitStage) {
                        Text("退出沉浸", fontSize = 13.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val duration = controller.durationMs.coerceAtLeast(1f)
            val progress = (controller.positionMs / duration).coerceIn(0f, 1f)
            Slider(
                value = progress,
                onValueChange = { frac ->
                    val seekMs = (frac * duration).toLong()
                    controller.positionMs = seekMs.toFloat()
                    controller.onHudEvent?.invoke("seekMs", seekMs)
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { controller.onHudEvent?.invoke("skipMs", -10_000) }) {
                        Text("-10s", fontSize = 14.sp)
                    }
                    Button(onClick = {
                        val next = !controller.isPlaying
                        controller.isPlaying = next
                        controller.onHudEvent?.invoke(if (next) "play" else "pause", null)
                    }) {
                        Text(if (controller.isPlaying) "暂停" else "播放", fontSize = 14.sp)
                    }
                    Button(onClick = { controller.onHudEvent?.invoke("skipMs", 30_000) }) {
                        Text("+30s", fontSize = 14.sp)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { controller.triggerRecenter() }) {
                        Text("视角回正", fontSize = 13.sp)
                    }
                    Button(onClick = { controller.onHudEvent?.invoke("prevVideo", null) }) {
                        Text("上一部", fontSize = 13.sp)
                    }
                    Button(onClick = { controller.onHudEvent?.invoke("nextVideo", null) }) {
                        Text("下一部", fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

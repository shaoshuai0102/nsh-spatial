package io.nsh.spatial.pico

import android.content.Context
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.render.ComposeEngineSession
import com.longbridge.nsh.compose.render.LocalSpatialDecorator
import com.longbridge.nsh.compose.render.NshWindowRootSurface
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.compose.window.WindowDescriptor
import com.longbridge.nsh.compose.window.WindowRole
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ColorScheme
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.defaultColorScheme
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.foundation.dsl.Brightness
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Immersion as createStageImmersion
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.resize.CaptionBarType
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.resize.SpatialContainerUtils
import com.pico.spatial.ui.platform.resize.WindowContainerConstraintsScope
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

data class SpatialToolbarItem(
    val id: String,
    val label: String,
    val selected: Boolean = false,
    val badge: String? = null,
    val icon: String? = null,
    val dotBadge: Boolean = false,
)

/**
 * Theme configuration for a PICO OS 6 spatial NSH application.
 */
data class PicoSpatialThemeConfig(
    val accentColor: Color = Color(0xFFE5A00D),
    val colorScheme: ColorScheme = defaultSpatialDarkColorScheme(accentColor = accentColor),
)

/**
 * Default dark spatial [ColorScheme] calibrated for PICO OS 6 frosted-glass windows and theater stages.
 */
fun defaultSpatialDarkColorScheme(
    accentColor: Color = Color(0xFFE5A00D),
): ColorScheme = defaultColorScheme(
    fillPrimary = Color(0xFF1A1E28),
    fillSecondary = Color(0xFF12151E),
    fillTertiary = Color(0xFF0C0E14),
    fillLight = Color(0xFF252A36),
    labelPrimaryLight = Color(0xFF090A0D),
    labelPrimary = Color(0xFFF6F7FA),
    labelSecondary = Color(0xFFB7C0CE),
    labelTertiary = Color(0xFF838C9B),
    labelQuaternary = Color(0xFF5D6574),
    lightenHover = Color(0x22FFFFFF),
    lightenPressed = Color(0x34FFFFFF),
    error = Color(0xFFE54848),
    alert = Color(0xFFFFB84D),
    passable = Color(0xFF39C984),
    interaction = accentColor,
    dividerLine = Color(0x29FFFFFF),
)

/**
 * Top-level PICO OS 6.3+ runtime connecting `:nsh-compose-renderer` ([ComposeEngineSession]) to
 * PICO Spatial SDK's multi-window `WindowContainer`s (with PICO Design `56dp` right-side pairing),
 * top-edge smoked-glass spatial navigation dock, full-window overlays, and Full Space `Stage`
 * (2D/3D Curved IMAX Theater & 180°/360° VR Dome with native IPD & optics ergonomics).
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
    val stageController: PicoStageVideoController = PicoStageVideoController().apply {
        attachPreferences(context)
    }
    val toolbarItems = mutableStateListOf<SpatialToolbarItem>()
    val activeDialogs = mutableStateListOf<DecodedCommand.Dialog>()

    /** Invoked when JS declines to consume a Back press (`DefaultBack`) or requests app exit (`ExitApp`). */
    var onExitRequested: (() -> Unit)? = null

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile
    private var primaryNavigator: SpatialNavigator? = null
    private val secondaryNavigators = ConcurrentHashMap<String, SpatialNavigator>()
    private var minimizedMainWindow = false
    private val minimizedSecondaryContainers = mutableSetOf<Pair<String, String>>()
    private val minimizedSecondaryNavigators = mutableSetOf<String>()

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
                is DecodedCommand.DefaultBack, is DecodedCommand.ExitApp -> {
                    onExitRequested?.invoke()
                }
                else -> {}
            }
        }
        session.windowHost.listener = object : AppWindowHost.Listener {
            override fun onWindowOpened(descriptor: WindowDescriptor) {
                val nav = primaryNavigator ?: return
                when (descriptor.role) {
                    WindowRole.SECONDARY -> {
                        // Keep a single clean side-by-side secondary slot at Placement.right(56dp):
                        // dismiss any stale secondary window with a different key so two glass
                        // panels never overlap at the same 3D spatial pose.
                        val staleSiblings = session.windowHost.activeWindows.filter {
                            it.role == WindowRole.SECONDARY && it.windowKey != descriptor.windowKey
                        }
                        for (stale in staleSiblings) {
                            session.requestCloseWindow(stale.rootNodeId)
                            runCatching { nav.closeWindowContainer(SECONDARY_CONTAINER_ID, stale.windowKey) }
                        }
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
        if (stageController.isStageActive) return
        stageController.notifyStageActive(true)
        mainScope.launch {
            // Default to StageStyle.Full for both VR and Cinema so the video surface renders at
            // 100% native contrast against a pitch-black theater void (no progressive VST haze).
            // Only use Mixed passthrough when the caller explicitly requests low immersion (< 50%).
            val style = if (!stageController.projectionMode.isPanoramicDome &&
                stageController.immersionPercent in 1..49
            ) {
                StageStyle.Mixed
            } else {
                StageStyle.Full
            }
            val opened = runCatching {
                nav.openStage(STAGE_CONTAINER_ID, style)
            }.onFailure { e ->
                Log.e(TAG, "Failed to open Stage", e)
            }.getOrNull()

            if (opened is OpenStageResult.Allowed) {
                // Best-effort immediate hide; ImmersiveVideoStageScene also retries inside the live
                // Stage once PICO's SpatialContainerManager registers the Stage Activity as alive.
                ensureAllWindowsMinimizedForStage()
            } else {
                Log.w(TAG, "openStage did not return Allowed: $opened")
                stageController.notifyStageActive(false)
                session.nshView.send("spatial.stage.event", mapOf("action" to "closed"))
            }
        }
    }

    fun closeImmersiveStage() {
        val wasActive = stageController.isStageActive
        val nav = primaryNavigator
        stageController.detachSurface()
        stageController.notifyStageActive(false)
        if (nav != null) {
            mainScope.launch {
                // MUST restore 2D WindowContainers BEFORE closeStage(), because PICO OS 6's
                // restoreSpatialContainer requires an active Stage to succeed.
                restoreWindowsAfterStage(nav)
                if (wasActive) {
                    runCatching { nav.closeStage() }
                }
            }
        }
        if (wasActive) {
            session.nshView.send("spatial.stage.event", mapOf("action" to "closed"))
        }
    }

    /**
     * Minimizes the primary `WindowContainer` and every active secondary/media `WindowContainer`.
     * Returns `true` only once every known 2D window container confirmed `minimizeWindowContainer() == true`.
     */
    internal fun ensureAllWindowsMinimizedForStage(): Boolean {
        val nav = primaryNavigator ?: return false
        var allSucceeded = true

        // 1. Hide every active secondary/media window via both its own container navigator AND id/tag lookup
        for (win in session.windowHost.activeWindows.toList()) {
            val containerId = when (win.role) {
                WindowRole.SECONDARY -> SECONDARY_CONTAINER_ID
                WindowRole.MEDIA_PANEL -> MEDIA_CONTAINER_ID
                else -> null
            } ?: continue
            val pair = containerId to win.windowKey
            var hidden = minimizedSecondaryContainers.contains(pair) || minimizedSecondaryNavigators.contains(win.windowKey)
            if (!hidden) {
                val ownNav = secondaryNavigators[win.windowKey]
                if (ownNav != null && runCatching { ownNav.minimizeWindowContainer() }.getOrDefault(false)) {
                    minimizedSecondaryNavigators.add(win.windowKey)
                    hidden = true
                }
                if (runCatching { nav.minimizeWindowContainer(containerId, win.windowKey) }.getOrDefault(false)) {
                    minimizedSecondaryContainers.add(pair)
                    hidden = true
                }
            }
            if (!hidden) allSucceeded = false
        }

        // Also catch any secondary navigator whose window key is still alive
        for ((key, secNav) in secondaryNavigators.entries.toList()) {
            if (!minimizedSecondaryNavigators.contains(key)) {
                if (runCatching { secNav.minimizeWindowContainer() }.getOrDefault(false)) {
                    minimizedSecondaryNavigators.add(key)
                }
            }
        }

        // 2. Hide primary WindowContainer
        if (!minimizedMainWindow) {
            val ok = runCatching { nav.minimizeWindowContainer() }.getOrDefault(false)
            if (ok) {
                minimizedMainWindow = true
                Log.i(TAG, "Minimized primary WindowContainer for Stage")
            } else {
                allSucceeded = false
            }
        }
        return allSucceeded
    }

    private fun restoreWindowsAfterStage(nav: SpatialNavigator) {
        if (minimizedMainWindow) {
            runCatching { nav.restoreWindowContainer() }
            minimizedMainWindow = false
        }
        for (key in minimizedSecondaryNavigators.toList()) {
            secondaryNavigators[key]?.let { secNav ->
                runCatching { secNav.restoreWindowContainer() }
            }
        }
        minimizedSecondaryNavigators.clear()
        for ((containerId, key) in minimizedSecondaryContainers.toList()) {
            runCatching { nav.restoreWindowContainer(containerId, key) }
        }
        minimizedSecondaryContainers.clear()
    }

    internal fun attachNavigator(navigator: SpatialNavigator) {
        primaryNavigator = navigator
    }

    internal fun attachSecondaryNavigator(windowKey: String, navigator: SpatialNavigator) {
        secondaryNavigators[windowKey] = navigator
    }

    internal fun detachSecondaryNavigator(windowKey: String, navigator: SpatialNavigator) {
        secondaryNavigators.remove(windowKey, navigator)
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
                val w = (map["width"] as? Number)?.toFloat()
                    ?: if (role == WindowRole.MEDIA_PANEL) AppWindowHost.DEFAULT_MEDIA_WIDTH_DP else AppWindowHost.DEFAULT_SECONDARY_WIDTH_DP
                val h = (map["height"] as? Number)?.toFloat()
                    ?: if (role == WindowRole.MEDIA_PANEL) AppWindowHost.DEFAULT_MEDIA_HEIGHT_DP else AppWindowHost.DEFAULT_SECONDARY_HEIGHT_DP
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

        // 3. Configure floating top dark-glass spatial navigation dock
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
                    val icon = item["icon"] as? String
                    val dotBadge = item["dotBadge"] as? Boolean ?: false
                    toolbarItems.add(SpatialToolbarItem(id, label, selected, badge, icon, dotBadge))
                }
            }
            reply.resolve(true)
        }

        // 4. Full Space Stage (2D/3D Curved IMAX Theater & 180°/360° VR Video)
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
@JvmOverloads
fun SpatialAppScope.mountNshSpatialApp(
    runtime: PicoSpatialRuntime,
    colorScheme: ColorScheme = defaultSpatialDarkColorScheme(),
) {
    // 1. Primary Frosted-Glass Planar Window (`ROOT_ID = 1`) + Top-Edge Smoked-Glass Spatial Dock
    DefaultWindowContainer {
        val rootModifier = Modifier
            .windowConstraints(minWidth = 760.dp, minHeight = 520.dp)
            .fillMaxSize()
        val navigator = LocalSpatialNavigator.current
        LaunchedEffect(navigator) {
            runtime.attachNavigator(navigator)
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme(colorScheme = colorScheme) {
                Box(modifier = rootModifier) {
                    NshWindowRootSurface(
                        session = runtime.session,
                        rootNodeId = NodeTree.ROOT_ID,
                        isFrostedGlassWindow = true,
                    )

                    // Top-edge smoked-glass spatial navigation dock (PICO OS 6 TabBar position)
                    if (runtime.toolbarItems.isNotEmpty() && !runtime.stageController.isStageActive) {
                        PicoSpatialTopNavigationDock(
                            items = runtime.toolbarItems.toList(),
                            accentColor = colorScheme.interaction,
                            onSelect = { id ->
                                runtime.session.nshView.send(
                                    "spatial.toolbar.select",
                                    mapOf("id" to id),
                                )
                            },
                        )
                    }

                    // Native system alert dialogs
                    val dialog = runtime.activeDialogs.lastOrNull()
                    if (dialog != null) {
                        val dialogTitle = dialog.title ?: ""
                        val dialogMsg = dialog.message
                        val buttons = dialog.buttonTexts.ifEmpty { listOf("OK") }
                        AlertDialog(
                            onDismissRequest = {
                                if (dialog.cancelable) {
                                    runtime.activeDialogs.remove(dialog)
                                    SpatialJniBridge.dispatchDialogResult(runtime.session.nshView, dialog.dialogId, -1)
                                }
                            },
                            title = { Text(text = dialogTitle) },
                            content = {
                                if (!dialogMsg.isNullOrEmpty()) {
                                    Text(text = dialogMsg)
                                }
                            },
                            buttons = {
                                buttons.forEachIndexed { idx, label ->
                                    Button(onClick = {
                                        runtime.activeDialogs.remove(dialog)
                                        SpatialJniBridge.dispatchDialogResult(runtime.session.nshView, dialog.dialogId, idx)
                                    }) {
                                        Text(text = label)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // 2. Side-by-Side Secondary Frosted-Glass Windows (`<SpatialWindow role="secondary" />`)
    // Placed 56dp to the right of the primary window at matching 780dp height (620×780 ergonomic
    // inspector proportions) with an always-visible system drag caption bar (`CaptionBarType.Default`).
    WindowContainer(
        id = PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
        form = Form.Planar,
        properties = {
            val spec = runtime.session.windowHost.latestSpecForRole(WindowRole.SECONDARY)
            val widthDp = (spec?.defaultWidthDp ?: AppWindowHost.DEFAULT_SECONDARY_WIDTH_DP).coerceIn(460f, 1600f)
            val heightDp = (spec?.defaultHeightDp ?: AppWindowHost.DEFAULT_SECONDARY_HEIGHT_DP).coerceIn(480f, 1200f)
            defaultSize = WindowContainerSize(width = widthDp.dp, height = heightDp.dp)
            resizeType = ContainerResizeType.ContentMinSize
            enableMaterialBackground = spec?.frostedGlass ?: true
            defaultCaptionBarType = CaptionBarType.Default
            placement = {
                val anchor = containers.firstOrNull {
                    it.id != PicoSpatialRuntime.SECONDARY_CONTAINER_ID &&
                        it.id != PicoSpatialRuntime.MEDIA_CONTAINER_ID
                }
                if (anchor != null) Placement.right(anchor, offset = 56.dp) else Placement.none()
            }
        },
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(
            runtime = runtime,
            windowKey = windowKey,
            frostedGlass = true,
            colorScheme = colorScheme,
        )
    }

    // 3. Independent Borderless 2D Floating Media Window (`<SpatialWindow id="player" role="media" />`)
    WindowContainer(
        id = PicoSpatialRuntime.MEDIA_CONTAINER_ID,
        form = Form.Planar,
        properties = {
            val spec = runtime.session.windowHost.latestSpecForRole(WindowRole.MEDIA_PANEL)
            val widthDp = (spec?.defaultWidthDp ?: AppWindowHost.DEFAULT_MEDIA_WIDTH_DP).coerceIn(640f, 2200f)
            val heightDp = (spec?.defaultHeightDp ?: AppWindowHost.DEFAULT_MEDIA_HEIGHT_DP).coerceIn(360f, 1400f)
            defaultSize = WindowContainerSize(width = widthDp.dp, height = heightDp.dp)
            resizeType = ContainerResizeType.ContentMinSize
            enableMaterialBackground = false
            defaultCaptionBarType = CaptionBarType.Default
        },
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(
            runtime = runtime,
            windowKey = windowKey,
            frostedGlass = false,
            colorScheme = colorScheme,
        )
    }

    // 4. Full Space Immersive Stage (180°/360° 3D VR Dome & 2D/3D Curved IMAX Cinema + Floating HUD)
    // Configured with default 95% immersion & Brightness.Dark so cinema launches in deep theater darkness.
    Stage(
        id = PicoSpatialRuntime.STAGE_CONTAINER_ID,
        immersion = createStageImmersion(95, 20, 100),
        brightness = Brightness.Dark,
    ) {
        PicoTheme(colorScheme = colorScheme) {
            ImmersiveVideoStageScene(runtime = runtime)
        }
    }
}

/**
 * Convenience overload mounting an NSH spatial app with a [PicoSpatialThemeConfig].
 */
fun SpatialAppScope.mountNshSpatialApp(
    runtime: PicoSpatialRuntime,
    theme: PicoSpatialThemeConfig,
) = mountNshSpatialApp(runtime = runtime, colorScheme = theme.colorScheme)

@Composable
private fun WindowContainerConstraintsScope.SecondarySpatialWindowContent(
    runtime: PicoSpatialRuntime,
    windowKey: String?,
    frostedGlass: Boolean,
    colorScheme: ColorScheme,
) {
    val rootModifier = Modifier
        .windowConstraints(minWidth = 480.dp, minHeight = 460.dp)
        .fillMaxSize()
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val navigator = LocalSpatialNavigator.current
    val effectiveKey = windowKey ?: if (frostedGlass) "secondary" else "media"

    DisposableEffect(effectiveKey, navigator) {
        runtime.attachSecondaryNavigator(effectiveKey, navigator)
        onDispose {
            runtime.detachSecondaryNavigator(effectiveKey, navigator)
        }
    }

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
        // Apply configured default window dimensions if `spatial.window.configure` arrived asynchronously
        // right after `openWindowContainer` first created the container.
        LaunchedEffect(descriptor.windowKey, descriptor.defaultWidthDp, descriptor.defaultHeightDp) {
            val targetW = (descriptor.defaultWidthDp * density).roundToInt()
            val targetH = (descriptor.defaultHeightDp * density).roundToInt()
            if (targetW > 0 && targetH > 0) {
                runCatching {
                    SpatialContainerUtils.resizeCurrentWindowContainer(context, targetW, targetH)
                }
            }
        }
        // Notify TSX only if user closed this independent spatial window from system chrome while still mounted
        DisposableEffect(descriptor.rootNodeId) {
            onDispose {
                if (runtime.session.windowHost.windowsByNodeId.containsKey(descriptor.rootNodeId)) {
                    runtime.session.requestCloseWindow(descriptor.rootNodeId)
                }
            }
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme(colorScheme = colorScheme) {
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

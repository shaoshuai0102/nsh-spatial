package io.nsh.spatial.pico

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.longbridge.nsh.NshView
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.render.ComposeEngineSession
import com.longbridge.nsh.compose.render.LocalSpatialDecorator
import com.longbridge.nsh.compose.render.NshWindowRootSurface
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.window.AndroidMultiWindowLifecycle
import com.longbridge.nsh.window.MainWindowSuppressionCoordinator
import com.longbridge.nsh.window.MainWindowVisibilityAction
import com.longbridge.nsh.window.MultiWindowStageTracker
import com.longbridge.nsh.window.PlanarStageConflictAction
import com.longbridge.nsh.window.PlatformWindowDriver
import com.longbridge.nsh.window.WindowDefaults
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowPlacementPolicy
import com.longbridge.nsh.window.WindowRegistry
import com.longbridge.nsh.window.WindowRole
import com.longbridge.nsh.window.WindowSpec
import com.pico.spatial.core.container.SpatialContainerType
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ColorScheme
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.defaultColorScheme
import com.pico.spatial.ui.design.windows.AlertDialog
import com.pico.spatial.ui.foundation.dsl.Brightness
import com.pico.spatial.ui.foundation.dsl.ContainerProxy
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Immersion
import com.pico.spatial.ui.foundation.dsl.Immersion as createStageImmersion
import com.pico.spatial.ui.foundation.dsl.Placement
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.MaterialHighlight
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.LocalWindowContainerParamsUpdater
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.resize.CaptionBarType
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import com.pico.spatial.ui.platform.resize.SpatialContainerUtils
import com.pico.spatial.ui.platform.resize.WindowContainerConstraintsScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
 * Java-friendly factory constructing a PICO Full Space [Immersion] range.
 */
@JvmOverloads
fun createPicoStageImmersion(
    defaultPercent: Int = 95,
    minPercent: Int = 20,
    maxPercent: Int = 100,
): Immersion = createStageImmersion(defaultPercent, minPercent, maxPercent)

/**
 * Top-level PICO OS 6.3+ runtime connecting `:nsh-window-android` + `:nsh-compose-renderer` to
 * PICO Spatial SDK's multi-window `WindowContainer`s, companion HUD containers, debounced
 * multi-Activity foreground lifecycle, and Full Space `Stage`.
 */
class PicoSpatialRuntime @JvmOverloads constructor(
    context: Context,
    protocolVersion: NshProtocolVersion = SpatialJniBridge.runtimeProtocolVersion(),
    trace: Boolean = false,
    allStoppedDebounceMs: Long = AndroidMultiWindowLifecycle.DEFAULT_ALL_STOPPED_DEBOUNCE_MS,
) : PlatformWindowDriver {

    companion object {
        private const val TAG = "PicoSpatialRuntime"
        const val SECONDARY_CONTAINER_ID: String = "nsh_secondary_window"
        const val MEDIA_CONTAINER_ID: String = "nsh_media_window"
        const val STAGE_CONTAINER_ID: String = "nsh_immersive_stage"
        const val EXTRA_WINDOW_KEY: String = AndroidMultiWindowLifecycle.EXTRA_WINDOW_KEY
    }

    private data class CompanionWindowEntry(
        val containerId: String,
        val defaultTag: String?,
        val activeTags: MutableSet<String> = CopyOnWriteArraySet(),
    )

    val appContext: Context = context.applicationContext
    val session: ComposeEngineSession = ComposeEngineSession(appContext, protocolVersion = protocolVersion, trace = trace)
    val windowRegistry: WindowRegistry
        get() = session.windowRegistry
    val stageTracker: MultiWindowStageTracker = MultiWindowStageTracker()
    val mainSuppressionCoordinator: MainWindowSuppressionCoordinator = MainWindowSuppressionCoordinator()
    val windowLifecycle: AndroidMultiWindowLifecycle = AndroidMultiWindowLifecycle(
        windowRegistry = windowRegistry,
        allStoppedDebounceMs = allStoppedDebounceMs,
    )
    val stageController: PicoStageVideoController = PicoStageVideoController().apply {
        attachPreferences(appContext)
    }
    val toolbarItems = mutableStateListOf<SpatialToolbarItem>()
    internal val sideToolbar = PicoSideToolbarState()
    internal val windowMaterials = PicoWindowMaterials()
    val activeDialogs = mutableStateListOf<DecodedCommand.Dialog>()
    var isMainWindowSuppressed: Boolean by mutableStateOf(false)
        private set

    /** Invoked when JS declines to consume a Back press (`DefaultBack`) or requests app exit (`ExitApp`). */
    var onExitRequested: (() -> Unit)? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var primaryNavigator: SpatialNavigator? = null
    private val secondaryNavigators = ConcurrentHashMap<String, SpatialNavigator>()
    private val openingDescriptorByContainer = ConcurrentHashMap<String, WindowDescriptor>()
    private val companionWindows = ConcurrentHashMap<String, CompanionWindowEntry>()
    private val companionTracker = PicoCompanionWindowTracker()

    private var minimizedMainWindow = false
    private val minimizedSecondaryContainers = CopyOnWriteArraySet<Pair<String, String>>()
    private val minimizedSecondaryNavigators = CopyOnWriteArraySet<String>()

    init {
        windowRegistry.driver = this
        windowRegistry.addListener(object : WindowRegistry.Listener {
            override fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {
                if (replacement.hideMainWhileOpen) {
                    applyMainSuppressionAction(
                        mainSuppressionCoordinator.onWindowOpenedOrUpdated(
                            windowKey = replacement.windowKey,
                            hideMainWhileOpen = true,
                        )
                    )
                }
            }
        })
        windowLifecycle.activityClassifier = AndroidMultiWindowLifecycle.ActivityClassifier { activity ->
            classifyPicoActivity(activity)
        }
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
    }

    // ---- PlatformWindowDriver implementation ----

    override fun openWindow(descriptor: WindowDescriptor) {
        val containerId = containerIdForRole(descriptor.role) ?: return
        openingDescriptorByContainer[containerId] = descriptor
        val bundle = Bundle().apply { putString(EXTRA_WINDOW_KEY, descriptor.windowKey) }
        val nav = primaryNavigator
        if (nav != null) {
            runCatching {
                nav.openWindowContainer(
                    id = containerId,
                    tag = descriptor.windowKey,
                    bundle = bundle,
                )
            }
        } else {
            PicoSdkContainerCompat.openWindowContainer(appContext, containerId, descriptor.windowKey, bundle)
        }
        applyMainSuppressionAction(
            mainSuppressionCoordinator.onWindowOpenedOrUpdated(
                windowKey = descriptor.windowKey,
                hideMainWhileOpen = descriptor.hideMainWhileOpen,
            )
        )
    }

    override fun updateWindow(descriptor: WindowDescriptor) {
        val containerId = containerIdForRole(descriptor.role) ?: return
        openingDescriptorByContainer[containerId] = descriptor
        applyMainSuppressionAction(
            mainSuppressionCoordinator.onWindowOpenedOrUpdated(
                windowKey = descriptor.windowKey,
                hideMainWhileOpen = descriptor.hideMainWhileOpen,
            )
        )
    }

    override fun closeWindow(descriptor: WindowDescriptor) {
        val containerId = containerIdForRole(descriptor.role) ?: return
        val nav = primaryNavigator
        if (nav != null) {
            runCatching { nav.closeWindowContainer(containerId, descriptor.windowKey) }
        } else {
            PicoSdkContainerCompat.closeWindowContainer(containerId, descriptor.windowKey)
        }
        val replacedBySameSuppressingKey =
            windowRegistry.findByKey(descriptor.windowKey)?.hideMainWhileOpen == true
        if (!replacedBySameSuppressingKey) {
            applyMainSuppressionAction(
                mainSuppressionCoordinator.onWindowClosed(descriptor.windowKey)
            )
        }
    }

    override fun focusWindow(windowKey: String): Boolean {
        if (windowKey.isBlank()) return false
        if (windowKey == WindowRegistry.MAIN_KEY) {
            var handled = restoreMainWindow()
            mainSuppressionCoordinator.onMainWindowRestoredExternally()
            val liveMain = windowLifecycle.findActivityForWindow(WindowRegistry.MAIN_KEY)
            if (liveMain != null) {
                moveActivityTaskToFront(liveMain)
                handled = true
            }
            val mainCls = windowLifecycle.getMainActivityClass()
            if (mainCls != null) {
                runCatching {
                    val intent = Intent(appContext, mainCls).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                    appContext.startActivity(intent)
                    handled = true
                }
            }
            return handled
        }

        val descriptor = windowRegistry.findByKey(windowKey)
        val spec = windowRegistry.findSpec(windowKey)
        val role = descriptor?.role ?: spec?.role ?: WindowRole.SECONDARY
        val containerId = containerIdForRole(role) ?: SECONDARY_CONTAINER_ID
        if (descriptor != null) {
            openingDescriptorByContainer[containerId] = descriptor
        }

        secondaryNavigators[windowKey]?.let { secNav ->
            PicoSdkContainerCompat.restoreWindowContainerForce(secNav)
        }
        PicoSdkContainerCompat.restoreWindowContainerForce(containerId, windowKey)

        val bundle = Bundle().apply { putString(EXTRA_WINDOW_KEY, windowKey) }
        val nav = primaryNavigator
        if (nav != null) {
            runCatching { nav.openWindowContainer(containerId, windowKey, bundle) }
        } else {
            PicoSdkContainerCompat.openWindowContainer(appContext, containerId, windowKey, bundle)
        }

        windowLifecycle.findActivityForWindow(windowKey)?.let { act ->
            moveActivityTaskToFront(act)
        }
        return true
    }

    override fun minimizeAllPlanarWindows(): Boolean = minimizeAllPlanarWindowsForStage()

    /**
     * Merges spatial & generic multi-window capabilities (`spatial=1`, `picoSpatial=1`,
     * `multiWindow=1`, `vrStage=1`, `appWindowProtocol=1`) into `host.params`.
     */
    @JvmOverloads
    fun buildSpatialCapabilities(extra: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val merged = LinkedHashMap<String, Any?>()
        merged.putAll(extra)
        merged["spatial"] = 1
        merged["picoSpatial"] = 1
        merged["multiWindow"] = 1
        merged["vrStage"] = 1
        merged["appWindowProtocol"] = 1
        merged["windowMaterialProtocol"] = 1
        merged["sideToolbarProtocol"] = 1
        if (session.protocolVersion == NshProtocolVersion.V0_10_1) {
            merged["nativeGlass"] = 1
        } else {
            merged.remove("nativeGlass")
        }
        return merged
    }

    // ---- Companion / Floating HUD WindowContainer Management ----

    /**
     * Registers a companion `WindowContainer` (such as a floating cinema HUD panel).
     *
     * Companion windows are excluded from planar workspace restore sweeps, excluded from side-by-side
     * secondary window anchor candidates, and closed automatically when the immersive `Stage` closes.
     */
    @JvmOverloads
    fun registerCompanionWindow(containerId: String, defaultTag: String? = null) {
        if (containerId.isBlank()) return
        companionWindows[containerId] = CompanionWindowEntry(containerId = containerId, defaultTag = defaultTag)
        windowLifecycle.registerCompanionWindowId(containerId)
    }

    fun isCompanionWindow(containerId: String?): Boolean =
        !containerId.isNullOrBlank() && companionWindows.containsKey(containerId)

    internal fun companionContainerIdsSnapshot(): Set<String> = LinkedHashSet(companionWindows.keys)

    fun showCompanionWindow(containerId: String): Boolean =
        showCompanionWindow(context = null, containerId = containerId, tag = null)

    @JvmOverloads
    fun showCompanionWindow(context: Context?, containerId: String, tag: String? = null): Boolean {
        if (containerId.isBlank()) return false
        val entry = companionWindows[containerId]
        val effectiveTag = tag ?: entry?.defaultTag
        if (effectiveTag != null && entry != null) {
            entry.activeTags.add(effectiveTag)
        }

        val nav = primaryNavigator
        val presence = PicoSdkContainerCompat.probeLiveWindowContainer(containerId, effectiveTag)
        val action = companionTracker.resolveShowAction(containerId, effectiveTag, presence)
        if (action == CompanionShowAction.RESTORE_EXISTING) {
            val restored = if (nav != null) {
                PicoSdkContainerCompat.restoreWindowContainerForce(nav, containerId, effectiveTag)
            } else {
                PicoSdkContainerCompat.restoreWindowContainerForce(containerId, effectiveTag)
            }
            if (restored) {
                companionTracker.markOpened(containerId, effectiveTag)
                return true
            }
        }

        val bundle = Bundle().apply {
            putString(AndroidMultiWindowLifecycle.EXTRA_COMPANION_ID, containerId)
        }
        if (nav != null) {
            val opened = runCatching {
                nav.openWindowContainer(containerId, effectiveTag, bundle)
                true
            }.getOrDefault(false)
            if (opened) {
                companionTracker.markOpened(containerId, effectiveTag)
            }
            return opened
        }
        val targetContext = context ?: activeActivity() ?: appContext
        PicoSdkContainerCompat.openWindowContainer(targetContext, containerId, effectiveTag, bundle)
        companionTracker.markOpened(containerId, effectiveTag)
        return true
    }

    @JvmOverloads
    fun hideCompanionWindow(containerId: String, tag: String? = null): Boolean {
        if (containerId.isBlank()) return false
        val effectiveTag = tag ?: companionWindows[containerId]?.defaultTag
        val presence = PicoSdkContainerCompat.probeLiveWindowContainer(containerId, effectiveTag)
        val action = companionTracker.resolveHideAction(containerId, effectiveTag, presence)
        if (action == CompanionHideAction.SKIP_ABSENT) {
            return false
        }
        val nav = primaryNavigator
        val minimized = if (nav != null) {
            PicoSdkContainerCompat.minimizeWindowContainerSafe(nav, containerId, effectiveTag)
        } else {
            PicoSdkContainerCompat.minimizeWindowContainerSafe(containerId, effectiveTag)
        }
        if (minimized) return true
        return closeCompanionWindow(containerId, effectiveTag)
    }

    @JvmOverloads
    fun closeCompanionWindow(containerId: String, tag: String? = null): Boolean {
        if (containerId.isBlank()) return false
        val entry = companionWindows[containerId]
        val effectiveTag = tag ?: entry?.defaultTag
        if (effectiveTag != null) {
            entry?.activeTags?.remove(effectiveTag)
        }
        val hadLocalRecord = companionTracker.hasLocalRecord(containerId, effectiveTag)
        val presence = PicoSdkContainerCompat.probeLiveWindowContainer(containerId, effectiveTag)
        companionTracker.markClosed(containerId, effectiveTag)
        if (presence == PicoSdkContainerCompat.ContainerPresence.ABSENT && !hadLocalRecord) {
            return true
        }
        val nav = primaryNavigator
        if (nav != null) {
            runCatching { nav.closeWindowContainer(containerId, effectiveTag) }
        } else {
            PicoSdkContainerCompat.closeWindowContainer(containerId, effectiveTag)
        }
        return true
    }

    fun closeAllCompanionWindows() {
        for (entry in companionWindows.values) {
            val tagsSnapshot = ArrayList(entry.activeTags)
            entry.activeTags.clear()
            if (tagsSnapshot.isEmpty()) {
                closeCompanionWindow(entry.containerId, entry.defaultTag)
            } else {
                for (t in tagsSnapshot) {
                    closeCompanionWindow(entry.containerId, t)
                }
                if (entry.defaultTag == null || !tagsSnapshot.contains(entry.defaultTag)) {
                    closeCompanionWindow(entry.containerId, entry.defaultTag)
                }
            }
        }
    }

    fun isPlanarWorkspaceActivity(activity: Activity?): Boolean =
        windowLifecycle.isPlanarWorkspaceActivity(activity)

    // ---- Multi-Window & Stage Lifecycle Closure ----

    fun bindMainActivityClass(cls: Class<out Activity>) {
        windowLifecycle.bindMainActivityClass(cls)
    }

    fun setForegroundLifecycleListener(listener: AndroidMultiWindowLifecycle.ForegroundListener?) {
        windowLifecycle.foregroundListener = listener
    }

    @JvmOverloads
    fun setForegroundLifecycleCallbacks(
        onForegroundEntered: Runnable? = null,
        onAllWindowsStopped: Runnable? = null,
    ) {
        if (onForegroundEntered == null && onAllWindowsStopped == null) {
            windowLifecycle.foregroundListener = null
            return
        }
        windowLifecycle.foregroundListener = object : AndroidMultiWindowLifecycle.ForegroundListener {
            override fun onForegroundEntered() {
                onForegroundEntered?.run()
            }

            override fun onAllWindowsStopped() {
                onAllWindowsStopped?.run()
            }
        }
    }

    fun noteActivityStarted(activity: Activity) {
        val classification = windowLifecycle.classifyActivity(activity)
        if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.STAGE) {
            notifyStageActivityStarted()
            return
        }
        if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.MAIN_PLANAR ||
            classification.role == AndroidMultiWindowLifecycle.ActivityRole.SECONDARY_PLANAR
        ) {
            session.nshView.setPresentingActivity(activity)
        }
        windowLifecycle.noteActivityStarted(activity)

        if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.MAIN_PLANAR ||
            classification.role == AndroidMultiWindowLifecycle.ActivityRole.SECONDARY_PLANAR
        ) {
            when (stageTracker.onPlanarWindowStarted()) {
                PlanarStageConflictAction.MINIMIZE_PLANAR_FOR_ACTIVE_STAGE -> {
                    minimizeAllPlanarWindowsForStage()
                }
                PlanarStageConflictAction.CLOSE_BACKGROUNDED_STAGE_AND_RESTORE_WINDOWS -> {
                    closeImmersiveStageNow()
                }
                PlanarStageConflictAction.NONE -> {
                    if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.SECONDARY_PLANAR &&
                        mainSuppressionCoordinator.shouldSuppressMainWindow &&
                        !minimizedMainWindow
                    ) {
                        minimizeMainWindowForSuppression()
                    }
                }
            }
        }
    }

    fun noteActivityResumed(activity: Activity) {
        if (isPlanarWorkspaceActivity(activity)) {
            session.nshView.setPresentingActivity(activity)
        }
        windowLifecycle.noteActivityResumed(activity)
    }

    fun noteActivityStopped(activity: Activity) {
        val classification = windowLifecycle.classifyActivity(activity)
        if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.STAGE) {
            notifyStageActivityStopped()
            return
        }
        windowLifecycle.noteActivityStopped(activity)
    }

    fun noteActivityDestroyed(activity: Activity) {
        val classification = windowLifecycle.classifyActivity(activity)
        if (classification.role == AndroidMultiWindowLifecycle.ActivityRole.COMPANION) {
            val companionId = PicoSdkContainerCompat.tryRetrieveContainer(activity)?.name
                ?: runCatching {
                    val intent = activity.intent
                    intent?.getBundleExtra(AndroidMultiWindowLifecycle.EXTRA_PICO_DATA_BUNDLE)
                        ?.getString(AndroidMultiWindowLifecycle.EXTRA_COMPANION_ID)
                        ?: intent?.getStringExtra(AndroidMultiWindowLifecycle.EXTRA_COMPANION_ID)
                }.getOrNull()
            if (!companionId.isNullOrBlank()) {
                companionTracker.markContainerClosedAllTags(companionId)
            }
        }
        val closedSecondaryKey = windowLifecycle.noteActivityDestroyed(activity)
        if (closedSecondaryKey != null) {
            applyMainSuppressionAction(
                mainSuppressionCoordinator.onWindowClosed(closedSecondaryKey)
            )
            windowRegistry.findByKey(closedSecondaryKey)?.let { desc ->
                session.requestCloseWindow(desc.rootNodeId)
            }
            val payload = mapOf("id" to closedSecondaryKey, "windowId" to closedSecondaryKey)
            session.nshView.send("appWindow.closed", payload)
            session.nshView.send("spatial.window.closed", payload)
        }
    }

    fun handleBack(activity: Activity?): Boolean {
        val isStage = stageController.isStageActive ||
            stageTracker.isStageActivityStarted ||
            windowLifecycle.classifyActivity(activity).role == AndroidMultiWindowLifecycle.ActivityRole.STAGE
        if (isStage) {
            closeImmersiveStageNow()
            return true
        }
        val windowId = windowLifecycle.resolveWindowId(activity)
        if (windowId != null && windowId != WindowRegistry.MAIN_KEY) {
            val payload = mapOf("id" to windowId, "windowId" to windowId)
            session.nshView.send("appWindow.back", payload)
            session.nshView.send("spatial.window.back", payload)
            return true
        }
        return session.nshView.handleBack()
    }

    fun activeActivity(): Activity? = windowLifecycle.activeActivity()

    fun activeWindowId(): String? = windowLifecycle.activeWindowId()

    fun isActiveWindowCapturingDirectionalInput(): Boolean =
        windowLifecycle.isWindowCapturingDirectionalInput(activeWindowId())

    fun isWindowCapturingDirectionalInput(windowId: String?): Boolean =
        windowLifecycle.isWindowCapturingDirectionalInput(windowId)

    fun emitWindowInput(windowId: String, action: String) {
        if (windowId.isBlank() || action.isBlank()) return
        val payload = mapOf(
            "id" to windowId,
            "windowId" to windowId,
            "action" to action,
        )
        session.nshView.send("appWindow.input", payload)
        session.nshView.send("spatial.window.input", payload)
    }

    fun notifyStageOpenRequested() {
        stageTracker.onStageOpenRequested()
        mainSuppressionCoordinator.onStageEntered()
    }

    fun notifyStageActivityStarted() {
        stageTracker.onStageActivityStarted()
        mainSuppressionCoordinator.onStageEntered()
        windowLifecycle.noteStageStarted()
        stageController.notifyStageActive(true)
    }

    fun notifyStageActivityStopped() {
        stageTracker.onStageActivityStopped()
        windowLifecycle.noteStageStopped()
    }

    @JvmOverloads
    fun handleIncomingIntent(
        intent: Intent?,
        onAppLink: ((Intent) -> Unit)? = null,
    ) {
        if (intent == null) return
        session.nshView.handleNotificationIntent(intent)

        if (Intent.ACTION_VIEW == intent.action && !intent.dataString.isNullOrEmpty()) {
            if (stageTracker.isStageLogicalOpen || stageController.isStageActive) {
                closeImmersiveStageNow()
            } else {
                restoreActiveWorkspaceWindows()
            }
            if (onAppLink != null) {
                onAppLink.invoke(intent)
            } else {
                session.nshView.handleUrlSchemeIntent(intent)
            }
            return
        }

        if (AndroidMultiWindowLifecycle.isLauncherRestoreIntent(intent)) {
            if (stageTracker.isStageBackgrounded) {
                closeImmersiveStageNow()
            } else if (stageTracker.shouldRestoreWorkspaceOnDockIntent()) {
                restoreActiveWorkspaceWindows()
            }
        }
    }

    // ---- Stage & Planar Workspace Visibility Coordination ----

    @JvmOverloads
    fun openImmersiveStage(props: Map<*, *> = emptyMap<String, Any?>()) {
        stageController.updateFromProps(props)
        val nav = primaryNavigator ?: return
        if (stageController.isStageActive) return
        notifyStageOpenRequested()
        stageController.notifyStageActive(true)
        mainScope.launch {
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
                minimizeAllPlanarWindowsForStage()
            } else {
                Log.w(TAG, "openStage did not return Allowed: $opened")
                stageTracker.onStageClosed()
                val shouldRestoreMain = mainSuppressionCoordinator.onStageExited()
                syncMainWindowSuppressedState()
                windowLifecycle.noteStageStopped()
                stageController.notifyStageActive(false)
                if (shouldRestoreMain && minimizedMainWindow) {
                    restoreMainWindow()
                }
                session.nshView.send("spatial.stage.event", mapOf("action" to "closed"))
            }
        }
    }

    fun closeImmersiveStage() {
        val wasActive = stageController.isStageActive || stageTracker.isStageLogicalOpen
        val nav = primaryNavigator
        closeAllCompanionWindows()
        stageTracker.onStageClosed()
        mainSuppressionCoordinator.onStageExited()
        syncMainWindowSuppressedState()
        windowLifecycle.noteStageStopped()
        stageController.unbindSurface()
        stageController.notifyStageActive(false)
        if (nav != null) {
            mainScope.launch {
                restoreAllPlanarWindows()
                if (wasActive) {
                    runCatching { nav.closeStage() }
                }
            }
        } else {
            restoreAllPlanarWindows()
        }
        if (wasActive) {
            session.nshView.send("spatial.stage.event", mapOf("action" to "closed"))
        }
    }

    /**
     * Immediate deterministic Stage exit closure:
     * 1. Synchronously closes all registered companion windows;
     * 2. Marks Stage exited in [stageTracker] & [mainSuppressionCoordinator];
     * 3. Restores planar workspace windows via [PicoSdkContainerCompat];
     * 4. Invokes [closeImmersiveStage];
     * 5. Posts next-frame `closeStage(STAGE_CONTAINER_ID)` + a second [restoreAllPlanarWindows] pass.
     */
    fun closeImmersiveStageNow() {
        closeAllCompanionWindows()
        mainSuppressionCoordinator.onStageExited()
        syncMainWindowSuppressedState()
        restoreAllPlanarWindows()
        closeImmersiveStage()
        mainHandler.post {
            PicoSdkContainerCompat.closeStageById(STAGE_CONTAINER_ID)
            restoreAllPlanarWindows()
        }
    }

    /**
     * Temporarily minimizes only the primary `WindowContainer` (and hides its top `Augment` dock
     * via [isMainWindowSuppressed]) while one or more `hideMainWhileOpen = true` windows are open.
     */
    fun minimizeMainWindowForSuppression(): Boolean {
        val nav = primaryNavigator
        var hidden = false
        if (nav != null && PicoSdkContainerCompat.minimizeWindowContainerSafe(nav)) {
            hidden = true
        }
        if (!hidden) {
            PicoSdkContainerCompat.getDefaultContainerName()?.let { defaultName ->
                if (PicoSdkContainerCompat.minimizeWindowContainerSafe(defaultName, null)) {
                    hidden = true
                }
            }
        }
        if (hidden) {
            minimizedMainWindow = true
        }
        return hidden
    }

    /**
     * Restores visibility of the primary `WindowContainer`, bypassing PICO SDK's `"There is no stage open"`
     * guard via [PicoSdkContainerCompat].
     */
    fun restoreMainWindow(): Boolean {
        var restored = false
        primaryNavigator?.let { nav ->
            if (PicoSdkContainerCompat.restoreWindowContainerForce(nav)) {
                restored = true
            }
        }
        if (!restored) {
            PicoSdkContainerCompat.getDefaultContainerName()?.let { defaultName ->
                if (PicoSdkContainerCompat.restoreWindowContainerForce(defaultName, null)) {
                    restored = true
                }
            }
        }
        minimizedMainWindow = false
        return restored
    }

    /**
     * Minimizes the primary `WindowContainer` and every active secondary/media `WindowContainer`,
     * excluding registered companion windows.
     */
    fun minimizeAllPlanarWindowsForStage(): Boolean {
        val nav = primaryNavigator
        var allSucceeded = nav != null

        if (nav != null) {
            for (win in windowRegistry.activeWindowsSnapshot()) {
                val containerId = containerIdForRole(win.role) ?: continue
                val pair = containerId to win.windowKey
                var hidden = minimizedSecondaryContainers.contains(pair) ||
                    minimizedSecondaryNavigators.contains(win.windowKey)
                if (!hidden) {
                    val ownNav = secondaryNavigators[win.windowKey]
                    if (ownNav != null && PicoSdkContainerCompat.minimizeWindowContainerSafe(ownNav)) {
                        minimizedSecondaryNavigators.add(win.windowKey)
                        hidden = true
                    }
                    if (PicoSdkContainerCompat.minimizeWindowContainerSafe(nav, containerId, win.windowKey)) {
                        minimizedSecondaryContainers.add(pair)
                        hidden = true
                    }
                }
                if (!hidden) allSucceeded = false
            }

            for ((key, secNav) in secondaryNavigators.entries.toList()) {
                if (!minimizedSecondaryNavigators.contains(key)) {
                    if (PicoSdkContainerCompat.minimizeWindowContainerSafe(secNav)) {
                        minimizedSecondaryNavigators.add(key)
                    }
                }
            }

            if (!minimizedMainWindow) {
                val ok = PicoSdkContainerCompat.minimizeWindowContainerSafe(nav)
                if (ok) {
                    minimizedMainWindow = true
                } else {
                    allSucceeded = false
                }
            }
        }

        val sdkSweepOk = PicoSdkContainerCompat.minimizeAllRegisteredPlanarContainers(companionWindows.keys)
        return allSucceeded || sdkSweepOk
    }

    /**
     * Restores visibility of planar workspace windows, bypassing PICO SDK's `"There is no stage open"`
     * guard via [PicoSdkContainerCompat], excluding registered companion windows, and keeping the
     * primary window suppressed whenever at least one live `hideMainWhileOpen = true` window remains open.
     */
    override fun restoreAllPlanarWindows(): Int {
        var restored = 0
        val nav = primaryNavigator
        val suppressMain = mainSuppressionCoordinator.shouldSuppressMainWindow && !stageTracker.isStageLogicalOpen

        if (!suppressMain) {
            if (restoreMainWindow()) {
                restored++
            }
        }

        for (key in ArrayList(minimizedSecondaryNavigators)) {
            val secNav = secondaryNavigators[key]
            if (secNav != null && PicoSdkContainerCompat.restoreWindowContainerForce(secNav)) {
                restored++
            }
        }
        minimizedSecondaryNavigators.clear()

        for ((containerId, key) in ArrayList(minimizedSecondaryContainers)) {
            if (nav != null && PicoSdkContainerCompat.restoreWindowContainerForce(nav, containerId, key)) {
                restored++
            } else if (PicoSdkContainerCompat.restoreWindowContainerForce(containerId, key)) {
                restored++
            }
        }
        minimizedSecondaryContainers.clear()

        for (win in windowRegistry.activeWindowsSnapshot()) {
            val containerId = containerIdForRole(win.role) ?: continue
            if (PicoSdkContainerCompat.restoreWindowContainerForce(containerId, win.windowKey)) {
                restored++
            }
        }

        val excludedContainers = LinkedHashSet(companionWindows.keys)
        if (suppressMain) {
            PicoSdkContainerCompat.getDefaultContainerName()?.let { excludedContainers.add(it) }
        }
        restored += PicoSdkContainerCompat.restoreAllRegisteredPlanarContainers(excludedContainers)

        // Safety net: never leave the user with zero visible windows if suppressing secondaries already died.
        if (suppressMain && restored == 0 && !hasLiveSuppressingSecondaryWindow()) {
            if (restoreMainWindow()) {
                restored++
            }
            mainSuppressionCoordinator.onMainWindowRestoredExternally()
            syncMainWindowSuppressedState()
        }
        return restored
    }

    @JvmOverloads
    fun restoreActiveWorkspaceWindows(context: Context? = null) {
        restoreAllPlanarWindows()
        val targetContext = context ?: activeActivity() ?: appContext
        val nav = primaryNavigator

        for (win in windowRegistry.activeWindowsSnapshot()) {
            val containerId = containerIdForRole(win.role) ?: continue
            val liveAct = windowLifecycle.findActivityForWindow(win.windowKey)
            if (liveAct != null) {
                PicoSdkContainerCompat.restoreWindowContainerForce(containerId, win.windowKey)
                continue
            }
            if (!PicoSdkContainerCompat.restoreWindowContainerForce(containerId, win.windowKey)) {
                openingDescriptorByContainer[containerId] = win
                val bundle = Bundle().apply { putString(EXTRA_WINDOW_KEY, win.windowKey) }
                if (nav != null) {
                    runCatching { nav.openWindowContainer(containerId, win.windowKey, bundle) }
                } else {
                    PicoSdkContainerCompat.openWindowContainer(targetContext, containerId, win.windowKey, bundle)
                }
            }
        }
    }

    /**
     * Convenience Java/Kotlin instance entrypoint mounting this runtime into a [SpatialAppScope].
     */
    @JvmOverloads
    fun mountApp(
        scope: SpatialAppScope,
        colorScheme: ColorScheme = defaultSpatialDarkColorScheme(),
        defaultImmersionPercent: Int = 95,
        minImmersionPercent: Int = 20,
        maxImmersionPercent: Int = 100,
        stageBrightness: Brightness = Brightness.Dark,
        stageContent: (@Composable () -> Unit)? = null,
        extraContainers: (SpatialAppScope.() -> Unit)? = null,
    ) {
        scope.mountNshSpatialApp(
            runtime = this,
            colorScheme = colorScheme,
            stageImmersion = createPicoStageImmersion(
                defaultPercent = defaultImmersionPercent,
                minPercent = minImmersionPercent,
                maxPercent = maxImmersionPercent,
            ),
            stageBrightness = stageBrightness,
            stageContent = stageContent,
            extraContainers = extraContainers,
        )
    }

    internal fun ensureAllWindowsMinimizedForStage(): Boolean = minimizeAllPlanarWindowsForStage()

    internal fun resolveTargetDescriptorForContainer(containerId: String, role: WindowRole): WindowDescriptor? {
        openingDescriptorByContainer[containerId]?.let { candidate ->
            windowRegistry.findByKey(candidate.windowKey)?.let { return it }
            return candidate
        }
        return windowRegistry.activeWindowsSnapshot().lastOrNull { it.role == role }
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

    private fun classifyPicoActivity(activity: Activity): AndroidMultiWindowLifecycle.ActivityClassification? {
        val container = PicoSdkContainerCompat.tryRetrieveContainer(activity)
        if (container != null) {
            if (container.type == SpatialContainerType.STAGE) {
                return AndroidMultiWindowLifecycle.ActivityClassification(
                    role = AndroidMultiWindowLifecycle.ActivityRole.STAGE,
                    windowKey = null,
                )
            }
            val name = container.name
            if (isCompanionWindow(name)) {
                return AndroidMultiWindowLifecycle.ActivityClassification(
                    role = AndroidMultiWindowLifecycle.ActivityRole.COMPANION,
                    windowKey = null,
                )
            }
            val extractedKey = AndroidMultiWindowLifecycle.extractWindowKeyFromIntent(
                runCatching { activity.intent }.getOrNull()
            )
            if (extractedKey != null && !isCompanionWindow(extractedKey) && extractedKey != WindowRegistry.MAIN_KEY) {
                return AndroidMultiWindowLifecycle.ActivityClassification(
                    role = AndroidMultiWindowLifecycle.ActivityRole.SECONDARY_PLANAR,
                    windowKey = extractedKey,
                )
            }
            val defaultName = PicoSdkContainerCompat.getDefaultContainerName()
            if (name.isNotEmpty() && name == defaultName) {
                return AndroidMultiWindowLifecycle.ActivityClassification(
                    role = AndroidMultiWindowLifecycle.ActivityRole.MAIN_PLANAR,
                    windowKey = WindowRegistry.MAIN_KEY,
                )
            }
        }
        return null
    }

    private fun containerIdForRole(role: WindowRole): String? = when (role) {
        WindowRole.SECONDARY -> SECONDARY_CONTAINER_ID
        WindowRole.MEDIA_PANEL -> MEDIA_CONTAINER_ID
        else -> null
    }

    private fun moveActivityTaskToFront(activity: Activity) {
        runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.moveTaskToFront(activity.taskId, 0)
        }
    }

    private fun hasLiveSuppressingSecondaryWindow(): Boolean {
        for (key in mainSuppressionCoordinator.activeSuppressingKeys) {
            if (windowLifecycle.findActivityForWindow(key) != null || secondaryNavigators.containsKey(key)) {
                return true
            }
        }
        return false
    }

    private fun syncMainWindowSuppressedState() {
        val suppressed = mainSuppressionCoordinator.shouldSuppressMainWindow
        runOnMainThread {
            if (isMainWindowSuppressed != suppressed) {
                isMainWindowSuppressed = suppressed
            }
        }
    }

    private fun applyMainSuppressionAction(action: MainWindowVisibilityAction) {
        syncMainWindowSuppressedState()
        when (action) {
            MainWindowVisibilityAction.MINIMIZE_MAIN -> runOnMainThread {
                if (mainSuppressionCoordinator.shouldSuppressMainWindow && !stageTracker.isStageLogicalOpen) {
                    minimizeMainWindowForSuppression()
                }
            }
            MainWindowVisibilityAction.RESTORE_MAIN -> runOnMainThread {
                if (!mainSuppressionCoordinator.shouldSuppressMainWindow && !stageTracker.isStageLogicalOpen) {
                    restoreMainWindow()
                }
            }
            MainWindowVisibilityAction.NONE -> {}
        }
    }

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun installHostCapabilitiesAndHandlers() {
        val nsh = session.nshView

        val configureHandler = NshView.HostHandler { data, reply ->
            val map = data as? Map<*, *>
            if (map != null) {
                val key = ((map["id"] ?: map["windowId"]) as? String)?.takeIf { it.isNotBlank() } ?: "secondary"
                val role = WindowRole.fromWire(map["role"] as? String)
                val w = (map["width"] as? Number)?.toFloat() ?: WindowDefaults.defaultWidthForRole(role)
                val h = (map["height"] as? Number)?.toFloat() ?: WindowDefaults.defaultHeightForRole(role)
                val glass = (map["frostedGlass"] as? Boolean)
                    ?: (role != WindowRole.MEDIA_PANEL && role != WindowRole.POPUP)
                val title = map["title"] as? String
                val capturesDir = (map["capturesDirectionalInput"] as? Boolean) ?: false
                val singletonSlot = (map["singletonRoleSlot"] as? Boolean) ?: false
                val placement = WindowPlacementPolicy.fromWire(map["placement"] as? String, role)
                val anchorOffset = (map["anchorOffsetDp"] as? Number)?.toFloat() ?: WindowDefaults.ANCHOR_OFFSET_DP
                val hideMain = (map["hideMainWhileOpen"] as? Boolean) ?: false
                windowRegistry.declareWindowSpec(
                    WindowSpec(
                        key = key,
                        role = role,
                        title = title,
                        defaultWidthDp = w,
                        defaultHeightDp = h,
                        frostedGlass = glass,
                        capturesDirectionalInput = capturesDir,
                        singletonRoleSlot = singletonSlot,
                        placement = placement,
                        anchorOffsetDp = anchorOffset,
                        hideMainWhileOpen = hideMain,
                    )
                )
            }
            reply.resolve(true)
        }
        nsh.handle("appWindow.configure", configureHandler)
        nsh.handle("spatial.window.configure", configureHandler)

        val focusHandler = NshView.HostHandler { data, reply ->
            val map = data as? Map<*, *>
            val key = ((map?.get("id") ?: map?.get("windowId")) as? String)?.takeIf { it.isNotBlank() }
            if (key == null) {
                reply.resolve(false)
            } else {
                runOnMainThread {
                    val focused = focusWindow(key)
                    reply.resolve(focused)
                }
            }
        }
        nsh.handle("appWindow.focus", focusHandler)
        nsh.handle("spatial.window.focus", focusHandler)

        val closeHandler = NshView.HostHandler { data, reply ->
            val map = data as? Map<*, *>
            val key = ((map?.get("id") ?: map?.get("windowId")) as? String)?.takeIf { it.isNotBlank() }
            if (key != null) {
                windowRegistry.findByKey(key)?.let { desc ->
                    session.requestCloseWindow(desc.rootNodeId)
                }
            }
            reply.resolve(true)
        }
        nsh.handle("appWindow.close", closeHandler)
        nsh.handle("spatial.window.close", closeHandler)

        nsh.handle("spatial.toolbar.set") { data, reply ->
            val items = parseSpatialToolbarItems(data).orEmpty()
            sideToolbar.updateTopSelection(items)
            toolbarItems.clear()
            toolbarItems.addAll(items)
            reply.resolve(true)
        }

        nsh.handle("spatial.material.set") { data, reply ->
            reply.resolve(windowMaterials.setFromHost(data))
        }

        nsh.handle("spatial.sideToolbar.set") { data, reply ->
            reply.resolve(sideToolbar.setFromHost(data))
        }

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
            closeImmersiveStageNow()
            reply.resolve(true)
        }

        stageController.onHudEvent = { action, value ->
            nsh.send("spatial.stage.event", mapOf("action" to action, "value" to value))
        }
    }
}

internal fun resolveMainWindowSurfaceAlpha(isMainWindowSuppressed: Boolean): Float =
    if (isMainWindowSuppressed) 0f else 1f

/**
 * Mounts an entire NSH multi-window spatial application into PICO OS 6's [SpatialAppScope].
 *
 * Supports first-class custom `Stage` immersion, custom [stageContent] (eliminating duplicate
 * `scope.Stage(...)` crashes), and [extraContainers] (such as floating companion HUD
 * `WindowContainer`s registered via [PicoSpatialRuntime.registerCompanionWindow]) while preserving
 * 100% binary and source compatibility for 1-arg and 2-arg callers.
 */
@JvmOverloads
fun SpatialAppScope.mountNshSpatialApp(
    runtime: PicoSpatialRuntime,
    colorScheme: ColorScheme = defaultSpatialDarkColorScheme(),
    stageImmersion: Immersion = createPicoStageImmersion(95, 20, 100),
    stageBrightness: Brightness = Brightness.Dark,
    stageContent: (@Composable () -> Unit)? = null,
    extraContainers: (SpatialAppScope.() -> Unit)? = null,
    dockAccentColor: Color = colorScheme.interaction,
) {
    // 1. Primary Frosted-Glass Planar Window (`ROOT_ID = 1`) + Top-Edge Pure Clear Spatial Dock
    DefaultWindowContainer {
        val isSuppressed = runtime.isMainWindowSuppressed
        val windowParamsUpdater = LocalWindowContainerParamsUpdater.current
        LaunchedEffect(windowParamsUpdater) {
            runCatching { windowParamsUpdater.toggleMaterialBackground(false) }
        }
        val shade = if (isSuppressed) Modifier else Modifier.mainWindowShade()
        val rootModifier = Modifier
            .windowConstraints(minWidth = 760.dp, minHeight = 520.dp)
            .fillMaxSize()
            .clip(mainWindowGlassShape)
            .backgroundMaterial(
                enable = runtime.windowMaterials.isBlurEnabled(isSuppressed),
                style = Material.Thin,
                highlight = MaterialHighlight.Automatic,
            )
            .graphicsLayer {
                alpha = resolveMainWindowSurfaceAlpha(isSuppressed)
            }
            .then(shade)
        val navigator = LocalSpatialNavigator.current
        LaunchedEffect(navigator) {
            runtime.attachNavigator(navigator)
        }
        LaunchedEffect(runtime.isMainWindowSuppressed, navigator) {
            if (runtime.isMainWindowSuppressed && !runtime.stageController.isStageActive) {
                var attempts = 0
                while (attempts < 8 && runtime.isMainWindowSuppressed && !runtime.stageController.isStageActive) {
                    val hidden = runtime.minimizeMainWindowForSuppression()
                    if (hidden && attempts >= 1) break
                    attempts++
                    delay(60L)
                }
            }
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme(colorScheme = colorScheme) {
                Box(modifier = rootModifier) {
                    NshWindowRootSurface(
                        session = runtime.session,
                        rootNodeId = NodeTree.ROOT_ID,
                        isFrostedGlassWindow = true,
                    )

                    if (showSpatialNavigation(
                            hasTopItems = runtime.toolbarItems.isNotEmpty(),
                            isStageActive = runtime.stageController.isStageActive,
                            isMainWindowSuppressed = isSuppressed,
                        )
                    ) {
                        PicoSpatialTopNavigationDock(
                            items = runtime.toolbarItems.toList(),
                            accentColor = dockAccentColor,
                            onSelect = { id ->
                                runtime.session.nshView.send(
                                    "spatial.toolbar.select",
                                    mapOf("id" to id),
                                )
                            },
                        )
                        val sideItems = runtime.sideToolbar.itemsFor(runtime.toolbarItems)
                        PicoSpatialSideNavigationDock(
                            items = sideItems,
                            onSelect = { id ->
                                if (!runtime.isMainWindowSuppressed && !runtime.stageController.isStageActive &&
                                    sideItems === runtime.sideToolbar.itemsFor(runtime.toolbarItems)
                                ) {
                                    runtime.session.nshView.send(
                                        "spatial.sideToolbar.select",
                                        mapOf("id" to id),
                                    )
                                }
                            },
                        )
                    }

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

    // 2. Side-by-Side Secondary Frosted-Glass Windows (`<AppWindow role="secondary" />`)
    // Consumes WindowPlacementPolicy consistently (defaulting to SIDE_BY_SIDE_RIGHT with
    // anchorOffsetDp = 56dp), excluding secondary/media/companion containers from anchor selection.
    WindowContainer(
        id = PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
        form = Form.Planar,
        properties = {
            val target = runtime.resolveTargetDescriptorForContainer(
                containerId = PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
                role = WindowRole.SECONDARY,
            )
            val widthDp = (target?.defaultWidthDp ?: WindowDefaults.SECONDARY_WIDTH_DP).coerceIn(420f, 1800f)
            val heightDp = (target?.defaultHeightDp ?: WindowDefaults.SECONDARY_HEIGHT_DP).coerceIn(420f, 1400f)
            defaultSize = WindowContainerSize(width = widthDp.dp, height = heightDp.dp)
            resizeType = ContainerResizeType.ContentMinSize
            enableMaterialBackground = false
            defaultCaptionBarType = CaptionBarType.Default
            placement = {
                resolvePicoContainerPlacement(
                    runtime = runtime,
                    role = WindowRole.SECONDARY,
                    target = target,
                    containers = containers,
                )
            }
        },
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(
            runtime = runtime,
            windowKey = windowKey,
            defaultFrostedGlass = true,
            colorScheme = colorScheme,
        )
    }

    // 3. Independent Borderless 2D Floating Media Window (`<AppWindow role="media" />`)
    // Consumes the same WindowPlacementPolicy resolver (defaulting to system default / centered,
    // and honoring explicit SIDE_BY_SIDE_RIGHT, CENTERED, FLOATING, or DEFAULT policies).
    WindowContainer(
        id = PicoSpatialRuntime.MEDIA_CONTAINER_ID,
        form = Form.Planar,
        properties = {
            val target = runtime.resolveTargetDescriptorForContainer(
                containerId = PicoSpatialRuntime.MEDIA_CONTAINER_ID,
                role = WindowRole.MEDIA_PANEL,
            )
            val widthDp = (target?.defaultWidthDp ?: WindowDefaults.MEDIA_WIDTH_DP).coerceIn(480f, 2400f)
            val heightDp = (target?.defaultHeightDp ?: WindowDefaults.MEDIA_HEIGHT_DP).coerceIn(320f, 1600f)
            defaultSize = WindowContainerSize(width = widthDp.dp, height = heightDp.dp)
            resizeType = ContainerResizeType.ContentMinSize
            enableMaterialBackground = false
            defaultCaptionBarType = CaptionBarType.Default
            placement = {
                resolvePicoContainerPlacement(
                    runtime = runtime,
                    role = WindowRole.MEDIA_PANEL,
                    target = target,
                    containers = containers,
                )
            }
        },
    ) {
        val windowKey = this.bundle?.getString(PicoSpatialRuntime.EXTRA_WINDOW_KEY)
        SecondarySpatialWindowContent(
            runtime = runtime,
            windowKey = windowKey,
            defaultFrostedGlass = false,
            colorScheme = colorScheme,
        )
    }

    // 4. Single Full Space Immersive Stage (renders custom `stageContent` when supplied, or built-in scene)
    Stage(
        id = PicoSpatialRuntime.STAGE_CONTAINER_ID,
        immersion = stageImmersion,
        brightness = stageBrightness,
    ) {
        DisposableEffect(runtime) {
            runtime.notifyStageActivityStarted()
            onDispose {
                runtime.notifyStageActivityStopped()
            }
        }
        LaunchedEffect(runtime) {
            var attempts = 0
            while (attempts < 24 && runtime.stageController.isStageActive) {
                val allHidden = runtime.minimizeAllPlanarWindowsForStage()
                if (allHidden && attempts >= 2) break
                attempts++
                delay(50L)
            }
        }
        PicoTheme(colorScheme = colorScheme) {
            if (stageContent != null) {
                stageContent()
            } else {
                ImmersiveVideoStageScene(runtime = runtime)
            }
        }
    }

    // 5. Optional downstream companion containers registered within the exact same SpatialAppScope
    extraContainers?.invoke(this)
}

/**
 * Convenience overload mounting an NSH spatial app with a [PicoSpatialThemeConfig].
 */
@JvmOverloads
fun SpatialAppScope.mountNshSpatialApp(
    runtime: PicoSpatialRuntime,
    theme: PicoSpatialThemeConfig,
    stageImmersion: Immersion = createPicoStageImmersion(95, 20, 100),
    stageBrightness: Brightness = Brightness.Dark,
    stageContent: (@Composable () -> Unit)? = null,
    extraContainers: (SpatialAppScope.() -> Unit)? = null,
) = mountNshSpatialApp(
    runtime = runtime,
    colorScheme = theme.colorScheme,
    stageImmersion = stageImmersion,
    stageBrightness = stageBrightness,
    stageContent = stageContent,
    extraContainers = extraContainers,
    dockAccentColor = theme.accentColor,
)

private fun resolvePicoContainerPlacement(
    runtime: PicoSpatialRuntime,
    role: WindowRole,
    target: WindowDescriptor?,
    containers: List<ContainerProxy>,
): Placement {
    val resolved = PicoWindowPlacementResolver.resolve(
        role = role,
        descriptor = target,
        availableContainerIds = containers.map { it.id },
        excludedContainerIds = runtime.companionContainerIdsSnapshot(),
    )
    if (resolved.kind == ResolvedContainerPlacementKind.RIGHT_OF_ANCHOR) {
        val anchor = containers.firstOrNull { it.id == resolved.anchorContainerId }
        if (anchor != null) {
            return Placement.right(anchor, offset = resolved.offsetDp.dp)
        }
    }
    return Placement.none()
}

@Composable
private fun WindowContainerConstraintsScope.SecondarySpatialWindowContent(
    runtime: PicoSpatialRuntime,
    windowKey: String?,
    defaultFrostedGlass: Boolean,
    colorScheme: ColorScheme,
) {
    val rootModifier = Modifier
        .windowConstraints(minWidth = 420.dp, minHeight = 400.dp)
        .fillMaxSize()
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val navigator = LocalSpatialNavigator.current
    val windowParamsUpdater = LocalWindowContainerParamsUpdater.current
    val effectiveKey = windowKey ?: if (defaultFrostedGlass) "secondary" else "media"

    LaunchedEffect(windowParamsUpdater) {
        runCatching { windowParamsUpdater.toggleMaterialBackground(false) }
    }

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
            it.role == if (defaultFrostedGlass) WindowRole.SECONDARY else WindowRole.MEDIA_PANEL
        }
    }

    LaunchedEffect(descriptor) {
        if (descriptor == null) {
            runCatching { navigator.closeWindowContainer() }
        }
    }

    if (descriptor != null) {
        LaunchedEffect(descriptor.windowKey, descriptor.defaultWidthDp, descriptor.defaultHeightDp) {
            val targetW = (descriptor.defaultWidthDp * density).roundToInt()
            val targetH = (descriptor.defaultHeightDp * density).roundToInt()
            if (targetW > 0 && targetH > 0) {
                runCatching {
                    SpatialContainerUtils.resizeCurrentWindowContainer(context, targetW, targetH)
                }
            }
        }
        DisposableEffect(descriptor.rootNodeId) {
            onDispose {
                if (runtime.session.windowHost.windowsByNodeId.containsKey(descriptor.rootNodeId)) {
                    runtime.session.requestCloseWindow(descriptor.rootNodeId)
                }
            }
        }
        CompositionLocalProvider(LocalSpatialDecorator provides PicoSpatialDecorator) {
            PicoTheme(colorScheme = colorScheme) {
                val surface = runtime.windowMaterials.surfaceFor(descriptor)
                val windowBoxModifier = when (surface) {
                    PicoWindowSurface.FROSTED, PicoWindowSurface.TRANSLUCENT -> rootModifier
                        .clip(mainWindowGlassShape)
                        .backgroundMaterial(
                            enable = surface == PicoWindowSurface.FROSTED,
                            style = Material.Thin,
                            highlight = MaterialHighlight.Automatic,
                        )
                    PicoWindowSurface.TRANSPARENT -> rootModifier
                }
                Box(modifier = windowBoxModifier) {
                    NshWindowRootSurface(
                        session = runtime.session,
                        rootNodeId = descriptor.rootNodeId,
                        isFrostedGlassWindow = surface.hasGlassContext,
                    )
                }
            }
        }
    }
}

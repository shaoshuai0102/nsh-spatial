package com.longbridge.nsh.window

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Pure Android multi-Activity lifecycle & focus coordinator for multi-window NSH applications.
 *
 * Responsibilities:
 * 1. Tracks live `Activity` instances and `windowKey ↔ WeakReference<Activity>` mappings across
 *    primary, secondary/media, companion/HUD, and Stage activities;
 * 2. Extracts `nsh_window_key` seamlessly from either PICO OS's `pico_os_extra_data_bundle` `Bundle`
 *    extra or directly from `Intent.getStringExtra("nsh_window_key")`, automatically excluding the
 *    bound [mainActivityClass] (mapped to `"main"`) and registered companion/HUD window IDs;
 * 3. Resolves [activeActivity], [activeWindowId], and [isWindowCapturingDirectionalInput];
 * 4. Drives a debounced process-wide `STARTED` foreground/background state machine (configurable
 *    [allStoppedDebounceMs], default `650ms`) so moving focus between windows or transitioning into
 *    an immersive `Stage` never triggers a false background pause;
 * 5. Detects launcher/Dock workspace restore intents via [isLauncherRestoreIntent].
 */
class AndroidMultiWindowLifecycle @JvmOverloads constructor(
    private val windowRegistry: WindowRegistry,
    val allStoppedDebounceMs: Long = DEFAULT_ALL_STOPPED_DEBOUNCE_MS,
    private val scheduler: Scheduler = MainHandlerScheduler(),
    private val bundleStringReader: (Bundle, String) -> String? = { bundle, key -> bundle.getString(key) },
) {

    enum class ActivityRole {
        MAIN_PLANAR,
        SECONDARY_PLANAR,
        COMPANION,
        STAGE,
        UNKNOWN,
    }

    data class ActivityClassification(
        val role: ActivityRole,
        val windowKey: String? = null,
    )

    fun interface ActivityClassifier {
        fun classify(activity: Activity): ActivityClassification?
    }

    interface ForegroundListener {
        fun onForegroundEntered() {}
        fun onAllWindowsStopped() {}
    }

    interface Scheduler {
        fun postDelayed(task: Runnable, delayMs: Long)
        fun cancel(task: Runnable)
    }

    class MainHandlerScheduler(
        private val handler: Handler = Handler(Looper.getMainLooper()),
    ) : Scheduler {
        override fun postDelayed(task: Runnable, delayMs: Long) {
            handler.postDelayed(task, delayMs)
        }

        override fun cancel(task: Runnable) {
            handler.removeCallbacks(task)
        }
    }

    companion object {
        const val DEFAULT_ALL_STOPPED_DEBOUNCE_MS: Long = 650L
        const val EXTRA_PICO_DATA_BUNDLE: String = "pico_os_extra_data_bundle"
        const val EXTRA_WINDOW_KEY: String = "nsh_window_key"
        const val EXTRA_COMPANION_ID: String = "nsh_companion_id"

        @JvmStatic
        fun isLauncherRestoreIntent(intent: Intent?): Boolean {
            if (intent == null) return false
            if (Intent.ACTION_MAIN == intent.action) return true
            if (intent.hasCategory(Intent.CATEGORY_LAUNCHER)) return true
            return intent.categories?.contains(Intent.CATEGORY_LAUNCHER) == true
        }

        @JvmStatic
        @JvmOverloads
        fun extractWindowKeyFromIntent(
            intent: Intent?,
            bundleReader: (Bundle, String) -> String? = { b, k -> b.getString(k) },
        ): String? {
            if (intent == null) return null
            val nested = intent.getBundleExtra(EXTRA_PICO_DATA_BUNDLE)
            if (nested != null) {
                val fromBundle = bundleReader(nested, EXTRA_WINDOW_KEY)?.takeIf { it.isNotBlank() }
                if (fromBundle != null) return fromBundle
            }
            return intent.getStringExtra(EXTRA_WINDOW_KEY)?.takeIf { it.isNotBlank() }
        }
    }

    private class TrackedActivity(
        activity: Activity,
        var classification: ActivityClassification,
    ) {
        val ref = WeakReference(activity)
        val identityKey: Int = System.identityHashCode(activity)
    }

    private val lock = Any()
    private val trackedByIdentity = LinkedHashMap<Int, TrackedActivity>()
    private val startedIdentities = LinkedHashSet<Int>()
    private val resumedOrder = ArrayList<Int>()
    private val activitiesByWindowKey = LinkedHashMap<String, WeakReference<Activity>>()
    private val companionWindowIds = CopyOnWriteArraySet<String>()

    @Volatile
    private var mainActivityClass: Class<out Activity>? = null

    @Volatile
    var activityClassifier: ActivityClassifier? = null

    @Volatile
    var foregroundListener: ForegroundListener? = null

    private var activeActivityRef: WeakReference<Activity> = WeakReference(null)
    private var activeWindowKey: String? = null
    private var stageStarted: Boolean = false
    private var inForeground: Boolean = false
    private var stopTimerScheduled: Boolean = false

    private val allStoppedTask = Runnable {
        var shouldNotifyStopped = false
        synchronized(lock) {
            stopTimerScheduled = false
            pruneDeadLocked()
            if (inForeground && startedIdentities.isEmpty() && !stageStarted) {
                inForeground = false
                shouldNotifyStopped = true
            }
        }
        if (shouldNotifyStopped) {
            foregroundListener?.onAllWindowsStopped()
        }
    }

    val isInForeground: Boolean
        get() = synchronized(lock) { inForeground }

    fun bindMainActivityClass(cls: Class<out Activity>) {
        mainActivityClass = cls
    }

    fun getMainActivityClass(): Class<out Activity>? = mainActivityClass

    fun registerCompanionWindowId(containerId: String) {
        if (containerId.isNotBlank()) {
            companionWindowIds.add(containerId)
        }
    }

    fun isCompanionWindowId(containerId: String?): Boolean =
        !containerId.isNullOrBlank() && companionWindowIds.contains(containerId)

    fun companionWindowIdsSnapshot(): Set<String> = LinkedHashSet(companionWindowIds)

    fun classifyActivity(activity: Activity?): ActivityClassification {
        if (activity == null) return ActivityClassification(ActivityRole.UNKNOWN, null)
        activityClassifier?.classify(activity)?.let { return it }
        return defaultClassify(activity)
    }

    fun defaultClassify(activity: Activity): ActivityClassification {
        val intent = runCatching { activity.intent }.getOrNull()
        val companionExtra = extractCompanionId(intent)
        if (companionExtra != null && companionWindowIds.contains(companionExtra)) {
            return ActivityClassification(ActivityRole.COMPANION, null)
        }
        val extractedKey = extractWindowKeyFromIntent(intent, bundleStringReader)
        if (extractedKey != null && companionWindowIds.contains(extractedKey)) {
            return ActivityClassification(ActivityRole.COMPANION, null)
        }
        val mainCls = mainActivityClass
        if (mainCls != null && mainCls.isAssignableFrom(activity.javaClass)) {
            if (extractedKey == null || extractedKey == WindowRegistry.MAIN_KEY) {
                return ActivityClassification(ActivityRole.MAIN_PLANAR, WindowRegistry.MAIN_KEY)
            }
        }
        if (extractedKey != null) {
            return if (extractedKey == WindowRegistry.MAIN_KEY) {
                ActivityClassification(ActivityRole.MAIN_PLANAR, WindowRegistry.MAIN_KEY)
            } else {
                ActivityClassification(ActivityRole.SECONDARY_PLANAR, extractedKey)
            }
        }
        return ActivityClassification(ActivityRole.UNKNOWN, null)
    }

    fun isPlanarWorkspaceActivity(activity: Activity?): Boolean {
        val role = classifyActivity(activity).role
        return role == ActivityRole.MAIN_PLANAR || role == ActivityRole.SECONDARY_PLANAR
    }

    fun resolveWindowId(activity: Activity?): String? {
        if (activity == null) return null
        val c = classifyActivity(activity)
        return when (c.role) {
            ActivityRole.MAIN_PLANAR -> WindowRegistry.MAIN_KEY
            ActivityRole.SECONDARY_PLANAR -> c.windowKey
            else -> null
        }
    }

    fun findActivityForWindow(windowKey: String?): Activity? {
        if (windowKey.isNullOrBlank()) return null
        return synchronized(lock) {
            pruneDeadLocked()
            activitiesByWindowKey[windowKey]?.get()?.takeIf { isActivityUsable(it) }
        }
    }

    fun noteActivityStarted(activity: Activity) {
        var notifyEntered = false
        synchronized(lock) {
            pruneDeadLocked()
            val classification = registerActivityLocked(activity)
            val id = System.identityHashCode(activity)
            startedIdentities.add(id)
            if (resumedOrder.isEmpty() && isActivityUsable(activity)) {
                if (classification.role == ActivityRole.MAIN_PLANAR ||
                    classification.role == ActivityRole.SECONDARY_PLANAR ||
                    activeActivityRef.get() == null
                ) {
                    activeActivityRef = WeakReference(activity)
                }
                if (classification.windowKey != null) {
                    activeWindowKey = classification.windowKey
                }
            }
            notifyEntered = cancelStopTimerAndEnterForegroundLocked()
        }
        if (notifyEntered) {
            foregroundListener?.onForegroundEntered()
        }
    }

    fun noteActivityResumed(activity: Activity) {
        var notifyEntered = false
        synchronized(lock) {
            pruneDeadLocked()
            val classification = registerActivityLocked(activity)
            val id = System.identityHashCode(activity)
            startedIdentities.add(id)
            resumedOrder.remove(id)
            resumedOrder.add(id)
            activeActivityRef = WeakReference(activity)
            if (classification.windowKey != null) {
                activeWindowKey = classification.windowKey
            }
            notifyEntered = cancelStopTimerAndEnterForegroundLocked()
        }
        if (notifyEntered) {
            foregroundListener?.onForegroundEntered()
        }
    }

    fun noteActivityStopped(activity: Activity) {
        synchronized(lock) {
            pruneDeadLocked()
            val id = System.identityHashCode(activity)
            startedIdentities.remove(id)
            resumedOrder.remove(id)
            scheduleStopDebounceIfAllStoppedLocked()
        }
    }

    /**
     * Records `Activity.onDestroy`.
     *
     * @return the secondary/media `windowKey` if and only if a standalone secondary window Activity
     *         was permanently destroyed (not a configuration change, not a companion window, not main,
     *         and not already superseded by a newer live Activity for the same `windowKey`).
     */
    fun noteActivityDestroyed(activity: Activity): String? {
        val changingConfig = runCatching { activity.isChangingConfigurations }.getOrDefault(false)
        var permanentlyClosedSecondaryKey: String? = null

        synchronized(lock) {
            val id = System.identityHashCode(activity)
            val tracked = trackedByIdentity.remove(id)
            val classification = tracked?.classification ?: classifyActivity(activity)
            startedIdentities.remove(id)
            resumedOrder.remove(id)

            if (activeActivityRef.get() === activity) {
                activeActivityRef = WeakReference(null)
            }

            val key = classification.windowKey
            if (key != null) {
                val mapped = activitiesByWindowKey[key]?.get()
                val supersededByNewerInstance = mapped != null && mapped !== activity && isActivityUsable(mapped)
                if (!supersededByNewerInstance) {
                    activitiesByWindowKey.remove(key)
                    if (activeWindowKey == key) {
                        activeWindowKey = resolveFallbackActiveWindowKeyLocked()
                    }
                    if (!changingConfig &&
                        classification.role == ActivityRole.SECONDARY_PLANAR &&
                        key != WindowRegistry.MAIN_KEY
                    ) {
                        permanentlyClosedSecondaryKey = key
                    }
                }
            }

            pruneDeadLocked()
            scheduleStopDebounceIfAllStoppedLocked()
        }

        return permanentlyClosedSecondaryKey
    }

    fun noteStageStarted() {
        var notifyEntered = false
        synchronized(lock) {
            pruneDeadLocked()
            stageStarted = true
            notifyEntered = cancelStopTimerAndEnterForegroundLocked()
        }
        if (notifyEntered) {
            foregroundListener?.onForegroundEntered()
        }
    }

    fun noteStageStopped() {
        synchronized(lock) {
            pruneDeadLocked()
            stageStarted = false
            scheduleStopDebounceIfAllStoppedLocked()
        }
    }

    fun activeActivity(): Activity? = synchronized(lock) {
        pruneDeadLocked()
        activeActivityRef.get()?.takeIf { isActivityUsable(it) }?.let { return it }
        for (i in resumedOrder.indices.reversed()) {
            val act = trackedByIdentity[resumedOrder[i]]?.ref?.get()
            if (act != null && isActivityUsable(act)) return act
        }
        val startedSnapshot = ArrayList(startedIdentities)
        for (i in startedSnapshot.indices.reversed()) {
            val act = trackedByIdentity[startedSnapshot[i]]?.ref?.get()
            if (act != null && isActivityUsable(act)) return act
        }
        activitiesByWindowKey[WindowRegistry.MAIN_KEY]?.get()?.takeIf { isActivityUsable(it) }?.let { return it }
        return trackedByIdentity.values.lastOrNull()?.ref?.get()?.takeIf { isActivityUsable(it) }
    }

    fun activeWindowId(): String? = synchronized(lock) {
        pruneDeadLocked()
        activeActivityRef.get()?.takeIf { isActivityUsable(it) }?.let { act ->
            val tracked = trackedByIdentity[System.identityHashCode(act)]?.classification ?: classifyActivity(act)
            if (tracked.windowKey != null) return tracked.windowKey
        }
        for (i in resumedOrder.indices.reversed()) {
            val tracked = trackedByIdentity[resumedOrder[i]]
            val act = tracked?.ref?.get()
            if (act != null && isActivityUsable(act) && tracked.classification.windowKey != null) {
                return tracked.classification.windowKey
            }
        }
        activeWindowKey?.let { key ->
            val mapped = activitiesByWindowKey[key]?.get()
            if ((mapped != null && isActivityUsable(mapped)) || windowRegistry.findByKey(key) != null) {
                return key
            }
        }
        return resolveFallbackActiveWindowKeyLocked()
    }

    fun isWindowCapturingDirectionalInput(windowId: String?): Boolean =
        windowRegistry.isWindowCapturingDirectionalInput(windowId)

    private fun registerActivityLocked(activity: Activity): ActivityClassification {
        val classification = classifyActivity(activity)
        val id = System.identityHashCode(activity)
        val existing = trackedByIdentity[id]
        if (existing != null) {
            existing.classification = classification
        } else {
            trackedByIdentity[id] = TrackedActivity(activity, classification)
        }
        if (classification.windowKey != null &&
            (classification.role == ActivityRole.MAIN_PLANAR || classification.role == ActivityRole.SECONDARY_PLANAR)
        ) {
            activitiesByWindowKey[classification.windowKey] = WeakReference(activity)
        }
        return classification
    }

    private fun cancelStopTimerAndEnterForegroundLocked(): Boolean {
        if (stopTimerScheduled) {
            scheduler.cancel(allStoppedTask)
            stopTimerScheduled = false
        }
        if (!inForeground) {
            inForeground = true
            return true
        }
        return false
    }

    private fun scheduleStopDebounceIfAllStoppedLocked() {
        if (!inForeground) return
        if (startedIdentities.isNotEmpty() || stageStarted) return
        if (stopTimerScheduled) return
        stopTimerScheduled = true
        scheduler.postDelayed(allStoppedTask, allStoppedDebounceMs.coerceAtLeast(0L))
    }

    private fun resolveFallbackActiveWindowKeyLocked(): String? {
        val startedSnapshot = ArrayList(startedIdentities)
        for (i in startedSnapshot.indices.reversed()) {
            val tracked = trackedByIdentity[startedSnapshot[i]]
            val act = tracked?.ref?.get()
            if (act != null && isActivityUsable(act) && tracked.classification.windowKey != null) {
                return tracked.classification.windowKey
            }
        }
        val mainAct = activitiesByWindowKey[WindowRegistry.MAIN_KEY]?.get()
        if (mainAct != null && isActivityUsable(mainAct)) {
            return WindowRegistry.MAIN_KEY
        }
        return activitiesByWindowKey.entries.lastOrNull { (_, ref) ->
            val act = ref.get()
            act != null && isActivityUsable(act)
        }?.key
    }

    private fun pruneDeadLocked() {
        val iter = trackedByIdentity.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value.ref.get() == null) {
                startedIdentities.remove(entry.key)
                resumedOrder.remove(entry.key)
                iter.remove()
            }
        }
        val keyIter = activitiesByWindowKey.entries.iterator()
        while (keyIter.hasNext()) {
            if (keyIter.next().value.get() == null) {
                keyIter.remove()
            }
        }
    }

    private fun extractCompanionId(intent: Intent?): String? {
        if (intent == null) return null
        val nested = intent.getBundleExtra(EXTRA_PICO_DATA_BUNDLE)
        if (nested != null) {
            val fromBundle = bundleStringReader(nested, EXTRA_COMPANION_ID)?.takeIf { it.isNotBlank() }
            if (fromBundle != null) return fromBundle
        }
        return intent.getStringExtra(EXTRA_COMPANION_ID)?.takeIf { it.isNotBlank() }
    }

    private fun isActivityUsable(activity: Activity): Boolean {
        val finishing = runCatching { activity.isFinishing }.getOrDefault(false)
        val destroyed = runCatching { activity.isDestroyed }.getOrDefault(false)
        return !finishing && !destroyed
    }
}

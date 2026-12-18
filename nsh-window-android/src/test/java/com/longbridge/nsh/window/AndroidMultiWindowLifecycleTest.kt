package com.longbridge.nsh.window

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidMultiWindowLifecycleTest {

    private class FakeManualScheduler : AndroidMultiWindowLifecycle.Scheduler {
        data class Entry(val task: Runnable, val runAtMs: Long)

        var nowMs: Long = 0L
        private val queue = ArrayList<Entry>()

        override fun postDelayed(task: Runnable, delayMs: Long) {
            queue.removeAll { it.task === task }
            queue.add(Entry(task, nowMs + delayMs))
        }

        override fun cancel(task: Runnable) {
            queue.removeAll { it.task === task }
        }

        fun advanceBy(deltaMs: Long) {
            nowMs += deltaMs
            while (true) {
                val due = queue.filter { it.runAtMs <= nowMs }.minByOrNull { it.runAtMs } ?: break
                queue.remove(due)
                due.task.run()
            }
        }
    }

    private class FakeIntent(
        private val fakeAction: String? = null,
        private val fakeCategories: Set<String> = emptySet(),
        private val stringExtras: Map<String, String> = emptyMap(),
        private val bundleExtras: Map<String, Bundle> = emptyMap(),
    ) : Intent() {
        override fun getAction(): String? = fakeAction
        override fun hasCategory(category: String?): Boolean = category != null && fakeCategories.contains(category)
        override fun getCategories(): Set<String> = fakeCategories
        override fun getStringExtra(name: String?): String? = if (name != null) stringExtras[name] else null
        override fun getBundleExtra(name: String?): Bundle? = if (name != null) bundleExtras[name] else null
    }

    private open class FakeActivity(
        private val fakeIntent: Intent? = null,
        var fakeChangingConfigurations: Boolean = false,
        var fakeFinishing: Boolean = false,
        var fakeDestroyed: Boolean = false,
    ) : Activity() {
        override fun getIntent(): Intent? = fakeIntent
        override fun isChangingConfigurations(): Boolean = fakeChangingConfigurations
        override fun isFinishing(): Boolean = fakeFinishing
        override fun isDestroyed(): Boolean = fakeDestroyed
    }

    private class FakeMainActivity(intent: Intent? = null) : FakeActivity(intent)

    @Test
    fun `extracts window key from pico_os_extra_data_bundle or direct Intent extra and excludes main and companion windows`() {
        val registry = WindowRegistry()
        registry.declareWindowSpec(
            WindowSpec(
                key = "gallery-viewer",
                role = WindowRole.SECONDARY,
                capturesDirectionalInput = true,
            )
        )

        val picoBundleToken = Bundle()
        val companionBundleToken = Bundle()
        val fakeBundleMap = mapOf<Bundle, Map<String, String>>(
            picoBundleToken to mapOf(AndroidMultiWindowLifecycle.EXTRA_WINDOW_KEY to "gallery-viewer"),
            companionBundleToken to mapOf(AndroidMultiWindowLifecycle.EXTRA_WINDOW_KEY to "cinema_hud"),
        )

        val scheduler = FakeManualScheduler()
        val lifecycle = AndroidMultiWindowLifecycle(
            windowRegistry = registry,
            allStoppedDebounceMs = 650L,
            scheduler = scheduler,
            bundleStringReader = { bundle, key -> fakeBundleMap[bundle]?.get(key) },
        )
        lifecycle.bindMainActivityClass(FakeMainActivity::class.java)
        lifecycle.registerCompanionWindowId("cinema_hud")

        val mainActivity = FakeMainActivity()
        val picoSecondary = FakeActivity(
            FakeIntent(bundleExtras = mapOf(AndroidMultiWindowLifecycle.EXTRA_PICO_DATA_BUNDLE to picoBundleToken))
        )
        val directSecondary = FakeActivity(
            FakeIntent(stringExtras = mapOf(AndroidMultiWindowLifecycle.EXTRA_WINDOW_KEY to "inspector-2"))
        )
        val companionActivity = FakeActivity(
            FakeIntent(bundleExtras = mapOf(AndroidMultiWindowLifecycle.EXTRA_PICO_DATA_BUNDLE to companionBundleToken))
        )

        lifecycle.noteActivityStarted(mainActivity)
        lifecycle.noteActivityResumed(mainActivity)
        assertSame(mainActivity, lifecycle.activeActivity())
        assertEquals(WindowRegistry.MAIN_KEY, lifecycle.activeWindowId())
        assertFalse(lifecycle.isWindowCapturingDirectionalInput(lifecycle.activeWindowId()))

        // Focus shifts to secondary window reading key from pico_os_extra_data_bundle
        lifecycle.noteActivityStarted(picoSecondary)
        lifecycle.noteActivityResumed(picoSecondary)
        assertSame(picoSecondary, lifecycle.activeActivity())
        assertEquals("gallery-viewer", lifecycle.activeWindowId())
        assertSame(picoSecondary, lifecycle.findActivityForWindow("gallery-viewer"))
        assertTrue(lifecycle.isWindowCapturingDirectionalInput(lifecycle.activeWindowId()))

        // Direct Intent string extra also maps cleanly
        lifecycle.noteActivityStarted(directSecondary)
        lifecycle.noteActivityResumed(directSecondary)
        assertEquals("inspector-2", lifecycle.activeWindowId())
        assertSame(directSecondary, lifecycle.findActivityForWindow("inspector-2"))

        // Companion HUD window is NOT classified as a planar workspace window and never leaks into windowKey map
        assertFalse(lifecycle.isPlanarWorkspaceActivity(companionActivity))
        assertTrue(lifecycle.isPlanarWorkspaceActivity(mainActivity))
        assertTrue(lifecycle.isPlanarWorkspaceActivity(picoSecondary))
        lifecycle.noteActivityStarted(companionActivity)
        assertNull(lifecycle.findActivityForWindow("cinema_hud"))
        assertNull(lifecycle.noteActivityDestroyed(companionActivity))

        // Configuration change destroy does NOT emit a permanent secondary window close
        directSecondary.fakeChangingConfigurations = true
        assertNull(lifecycle.noteActivityDestroyed(directSecondary))

        // Real user/system close on secondary window returns its windowKey
        assertEquals("gallery-viewer", lifecycle.noteActivityDestroyed(picoSecondary))
        assertNull(lifecycle.findActivityForWindow("gallery-viewer"))
    }

    @Test
    fun `debounces all-windows-stopped by 650ms across focus switches and Stage transitions without false background flaps`() {
        val registry = WindowRegistry()
        val scheduler = FakeManualScheduler()
        val lifecycle = AndroidMultiWindowLifecycle(
            windowRegistry = registry,
            allStoppedDebounceMs = 650L,
            scheduler = scheduler,
        )
        lifecycle.bindMainActivityClass(FakeMainActivity::class.java)

        val events = ArrayList<String>()
        lifecycle.foregroundListener = object : AndroidMultiWindowLifecycle.ForegroundListener {
            override fun onForegroundEntered() {
                events.add("entered")
            }

            override fun onAllWindowsStopped() {
                events.add("stopped")
            }
        }

        val main = FakeMainActivity()
        val secondary = FakeActivity(
            FakeIntent(stringExtras = mapOf(AndroidMultiWindowLifecycle.EXTRA_WINDOW_KEY to "panel-1"))
        )

        // 1. First window start enters foreground once
        lifecycle.noteActivityStarted(main)
        assertEquals(listOf("entered"), events)

        // 2. Opening a second window does NOT fire duplicate foreground event
        lifecycle.noteActivityStarted(secondary)
        assertEquals(listOf("entered"), events)

        // 3. Transitioning into Stage: both planar windows stop, Stage starts 240ms later (< 650ms debounce)
        lifecycle.noteActivityStopped(main)
        lifecycle.noteActivityStopped(secondary)
        scheduler.advanceBy(240L)
        assertEquals(listOf("entered"), events) // Still in foreground!
        lifecycle.noteStageStarted()
        scheduler.advanceBy(1_000L)
        assertEquals(listOf("entered"), events) // Timer was cancelled; zero false background callback!

        // 4. Exiting app to system Home: Stage stops and stays stopped past 650ms
        lifecycle.noteStageStopped()
        scheduler.advanceBy(649L)
        assertEquals(listOf("entered"), events)
        scheduler.advanceBy(1L)
        assertEquals(listOf("entered", "stopped"), events)
        assertFalse(lifecycle.isInForeground)

        // 5. Returning from Home triggers onForegroundEntered again
        lifecycle.noteActivityStarted(main)
        assertEquals(listOf("entered", "stopped", "entered"), events)
        assertTrue(lifecycle.isInForeground)
    }

    @Test
    fun `isLauncherRestoreIntent detects ACTION_MAIN and CATEGORY_LAUNCHER`() {
        assertFalse(AndroidMultiWindowLifecycle.isLauncherRestoreIntent(null))
        assertFalse(AndroidMultiWindowLifecycle.isLauncherRestoreIntent(FakeIntent(fakeAction = Intent.ACTION_VIEW)))
        assertTrue(AndroidMultiWindowLifecycle.isLauncherRestoreIntent(FakeIntent(fakeAction = Intent.ACTION_MAIN)))
        assertTrue(
            AndroidMultiWindowLifecycle.isLauncherRestoreIntent(
                FakeIntent(fakeCategories = setOf(Intent.CATEGORY_LAUNCHER))
            )
        )
    }
}

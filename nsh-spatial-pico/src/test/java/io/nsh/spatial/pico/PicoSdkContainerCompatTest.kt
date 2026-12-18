package io.nsh.spatial.pico

import android.graphics.SurfaceTexture
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoSdkContainerCompatTest {

    private class FakeStageOpenCheckerSlot(
        initial: (() -> Boolean)?,
    ) : PicoSdkContainerCompat.StageOpenCheckerSlot {
        var current: (() -> Boolean)? = initial
        var setCalls: Int = 0

        override fun get(): (() -> Boolean)? = current

        override fun set(checker: () -> Boolean) {
            current = checker
            setCalls++
        }
    }

    @Test
    fun `withStageOpenOverride forces stageOpenChecker true during action and restores original checker on return`() {
        val originalChecker: () -> Boolean = { false }
        val slot = FakeStageOpenCheckerSlot(originalChecker)

        val observedInside = PicoSdkContainerCompat.withStageOpenOverride(slot) {
            slot.get()?.invoke() ?: false
        }

        assertTrue("Expected stageOpenChecker to evaluate true inside override scope", observedInside)
        assertSame("Expected exact original Function0<Boolean> reference to be restored", originalChecker, slot.get())
        assertFalse(slot.get()!!.invoke())
        assertEquals(2, slot.setCalls)
    }

    @Test
    fun `withStageOpenOverride restores original stageOpenChecker even when action throws or nests`() {
        val originalChecker: () -> Boolean = { false }
        val slot = FakeStageOpenCheckerSlot(originalChecker)

        var caught = false
        try {
            PicoSdkContainerCompat.withStageOpenOverride(slot) {
                assertTrue(slot.get()!!.invoke())
                // Nested re-entrant override on the same thread must also preserve outer original checker
                val inner = PicoSdkContainerCompat.withStageOpenOverride(slot) {
                    slot.get()!!.invoke()
                }
                assertTrue(inner)
                assertTrue(slot.get()!!.invoke())
                throw IllegalStateException("simulated container failure")
            }
        } catch (_: IllegalStateException) {
            caught = true
        }

        assertTrue(caught)
        assertSame(originalChecker, slot.get())
        assertFalse(slot.get()!!.invoke())
    }

    @Test
    fun `PicoStageVideoController exposes public bindSurface and unbindSurface without internal mangling`() {
        val ctrl = PicoStageVideoController(uptimeClockMs = { 100L })
        var boundMode: SpatialProjectionMode? = null
        var unboundCalled = false
        var unboundSurface: Surface? = null

        ctrl.surfaceBinder = object : PicoStageVideoController.SurfaceBinder {
            override fun onStageSurfaceAvailable(surface: Surface, mode: SpatialProjectionMode) {
                boundMode = mode
            }

            override fun onStageSurfaceDestroyed(surface: Surface?) {
                unboundCalled = true
                unboundSurface = surface
            }
        }

        val fakeSurface = Surface(SurfaceTexture(0))
        ctrl.updateFromProps(mapOf("mode" to "cinema_3d_sbs"))
        ctrl.bindSurface(fakeSurface)
        assertEquals(SpatialProjectionMode.CINEMA_3D_SBS, boundMode)

        ctrl.unbindSurface()
        assertTrue(unboundCalled)
        assertSame(fakeSurface, unboundSurface)

        // Second unbind passes null cleanly
        unboundSurface = fakeSurface
        ctrl.unbindSurface()
        assertNull(unboundSurface)
    }
}

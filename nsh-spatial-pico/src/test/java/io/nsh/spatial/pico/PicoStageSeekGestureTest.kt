package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoStageSeekGestureTest {

    @Test
    fun `duration-adaptive seek windows and signed delta formatting match Android Phone player`() {
        assertEquals(180_000f, stageTouchSeekWindowMs(0f), 0.1f)
        assertEquals(60_000f, stageTouchSeekWindowMs(300_000f), 0.1f)
        assertEquals(180_000f, stageTouchSeekWindowMs(1_200_000f), 0.1f)
        assertEquals(360_000f, stageTouchSeekWindowMs(3_600_000f), 0.1f)
        assertEquals(600_000f, stageTouchSeekWindowMs(7_200_000f), 0.1f)

        assertEquals("+01:30", formatSignedSeekDelta(90_000L))
        assertEquals("−00:15", formatSignedSeekDelta(-15_000L))
        assertEquals("+1:02:05", formatSignedSeekDelta(3_725_000L))
    }

    @Test
    fun `gaze-pinch horizontal screen drag previews live target without spamming seekMs and commits once on release`() {
        var nowMs = 1_000L
        val events = ArrayList<Pair<String, Any?>>()
        val ctrl = PicoStageVideoController(uptimeClockMs = { nowMs })
        ctrl.onHudEvent = { action, value -> events.add(action to value) }
        ctrl.updateFromProps(mapOf("positionMs" to 60_000, "durationMs" to 3_600_000)) // 1h movie -> 360s window

        ctrl.beginScreenSeekDrag()
        // Micro jitter within 8dp touch slop does not start seeking
        assertFalse(ctrl.updateScreenSeekDrag(totalDxDp = 4f, totalDyDp = 3f))
        assertFalse(ctrl.isScreenSeeking)

        // Horizontal gaze-pinch drag (+118dp raw -> +110dp after 8dp slop; 110 / 440 * 360_000 = +90_000ms)
        assertTrue(ctrl.updateScreenSeekDrag(totalDxDp = 118f, totalDyDp = 0f, spanDp = 440f))
        assertTrue(ctrl.isScreenSeeking)
        assertEquals(150_000f, ctrl.screenSeekPreviewMs, 1f)
        assertEquals(90_000L, ctrl.screenSeekDeltaMs)
        assertEquals(150_000f, ctrl.displayedPositionMs, 1f)
        // Must NOT spam ExoPlayer seeks on every drag frame
        assertTrue(events.isEmpty())

        // Subsequent vertical hand drift while holding pinch keeps horizontal SEEK locked
        assertTrue(ctrl.updateScreenSeekDrag(totalDxDp = 228f, totalDyDp = 120f, spanDp = 440f))
        assertTrue(ctrl.screenSeekPreviewMs > 150_000f)

        // Releasing pinch commits a single seekMs event and guards against stale in-flight progress updates
        val expectedCommit = ctrl.screenSeekPreviewMs.toLong()
        ctrl.endScreenSeekDrag(cancelled = false)
        assertFalse(ctrl.isScreenSeeking)
        assertEquals(1, events.size)
        assertEquals("seekMs", events[0].first)
        assertEquals(expectedCommit, events[0].second)

        // Stale 60_250ms tick arriving 150ms after release must NOT snap the HUD slider back to 1:00
        nowMs = 1_150L
        ctrl.updateFromProps(mapOf("positionMs" to 60_250))
        assertEquals(expectedCommit.toFloat(), ctrl.displayedPositionMs, 1f)

        // Settled ExoPlayer tick near target releases the guard immediately
        nowMs = 1_300L
        ctrl.updateFromProps(mapOf("positionMs" to (expectedCommit + 250L)))
        assertEquals((expectedCommit + 250L).toFloat(), ctrl.displayedPositionMs, 1f)
    }

    @Test
    fun `vertical-dominant pinch motion is ignored and tracking-edge cancel commits already-locked horizontal seek`() {
        val events = ArrayList<Pair<String, Any?>>()
        val ctrl = PicoStageVideoController(uptimeClockMs = { 5_000L })
        ctrl.onHudEvent = { action, value -> events.add(action to value) }
        ctrl.updateFromProps(mapOf("positionMs" to 120_000, "durationMs" to 1_200_000)) // 20m -> 180s window

        // 1. Vertical hand motion does NOT trigger accidental seek
        ctrl.beginScreenSeekDrag()
        assertFalse(ctrl.updateScreenSeekDrag(totalDxDp = 4f, totalDyDp = 32f))
        assertFalse(ctrl.updateScreenSeekDrag(totalDxDp = 80f, totalDyDp = 32f))
        ctrl.endScreenSeekDrag(cancelled = false)
        assertTrue(events.isEmpty())

        // 2. Rewind drag (-118dp -> -110dp residual -> -45_000ms -> 75_000ms) cancelled at tracking FOV edge still commits
        ctrl.beginScreenSeekDrag()
        assertTrue(ctrl.updateScreenSeekDrag(totalDxDp = -118f, totalDyDp = 0f, spanDp = 440f))
        assertEquals(75_000f, ctrl.screenSeekPreviewMs, 1f)
        assertEquals(-45_000L, ctrl.screenSeekDeltaMs)
        ctrl.endScreenSeekDrag(cancelled = true)
        assertEquals(listOf("seekMs" to 75_000L), events)
    }
}

package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PicoSpatialHoverPolicyTest {

    @Test
    fun `detail play capsule button receives exact half-height pill radius and 1_06x gaze scale`() {
        val spec = resolveSpatialHoverSpec(
            widthDp = 108f,
            heightDp = 40f,
            cornerRadiiDp = floatArrayOf(9999f, 9999f, 9999f, 9999f),
            maxCornerRadiusDp = 9999f,
            backgroundArgb = 0xFFE5A00D.toInt(),
        )
        assertNotNull(spec)
        assertEquals(1.06f, spec!!.hoverScale, 0.0001f)
        assertEquals(20f, spec.radiiDp[0], 0.001f)
        assertEquals(20f, spec.radiiDp[3], 0.001f)
    }

    @Test
    fun `transparent square icon hit-box falls back to circular hover halo instead of sharp rectangle`() {
        val spec = resolveSpatialHoverSpec(
            widthDp = 48f,
            heightDp = 48f,
            cornerRadiiDp = null,
            maxCornerRadiusDp = 0f,
            backgroundArgb = 0x00000000,
        )
        assertNotNull(spec)
        assertEquals(1.06f, spec!!.hoverScale, 0.0001f)
        assertEquals(24f, spec.radiiDp[0], 0.001f)
    }

    @Test
    fun `video poster card preserves 8dp corner radius with subtle 1_025x spatial card scale`() {
        val spec = resolveSpatialHoverSpec(
            widthDp = 280f,
            heightDp = 188f,
            cornerRadiiDp = floatArrayOf(8f, 8f, 8f, 8f),
            maxCornerRadiusDp = 8f,
            backgroundArgb = 0xFF141720.toInt(),
        )
        assertNotNull(spec)
        assertEquals(1.025f, spec!!.hoverScale, 0.0001f)
        assertEquals(8f, spec.radiiDp[0], 0.001f)
    }

    @Test
    fun `skips tiny decorations and full-window backdrops`() {
        assertNull(
            resolveSpatialHoverSpec(
                widthDp = 12f,
                heightDp = 12f,
                cornerRadiiDp = null,
                maxCornerRadiusDp = 0f,
                backgroundArgb = 0,
            )
        )
        assertNull(
            resolveSpatialHoverSpec(
                widthDp = 1240f,
                heightDp = 780f,
                cornerRadiiDp = null,
                maxCornerRadiusDp = 0f,
                backgroundArgb = 0,
            )
        )
    }
}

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
    fun `video poster card and multi-line caption use single-layer rounded highlight without multi-collider scale`() {
        val poster = resolveSpatialHoverSpec(
            widthDp = 280f,
            heightDp = 188f,
            cornerRadiiDp = floatArrayOf(8f, 8f, 8f, 8f),
            maxCornerRadiusDp = 8f,
            backgroundArgb = 0xFF141720.toInt(),
        )
        assertNotNull(poster)
        assertEquals(1f, poster!!.hoverScale, 0.0001f)
        assertEquals(8f, poster.radiiDp[0], 0.001f)

        val caption = resolveSpatialHoverSpec(
            widthDp = 272f,
            heightDp = 54f,
            cornerRadiiDp = floatArrayOf(6f, 6f, 6f, 6f),
            maxCornerRadiusDp = 6f,
            backgroundArgb = 0x00000000,
        )
        assertNotNull(caption)
        assertEquals(1f, caption!!.hoverScale, 0.0001f)
        assertEquals(6f, caption.radiiDp[0], 0.001f)
    }

    @Test
    fun `bordered compact chip receives 1_06x grouped hover scale`() {
        val chip = resolveSpatialHoverSpec(
            widthDp = 96f,
            heightDp = 28f,
            cornerRadiiDp = floatArrayOf(9999f, 9999f, 9999f, 9999f),
            maxCornerRadiusDp = 9999f,
            backgroundArgb = 0x00000000,
            borderMaxWidthDp = 1f,
        )
        assertNotNull(chip)
        assertEquals(1.06f, chip!!.hoverScale, 0.0001f)
        assertEquals(14f, chip.radiiDp[0], 0.001f)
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
        // Video player transparent gesture catcher (`nativeID = "nsh:hover:none"`) must NEVER tint the live video frame
        assertNull(
            resolveSpatialHoverSpec(
                widthDp = 620f,
                heightDp = 349f,
                cornerRadiiDp = null,
                maxCornerRadiusDp = 0f,
                backgroundArgb = 0,
                nativeId = "nsh:hover:none",
            )
        )
    }

    @Test
    fun `skips secondary-window full-panel modal backdrops while preserving 16-by-9 detail cover cards`() {
        // 620x780dp ModalPopup / ContentBottomSheet backdrop inside a secondary inspector window
        // must NOT receive a hover highlight that flashes the entire window white.
        assertNull(
            resolveSpatialHoverSpec(
                widthDp = 620f,
                heightDp = 780f,
                cornerRadiiDp = null,
                maxCornerRadiusDp = 0f,
                backgroundArgb = 0x99000000.toInt(),
            )
        )
        assertNull(
            resolveSpatialHoverSpec(
                widthDp = 500f,
                heightDp = 420f,
                cornerRadiiDp = null,
                maxCornerRadiusDp = 0f,
                backgroundArgb = 0x80000000.toInt(),
            )
        )

        // 592x333dp 16:9 detail cover card inside a 620dp secondary window still keeps rounded hover (scale 1.0x)
        val detailCover = resolveSpatialHoverSpec(
            widthDp = 592f,
            heightDp = 333f,
            cornerRadiiDp = floatArrayOf(12f, 12f, 12f, 12f),
            maxCornerRadiusDp = 12f,
            backgroundArgb = 0xFF141720.toInt(),
        )
        assertNotNull(detailCover)
        assertEquals(1f, detailCover!!.hoverScale, 0.0001f)
        assertEquals(12f, detailCover.radiiDp[0], 0.001f)
    }
}

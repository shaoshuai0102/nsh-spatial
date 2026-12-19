package io.nsh.spatial.pico

import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoWindowSurfacePolicyTest {
    @Test
    fun openGlassToolWindowsFollowTheSharedModeAndKeepTheGlassTextContext() {
        val materials = PicoWindowMaterials()
        val inspection = WindowDescriptor("inspection", 2, WindowRole.SECONDARY)
        val tools = WindowDescriptor("tools", 3, WindowRole.SECONDARY)
        for ((mode, surface) in listOf(
            "frosted" to PicoWindowSurface.FROSTED,
            "translucent" to PicoWindowSurface.TRANSLUCENT,
            "frosted" to PicoWindowSurface.FROSTED,
        )) {
            assertTrue(materials.setFromHost(mapOf("mode" to mode)))
            assertEquals(surface, materials.surfaceFor(inspection))
            assertEquals(surface, materials.surfaceFor(tools))
            assertTrue(materials.surfaceFor(tools).hasGlassContext)
        }
    }

    @Test
    fun transparentToolsAndOwnedPopupRootsNeverFollowTheWindowMaterial() {
        val materials = PicoWindowMaterials()
        val utility = WindowDescriptor("utility", 2, WindowRole.SECONDARY, frostedGlass = false)
        val popup = WindowDescriptor("overlay", 3, WindowRole.POPUP, ownerRootId = 2)
        for (mode in listOf("frosted", "translucent")) {
            assertTrue(materials.setFromHost(mapOf("mode" to mode)))
            assertEquals(PicoWindowSurface.TRANSPARENT, materials.surfaceFor(utility))
            assertEquals(PicoWindowSurface.TRANSPARENT, materials.surfaceFor(popup))
        }
    }

    @Test
    fun mediaAndGalleriesKeepAnUndecoratedCanvasEvenIfGlassWasRequested() {
        val materials = PicoWindowMaterials()
        val video = WindowDescriptor("motion", 2, WindowRole.MEDIA_PANEL, frostedGlass = true)
        val gallery = WindowDescriptor("gallery", 3, WindowRole.MEDIA_PANEL)
        val still = WindowDescriptor("still", 4, WindowRole.MEDIA_PANEL)
        for (mode in listOf("frosted", "translucent")) {
            assertTrue(materials.setFromHost(mapOf("mode" to mode)))
            assertEquals(PicoWindowSurface.TRANSPARENT, materials.surfaceFor(video))
            assertFalse(materials.surfaceFor(video).hasGlassContext)
            assertEquals(PicoWindowSurface.TRANSPARENT, materials.surfaceFor(gallery))
            assertEquals(PicoWindowSurface.TRANSPARENT, materials.surfaceFor(still))
        }
    }
}

package io.nsh.spatial.pico

import com.longbridge.nsh.compose.protocol.GlassEffect
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowRole
import com.pico.spatial.ui.platform.Material
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class PicoNodeGlassMaterialTest {
    @Test
    fun independentMenusAndMediaControlsSelectExactlyOneMaterial() {
        assertEquals(Material.Regular, resolveNodeGlassMaterial(GlassEffect.REGULAR, "nsh:glass:thickest", 35f, false))
        assertEquals(Material.Thin, resolveNodeGlassMaterial(GlassEffect.CLEAR, "nsh:z:8", 24f, false))
        assertEquals(Material.Thickest, resolveNodeGlassMaterial(GlassEffect.NONE, "nsh:glass:thickest", 8f, false))
        assertEquals(Material.Thick, resolveNodeGlassMaterial(GlassEffect.NONE, null, 24f, false))
        assertNull(resolveNodeGlassMaterial(GlassEffect.NONE, "nsh:z:8", 0f, false))
    }

    @Test
    fun togglingWindowBlurKeepsRootGlassSuppressedInMainAndGlassSecondaryWindows() {
        val materials = PicoWindowMaterials()
        val tools = WindowDescriptor("tools", 2, WindowRole.SECONDARY)
        val media = WindowDescriptor("media", 3, WindowRole.MEDIA_PANEL)
        for ((mode, blurred) in listOf("frosted" to true, "translucent" to false, "frosted" to true)) {
            assertTrue(materials.setFromHost(mapOf("mode" to mode)))
            assertEquals(blurred, materials.isBlurEnabled(isSuppressed = false))
            val toolsSurface = materials.surfaceFor(tools)
            assertEquals(if (blurred) PicoWindowSurface.FROSTED else PicoWindowSurface.TRANSLUCENT, toolsSurface)
            assertNull(resolveNodeGlassMaterial(GlassEffect.REGULAR, "nsh:glass:thin", 18f, true))
            assertNull(resolveNodeGlassMaterial(GlassEffect.REGULAR, "nsh:glass:thin", 18f, toolsSurface.hasGlassContext))
            assertEquals(Material.Thin, resolveNodeGlassMaterial(GlassEffect.CLEAR, null, 18f, materials.surfaceFor(media).hasGlassContext))
        }
    }

    @Test
    fun defaultGlassTintKeepsEightyPercentWhiteReadableOverWhite() {
        val tint = DEFAULT_NODE_GLASS_TINT_ARGB
        val opacity = (tint ushr 24) / 255.0
        val channels = intArrayOf(tint ushr 16 and 255, tint ushr 8 and 255, tint and 255)
        val background = channels.map { opacity * it / 255.0 + 1 - opacity }
        val foreground = background.map { 0.8 + 0.2 * it }
        val contrast = (luminance(foreground) + 0.05) / (luminance(background) + 0.05)
        assertTrue("contrast was $contrast", contrast >= 4.5)
    }

    private fun luminance(channels: List<Double>): Double =
        channels.zip(listOf(0.2126, 0.7152, 0.0722)).sumOf { (channel, weight) ->
            weight * if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
        }
}

package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoSpatialMainWindowControlsTest {
    @Test
    fun mainWindowStartsFrostedAndCanToggleInBothDirections() {
        val material = PicoWindowMaterials()
        assertTrue(material.isBlurEnabled(isSuppressed = false))
        assertTrue(material.setFromHost(mapOf("mode" to "translucent")))
        assertFalse(material.isBlurEnabled(isSuppressed = false))
        assertTrue(material.setFromHost(mapOf("mode" to "frosted")))
        assertTrue(material.isBlurEnabled(isSuppressed = false))
    }

    @Test
    fun invalidModeIsRejectedWithoutChangingTheCurrentMode() {
        val material = PicoWindowMaterials()
        assertFalse(material.setFromHost(mapOf("mode" to "Translucent")))
        assertTrue(material.isBlurEnabled(isSuppressed = false))
        assertTrue(material.setFromHost(mapOf("mode" to "translucent")))
        for (data in listOf(null, "frosted", emptyMap<String, String>(), mapOf("mode" to 1), mapOf("mode" to ""))) {
            assertFalse(material.setFromHost(data))
            assertFalse(material.isBlurEnabled(isSuppressed = false))
        }
    }

    @Test
    fun suppressionDisablesBlurAndRevealsTheLatestModeOnRestore() {
        val material = PicoWindowMaterials()
        assertFalse(material.isBlurEnabled(isSuppressed = true))
        assertTrue(material.setFromHost(mapOf("mode" to "translucent")))
        assertFalse(material.isBlurEnabled(isSuppressed = true))
        assertFalse(material.isBlurEnabled(isSuppressed = false))
        assertTrue(material.setFromHost(mapOf("mode" to "frosted")))
        assertFalse(material.isBlurEnabled(isSuppressed = true))
        assertTrue(material.isBlurEnabled(isSuppressed = false))
    }

    @Test
    fun bothToolbarsShareFieldParsingAndDefaults() {
        val items = parseSpatialToolbarItems(
            mapOf(
                "items" to listOf(
                    mapOf(
                        "id" to "illustrations",
                        "label" to "图像",
                        "selected" to true,
                        "badge" to "3",
                        "icon" to "image",
                        "dotBadge" to true,
                    ),
                    "invalid",
                    mapOf("id" to 1),
                    mapOf("id" to "groups", "icon" to "layers", "selected" to "true"),
                ),
            ),
        )
        assertEquals(
            listOf(
                SpatialToolbarItem("illustrations", "图像", selected = true, badge = "3", icon = "image", dotBadge = true),
                SpatialToolbarItem("groups", "groups", icon = "layers"),
            ),
            items,
        )
    }

    @Test
    fun emptyToolbarArrayCanClearItemsAndMalformedPayloadIsDistinguished() {
        assertEquals(emptyList<SpatialToolbarItem>(), parseSpatialToolbarItems(mapOf("items" to emptyList<Any>())))
        assertNull(parseSpatialToolbarItems(mapOf("items" to "empty")))
        assertNull(parseSpatialToolbarItems(emptyMap<String, String>()))
    }

    @Test
    fun navigationRequiresTopItemsAndAnUnsuppressedWindowOutsideStage() {
        assertTrue(showSpatialNavigation(hasTopItems = true, isStageActive = false, isMainWindowSuppressed = false))
        assertFalse(showSpatialNavigation(hasTopItems = false, isStageActive = false, isMainWindowSuppressed = false))
        assertFalse(showSpatialNavigation(hasTopItems = true, isStageActive = true, isMainWindowSuppressed = false))
        assertFalse(showSpatialNavigation(hasTopItems = true, isStageActive = false, isMainWindowSuppressed = true))
    }

    @Test
    fun visualLabelKeepsAtMostTwoWholeCodePoints() {
        assertEquals("", sideToolbarShortLabel(""))
        assertEquals("图", sideToolbarShortLabel("图"))
        assertEquals("图像", sideToolbarShortLabel("图像"))
        assertEquals("图像", sideToolbarShortLabel("图像频道"))
        assertEquals("图\uD840\uDC00", sideToolbarShortLabel("图\uD840\uDC00像"))
    }
}

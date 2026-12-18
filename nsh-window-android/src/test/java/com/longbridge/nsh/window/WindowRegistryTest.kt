package com.longbridge.nsh.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowRegistryTest {

    @Test
    fun `recognizes both platform-neutral and legacy window prefixes with vendor-neutral defaults`() {
        val registry = WindowRegistry()
        registry.ensureMainRoot(1)

        val d1 = registry.onModalRootMounted(nodeId = 10, nativeId = "nsh:app-window:inspector")
        val d2 = registry.onModalRootMounted(nodeId = 11, nativeId = "nsh:window:queue")
        val d3 = registry.onModalRootMounted(nodeId = 12, nativeId = "nsh:app-media-window:cinema")
        val d4 = registry.onModalRootMounted(nodeId = 13, nativeId = "nsh:media-window:preview")
        val popup = registry.onModalRootMounted(nodeId = 14, nativeId = null, ownerRootId = 10)

        assertEquals(WindowRole.SECONDARY, d1.role)
        assertEquals("inspector", d1.windowKey)
        assertEquals(960f, d1.defaultWidthDp, 0.001f)
        assertEquals(720f, d1.defaultHeightDp, 0.001f)
        assertTrue(d1.frostedGlass)
        assertEquals(WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT, d1.placement)
        assertEquals(56f, d1.anchorOffsetDp, 0.001f)

        assertEquals(WindowRole.SECONDARY, d2.role)
        assertEquals("queue", d2.windowKey)

        assertEquals(WindowRole.MEDIA_PANEL, d3.role)
        assertEquals("cinema", d3.windowKey)
        assertEquals(1440f, d3.defaultWidthDp, 0.001f)
        assertEquals(810f, d3.defaultHeightDp, 0.001f)
        assertFalse(d3.frostedGlass)

        assertEquals(WindowRole.MEDIA_PANEL, d4.role)
        assertEquals("preview", d4.windowKey)
        assertFalse(d4.frostedGlass)

        assertEquals(WindowRole.POPUP, popup.role)
        assertEquals(10, popup.ownerRootId)
        assertFalse(popup.frostedGlass)

        // All 4 standalone windows + 1 main + 1 popup coexist concurrently by default!
        assertEquals(6, registry.activeWindowsSnapshot().size)
    }

    @Test
    fun `eliminates async configure race by refreshing exact window key and firing onWindowUpdated without cross-key size pollution`() {
        val registry = WindowRegistry()
        val opened = ArrayList<WindowDescriptor>()
        val updated = ArrayList<WindowDescriptor>()
        val driverUpdated = ArrayList<WindowDescriptor>()

        registry.addListener(object : WindowRegistry.Listener {
            override fun onWindowOpened(descriptor: WindowDescriptor) {
                opened.add(descriptor)
            }

            override fun onWindowUpdated(descriptor: WindowDescriptor) {
                updated.add(descriptor)
            }
        })
        registry.driver = object : PlatformWindowDriver {
            override fun openWindow(descriptor: WindowDescriptor) {}
            override fun updateWindow(descriptor: WindowDescriptor) {
                driverUpdated.add(descriptor)
            }
            override fun closeWindow(descriptor: WindowDescriptor) {}
        }

        // Pre-declare spec for window A (wide 1100x760), then mount window B WITHOUT spec:
        // Window B MUST get neutral 960x720 defaults, NOT blind-guess window A's 1100x760!
        registry.declareWindowSpec(
            WindowSpec(
                key = "panel-a",
                role = WindowRole.SECONDARY,
                defaultWidthDp = 1100f,
                defaultHeightDp = 760f,
            )
        )
        val mountedB = registry.onModalRootMounted(nodeId = 21, nativeId = "nsh:app-window:panel-b")
        assertEquals(960f, mountedB.defaultWidthDp, 0.001f)
        assertEquals(720f, mountedB.defaultHeightDp, 0.001f)
        assertEquals(1, opened.size)
        assertTrue(updated.isEmpty())

        // Async `appWindow.configure` arrives AFTER `panel-b` is already mounted:
        registry.declareWindowSpec(
            WindowSpec(
                key = "panel-b",
                role = WindowRole.SECONDARY,
                title = "GalleryViewer",
                defaultWidthDp = 840f,
                defaultHeightDp = 680f,
                capturesDirectionalInput = true,
                placement = WindowPlacementPolicy.FLOATING,
                anchorOffsetDp = 72f,
            )
        )

        val refreshedB = registry.findByKey("panel-b")
        assertNotNull(refreshedB)
        assertEquals("GalleryViewer", refreshedB!!.title)
        assertEquals(840f, refreshedB.defaultWidthDp, 0.001f)
        assertEquals(680f, refreshedB.defaultHeightDp, 0.001f)
        assertTrue(refreshedB.capturesDirectionalInput)
        assertEquals(WindowPlacementPolicy.FLOATING, refreshedB.placement)
        assertEquals(72f, refreshedB.anchorOffsetDp, 0.001f)
        assertEquals(listOf(refreshedB), updated)
        assertEquals(listOf(refreshedB), driverUpdated)
        assertTrue(registry.isWindowCapturingDirectionalInput("panel-b"))

        // Untagged VIEW_PROPS update on outer modal must NOT demote an already-promoted window back to POPUP
        val afterUntaggedProps = registry.onModalPropsUpdated(21, null)
        assertEquals(WindowRole.SECONDARY, afterUntaggedProps?.role)
        assertEquals("panel-b", afterUntaggedProps?.windowKey)
    }

    @Test
    fun `coexists multiple secondary windows by default and evicts same-role siblings only when singletonRoleSlot is true`() {
        val registry = WindowRegistry()
        registry.ensureMainRoot(1)

        val evictedLog = ArrayList<Pair<String, String>>()
        val closedKeys = ArrayList<String>()
        registry.addListener(object : WindowRegistry.Listener {
            override fun onSingletonSiblingEvicted(evicted: WindowDescriptor, replacement: WindowDescriptor) {
                evictedLog.add(evicted.windowKey to replacement.windowKey)
            }

            override fun onWindowClosed(descriptor: WindowDescriptor) {
                closedKeys.add(descriptor.windowKey)
            }
        })

        // 1. Open two non-singleton secondary windows + one media window: all three coexist!
        registry.onModalRootMounted(nodeId = 31, nativeId = "nsh:app-window:notes")
        registry.onModalRootMounted(nodeId = 32, nativeId = "nsh:app-window:filters")
        registry.onModalRootMounted(nodeId = 33, nativeId = "nsh:app-media-window:monitor")

        assertNotNull(registry.findByKey("notes"))
        assertNotNull(registry.findByKey("filters"))
        assertNotNull(registry.findByKey("monitor"))
        assertTrue(evictedLog.isEmpty())

        // 2. Open a secondary window with singletonRoleSlot = true: evicts SECONDARY siblings ("notes", "filters")
        //    while keeping MAIN ("main") and MEDIA_PANEL ("monitor") untouched!
        registry.declareWindowSpec(
            WindowSpec(
                key = "exclusive-inspector",
                role = WindowRole.SECONDARY,
                singletonRoleSlot = true,
            )
        )
        registry.onModalRootMounted(nodeId = 34, nativeId = "nsh:app-window:exclusive-inspector")

        assertNull(registry.findByKey("notes"))
        assertNull(registry.findByKey("filters"))
        assertNotNull(registry.findByKey("exclusive-inspector"))
        assertNotNull(registry.findByKey("monitor"))
        assertNotNull(registry.findByKey(WindowRegistry.MAIN_KEY))
        assertEquals(
            listOf("notes" to "exclusive-inspector", "filters" to "exclusive-inspector"),
            evictedLog,
        )
        assertEquals(listOf("notes", "filters"), closedKeys)
    }

    @Test
    fun `propagates hideMainWhileOpen across spec declaration and system_default wire placement while keeping main false`() {
        val registry = WindowRegistry()
        registry.ensureMainRoot(1)

        // Default is false for both mounted windows and specs
        val initial = registry.onModalRootMounted(nodeId = 41, nativeId = "nsh:app-media-window:cinema")
        assertFalse(initial.hideMainWhileOpen)
        assertEquals(WindowPlacementPolicy.DEFAULT, initial.placement)

        // Async configure sets hideMainWhileOpen = true and parses system_default / center wire aliases
        registry.declareWindowSpec(
            WindowSpec(
                key = "cinema",
                role = WindowRole.MEDIA_PANEL,
                placement = WindowPlacementPolicy.fromWire("system_default", WindowRole.MEDIA_PANEL),
                hideMainWhileOpen = true,
            )
        )
        val refreshed = registry.findByKey("cinema")!!
        assertTrue(refreshed.hideMainWhileOpen)
        assertEquals(WindowPlacementPolicy.DEFAULT, refreshed.placement)
        assertEquals(
            WindowPlacementPolicy.CENTERED,
            WindowPlacementPolicy.fromWire("center", WindowRole.MEDIA_PANEL),
        )
        assertEquals(
            WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT,
            WindowPlacementPolicy.fromWire("side_by_side_right", WindowRole.MEDIA_PANEL),
        )

        // Primary window ("main") must never suppress itself even if a spec attempts to set hideMainWhileOpen = true
        registry.declareWindowSpec(
            WindowSpec(
                key = WindowRegistry.MAIN_KEY,
                role = WindowRole.MAIN,
                hideMainWhileOpen = true,
            )
        )
        assertFalse(registry.findByKey(WindowRegistry.MAIN_KEY)!!.hideMainWhileOpen)
    }
}

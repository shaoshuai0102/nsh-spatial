package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoSideToolbarStateTest {
    private val browse = listOf(SpatialToolbarItem("browse", "Browse", selected = true))
    private val search = listOf(SpatialToolbarItem("search", "Search", selected = true))
    private val browseItems = listOf(mapOf("id" to "grid", "label" to "Grid"))
    private val searchItems = listOf(mapOf("id" to "recent", "label" to "Recent"))

    @Test
    fun sideItemsCanArriveBeforeTheNewTopSelection() {
        val side = PicoSideToolbarState()
        side.updateTopSelection(browse)
        assertTrue(side.setFromHost(mapOf("items" to browseItems, "ownerId" to "browse")))
        assertTrue(side.setFromHost(mapOf("items" to searchItems, "ownerId" to "search")))
        assertEquals(listOf("grid"), side.itemsFor(browse).map { it.id })
        side.updateTopSelection(search)
        assertEquals(listOf("recent"), side.itemsFor(search).map { it.id })
        assertTrue(side.setFromHost(mapOf("items" to emptyList<Any>(), "ownerId" to "browse")))
        assertEquals(listOf("recent"), side.itemsFor(search).map { it.id })
    }

    @Test
    fun tabSwitchDiscardsOldItemsAndReturnWaitsForAFreshPublication() {
        val side = PicoSideToolbarState()
        side.updateTopSelection(browse)
        assertTrue(side.setFromHost(mapOf("items" to browseItems)))
        assertEquals(listOf("grid"), side.itemsFor(browse).map { it.id })
        side.updateTopSelection(search)
        assertTrue(side.itemsFor(search).isEmpty())
        side.updateTopSelection(browse)
        assertTrue(side.itemsFor(browse).isEmpty())
    }

    @Test
    fun temporaryTopToolbarHideDoesNotLoseTheActivePagesPublication() {
        val side = PicoSideToolbarState()
        assertTrue(side.setFromHost(mapOf("items" to browseItems)))
        side.updateTopSelection(browse)
        side.updateTopSelection(emptyList())
        assertTrue(side.itemsFor(emptyList()).isEmpty())
        side.updateTopSelection(browse)
        assertEquals(listOf("grid"), side.itemsFor(browse).map { it.id })
        assertTrue(side.setFromHost(mapOf("items" to emptyList<Any>())))
        assertTrue(side.itemsFor(browse).isEmpty())
    }

    @Test
    fun scrollableSideItemsRetainOrderAndHaveUniqueNonblankKeys() {
        val side = PicoSideToolbarState()
        side.updateTopSelection(browse)
        val items = (1..12).map { mapOf("id" to "item-$it", "label" to "Item $it") }
        assertTrue(side.setFromHost(mapOf("items" to items + items.first() + mapOf("id" to ""))))
        val visibleItems = side.itemsFor(browse)
        assertEquals((1..12).map { "item-$it" }, visibleItems.map { it.id })
        assertFalse(side.setFromHost(mapOf("items" to emptyList<Any>(), "ownerId" to 42)))
        assertEquals(visibleItems, side.itemsFor(browse))
    }
}

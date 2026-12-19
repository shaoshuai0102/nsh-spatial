package com.longbridge.nsh.compose

import androidx.compose.ui.unit.Constraints
import com.longbridge.nsh.compose.render.taffyFrameConstraints
import org.junit.Assert.assertEquals
import org.junit.Test

class TaffyLayoutConstraintsTest {
    @Test
    fun `normal frames keep exact dimensions`() {
        assertEquals(Constraints.fixed(1952, 1560), taffyFrameConstraints(1952, 1560))
        assertEquals(Constraints.fixed(0, 0), taffyFrameConstraints(0, 0))
    }

    @Test
    fun `tall groups keep exact width and an unbounded height`() {
        assertEquals(Constraints.fixedWidth(1952), taffyFrameConstraints(1952, 366496))
        assertEquals(Constraints.fixedWidth(10000), taffyFrameConstraints(10000, 65536))
    }

    @Test
    fun `wide groups keep exact height and an unbounded width`() {
        assertEquals(Constraints.fixedHeight(1952), taffyFrameConstraints(366496, 1952))
    }

    @Test
    fun `frames beyond both axis limits remain measurable`() {
        assertEquals(Constraints(), taffyFrameConstraints(366496, 366496))
    }
}

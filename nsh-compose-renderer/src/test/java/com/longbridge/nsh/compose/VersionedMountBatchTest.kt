package com.longbridge.nsh.compose

import com.longbridge.nsh.compose.protocol.BatchConsumer
import com.longbridge.nsh.compose.protocol.BatchDecoder
import com.longbridge.nsh.compose.protocol.DecodedGlass
import com.longbridge.nsh.compose.protocol.DecodedImage
import com.longbridge.nsh.compose.protocol.GlassEffect
import com.longbridge.nsh.compose.protocol.MountOpcodes as Op
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.tree.NodeFrame
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VersionedMountBatchTest {
    @Test
    fun `new style and adjacent changed records preserve all later nodes`() {
        val packet = packet {
            words(Op.CREATE, 10, NodeKinds.VIEW)
            style(10, 0xff123456.toInt(), NewStyle(0f, 0, false, 0, false))
            words(Op.CREATE, 11, NodeKinds.VIEW)
            style(11, 0, NewStyle(48f, 1, false, 0, false))
            words(Op.CREATE, 12, NodeKinds.VIEW)
            style(12, 0, NewStyle(0f, 2, true, 0x803b82f6.toInt(), true))
            words(Op.CREATE, 20, NodeKinds.IMAGE)
            words(Op.IMAGE, 20, 0, 1, -1, 3f.toRawBits(), 4f.toRawBits(), 0, 0, 0, 0, 1, 1)
            words(Op.CREATE, 30, NodeKinds.SCROLL)
            words(Op.SCROLL_BEHAVIOR, 30, 1, 56f.toRawBits(), 0, 0, 0, 1, 1)
            repeat(18) { putInt(0) } // Insets through scrollbar insets.
            putFloat(5f)
            putFloat(8f)
            words(Op.STICKY_CELLS, 30, 2)
            words(32, 11f.toRawBits(), 81f.toRawBits(), 1, 33, 91f.toRawBits(), 181f.toRawBits(), 0)
            words(Op.CREATE, 40, NodeKinds.SCREEN)
            words(Op.SCREEN_CONFIG, 40, 1, 1, 0, 1, 1) // title, shown, largeTitle, transparent, onScroll
            words(1, 0xff010203.toInt(), 1, 0xff2b303b.toInt(), 0, 0)
            words(1, 0, 0, 1, -1, -1, -1, 44f.toRawBits(), -1, 1, 0)
            words(Op.CREATE, 50, NodeKinds.VIEW)
            words(Op.GPU_VIEW, 50)
            words(Op.FRAME, 50, 12f.toRawBits(), 20f.toRawBits(), 229f.toRawBits(), 63f.toRawBits())
            words(Op.ACCESSIBILITY_LABEL, 50, 2)
            words(Op.INSERT, 1, 50, -1)
        }
        val tree = NodeTree(AppWindowHost())
        var batchEnd: Long? = null
        var sticky = emptyList<Triple<Int, Float, Float>>()
        val consumer = object : BatchConsumer by tree {
            override fun onStickyCells(id: Int, cellIds: IntArray, startDp: FloatArray, endDp: FloatArray) {
                assertEquals(30, id)
                sticky = cellIds.indices.map { Triple(cellIds[it], startDp[it], endDp[it]) }
            }
            override fun onBatchEnd(seq: Long) { batchEnd = seq }
        }

        BatchDecoder.decode(packet, arrayOf("asset:/fixture.png", "Screen", "End marker"), 41, consumer, NshProtocolVersion.V0_10_1)

        val plain = tree.get(10)!!.style!!
        assertEquals(0xff123456.toInt(), plain.backgroundArgb)
        assertEquals(DecodedGlass.None, plain.glass)
        assertEquals(DecodedGlass(GlassEffect.REGULAR, null, false), tree.get(11)!!.style!!.glass)
        assertEquals(48f, tree.get(11)!!.style!!.animationFrameRate, 0f)
        assertEquals(DecodedGlass(GlassEffect.CLEAR, 0x803b82f6.toInt(), true), tree.get(12)!!.style!!.glass)
        val image: DecodedImage = tree.get(20)!!.image!!
        assertTrue(image.pixelated)
        assertTrue(image.sourceIsPixelBuffer)
        assertEquals("asset:/fixture.png", image.uri)
        val scroll = tree.get(30)!!.scrollBehavior!!
        assertEquals(56f, scroll.snapIntervalDp, 0f)
        assertEquals(5f, scroll.fadingEdgeStartDp, 0f)
        assertEquals(8f, scroll.fadingEdgeEndDp, 0f)
        assertEquals(listOf(Triple(32, 11f, 81f), Triple(33, 91f, 181f)), sticky)
        val screen = tree.get(40)!!.screenConfig!!
        assertTrue(screen.headerTransparent)
        assertTrue(screen.headerBackgroundOnScroll)
        assertEquals(0xff2b303b.toInt(), screen.backgroundArgb)
        assertEquals("Screen", screen.title)
        assertEquals(44f, screen.headerHeightDp, 0f)
        assertEquals(NodeFrame(12f, 20f, 229f, 63f), tree.get(50)!!.frame)
        assertEquals("End marker", tree.get(50)!!.accessibilityLabel)
        assertEquals(listOf(50), tree.get(1)!!.children)
        assertEquals(41L, batchEnd)
    }

    @Test
    fun `old styles do not consume the next opcode`() {
        val packet = packet {
            words(Op.CREATE, 10, NodeKinds.VIEW)
            style(10, 0xffaabbee.toInt(), null)
            words(Op.CREATE, 11, NodeKinds.VIEW)
            style(11, 0xff123456.toInt(), null)
            words(Op.FRAME, 11, 0, 0, 97f.toRawBits(), 37f.toRawBits())
        }
        for (version in listOf(NshProtocolVersion.V0_8_1, NshProtocolVersion.V0_9_0)) {
            val tree = NodeTree(AppWindowHost())
            BatchDecoder.decode(packet, emptyArray(), 1, tree, version)
            assertEquals(0xffaabbee.toInt(), tree.get(10)!!.style!!.backgroundArgb)
            assertEquals(DecodedGlass.None, tree.get(11)!!.style!!.glass)
            assertEquals(NodeFrame(0f, 0f, 97f, 37f), tree.get(11)!!.frame)
        }
    }

    private data class NewStyle(val fps: Float, val glass: Int, val hasTint: Boolean, val tint: Int, val interactive: Boolean)

    private fun packet(write: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN).apply(write).let { it.array().copyOf(it.position()) }

    private fun ByteBuffer.words(vararg values: Int) = values.forEach { putInt(it) }

    private fun ByteBuffer.style(id: Int, background: Int, extra: NewStyle?) {
        words(Op.VIEW_STYLE, id, background)
        repeat(14) { putInt(0) } // Corner radii, continuous flag, border widths/colors/style.
        words(1f.toRawBits(), 0) // Opacity, overflow.
        words(0, 0, 1f.toRawBits(), 1f.toRawBits(), 0, 0, 0, 0) // Transform.
        repeat(21) { putInt(0) } // Tint, elevation, origins, backface, clip path.
        // Shadow, gradient and mask counts, two 27-word filters, then blend through animation iterations.
        repeat(3 + 54 + 23) { putInt(0) }
        if (extra != null) {
            putFloat(extra.fps)
            words(extra.glass, if (extra.hasTint) 1 else 0, extra.tint, if (extra.interactive) 1 else 0)
        }
    }
}

package com.longbridge.nsh.compose

import com.longbridge.nsh.compose.protocol.BatchConsumer
import com.longbridge.nsh.compose.protocol.BatchDecoder
import com.longbridge.nsh.compose.protocol.DecodedCommand
import com.longbridge.nsh.compose.protocol.DecodedImage
import com.longbridge.nsh.compose.protocol.DecodedInputConfig
import com.longbridge.nsh.compose.protocol.DecodedScreenConfig
import com.longbridge.nsh.compose.protocol.DecodedScrollBehavior
import com.longbridge.nsh.compose.protocol.DecodedStyle
import com.longbridge.nsh.compose.protocol.DecodedText
import com.longbridge.nsh.compose.protocol.DecodedViewProps
import com.longbridge.nsh.compose.protocol.MountOpcodes
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.compose.window.WindowRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BatchDecoderAndWindowModelTest {

    @Test
    fun `decodes tree creation, frames, events, and promotes modal with window prefix to independent spatial window`() {
        val windowHost = AppWindowHost()
        windowHost.declareWindowSpec(
            AppWindowHost.WindowSpec(
                key = "detail",
                role = WindowRole.SECONDARY,
                title = "Video Detail",
                defaultWidthDp = 1040f,
                defaultHeightDp = 820f,
            )
        )
        val tree = NodeTree(windowHost, jsonParser = { it })

        val objects = arrayOf<Any?>(
            "card-1",                 // 0: testId
            "nsh:window:detail",      // 1: modal nativeId
            "nassav.spatial.video",   // 2: component name
        )

        val buf = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        // 1. Create a pressable card inside ROOT_ID (1)
        buf.putInt(MountOpcodes.CREATE); buf.putInt(10); buf.putInt(NodeKinds.VIEW)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(NodeTree.ROOT_ID); buf.putInt(10); buf.putInt(-1)
        buf.putInt(MountOpcodes.FRAME); buf.putInt(10)
        buf.putFloat(24f); buf.putFloat(32f); buf.putFloat(320f); buf.putFloat(180f)
        buf.putInt(MountOpcodes.EVENTS); buf.putInt(10)
        buf.putInt(1); buf.putInt(0) // PRESS bit
        buf.putInt(0); buf.putInt(0)

        // 2. Create a MODAL root (id = 20) and tag it with VIEW_PROPS nativeID = "nsh:window:detail"
        buf.putInt(MountOpcodes.CREATE); buf.putInt(20); buf.putInt(NodeKinds.MODAL)
        writeMinimalViewProps(buf, id = 20, testIdIndex = 0, nativeIdIndex = 1)
        buf.putInt(MountOpcodes.MODAL_CONFIG); buf.putInt(20)
        buf.putInt(1); buf.putInt(0); buf.putInt(1); buf.putInt(1)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(NodeTree.ROOT_ID); buf.putInt(20); buf.putInt(-1)

        // 3. Create a registered component inside the secondary window
        buf.putInt(MountOpcodes.CREATE); buf.putInt(21); buf.putInt(NodeKinds.COMPONENT)
        buf.putInt(MountOpcodes.COMPONENT); buf.putInt(21); buf.putInt(2)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(20); buf.putInt(21); buf.putInt(-1)

        val bytes = ByteArray(buf.position())
        buf.flip()
        buf.get(bytes)

        BatchDecoder.decode(bytes, objects, 1L, tree)

        val card = tree.get(10)
        assertNotNull(card)
        assertTrue(card!!.isInteractive)
        assertEquals(320f, card.frame.widthDp, 0.001f)
        assertEquals(180f, card.frame.heightDp, 0.001f)

        // Modal root must NOT be inserted into main root's inline children; it must become an equal window root!
        assertFalse(tree.get(NodeTree.ROOT_ID)!!.children.contains(20))
        val detailWindow = windowHost.findByKey("detail")
        assertNotNull(detailWindow)
        assertEquals(WindowRole.SECONDARY, detailWindow!!.role)
        assertEquals(20, detailWindow.rootNodeId)
        assertEquals(1040f, detailWindow.defaultWidthDp, 0.001f)

        // Child 21 lives under secondary window root 20
        assertEquals(listOf(21), tree.get(20)!!.children.toList())
        assertEquals("nassav.spatial.video", tree.get(21)!!.componentName)

        // Removing root 20 closes only the secondary window without touching main window
        val rmBuf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        rmBuf.putInt(MountOpcodes.DELETE); rmBuf.putInt(20)
        val rmBytes = ByteArray(rmBuf.position())
        rmBuf.flip(); rmBuf.get(rmBytes)
        BatchDecoder.decode(rmBytes, objects, 2L, tree)

        assertEquals(1, windowHost.activeWindows.size)
        assertEquals(AppWindowHost.MAIN_KEY, windowHost.activeWindows.single().windowKey)
    }

    @Test
    fun `decodes Command Tokens 10-int payload and V0_8_1 ViewProps without stream misalignment`() {
        val windowHost = AppWindowHost()
        val tree = NodeTree(windowHost, jsonParser = { it })
        val buf = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)

        // Command::Tokens (sub-opcode 27) carries 5 DIALOG_TOKENS * 2 (light, dark) = 10 ints
        buf.putInt(MountOpcodes.COMMAND); buf.putInt(NodeTree.ROOT_ID); buf.putInt(27)
        repeat(10) { buf.putInt(0x11223344) }

        // Followed by CREATE + V0_8_1 VIEW_PROPS (no trailing sheetScrollHandoff int) + FRAME
        buf.putInt(MountOpcodes.CREATE); buf.putInt(42); buf.putInt(NodeKinds.VIEW)
        writeMinimalViewProps(buf, id = 42, testIdIndex = -1, nativeIdIndex = -1, includeV090Handoff = false)
        buf.putInt(MountOpcodes.FRAME); buf.putInt(42)
        buf.putFloat(10f); buf.putFloat(20f); buf.putFloat(640f); buf.putFloat(480f)

        val bytes = ByteArray(buf.position())
        buf.flip(); buf.get(bytes)

        BatchDecoder.decode(bytes, emptyArray(), 1L, tree, NshProtocolVersion.V0_8_1)
        val node = tree.get(42)
        assertNotNull(node)
        assertEquals(640f, node!!.frame.widthDp, 0.001f)
        assertEquals(480f, node.frame.heightDp, 0.001f)
    }

    @Test
    fun `nsh-compose-renderer stays 100 percent vendor-neutral with zero com_pico imports`() {
        val srcRoot = File("src/main/java")
        if (!srcRoot.isDirectory) return
        val violations = srcRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                file.readLines().any { line ->
                    val trimmed = line.trim()
                    trimmed.startsWith("import com.pico.") || trimmed.contains("com.pico.spatial")
                }
            }
            .map { it.relativeTo(srcRoot).path }
            .toList()
        assertTrue(
            "Vendor-specific PICO imports leaked into :nsh-compose-renderer: $violations",
            violations.isEmpty()
        )
    }

    private fun writeMinimalViewProps(
        buf: ByteBuffer,
        id: Int,
        testIdIndex: Int,
        nativeIdIndex: Int,
        includeV090Handoff: Boolean = true,
    ) {
        buf.putInt(MountOpcodes.VIEW_PROPS)
        buf.putInt(id)
        buf.putInt(0) // pointerEvents = AUTO
        buf.putFloat(0f); buf.putFloat(0f); buf.putFloat(0f); buf.putFloat(0f) // slop
        buf.putInt(1) // accessible
        buf.putInt(-1) // label
        buf.putInt(-1) // hint
        buf.putInt(0) // role
        buf.putInt(0) // state
        buf.putInt(0) // hasValue = false
        buf.putInt(0) // hidden
        buf.putInt(0) // liveRegion
        buf.putInt(0) // actions = 0
        buf.putInt(testIdIndex)
        buf.putInt(nativeIdIndex)
        buf.putFloat(-1f) // longPressDelay
        buf.putInt(0) // ripple = 0
        buf.putInt(0) // panActivation = false
        buf.putInt(0) // selectableView
        buf.putInt(0) // continuesText
        buf.putInt(0) // menuCount
        buf.putInt(0) // captureMode
        buf.putInt(0) // focusable
        buf.putInt(-1) // keyParent
        if (includeV090Handoff) {
            buf.putInt(0) // sheetScrollHandoff
        }
    }
}

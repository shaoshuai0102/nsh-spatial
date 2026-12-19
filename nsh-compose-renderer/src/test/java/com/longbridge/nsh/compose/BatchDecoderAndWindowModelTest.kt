package com.longbridge.nsh.compose

import androidx.compose.ui.input.pointer.PointerEventType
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
import com.longbridge.nsh.compose.render.AncestorScrollAxes
import com.longbridge.nsh.compose.render.ChildOutsetDp
import com.longbridge.nsh.compose.render.FROSTED_TEXT_ETCHED_SHADOW_COLOR_ARGB
import com.longbridge.nsh.compose.render.FROSTED_TEXT_ETCHED_SHADOW_DY_DP
import com.longbridge.nsh.compose.render.FROSTED_TEXT_ETCHED_SHADOW_RADIUS_DP
import com.longbridge.nsh.compose.render.NodeInteractionRouting
import com.longbridge.nsh.compose.render.TextColorSpanRun
import com.longbridge.nsh.compose.render.TouchDragAxis
import com.longbridge.nsh.compose.render.TouchOwnershipRegistry
import com.longbridge.nsh.compose.render.applyFocusBlurCommand
import com.longbridge.nsh.compose.render.computeUnclippedChildOutsetDp
import com.longbridge.nsh.compose.render.nextPassivePressedState
import com.longbridge.nsh.compose.render.planFrostedSpannedText
import com.longbridge.nsh.compose.render.resolveAncestorScrollAxes
import com.longbridge.nsh.compose.render.resolveEffectiveFrostedGlassContext
import com.longbridge.nsh.compose.render.resolveFrostedGlassBackground
import com.longbridge.nsh.compose.render.resolveFrostedGlassTextPaintStyle
import com.longbridge.nsh.compose.render.resolveFrostedInputPaintStyle
import com.longbridge.nsh.compose.render.resolveLockedTouchAxis
import com.longbridge.nsh.compose.render.resolveNodeInteractionRouting
import com.longbridge.nsh.compose.render.resolveTextSemanticsContent
import com.longbridge.nsh.compose.render.sanitizeCornerRadiiDp
import com.longbridge.nsh.compose.render.shouldConsumeClaimedTouch
import com.longbridge.nsh.compose.tree.NodeFrame
import com.longbridge.nsh.compose.tree.NodeState
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import com.longbridge.nsh.compose.window.WindowRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun `decodes canvas drawing commands, animates canvas slots, and tracks popup owner window`() {
        val windowHost = AppWindowHost()
        val tree = NodeTree(windowHost, jsonParser = { it })
        val objects = arrayOf<Any?>("nsh:window:detail", "canvas-label")

        val buf = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        // Secondary window root 20
        buf.putInt(MountOpcodes.CREATE); buf.putInt(20); buf.putInt(NodeKinds.MODAL)
        writeMinimalViewProps(buf, id = 20, testIdIndex = -1, nativeIdIndex = 0)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(NodeTree.ROOT_ID); buf.putInt(20); buf.putInt(-1)

        // Child view 21 inside secondary window 20, owning a transient popup modal 30
        buf.putInt(MountOpcodes.CREATE); buf.putInt(21); buf.putInt(NodeKinds.VIEW)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(20); buf.putInt(21); buf.putInt(-1)
        buf.putInt(MountOpcodes.CREATE); buf.putInt(30); buf.putInt(NodeKinds.MODAL)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(21); buf.putInt(30); buf.putInt(-1)

        // Canvas node 40 with 3 int opcodes
        buf.putInt(MountOpcodes.CREATE); buf.putInt(40); buf.putInt(NodeKinds.CANVAS)
        buf.putInt(MountOpcodes.INSERT); buf.putInt(NodeTree.ROOT_ID); buf.putInt(40); buf.putInt(-1)
        buf.putInt(MountOpcodes.CANVAS); buf.putInt(40); buf.putInt(3)
        buf.putInt(11); buf.putInt(22); buf.putInt(33)

        val bytes = ByteArray(buf.position())
        buf.flip(); buf.get(bytes)
        BatchDecoder.decode(bytes, objects, 1L, tree)

        // Popup 30 opened inside secondary window 20 must report ownerRootId = 20
        val popup = windowHost.windowsByNodeId[30]
        assertNotNull(popup)
        assertEquals(WindowRole.POPUP, popup!!.role)
        assertEquals(20, popup.ownerRootId)

        // Canvas commands stored and version incremented
        val canvas = tree.get(40)!!
        assertEquals(1, canvas.canvasVersion)
        assertEquals(listOf(11, 22, 33), canvas.canvasCommands!!.toList())

        // Animated canvas slot (prop = 1000 + slot)
        val outputs = floatArrayOf(1f, Float.fromBits(40), 1002f, 0.75f)
        tree.applyAnimationOutputs(outputs)
        assertEquals(1, canvas.canvasSlotVersion)
        assertEquals(0.75f, canvas.canvasSlots[2]!!, 0.0001f)
    }

    @Test
    fun `decodes CSS linear gradient in VIEW_STYLE without stream misalignment`() {
        val windowHost = AppWindowHost()
        val tree = NodeTree(windowHost, jsonParser = { it })
        val buf = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)

        buf.putInt(MountOpcodes.CREATE); buf.putInt(50); buf.putInt(NodeKinds.VIEW)
        buf.putInt(MountOpcodes.VIEW_STYLE)
        buf.putInt(50) // id
        buf.putInt(0xFF101218.toInt()) // background
        repeat(4) { buf.putFloat(8f) } // radii
        buf.putInt(0) // continuous
        repeat(4) { buf.putFloat(0f) } // borderWidths
        repeat(4) { buf.putInt(0) } // borderColors
        buf.putInt(0) // borderStyle
        buf.putFloat(1f) // opacity
        buf.putInt(0) // overflow
        repeat(8) { buf.putFloat(0f) } // tx, ty, sx, sy, rot, rotX, rotY, perspective
        buf.putInt(0); buf.putInt(0) // hasTint, tintRaw
        buf.putFloat(0f) // elevation
        buf.putInt(0); buf.putFloat(0f); buf.putInt(0); buf.putFloat(0f) // originX/Y
        buf.putInt(0) // backfaceHidden
        buf.putInt(0) // hasClip
        repeat(12) { buf.putFloat(0f) } // clipPath
        buf.putInt(0) // shadowCount
        // gradients: 1 angle linear gradient (180deg, 2 stops)
        buf.putInt(1)
        buf.putInt(0); buf.putFloat(180f); buf.putInt(0); buf.putInt(0)
        buf.putInt(0) // repeating=false
        buf.putInt(2) // 2 stops (non-written normalized)
        buf.putInt(0x00000000); buf.putFloat(0f)
        buf.putInt(0xEE000000.toInt()); buf.putFloat(1f)
        buf.putInt(0) // masks count
        // filters (hasMatrix + 20 floats + blur + hasShadow + 3 floats + 1 int)
        buf.putInt(0); repeat(20) { buf.putFloat(0f) }; buf.putFloat(0f); buf.putInt(0); repeat(3) { buf.putFloat(0f) }; buf.putInt(0)
        // backdrop filters
        buf.putInt(0); repeat(20) { buf.putFloat(0f) }; buf.putFloat(12f); buf.putInt(0); repeat(3) { buf.putFloat(0f) }; buf.putInt(0)
        buf.putInt(0) // blend
        buf.putFloat(0f); buf.putInt(0); buf.putInt(0); buf.putFloat(0f) // outline
        buf.putInt(0) // hidden
        buf.putInt(0) // cursor
        buf.putInt(0); buf.putFloat(0f); buf.putFloat(0f); buf.putInt(0) // transition
        repeat(4) { buf.putFloat(0f) } // transitionEasing
        buf.putInt(0); buf.putFloat(0f); buf.putFloat(0f) // keyframes
        repeat(4) { buf.putFloat(0f) } // animationEasing
        buf.putInt(0) // iterations

        // Trailing FRAME proves exact byte alignment!
        buf.putInt(MountOpcodes.FRAME); buf.putInt(50)
        buf.putFloat(1f); buf.putFloat(2f); buf.putFloat(300f); buf.putFloat(150f)

        val bytes = ByteArray(buf.position())
        buf.flip(); buf.get(bytes)
        BatchDecoder.decode(bytes, emptyArray(), 1L, tree)

        val node = tree.get(50)!!
        assertEquals(300f, node.frame.widthDp, 0.001f)
        assertEquals(12f, node.style!!.backdropBlurDp, 0.001f)
        assertEquals(1, node.style!!.gradients.size)
        val grad = node.style!!.gradients[0]
        assertEquals(0, grad.kind)
        assertEquals(180f, grad.angle, 0.001f)
        assertEquals(2, grad.colors.size)
        assertEquals(0xEE000000.toInt(), grad.colors[1])
    }

    @Test
    fun `expands unclipped waterfall band hit-test envelope for cross-band negative-y cards while preserving clipped and styled boxes`() {
        val nodes = HashMap<Int, NodeState>()
        val band = NodeState(100, NodeKinds.VIEW).apply {
            frame = NodeFrame(0f, 380f, 1200f, 360f)
        }
        val crossBandCard = NodeState(101, NodeKinds.VIEW).apply {
            parentId = 100
            // Upper poster half extends 115dp above band top (`y = -115dp`), bottom extends 45dp below (`360 + 45 = 405dp`)
            frame = NodeFrame(0f, -115f, 290f, 520f)
        }
        band.children.add(101)
        nodes[100] = band
        nodes[101] = crossBandCard

        val outset = computeUnclippedChildOutsetDp(nodes, band)
        assertTrue(outset.hasAny)
        assertEquals(0f, outset.leftDp, 0.001f)
        assertEquals(115f, outset.topDp, 0.001f)
        assertEquals(0f, outset.rightDp, 0.001f)
        assertEquals(45f, outset.bottomDp, 0.001f)

        // Enabling overflow:hidden (`clipOverflow = true`) must NOT expand hit bounds outside the clip box
        band.style = testStyle(id = 100, clipOverflow = true, backgroundArgb = 0)
        assertEquals(ChildOutsetDp.Zero, computeUnclippedChildOutsetDp(nodes, band))

        // Opaque styled boxes must NOT shift their own visual background box
        band.style = testStyle(id = 100, clipOverflow = false, backgroundArgb = 0xFF1A1E28.toInt())
        assertEquals(ChildOutsetDp.Zero, computeUnclippedChildOutsetDp(nodes, band))
    }

    @Test
    fun `clamps rounded-full capsule corner radii to physical half-dimension and refreshes live WindowSpec dimensions`() {
        val clamped = sanitizeCornerRadiiDp(
            rawRadii = floatArrayOf(9999f, Float.MAX_VALUE, 9999f, 9999f),
            widthDp = 108f,
            heightDp = 40f,
        )
        assertNotNull(clamped)
        assertEquals(20f, clamped!![0], 0.001f)
        assertEquals(20f, clamped[1], 0.001f)
        assertEquals(20f, clamped[2], 0.001f)
        assertEquals(20f, clamped[3], 0.001f)

        // Default secondary window uses vendor-neutral 960x720 proportions and updates live on declareWindowSpec
        val host = AppWindowHost()
        val modal = NodeState(88, NodeKinds.MODAL)
        host.onModalRootMounted(88, modal, ownerRootId = 1)
        host.onModalPropsUpdated(88, "nsh:window:detail")
        val initial = host.findByKey("detail")!!
        assertEquals(960f, initial.defaultWidthDp, 0.001f)
        assertEquals(720f, initial.defaultHeightDp, 0.001f)

        host.declareWindowSpec(
            AppWindowHost.WindowSpec(
                key = "detail",
                role = WindowRole.SECONDARY,
                defaultWidthDp = 640f,
                defaultHeightDp = 800f,
                hideMainWhileOpen = true,
            )
        )
        val refreshed = host.findByKey("detail")!!
        assertEquals(640f, refreshed.defaultWidthDp, 0.001f)
        assertEquals(800f, refreshed.defaultHeightDp, 0.001f)
        assertTrue(refreshed.hideMainWhileOpen)
        assertEquals(640f, host.latestSpecForRole(WindowRole.SECONDARY)!!.defaultWidthDp, 0.001f)
        assertTrue(host.latestSpecForRole(WindowRole.SECONDARY)!!.hideMainWhileOpen)
    }

    @Test
    fun `TouchOwnershipRegistry enforces deepest-child single-owner touch stream and leak-free cancel cleanup`() {
        val registry = TouchOwnershipRegistry()

        // Deepest child (CardPreview node 300) claims raw pointer 7L first during bottom-up Main pass
        val childPid = registry.tryClaim(rawPointerId = 7L, nodeId = 300)
        assertTrue(childPid > 0)
        assertEquals(1, registry.activeCount())

        // Ancestors (VideoLibraryList 200 and HorizontalPagerScroll 100) must NOT duplicate-dispatch
        assertEquals(-1, registry.tryClaim(rawPointerId = 7L, nodeId = 200))
        assertEquals(-1, registry.tryClaim(rawPointerId = 7L, nodeId = 100))
        assertEquals(childPid, registry.ownedPointerId(rawPointerId = 7L, nodeId = 300))
        assertEquals(-1, registry.ownedPointerId(rawPointerId = 7L, nodeId = 100))
        assertEquals(-1, registry.release(rawPointerId = 7L, nodeId = 100))

        // Coroutine cancellation / virtualized unmount on child 300 releases all owned pointers for CANCEL emission
        val leaked = registry.releaseAllForNode(300)
        assertEquals(listOf(childPid), leaked.toList())
        assertEquals(0, registry.activeCount())

        // Subsequent tap claims cleanly with activeCount == 1 (never stuck with ghost pointer)
        val nextPid = registry.tryClaim(rawPointerId = 8L, nodeId = 301)
        assertTrue(nextPid > 0 && nextPid != childPid)
        assertEquals(nextPid, registry.release(rawPointerId = 8L, nodeId = 301))
        assertEquals(0, registry.activeCount())
    }

    @Test
    fun `NodeState wantsHover detects MOUSE_ENTER, MOUSE_LEAVE, and tracked STATE_HOVERED`() {
        val node = NodeState(500, NodeKinds.VIEW)
        assertFalse(node.wantsHover)

        node.eventsLow = 1L shl 51 // EVENT_MOUSE_ENTER
        assertTrue(node.wantsHover)

        node.eventsLow = 1L shl 52 // EVENT_MOUSE_LEAVE
        assertTrue(node.wantsHover)

        node.eventsLow = 0L
        node.trackedStates = 2 // STATE_HOVERED
        assertTrue(node.wantsHover)
    }

    @Test
    fun `horizontal seek drag inside vertical detail scroll consumes moves while card grids preserve dual-axis parent scrolling`() {
        val nodes = HashMap<Int, NodeState>()
        // Case 1: Detail secondary window -> vertical SCROLL (10) -> inline PlayerGestureSurface (11)
        val detailScroll = NodeState(10, NodeKinds.SCROLL).apply {
            scrollHorizontal = false
        }
        val playerGesture = NodeState(11, NodeKinds.VIEW).apply {
            parentId = 10
        }
        nodes[10] = detailScroll
        nodes[11] = playerGesture

        val detailAxes = resolveAncestorScrollAxes(nodes, 11)
        assertEquals(AncestorScrollAxes(horizontal = false, vertical = true), detailAxes)
        assertEquals(TouchDragAxis.NONE, resolveLockedTouchAxis(4f, 3f))
        assertEquals(TouchDragAxis.HORIZONTAL, resolveLockedTouchAxis(18f, 6f))
        assertEquals(TouchDragAxis.VERTICAL, resolveLockedTouchAxis(5f, 18f))

        // Horizontal gaze-pinch drag on inline player MUST consume so vertical detail scroll cannot steal it
        assertTrue(shouldConsumeClaimedTouch(TouchDragAxis.HORIZONTAL, detailAxes))
        // Vertical gaze-pinch drag on inline player MUST NOT consume so vertical detail scroll works smoothly
        assertFalse(shouldConsumeClaimedTouch(TouchDragAxis.VERTICAL, detailAxes))

        // Case 2: Library card inside HorizontalPagerScroll (20) -> vertical WaterfallList (21) -> CardPreview (22)
        val pagerScroll = NodeState(20, NodeKinds.SCROLL).apply { scrollHorizontal = true }
        val waterfallScroll = NodeState(21, NodeKinds.SCROLL).apply {
            parentId = 20
            scrollHorizontal = false
        }
        val cardPreview = NodeState(22, NodeKinds.VIEW).apply { parentId = 21 }
        nodes[20] = pagerScroll
        nodes[21] = waterfallScroll
        nodes[22] = cardPreview

        val cardAxes = resolveAncestorScrollAxes(nodes, 22)
        assertEquals(AncestorScrollAxes(horizontal = true, vertical = true), cardAxes)
        assertFalse(shouldConsumeClaimedTouch(TouchDragAxis.HORIZONTAL, cardAxes))
        assertFalse(shouldConsumeClaimedTouch(TouchDragAxis.VERTICAL, cardAxes))

        // Case 3: Recommendation full-window player with zero scroll ancestors claims both horizontal seek & vertical page swipe
        val recPlayer = NodeState(30, NodeKinds.VIEW)
        nodes[30] = recPlayer
        val recAxes = resolveAncestorScrollAxes(nodes, 30)
        assertEquals(AncestorScrollAxes(horizontal = false, vertical = false), recAxes)
        assertTrue(shouldConsumeClaimedTouch(TouchDragAxis.HORIZONTAL, recAxes))
        assertTrue(shouldConsumeClaimedTouch(TouchDragAxis.VERTICAL, recAxes))
    }

    @Test
    fun `frosted glass tints only outermost dark full-window wrapper and skips nested dark wrappers while keeping overlays opaque`() {
        val darkBg = 0xFF10131A.toInt()
        // Outermost dark full-window root wrapper receives single 0.84 alpha smoked-glass tint
        val outer = resolveFrostedGlassBackground(
            rawBg = darkBg,
            isFullWindowWrapper = true,
            glassRootTinted = false,
        )
        assertNotNull(outer.color)
        assertEquals(0.84f, outer.color!!.alpha, 0.001f)
        assertTrue(outer.nextGlassRootTinted)

        // Nested full-window Screen / AppShell wrapper on the same base chain skips duplicate fill
        val nested = resolveFrostedGlassBackground(
            rawBg = darkBg,
            isFullWindowWrapper = true,
            glassRootTinted = outer.nextGlassRootTinted,
        )
        assertNull(nested.color)
        assertTrue(nested.nextGlassRootTinted)

        // Stacked overlay sibling (idx > 0 -> isFrostedGlassWindow = false -> isFullWindowWrapper = false) stays 100% opaque
        val overlay = resolveFrostedGlassBackground(
            rawBg = darkBg,
            isFullWindowWrapper = false,
            glassRootTinted = false,
        )
        assertNotNull(overlay.color)
        assertEquals(1.0f, overlay.color!!.alpha, 0.001f)
        assertFalse(overlay.nextGlassRootTinted)

        // Translucent warm pearl white glass backgrounds pass through unmodified
        val pearlGlass = 0x52EEF2FA
        val pearl = resolveFrostedGlassBackground(
            rawBg = pearlGlass,
            isFullWindowWrapper = true,
            glassRootTinted = false,
        )
        assertNotNull(pearl.color)
        assertEquals(0x52 / 255f, pearl.color!!.alpha, 0.005f)
        assertFalse(pearl.nextGlassRootTinted)
    }

    @Test
    fun `frosted glass text paint maps three-tier shadow-free white hierarchy and preserves dark ink and chromatic text`() {
        assertEquals(2.8f, FROSTED_TEXT_ETCHED_SHADOW_RADIUS_DP, 0.001f)
        assertEquals(0.9f, FROSTED_TEXT_ETCHED_SHADOW_DY_DP, 0.001f)
        assertEquals(0x6A1E1813, FROSTED_TEXT_ETCHED_SHADOW_COLOR_ARGB)

        // Tertiary muted grays (avg in 0x48..0x93) map to 0x8CFFFFFF (55%) with zero shadow
        for (darkGray in intArrayOf(0xFF5E6470.toInt(), 0xFF747983.toInt(), 0xFF78818E.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(darkGray)
            assertEquals(0x8CFFFFFF.toInt(), style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        for (silverGray in intArrayOf(0xFF8E97A4.toInt(), 0xFFA2A5AD.toInt(), 0xFFB6B6B6.toInt(), 0xFFB8C0CC.toInt(), 0xFFC8CDD6.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(silverGray)
            assertEquals(0xADFFFFFF.toInt(), style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        val semiGray = resolveFrostedGlassTextPaintStyle(0x99747983.toInt())
        assertEquals(0x8CFFFFFF.toInt(), semiGray.colorArgb)
        assertFalse(semiGray.applyEtchedShadow)

        val softerGray = resolveFrostedGlassTextPaintStyle(0x78747983)
        assertEquals(0x78FFFFFF, softerGray.colorArgb)
        assertFalse(softerGray.applyEtchedShadow)

        for (primary in intArrayOf(0xFFFFFFFF.toInt(), 0xFFF8F8F8.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(primary)
            assertEquals(0xFFFFFFFF.toInt(), style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        for (secondary in intArrayOf(0xFFF4F4F4.toInt(), 0xFFEEF2FA.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(secondary)
            assertEquals(0xE0FFFFFF.toInt(), style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        val translucentSecondary = resolveFrostedGlassTextPaintStyle(0xB3F4F4F4.toInt())
        assertEquals(0xB3FFFFFF.toInt(), translucentSecondary.colorArgb)
        assertFalse(translucentSecondary.applyEtchedShadow)

        val translucentMetadata = resolveFrostedGlassTextPaintStyle(0x90B8C0CC.toInt())
        assertEquals(0x90FFFFFF.toInt(), translucentMetadata.colorArgb)
        assertFalse(translucentMetadata.applyEtchedShadow)

        val softWhite = resolveFrostedGlassTextPaintStyle(0xEBFFFFFF.toInt())
        assertEquals(0xEBFFFFFF.toInt(), softWhite.colorArgb)
        assertFalse(softWhite.applyEtchedShadow)

        // Very low alpha text stays untouched with zero shadow
        for (faint in intArrayOf(0x40FFFFFF, 0x6BB8C0CC)) {
            val style = resolveFrostedGlassTextPaintStyle(faint)
            assertEquals(faint, style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        // Dark ink on light buttons stays untouched with zero shadow
        for (ink in intArrayOf(0xFF090A0D.toInt(), 0xFF000000.toInt(), 0xFF282C34.toInt(), 0xFF4B505A.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(ink)
            assertEquals(ink, style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }

        // Chromatic semantic colors keep exact RGB untouched with zero shadow
        for (chromatic in intArrayOf(0xFFEF4444.toInt(), 0xFF22C55E.toInt(), 0xFFE5A00D.toInt(), 0xFFE49A91.toInt(), 0xFF62B58A.toInt(), 0xFFF3C55A.toInt())) {
            val style = resolveFrostedGlassTextPaintStyle(chromatic)
            assertEquals(chromatic, style.colorArgb)
            assertFalse(style.applyEtchedShadow)
        }
    }

    @Test
    fun `spanned ForegroundColorSpan planner maps three-tier shadow-free whites and preserves dark button ink`() {
        // NSH StaticLayout commonly uses default black TextPaint while putting actual text colors in ForegroundColorSpan
        val mixedPlan = planFrostedSpannedText(
            textLength = 16,
            baseColorArgb = 0xFF000000.toInt(),
            overrideColorArgb = null,
            existingSpans = listOf(
                TextColorSpanRun(start = 0, end = 8, flags = 33, colorArgb = 0xFFB6B6B6.toInt()),
                TextColorSpanRun(start = 8, end = 16, flags = 33, colorArgb = 0xFF78818E.toInt()),
            ),
        )
        assertTrue(mixedPlan.hasColorChange)
        assertFalse(mixedPlan.applyEtchedShadow)
        assertEquals(0xADFFFFFF.toInt(), mixedPlan.spans[0].resolvedColorArgb)
        assertEquals(0x8CFFFFFF.toInt(), mixedPlan.spans[1].resolvedColorArgb)

        // Override color (e.g. uniform text color animation) maps and unifies all spans without shadow
        val overridePlan = planFrostedSpannedText(
            textLength = 10,
            baseColorArgb = 0xFF000000.toInt(),
            overrideColorArgb = 0xFFA2A5AD.toInt(),
            existingSpans = listOf(
                TextColorSpanRun(start = 0, end = 10, flags = 33, colorArgb = 0xFFA2A5AD.toInt()),
            ),
        )
        assertTrue(overridePlan.hasColorChange)
        assertFalse(overridePlan.applyEtchedShadow)
        assertEquals(0xADFFFFFF.toInt(), overridePlan.spans[0].resolvedColorArgb)

        val whiteSpanPlan = planFrostedSpannedText(
            textLength = 6,
            baseColorArgb = 0xFF000000.toInt(),
            overrideColorArgb = null,
            existingSpans = listOf(
                TextColorSpanRun(start = 0, end = 6, flags = 33, colorArgb = 0xF5FFFFFF.toInt()),
            ),
        )
        assertFalse(whiteSpanPlan.hasColorChange)
        assertFalse(whiteSpanPlan.applyEtchedShadow)

        // Dark ink span covering full light button label stays untouched with zero shadow
        val darkInkPlan = planFrostedSpannedText(
            textLength = 4,
            baseColorArgb = 0xFFFFFFFF.toInt(),
            overrideColorArgb = null,
            existingSpans = listOf(
                TextColorSpanRun(start = 0, end = 4, flags = 33, colorArgb = 0xFF090A0D.toInt()),
            ),
        )
        assertFalse(darkInkPlan.hasColorChange)
        assertFalse(darkInkPlan.applyEtchedShadow)
    }

    @Test
    fun `input paint style and localized nsh glass nativeId activate shadow-free three-tier white typography cleanly`() {
        val frostedInput = resolveFrostedInputPaintStyle(
            rawTextColorArgb = 0xFFB6B6B6.toInt(),
            rawPlaceholderColorArgb = 0xFF747983.toInt(),
            inFrostedGlassContext = true,
        )
        assertEquals(0xADFFFFFF.toInt(), frostedInput.textColorArgb)
        assertFalse(frostedInput.textApplyEtchedShadow)
        assertEquals(0x8CFFFFFF.toInt(), frostedInput.placeholderColorArgb)
        assertFalse(frostedInput.placeholderApplyEtchedShadow)

        val plainInput = resolveFrostedInputPaintStyle(
            rawTextColorArgb = 0xFFB6B6B6.toInt(),
            rawPlaceholderColorArgb = 0xFF747983.toInt(),
            inFrostedGlassContext = false,
        )
        assertEquals(0xFFB6B6B6.toInt(), plainInput.textColorArgb)
        assertFalse(plainInput.textApplyEtchedShadow)
        assertEquals(0xFF747983.toInt(), plainInput.placeholderColorArgb)
        assertFalse(plainInput.placeholderApplyEtchedShadow)

        assertTrue(resolveEffectiveFrostedGlassContext(parentInFrostedGlassContext = false, nativeId = "nsh:glass:regular"))
        assertTrue(resolveEffectiveFrostedGlassContext(parentInFrostedGlassContext = false, nativeId = "nsh:glass:thick"))
        assertFalse(resolveEffectiveFrostedGlassContext(parentInFrostedGlassContext = false, nativeId = "nsh:hover:none"))
        assertFalse(resolveEffectiveFrostedGlassContext(parentInFrostedGlassContext = false, nativeId = null))
        assertTrue(resolveEffectiveFrostedGlassContext(parentInFrostedGlassContext = true, nativeId = null))
    }

    @Test
    fun `text semantics exposes raw text unless pointerEventsBlocked or explicit accessibilityLabel is present`() {
        assertEquals(
            "播放",
            resolveTextSemanticsContent(
                rawText = "播放",
                pointerEventsBlocked = false,
                explicitAccessibilityLabel = null,
            ),
        )
        assertNull(
            resolveTextSemanticsContent(
                rawText = "播放",
                pointerEventsBlocked = true,
                explicitAccessibilityLabel = null,
            ),
        )
        assertNull(
            resolveTextSemanticsContent(
                rawText = "播放",
                pointerEventsBlocked = false,
                explicitAccessibilityLabel = "立即播放",
            ),
        )
        assertNull(
            resolveTextSemanticsContent(
                rawText = "",
                pointerEventsBlocked = false,
                explicitAccessibilityLabel = null,
            ),
        )
    }

    @Test
    fun `DecodedCommand Focus and Blur increment target input NodeState triggers`() {
        val tree = NodeTree(AppWindowHost(), jsonParser = { it })
        tree.onCreate(77, NodeKinds.INPUT)
        val inputNode = tree.get(77)!!
        assertEquals(0, inputNode.focusTrigger)
        assertEquals(0, inputNode.blurTrigger)

        applyFocusBlurCommand(tree, DecodedCommand.Focus(77))
        assertEquals(1, inputNode.focusTrigger)
        assertEquals(0, inputNode.blurTrigger)

        applyFocusBlurCommand(tree, DecodedCommand.Blur(77))
        assertEquals(1, inputNode.focusTrigger)
        assertEquals(1, inputNode.blurTrigger)
    }

    @Test
    fun `pseudo-state flags do not arm press clickables, touch trackers, or spatial hover chrome`() {
        // 1. Pure `:hover` visual child (`trackedStates = 2`, `eventsLow = 0`): must NEVER steal parent clicks or attach nested PICO chrome
        val hoverOnly = NodeState(601, NodeKinds.VIEW).apply { trackedStates = 2 }
        assertFalse(hoverOnly.handlesPress)
        assertFalse(hoverOnly.isInteractive)
        assertTrue(hoverOnly.wantsHover)
        assertFalse(hoverOnly.wantsPressedState)
        assertEquals(
            NodeInteractionRouting(
                attachSpatialHoverChrome = false,
                attachHoverObserver = true,
                attachPassivePressObserver = false,
                attachTouchTracker = false,
                attachClickable = false,
            ),
            resolveNodeInteractionRouting(hoverOnly, selfAcceptsPointer = true),
        )

        // 2. Pure `:active` visual child (`trackedStates = 1`, `eventsLow = 0`): uses non-consuming passive observer, never combinedClickable
        val activeOnly = NodeState(602, NodeKinds.VIEW).apply { trackedStates = 1 }
        assertFalse(activeOnly.handlesPress)
        assertFalse(activeOnly.isInteractive)
        assertFalse(activeOnly.wantsHover)
        assertTrue(activeOnly.wantsPressedState)
        assertEquals(
            NodeInteractionRouting(
                attachSpatialHoverChrome = false,
                attachHoverObserver = false,
                attachPassivePressObserver = true,
                attachTouchTracker = false,
                attachClickable = false,
            ),
            resolveNodeInteractionRouting(activeOnly, selfAcceptsPointer = true),
        )

        // 3. Combined `:hover` + `:active` visual child (`trackedStates = 3`, `eventsLow = 0`)
        val hoverAndActive = NodeState(603, NodeKinds.VIEW).apply { trackedStates = 3 }
        assertFalse(hoverAndActive.handlesPress)
        assertFalse(hoverAndActive.isInteractive)
        assertEquals(
            NodeInteractionRouting(
                attachSpatialHoverChrome = false,
                attachHoverObserver = true,
                attachPassivePressObserver = true,
                attachTouchTracker = false,
                attachClickable = false,
            ),
            resolveNodeInteractionRouting(hoverAndActive, selfAcceptsPointer = true),
        )

        // 4. Real pressable button (`EVENT_PRESS = 0` + `trackedStates = 3`): arms clickable & spatial hover, skips redundant passive press observer
        for (pressBit in intArrayOf(0, 1, 13, 14)) {
            val pressable = NodeState(610 + pressBit, NodeKinds.VIEW).apply {
                eventsLow = 1L shl pressBit
                trackedStates = 3
            }
            assertTrue("press bit $pressBit should set handlesPress", pressable.handlesPress)
            assertTrue("press bit $pressBit should set isInteractive", pressable.isInteractive)
            assertEquals(
                NodeInteractionRouting(
                    attachSpatialHoverChrome = true,
                    attachHoverObserver = true,
                    attachPassivePressObserver = false,
                    attachTouchTracker = true,
                    attachClickable = true,
                ),
                resolveNodeInteractionRouting(pressable, selfAcceptsPointer = true),
            )
        }

        // 5. Accessibility Role::Button without press listeners: retains spatial chrome without arming press consumption
        val a11yButton = NodeState(620, NodeKinds.VIEW).apply {
            viewProps = DecodedViewProps(
                id = 620,
                pointerEvents = 0,
                hitSlopDp = floatArrayOf(0f, 0f, 0f, 0f),
                accessible = 1,
                accessibilityLabel = "Filter",
                accessibilityHint = null,
                accessibilityRole = 1,
                accessibilityState = 0,
                testId = null,
                nativeId = null,
                longPressDelayMs = -1f,
                focusable = 0,
            )
        }
        assertFalse(a11yButton.handlesPress)
        assertTrue(a11yButton.isInteractive)
        assertEquals(
            NodeInteractionRouting(
                attachSpatialHoverChrome = true,
                attachHoverObserver = false,
                attachPassivePressObserver = false,
                attachTouchTracker = false,
                attachClickable = false,
            ),
            resolveNodeInteractionRouting(a11yButton, selfAcceptsPointer = true),
        )

        // 6. Pointer-blocked nodes disable all 5 interaction hooks
        val blockedButton = NodeState(621, NodeKinds.VIEW).apply {
            eventsLow = (1L shl 0) or (1L shl 39) or (1L shl 51)
            trackedStates = 3
        }
        assertEquals(
            NodeInteractionRouting(
                attachSpatialHoverChrome = false,
                attachHoverObserver = false,
                attachPassivePressObserver = false,
                attachTouchTracker = false,
                attachClickable = false,
            ),
            resolveNodeInteractionRouting(blockedButton, selfAcceptsPointer = false),
        )

        // 7. Transparent wrapper carrying only `:hover` (`trackedStates = 2`) no longer suppresses unclipped child hit outset
        val nodes = HashMap<Int, NodeState>()
        val hoverBand = NodeState(630, NodeKinds.VIEW).apply {
            frame = NodeFrame(0f, 100f, 400f, 80f)
            trackedStates = 2
            children.add(631)
        }
        val overflowingChild = NodeState(631, NodeKinds.VIEW).apply {
            parentId = 630
            frame = NodeFrame(0f, -20f, 400f, 110f)
        }
        nodes[630] = hoverBand
        nodes[631] = overflowingChild
        val outset = computeUnclippedChildOutsetDp(nodes, hoverBand)
        assertEquals(20f, outset.topDp, 0.001f)
        assertEquals(10f, outset.bottomDp, 0.001f)
    }

    @Test
    fun `nextPassivePressedState tracks initial press inside bounds without sticky leaks`() {
        assertTrue(
            nextPassivePressedState(
                currentPressed = false,
                eventType = PointerEventType.Press,
                anyPointerPressed = true,
                withinBounds = true,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = false,
                eventType = PointerEventType.Press,
                anyPointerPressed = false,
                withinBounds = true,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = false,
                eventType = PointerEventType.Press,
                anyPointerPressed = true,
                withinBounds = false,
            )
        )
        assertTrue(
            nextPassivePressedState(
                currentPressed = true,
                eventType = PointerEventType.Move,
                anyPointerPressed = true,
                withinBounds = true,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = false,
                eventType = PointerEventType.Move,
                anyPointerPressed = true,
                withinBounds = true,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = true,
                eventType = PointerEventType.Move,
                anyPointerPressed = true,
                withinBounds = false,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = true,
                eventType = PointerEventType.Release,
                anyPointerPressed = true,
                withinBounds = true,
            )
        )
        assertFalse(
            nextPassivePressedState(
                currentPressed = true,
                eventType = PointerEventType.Exit,
                anyPointerPressed = true,
                withinBounds = true,
            )
        )
    }

    private fun testStyle(id: Int, clipOverflow: Boolean, backgroundArgb: Int): DecodedStyle = DecodedStyle(
        id = id,
        backgroundArgb = backgroundArgb,
        cornerRadiiDp = floatArrayOf(0f, 0f, 0f, 0f),
        continuousCorners = false,
        borderWidthsDp = floatArrayOf(0f, 0f, 0f, 0f),
        borderColorsArgb = intArrayOf(0, 0, 0, 0),
        borderStyle = 0,
        opacity = 1f,
        clipOverflow = clipOverflow,
        txDp = 0f,
        tyDp = 0f,
        scaleX = 1f,
        scaleY = 1f,
        rotateDeg = 0f,
        rotateXDeg = 0f,
        rotateYDeg = 0f,
        perspective = 0f,
        tintArgb = null,
        elevationDp = 0f,
        hidden = false,
        backdropBlurDp = 0f,
        boxShadowBlurDp = 0f,
        boxShadowColorArgb = 0,
        gradients = emptyList(),
    )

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

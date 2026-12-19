package com.longbridge.nsh.compose

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.longbridge.nsh.compose.protocol.BatchDecoder
import com.longbridge.nsh.compose.protocol.MountOpcodes
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.render.applyNodeAccessibilitySemantics
import com.longbridge.nsh.compose.render.resolveNodeInteractionRouting
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.AppWindowHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NodeAccessibilityBatchTest {
    private val tree = NodeTree(AppWindowHost())
    private var seq = 0L

    @Test
    fun fullPropsReplaceStaleLabelAtBothDensityLimits() {
        mount(2, NodeKinds.VIEW)
        fullProps(2, "横版 3 列")
        label(2, "横版 2 列")
        assertLabel(2, "横版 2 列")
        fullProps(2, "横版 1 列")
        val landscape = description(2)

        fullProps(2, "竖版 4 列")
        label(2, "竖版 5 列")
        assertLabel(2, "竖版 5 列")
        fullProps(2, "竖版 6 列")
        assertEquals(listOf(listOf("横版 1 列"), listOf("竖版 6 列")), listOf(landscape, description(2)))
    }

    @Test
    fun subsequentDeltaSurvivesUnrelatedMutationsAndEitherOpcodeCanClearIt() {
        mount(2, NodeKinds.VIEW)
        fullProps(2, "初始标签")
        label(2, "新标签")
        batch(intArrayOf(MountOpcodes.FRAME, 2, 0, 0, 100f.toRawBits(), 40f.toRawBits()))
        batch(intArrayOf(MountOpcodes.EVENTS, 2, 0, 0, 0, 0))
        assertLabel(2, "新标签")
        fullProps(2, "新标签", state = 2)
        assertLabel(2, "新标签")

        label(2, null)
        val clearedByDelta = description(2)
        label(2, "临时标签")
        fullProps(2, null)
        assertEquals(listOf(null, null), listOf(clearedByDelta, description(2)))
        label(2, "恢复标签")
        assertLabel(2, "恢复标签")
    }

    @Test
    fun disableBitIsPublishedWithoutInferringDisabledFromMissingPressHandler() {
        mount(2, NodeKinds.VIEW)
        mount(3, NodeKinds.VIEW)
        mount(4, NodeKinds.TEXT)
        fullProps(2, "减少列数", role = 1)
        batch(intArrayOf(MountOpcodes.EVENTS, 2, 1, 0, 0, 0))
        assertTrue(resolveNodeInteractionRouting(checkNotNull(tree.get(2)), true).attachClickable)
        fullProps(2, "减少列数", role = 1, state = 1)
        batch(intArrayOf(MountOpcodes.EVENTS, 2, 0, 0, 0, 0))
        fullProps(3, "对照", role = 1, state = 2)
        fullProps(4, "普通说明")

        assertLabel(2, "减少列数")
        assertTrue(SemanticsProperties.Disabled in semantics(2))
        assertFalse(SemanticsActions.OnClick in semantics(2))
        assertFalse(resolveNodeInteractionRouting(checkNotNull(tree.get(2)), true).attachClickable)
        assertFalse(SemanticsProperties.Disabled in semantics(3))
        assertFalse(SemanticsProperties.Disabled in semantics(4))

        fullProps(2, "减少列数", role = 1)
        batch(intArrayOf(MountOpcodes.EVENTS, 2, 1, 0, 0, 0))
        assertFalse(SemanticsProperties.Disabled in semantics(2))
        assertTrue(resolveNodeInteractionRouting(checkNotNull(tree.get(2)), true).attachClickable)
    }

    private fun mount(id: Int, kind: Int) = batch(intArrayOf(MountOpcodes.CREATE, id, kind))

    private fun fullProps(id: Int, label: String?, role: Int = 0, state: Int = 0) = batch(intArrayOf(
        MountOpcodes.VIEW_PROPS, id, 0,
        0, 0, 0, 0,
        1, if (label == null) -1 else 0, -1, role, state,
        0, 0, 0, 0, -1, -1, (-1f).toRawBits(),
        0, 0, 0, 0, 0, 0, 0, -1, 0,
    ), label)

    private fun label(id: Int, label: String?) =
        batch(intArrayOf(MountOpcodes.ACCESSIBILITY_LABEL, id, if (label == null) -1 else 0), label)

    private fun batch(words: IntArray, label: String? = null) {
        val buffer = ByteBuffer.allocate(words.size * Int.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        words.forEach { buffer.putInt(it) }
        val objects = if (label == null) emptyArray() else arrayOf<Any?>(label)
        BatchDecoder.decode(buffer.array(), objects, ++seq, tree)
    }

    private fun semantics(id: Int) = SemanticsConfiguration().apply {
        applyNodeAccessibilitySemantics(checkNotNull(tree.get(id)))
    }

    private fun description(id: Int) = semantics(id).getOrNull(SemanticsProperties.ContentDescription)

    private fun assertLabel(id: Int, label: String) {
        assertEquals(listOf(label), description(id))
    }
}

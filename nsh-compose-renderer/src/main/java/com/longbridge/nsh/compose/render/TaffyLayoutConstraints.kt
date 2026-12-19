package com.longbridge.nsh.compose.render

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth

internal fun Modifier.taffyFrameSize(width: Dp, height: Dp): Modifier =
    layout { measurable, incoming ->
        val frameWidth = incoming.constrainWidth(width.roundToPx())
        val frameHeight = incoming.constrainHeight(height.roundToPx())
        val child = measurable.measure(taffyFrameConstraints(frameWidth, frameHeight))
        layout(frameWidth, frameHeight) { child.place(0, 0) }
    }

/**
 * Taffy supplies exact frames, which can be longer than Compose's packed constraints
 * can represent. In that case leave the long axis unbounded so the layout can report
 * its actual extent without passing that extent through a [Constraints] value.
 */
internal fun taffyFrameConstraints(width: Int, height: Int): Constraints {
    val fitted = Constraints.fitPrioritizingWidth(width, width, height, height)
    if (fitted.maxWidth == width && fitted.maxHeight == height) return fitted
    return if (width <= height && fitted.maxWidth == width) {
        Constraints.fixedWidth(width)
    } else {
        val fittedHeight = Constraints.fitPrioritizingHeight(height, height, 0, height).maxHeight
        if (fittedHeight == height) Constraints.fixedHeight(height) else Constraints()
    }
}

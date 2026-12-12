package com.longbridge.nsh.compose.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.longbridge.nsh.compose.tree.NodeState

/**
 * Vendor-neutral SPI allowing spatial platform extensions (such as `:nsh-spatial-pico` or a future
 * `:nsh-spatial-androidxr`) to enrich standard Compose nodes with out-of-process gaze hover, true
 * 3D Z-axis elevation, and frosted-glass backdrop materials without polluting `:nsh-compose-renderer`
 * with headset-vendor SDK imports.
 */
interface SpatialDecorator {

    /**
     * Decorates any rendered node (e.g., mapping `elevationDp` or `nativeID = "nsh:z:<dp>"` to
     * spatial Z-axis offset, or `backdropBlurDp > 0` to native frosted glass material).
     */
    @Composable
    fun decorateNode(
        modifier: Modifier,
        node: NodeState,
        isHoveredOrPressed: Boolean,
        isRootOfGlassWindow: Boolean,
    ): Modifier = modifier

    /**
     * Decorates interactive/pressable nodes (e.g., attaching out-of-process gaze/ray
     * `spatialHoverEffect` with rounded-corner clipping and subtle hover scale on cards/buttons).
     */
    @Composable
    fun decorateInteractive(
        modifier: Modifier,
        node: NodeState,
        cornerRadiusDp: Float,
    ): Modifier = modifier

    /**
     * Extended overload supplying per-corner radii `[topStart, topEnd, bottomEnd, bottomStart]`
     * in `dp` so spatial hover highlights and scale layers match asymmetric or capsule shapes 1:1.
     */
    @Composable
    fun decorateInteractive(
        modifier: Modifier,
        node: NodeState,
        cornerRadiiDp: FloatArray?,
        maxCornerRadiusDp: Float,
    ): Modifier = decorateInteractive(modifier, node, maxCornerRadiusDp)

    object Noop : SpatialDecorator
}

val LocalSpatialDecorator = staticCompositionLocalOf<SpatialDecorator> { SpatialDecorator.Noop }

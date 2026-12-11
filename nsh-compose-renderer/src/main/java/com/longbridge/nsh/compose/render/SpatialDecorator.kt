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
     * `spatialHoverEffect` and subtle 3D hover lift on cards and buttons).
     */
    @Composable
    fun decorateInteractive(
        modifier: Modifier,
        node: NodeState,
        cornerRadiusDp: Float,
    ): Modifier = modifier

    object Noop : SpatialDecorator
}

val LocalSpatialDecorator = staticCompositionLocalOf<SpatialDecorator> { SpatialDecorator.Noop }

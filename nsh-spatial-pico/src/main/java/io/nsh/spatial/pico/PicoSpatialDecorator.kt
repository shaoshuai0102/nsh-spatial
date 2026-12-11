package io.nsh.spatial.pico

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.longbridge.nsh.compose.render.SpatialDecorator
import com.longbridge.nsh.compose.tree.NodeState
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.MaterialHighlight

/**
 * PICO OS 6.3+ implementation of [SpatialDecorator].
 *
 * Enriches NSH nodes rendered by `:nsh-compose-renderer` with native PICO Spatial UI effects:
 * 1. **Out-of-process gaze/ray hover (`Modifier.spatialHoverEffect`)** on appropriately sized
 *    interactive controls without bloating spatial node count or scaling full-screen backdrops.
 * 2. **Explicit 3D Z-axis elevation (`Modifier.offset(z = ...)`)**: ONLY applied when explicitly
 *    requested via `nativeID = "nsh:z:<dp>"` so generic 2D cards and banners never pop in front of
 *    sticky headers, popups, dropdown menus, or sheets.
 * 3. **System frosted glass (`Modifier.backgroundMaterial`)**: maps `backdropBlurDp > 0` (or
 *    `nativeID = "nsh:glass:<thin|regular|thick|thickest>"`) to PICO Vibrant frosted glass while
 *    strictly avoiding double-stacking on the root of an already frosted-glass `WindowContainer`.
 */
object PicoSpatialDecorator : SpatialDecorator {

    private const val Z_PREFIX = "nsh:z:"
    private const val GLASS_PREFIX = "nsh:glass:"

    @Composable
    override fun decorateNode(
        modifier: Modifier,
        node: NodeState,
        isHoveredOrPressed: Boolean,
        isRootOfGlassWindow: Boolean,
    ): Modifier {
        var result = modifier
        val style = node.style
        val nativeId = node.nativeId

        // 1. Frosted glass material (never stack on the root of a WindowContainer that already has materialbackground=1)
        if (!isRootOfGlassWindow) {
            val explicitGlass = nativeId?.takeIf { it.startsWith(GLASS_PREFIX) }?.removePrefix(GLASS_PREFIX)
            val blurDp = style?.backdropBlurDp ?: 0f
            if (explicitGlass != null || blurDp > 0f) {
                val mat = when {
                    explicitGlass == "thin" || (explicitGlass == null && blurDp < 10f) -> Material.Thin
                    explicitGlass == "thick" || (explicitGlass == null && blurDp in 20f..32f) -> Material.Thick
                    explicitGlass == "thickest" || (explicitGlass == null && blurDp > 32f) -> Material.Thickest
                    else -> Material.Regular
                }
                result = result.backgroundMaterial(
                    enable = true,
                    style = mat,
                    highlight = MaterialHighlight.Automatic,
                )
            }
        }

        // 2. Explicit 3D Z-axis spatial pop-out (`nativeID = "nsh:z:<dp>"` only — preserves 2D painter's order for popups/headers)
        val explicitZ = resolveExplicitElevationDp(node)
        if (explicitZ > 0f) {
            val targetZ = explicitZ.coerceIn(0f, 64f)
            val animatedZ by animateDpAsState(targetValue = targetZ.dp, label = "nshSpatialZ")
            result = result.offset(z = animatedZ)
        }

        return result
    }

    @Composable
    override fun decorateInteractive(
        modifier: Modifier,
        node: NodeState,
        cornerRadiusDp: Float,
    ): Modifier {
        val f = node.frame
        // Skip zero/tiny nodes or full-window backdrops to prevent spatial node bloat and full-screen hover flash.
        if (f.widthDp < 24f || f.heightDp < 24f) return modifier
        if (f.widthDp > 640f && f.heightDp > 480f) return modifier
        return modifier.spatialHoverEffect()
    }

    private fun resolveExplicitElevationDp(node: NodeState): Float {
        val nativeId = node.nativeId
        if (nativeId != null && nativeId.startsWith(Z_PREFIX)) {
            nativeId.removePrefix(Z_PREFIX).toFloatOrNull()?.let { return it }
        }
        return 0f
    }
}

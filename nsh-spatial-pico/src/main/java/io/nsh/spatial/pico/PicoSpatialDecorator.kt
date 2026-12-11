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
 * 1. **Out-of-process gaze/ray hover (`Modifier.spatialHoverEffect`)** on every interactive button,
 *    chip, and media card — preserving eye-tracking privacy and zero-latency compositor feedback.
 * 2. **True 3D Z-axis elevation (`Modifier.offset(z = ...)`)**: maps explicit `elevationDp`,
 *    `nativeID = "nsh:z:<dp>"`, or card press/elevated surfaces to genuine binocular Z-depth pop-out.
 * 3. **System frosted glass (`Modifier.backgroundMaterial`)**: maps `backdropBlurDp > 0` (or
 *    `nativeID = "nsh:glass:<thin|regular|thick|thickest>"`) to PICO Vibrant frosted glass while
 *    strictly avoiding double-stacking on the root of an already frosted-glass `WindowContainer`.
 */
object PicoSpatialDecorator : SpatialDecorator {

    private const val Z_PREFIX = "nsh:z:"
    private const val GLASS_PREFIX = "nsh:glass:"
    private const val CARD_TAG_HINT = "card"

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

        // 2. True 3D Z-axis spatial pop-out (`Modifier.offset(z = ...)`)
        val baseZ = resolveBaseElevationDp(node)
        val pressBoost = if (isHoveredOrPressed && node.isInteractive) 8f else 0f
        val targetZ = (baseZ + pressBoost).coerceIn(0f, 64f)
        if (targetZ > 0f) {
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
        // Out-of-process gaze & controller/hand-ray hover highlight + subtle spatial scale on media cards.
        val isCardLike = isCardNode(node)
        return if (isCardLike) {
            modifier.spatialHoverEffect {
                scale(if (it.isActive) 1.035f else 1f)
            }
        } else {
            modifier.spatialHoverEffect()
        }
    }

    private fun resolveBaseElevationDp(node: NodeState): Float {
        val nativeId = node.nativeId
        if (nativeId != null && nativeId.startsWith(Z_PREFIX)) {
            nativeId.removePrefix(Z_PREFIX).toFloatOrNull()?.let { return it }
        }
        val styleElevation = node.style?.elevationDp ?: 0f
        if (styleElevation > 0f) return styleElevation
        // Give interactive media cards a subtle baseline Z-depth so posters float off the glass plane.
        if (node.isInteractive && isCardNode(node)) return 6f
        return 0f
    }

    private fun isCardNode(node: NodeState): Boolean {
        val f = node.frame
        if (f.widthDp >= 140f && f.heightDp >= 120f) return true
        val tag = node.testId ?: node.nativeId ?: return false
        return tag.contains(CARD_TAG_HINT, ignoreCase = true)
    }
}

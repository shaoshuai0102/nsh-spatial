package io.nsh.spatial.pico

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.longbridge.nsh.compose.render.SpatialDecorator
import com.longbridge.nsh.compose.render.sanitizeCornerRadiiDp
import com.longbridge.nsh.compose.tree.NodeState
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.tween
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.MaterialHighlight
import kotlin.math.min

internal data class SpatialHoverSpec(
    val radiiDp: FloatArray,
    val hoverScale: Float,
) {
    val shape: RoundedCornerShape
        get() = RoundedCornerShape(
            topStart = radiiDp[0].dp,
            topEnd = radiiDp[1].dp,
            bottomEnd = radiiDp[2].dp,
            bottomStart = radiiDp[3].dp,
        )
}

/**
 * Pure policy resolving the rounded corner radii and out-of-process gaze scale factor for an
 * interactive NSH node on PICO OS 6:
 * - Preserves explicit per-corner CSS/Tailwind radii (clamped safely to `min(width, height) / 2` so
 *   `rounded-full` capsules like Detail Play buttons always clip to an exact pill shape);
 * - Gives transparent icon hit-boxes (`<= 64dp`, ~square) a circular hover halo and transparent
 *   text/row buttons a soft `10dp` rounded halo instead of an unclipped sharp rectangle;
 * - Applies tactile `1.06x` gaze scale on compact buttons/chips and subtle `1.025x` lift scale on
 *   medium cards/rows while skipping tiny (`< 20dp`) or full-window (`> 640x480dp`) backdrops.
 */
internal fun resolveSpatialHoverSpec(
    widthDp: Float,
    heightDp: Float,
    cornerRadiiDp: FloatArray?,
    maxCornerRadiusDp: Float,
    backgroundArgb: Int,
): SpatialHoverSpec? {
    if (widthDp < 20f || heightDp < 20f) return null
    if (widthDp > 640f && heightDp > 480f) return null

    val sanitized = sanitizeCornerRadiiDp(cornerRadiiDp, widthDp, heightDp)
    val resolvedRadii = if (sanitized != null && maxCornerRadiusDp > 0f) {
        sanitized
    } else {
        val bgAlpha = (backgroundArgb ushr 24) and 0xFF
        val hasSolidOpaqueFill = bgAlpha >= 0xD0
        if (!hasSolidOpaqueFill) {
            val aspect = widthDp / heightDp.coerceAtLeast(1f)
            val fallback = if (widthDp <= 64f && heightDp <= 64f && aspect in 0.67f..1.5f) {
                min(widthDp, heightDp) * 0.5f
            } else {
                min(10f, min(widthDp, heightDp) * 0.5f)
            }
            floatArrayOf(fallback, fallback, fallback, fallback)
        } else {
            floatArrayOf(0f, 0f, 0f, 0f)
        }
    }

    val isCompactControl = heightDp <= 72f && widthDp <= 320f
    val scale = if (isCompactControl) 1.06f else 1.025f
    return SpatialHoverSpec(radiiDp = resolvedRadii, hoverScale = scale)
}

/**
 * Applies PICO OS 6 out-of-process gaze scale + rounded highlight without clipping the scaled edges:
 * 1. Outer layer scales the entire control smoothly in the system compositor (`1.06x` / `1.025x`);
 * 2. Middle layer clips both the control background and the inner highlight layer to [shape];
 * 3. Inner layer renders PICO's native `SpatialHoverStyle.Highlight` strictly inside [shape].
 */
internal fun Modifier.picoRoundedHoverEffect(
    shape: RoundedCornerShape,
    hoverScale: Float = 1.06f,
): Modifier = this
    .spatialHoverEffect { ctx ->
        val active = ctx.isActive
        animation(
            tween(
                durationMillis = if (active) 150 else 130,
            )
        ) {
            scale(scale = if (active) hoverScale else 1f)
        }
    }
    .clip(shape)
    .spatialHoverEffect(SpatialHoverStyle.Highlight)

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
        val radii = if (cornerRadiusDp > 0f) {
            floatArrayOf(cornerRadiusDp, cornerRadiusDp, cornerRadiusDp, cornerRadiusDp)
        } else {
            node.style?.cornerRadiiDp
        }
        return decorateInteractive(modifier, node, radii, cornerRadiusDp)
    }

    @Composable
    override fun decorateInteractive(
        modifier: Modifier,
        node: NodeState,
        cornerRadiiDp: FloatArray?,
        maxCornerRadiusDp: Float,
    ): Modifier {
        val f = node.frame
        val bg = if (node.animated.has(7)) node.animated.fillArgb else (node.style?.backgroundArgb ?: 0)
        val spec = resolveSpatialHoverSpec(
            widthDp = f.widthDp,
            heightDp = f.heightDp,
            cornerRadiiDp = cornerRadiiDp,
            maxCornerRadiusDp = maxCornerRadiusDp,
            backgroundArgb = bg,
        ) ?: return modifier
        return modifier.picoRoundedHoverEffect(
            shape = spec.shape,
            hoverScale = spec.hoverScale,
        )
    }

    private fun resolveExplicitElevationDp(node: NodeState): Float {
        val nativeId = node.nativeId
        if (nativeId != null && nativeId.startsWith(Z_PREFIX)) {
            nativeId.removePrefix(Z_PREFIX).toFloatOrNull()?.let { return it }
        }
        return 0f
    }
}

package io.nsh.spatial.pico

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.longbridge.nsh.compose.render.SpatialDecorator
import com.longbridge.nsh.compose.render.sanitizeCornerRadiiDp
import com.longbridge.nsh.compose.protocol.GlassEffect
import com.longbridge.nsh.compose.tree.NodeState
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween
import com.pico.spatial.ui.foundation.layout.offset
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.MaterialHighlight
import kotlin.math.min

/** Dark PICO foreground palette uses white and 80%-white text over independent glass surfaces. */
internal const val DEFAULT_NODE_GLASS_TINT_ARGB = 0xA6090A0D.toInt()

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
 * Resolves clamped positive per-corner radii before attaching PICO hardware frosted glass
 * (`Modifier.backgroundMaterial`). Returns `null` when all radii are zero or absent so rectangular
 * layers skip redundant clipping, and returns exact clamped radii for rounded popups, sheets, and
 * `rounded-full` capsules so hardware blur never bleeds out into sharp 90° corners.
 */
internal fun resolveFrostedGlassClipRadiiDp(
    cornerRadiiDp: FloatArray?,
    widthDp: Float,
    heightDp: Float,
): FloatArray? {
    val sanitized = sanitizeCornerRadiiDp(cornerRadiiDp, widthDp, heightDp) ?: return null
    val maxRadius = sanitized.maxOrNull() ?: 0f
    return if (maxRadius > 0f) sanitized else null
}

internal fun resolveNodeGlassMaterial(
    effect: GlassEffect,
    nativeId: String?,
    backdropBlurDp: Float,
    isRootOfGlassWindow: Boolean,
): Material? {
    if (isRootOfGlassWindow) return null
    return when (effect) {
        GlassEffect.REGULAR -> Material.Regular
        GlassEffect.CLEAR -> Material.Thin
        GlassEffect.NONE -> {
            val legacyGlass = nativeId?.takeIf { it.startsWith("nsh:glass:") }?.removePrefix("nsh:glass:")
            when (legacyGlass) {
                "thin" -> Material.Thin
                "thick" -> Material.Thick
                "thickest" -> Material.Thickest
                null -> when {
                    backdropBlurDp <= 0f || !backdropBlurDp.isFinite() -> null
                    backdropBlurDp < 10f -> Material.Thin
                    backdropBlurDp in 20f..32f -> Material.Thick
                    backdropBlurDp > 32f -> Material.Thickest
                    else -> Material.Regular
                }
                else -> Material.Regular
            }
        }
    }
}

/**
 * Pure policy resolving the rounded corner radii and out-of-process gaze scale factor for an
 * interactive NSH node on PICO OS 6:
 * - Preserves explicit per-corner CSS/Tailwind radii (clamped safely to `min(width, height) / 2` so
 *   `rounded-full` capsules like Detail Play buttons always clip to an exact pill shape);
 * - Gives transparent icon hit-boxes (`<= 64dp`, ~square) a circular hover halo and transparent
 *   text/row buttons a soft `10dp` rounded halo instead of an unclipped sharp rectangle;
 * - Applies grouped tactile `1.06x` gaze scale on compact buttons/chips/pills while keeping
 *   single-layer rounded highlight (`1.0x`) on larger poster cards and multi-line captions, and
 *   skipping tiny (`< 20dp`), full-window (`> 640x480dp`), or large backdrop/sheet overlays
 *   (`>= 500x420dp`, while preserving 16:9 detail cover cards like `592x333dp`).
 */
internal fun resolveSpatialHoverSpec(
    widthDp: Float,
    heightDp: Float,
    cornerRadiiDp: FloatArray?,
    maxCornerRadiusDp: Float,
    backgroundArgb: Int,
    borderMaxWidthDp: Float = 0f,
    nativeId: String? = null,
): SpatialHoverSpec? {
    if (nativeId == PicoSpatialDecorator.HOVER_NONE_ID) return null
    if (widthDp < 20f || heightDp < 20f) return null
    if (widthDp > 640f && heightDp > 480f) return null
    if (widthDp >= 500f && heightDp >= 420f) return null

    val sanitized = sanitizeCornerRadiiDp(cornerRadiiDp, widthDp, heightDp)
    val bgAlpha = (backgroundArgb ushr 24) and 0xFF
    val hasSolidOpaqueFill = bgAlpha >= 0xD0
    val resolvedRadii = if (sanitized != null && maxCornerRadiusDp > 0f) {
        sanitized
    } else {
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

    // Apply tactile 1.06x compositor hover scale on compact buttons/pills/chips/icon-buttons,
    // while keeping single-layer `.clip(shape).spatialHoverEffect()` (`hoverScale = 1f`) on large
    // poster cards and wide multi-line transparent text captions inside scrolling waterfall grids.
    val hasButtonChrome = bgAlpha >= 0x18 || borderMaxWidthDp > 0f
    val isCompactButton = (widthDp <= 72f && heightDp <= 72f) ||
        (heightDp <= 48f && widthDp <= 240f) ||
        (hasButtonChrome && heightDp <= 72f && widthDp <= 340f)
    val scale = if (isCompactButton) 1.06f else 1f
    return SpatialHoverSpec(radiiDp = resolvedRadii, hoverScale = scale)
}

/**
 * Applies PICO OS 6 out-of-process rounded gaze highlight (and optional compositor scale) strictly
 * following PICO Spatial UI Design (`ButtonKt` / `ChipsKt` / `TabBarKt`):
 * - When [hoverScale] `<= 1.001f` (cards, list items, multi-line captions): uses the single-layer
 *   `.clip(shape).spatialHoverEffect()` pattern so one spatial collider renders a cleanly clipped
 *   rounded highlight with zero nested collision layers.
 * - When [hoverScale] `> 1.001f` (compact buttons, pills, chips, icon controls): binds the outer
 *   compositor `scale` layer and the inner `.clip(shape).spatialHoverEffect()` highlight layer into
 *   a single bidirectional `.spatialHoverEffectGroup()` so both scale and rounded highlight fire
 *   together on gaze without the outer collider masking the inner highlight.
 */
internal fun Modifier.picoRoundedHoverEffect(
    shape: RoundedCornerShape,
    hoverScale: Float = 1.06f,
): Modifier {
    if (hoverScale <= 1.001f) {
        return this
            .clip(shape)
            .spatialHoverEffect()
    }
    return this
        .spatialHoverEffectGroup()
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
        .spatialHoverEffect()
}

/**
 * PICO OS 6.3+ implementation of [SpatialDecorator].
 *
 * Enriches NSH nodes rendered by `:nsh-compose-renderer` with native PICO Spatial UI effects:
 * 1. **Out-of-process gaze/ray hover (`Modifier.spatialHoverEffect`)** on appropriately sized
 *    interactive controls without bloating spatial node count or scaling full-screen backdrops.
 * 2. **Explicit 3D Z-axis elevation (`Modifier.offset(z = ...)`)**: ONLY applied when explicitly
 *    requested via `nativeID = "nsh:z:<dp>"` so generic 2D cards and banners never pop in front of
 *    sticky headers, popups, dropdown menus, or sheets.
 * 3. **System frosted glass (`Modifier.backgroundMaterial`)**: resolves one PICO Vibrant material
 *    from official glass, a legacy `nsh:glass:*` native ID, or backdrop blur. An already glazed
 *    window root uses its `WindowContainer` material.
 */
object PicoSpatialDecorator : SpatialDecorator {

    private const val Z_PREFIX = "nsh:z:"
    internal const val HOVER_NONE_ID = "nsh:hover:none"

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

        val glass = style?.glass
        val effect = glass?.effect ?: GlassEffect.NONE
        val material = resolveNodeGlassMaterial(effect, nativeId, style?.backdropBlurDp ?: 0f, isRootOfGlassWindow)
        if (material != null) {
            // Official glass already has its exact node clip in the renderer.
            if (effect == GlassEffect.NONE) {
                val clipRadii = resolveFrostedGlassClipRadiiDp(
                    cornerRadiiDp = style?.cornerRadiiDp,
                    widthDp = node.frame.widthDp,
                    heightDp = node.frame.heightDp,
                )
                if (clipRadii != null) {
                    result = result.clip(
                        RoundedCornerShape(
                            topStart = clipRadii[0].dp,
                            topEnd = clipRadii[1].dp,
                            bottomEnd = clipRadii[2].dp,
                            bottomStart = clipRadii[3].dp,
                        ),
                    )
                }
            }
            result = result.backgroundMaterial(
                enable = true,
                style = material,
                highlight = if (effect != GlassEffect.NONE && glass?.interactive == true && isHoveredOrPressed) {
                    MaterialHighlight.Visible
                } else {
                    MaterialHighlight.Automatic
                },
            )
            if (effect != GlassEffect.NONE) {
                result = result.background(Color(glass?.tintArgb ?: DEFAULT_NODE_GLASS_TINT_ARGB))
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
        val borderW = node.style?.borderWidthsDp?.maxOrNull() ?: 0f
        val spec = resolveSpatialHoverSpec(
            widthDp = f.widthDp,
            heightDp = f.heightDp,
            cornerRadiiDp = cornerRadiiDp,
            maxCornerRadiusDp = maxCornerRadiusDp,
            backgroundArgb = bg,
            borderMaxWidthDp = borderW,
            nativeId = node.nativeId,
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

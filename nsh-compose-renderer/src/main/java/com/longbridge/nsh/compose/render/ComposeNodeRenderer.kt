package com.longbridge.nsh.compose.render

import android.content.Context
import android.os.SystemClock
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.protocol.PointerEventsMode
import com.longbridge.nsh.compose.tree.NodeState
import com.longbridge.nsh.compose.tree.NodeTree
import com.longbridge.nsh.compose.window.WindowRole
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scrollable ancestor capabilities above a given NSH node (`NodeKinds.SCROLL` with `scrollEnabled != false`).
 */
data class AncestorScrollAxes(
    val horizontal: Boolean = false,
    val vertical: Boolean = false,
)

enum class TouchDragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL,
}

private class PointerTapTracker {
    var hasPoint: Boolean = false
    var localXDp: Float = 0f
    var localYDp: Float = 0f
    var pageXDp: Float = 0f
    var pageYDp: Float = 0f
    var downXPx: Float = 0f
    var downYPx: Float = 0f
    var draggedBeyondSlop: Boolean = false
}

/**
 * Walks ancestor chain of [startNodeId] to detect active horizontal and vertical `SCROLL` containers.
 */
fun resolveAncestorScrollAxes(
    nodes: Map<Int, NodeState>,
    startNodeId: Int,
): AncestorScrollAxes {
    var currentId = nodes[startNodeId]?.parentId ?: -1
    var hasHorizontal = false
    var hasVertical = false
    var depth = 0
    while (currentId > 0 && depth < 128 && (!hasHorizontal || !hasVertical)) {
        val ancestor = nodes[currentId] ?: break
        if (ancestor.kind == NodeKinds.SCROLL && (ancestor.scrollBehavior?.scrollEnabled != false)) {
            if (ancestor.scrollHorizontal) {
                hasHorizontal = true
            } else {
                hasVertical = true
            }
        }
        currentId = ancestor.parentId
        depth++
    }
    return AncestorScrollAxes(horizontal = hasHorizontal, vertical = hasVertical)
}

/**
 * Locks a single-pointer drag axis once total displacement exceeds [slopDp] (8dp default, aligned
 * with NSH shared gesture arbitration).
 */
fun resolveLockedTouchAxis(
    dxDp: Float,
    dyDp: Float,
    slopDp: Float = 8f,
): TouchDragAxis {
    val absX = abs(dxDp)
    val absY = abs(dyDp)
    if (hypot(absX, absY) <= slopDp) return TouchDragAxis.NONE
    return if (absX > absY) TouchDragAxis.HORIZONTAL else TouchDragAxis.VERTICAL
}

/**
 * Determines whether a `wantsTouch` node should consume pointer moves on [lockedAxis] so outer
 * orthogonal Compose scroll modifiers (such as a Detail `<Scroll>` wrapping an inline video player
 * or scrubber) cannot steal an in-flight horizontal seek drag, while still letting scrollable card
 * grids hand off both axes to their parent `WaterfallList` / `HorizontalPagerScroll`.
 */
fun shouldConsumeClaimedTouch(
    lockedAxis: TouchDragAxis,
    ancestorScrollAxes: AncestorScrollAxes,
): Boolean = when (lockedAxis) {
    TouchDragAxis.HORIZONTAL -> !ancestorScrollAxes.horizontal
    TouchDragAxis.VERTICAL -> !ancestorScrollAxes.vertical
    TouchDragAxis.NONE -> false
}

/**
 * Extra hit-test envelope around a transparent, non-clipping structural `VIEW` (such as NSH
 * `WaterfallList` bands `waterfall-band-*` whose cards intentionally extend above `y = 0` or below
 * `band.height` when balancing columns across chunk boundaries).
 *
 * Jetpack Compose short-circuits `LayoutNode.hitTest` whenever a pointer falls outside a parent
 * `Placeable`'s `[0..width, 0..height]` box. Expanding transparent non-clipping structural wrappers
 * by [ChildOutsetDp] and offsetting their internal placement by `(+leftDp, +topDp)` keeps every
 * visual pixel at its exact Taffy screen coordinate while making cross-band card posters 100%
 * hit-testable!
 */
data class ChildOutsetDp(
    val leftDp: Float = 0f,
    val topDp: Float = 0f,
    val rightDp: Float = 0f,
    val bottomDp: Float = 0f,
) {
    val hasAny: Boolean
        get() = leftDp > 0.5f || topDp > 0.5f || rightDp > 0.5f || bottomDp > 0.5f

    companion object {
        val Zero = ChildOutsetDp()
    }
}

/**
 * Clamps per-corner radii to physical half-bounds (`min(width, height) / 2`) so CSS/Tailwind
 * `rounded-full` (`9999px` or `Float.MAX_VALUE`) never overflows `Dp.toPx()` integer conversion in
 * Compose or out-of-process spatial hover clip nodes.
 */
fun sanitizeCornerRadiiDp(
    rawRadii: FloatArray?,
    widthDp: Float,
    heightDp: Float,
): FloatArray? {
    if (rawRadii == null || rawRadii.size < 4) return null
    val hasPositive = rawRadii.any { it.isFinite() && it > 0f }
    if (!hasPositive) return null
    val limit = if (widthDp > 0f && heightDp > 0f) {
        (min(widthDp, heightDp) * 0.5f).coerceAtLeast(0f)
    } else {
        999f
    }
    return FloatArray(4) { idx ->
        val r = rawRadii[idx]
        if (!r.isFinite() || r <= 0f) 0f else r.coerceAtMost(limit)
    }
}

fun computeUnclippedChildOutsetDp(
    nodes: Map<Int, NodeState>,
    node: NodeState,
    depth: Int = 0,
): ChildOutsetDp {
    if (depth > 2) return ChildOutsetDp.Zero
    if (node.kind != NodeKinds.VIEW || node.children.isEmpty()) return ChildOutsetDp.Zero
    val style = node.style
    if (style?.hidden == true || style?.clipOverflow == true) return ChildOutsetDp.Zero
    if (node.isInteractive || node.wantsTouch) return ChildOutsetDp.Zero
    val hasVisualChrome = ((style?.backgroundArgb ?: 0) ushr 24) != 0 ||
        !style?.gradients.isNullOrEmpty() ||
        (style?.borderWidthsDp?.maxOrNull() ?: 0f) > 0f
    if (hasVisualChrome) return ChildOutsetDp.Zero

    val selfW = node.frame.widthDp.coerceAtLeast(0f)
    val selfH = node.frame.heightDp.coerceAtLeast(0f)
    var maxLeft = 0f
    var maxTop = 0f
    var maxRight = 0f
    var maxBottom = 0f

    for (childId in node.children) {
        val child = nodes[childId] ?: continue
        if (child.style?.hidden == true) continue
        val cf = child.frame
        val nested = computeUnclippedChildOutsetDp(nodes, child, depth + 1)
        val totalW = cf.widthDp + nested.leftDp + nested.rightDp
        val totalH = cf.heightDp + nested.topDp + nested.bottomDp
        if (totalW <= 0f && totalH <= 0f) continue

        val cLeft = cf.xDp - nested.leftDp
        val cTop = cf.yDp - nested.topDp
        val cRight = cf.xDp + cf.widthDp.coerceAtLeast(0f) + nested.rightDp
        val cBottom = cf.yDp + cf.heightDp.coerceAtLeast(0f) + nested.bottomDp

        if (cLeft < 0f) maxLeft = max(maxLeft, -cLeft)
        if (cTop < 0f) maxTop = max(maxTop, -cTop)
        if (cRight > selfW) maxRight = max(maxRight, cRight - selfW)
        if (cBottom > selfH) maxBottom = max(maxBottom, cBottom - selfH)
    }

    if (maxLeft <= 0.5f && maxTop <= 0.5f && maxRight <= 0.5f && maxBottom <= 0.5f) {
        return ChildOutsetDp.Zero
    }
    return ChildOutsetDp(
        leftDp = maxLeft,
        topDp = maxTop,
        rightDp = maxRight,
        bottomDp = maxBottom,
    )
}

/**
 * Result of resolving a node's background fill on a frosted-glass spatial window.
 */
internal data class GlassBackgroundResolution(
    val color: Color?,
    val nextGlassRootTinted: Boolean,
)

/**
 * Resolves the background color for a node in a frosted-glass spatial window.
 *
 * Only the outermost dark opaque full-window wrapper receives the calibrated smoked-glass tint
 * (`alpha = 0.84f`) so the system frosted glass material (`enableMaterialBackground = true`) stays
 * subtly visible with high text contrast. Nested full-window dark wrappers on the same base chain
 * (`glassRootTinted == true`) skip duplicate background fills so stacked wrappers never multiply
 * into solid black. Non-frosted stacked overlays (e.g. full-screen route transitions where
 * `isFullWindowWrapper == false`) keep their 100% opaque fill so lower tabs never bleed through.
 */
internal fun resolveFrostedGlassBackground(
    rawBg: Int,
    isFullWindowWrapper: Boolean,
    glassRootTinted: Boolean,
): GlassBackgroundResolution {
    if ((rawBg ushr 24) == 0) {
        return GlassBackgroundResolution(color = null, nextGlassRootTinted = glassRootTinted)
    }
    val r = (rawBg ushr 16) and 0xFF
    val g = (rawBg ushr 8) and 0xFF
    val b = rawBg and 0xFF
    val isDarkOpaque = (rawBg ushr 24) >= 0xE8 && r <= 0x2C && g <= 0x30 && b <= 0x3C
    if (isFullWindowWrapper && isDarkOpaque) {
        return if (!glassRootTinted) {
            GlassBackgroundResolution(
                color = Color(rawBg).copy(alpha = 0.84f),
                nextGlassRootTinted = true,
            )
        } else {
            GlassBackgroundResolution(
                color = null,
                nextGlassRootTinted = true,
            )
        }
    }
    return GlassBackgroundResolution(
        color = Color(rawBg),
        nextGlassRootTinted = glassRootTinted,
    )
}

/**
 * Resolved paint style for a text node drawn inside a frosted-glass spatial surface.
 */
internal data class FrostedGlassTextPaintStyle(
    val colorArgb: Int,
    val applyEtchedShadow: Boolean,
)

internal const val FROSTED_TEXT_ETCHED_SHADOW_RADIUS_DP = 2.8f
internal const val FROSTED_TEXT_ETCHED_SHADOW_DY_DP = 0.9f
internal const val FROSTED_TEXT_ETCHED_SHADOW_COLOR_ARGB = 0x6A1E1813

/**
 * Applies visionOS-style vibrancy lift and etched optical micro-shadow decisions for text rendered
 * on luminous frosted white-glass surfaces:
 * - Dark-theme legacy neutral mid-grays & silver grays (`alpha >= 0x70`, all RGB in `0x48..0xD8`,
 *   chroma `<= 34`, covering `#5E6470`, `#747983`, `#78818E`, `#8E97A4`, `#A2A5AD`, `#B6B6B6`,
 *   `#C8CDD6`) lift cleanly to high-contrast pearl whites (`0xECFFFFFF` for darker grays `avg < 0x98`,
 *   `0xF8FFFFFF` for lighter silver grays `avg >= 0x98`, scaled by source alpha with an `0xE0` floor
 *   whenever source `alpha >= 0x90`) so secondary metadata never vanishes on frosted white glass.
 * - Dark ink (e.g. `#090A0D` / `#000000` on light buttons, `max <= 0x38`) and saturated semantic
 *   colors (red/green/amber/blue) keep their exact original color untouched.
 * - Light/white text (Rec.709 relative luminance `> 0.55f` and `alpha >= 0x60`) receives a delicate
 *   2.8dp warm-umber etched micro-shadow so glyphs stay razor-sharp even in front of bright walls;
 *   dark ink (`luminance <= 0.55f`) receives no shadow.
 */
internal fun resolveFrostedGlassTextPaintStyle(argb: Int): FrostedGlassTextPaintStyle {
    val alpha = (argb ushr 24) and 0xFF
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    val maxChannel = maxOf(r, g, b)
    val minChannel = minOf(r, g, b)
    val chroma = maxChannel - minChannel

    val resolvedArgb = if (
        alpha >= 0x70 &&
        r in 0x48..0xD8 &&
        g in 0x48..0xD8 &&
        b in 0x48..0xD8 &&
        chroma <= 34
    ) {
        val avg = (r + g + b) / 3
        val liftedAlpha = if (avg < 0x98) 0xEC else 0xF8
        val scaledAlpha = ((liftedAlpha * alpha + 127) / 255).coerceIn(0, 255)
        val finalAlpha = if (alpha >= 0x90) maxOf(scaledAlpha, 0xE0) else scaledAlpha
        (finalAlpha shl 24) or 0x00FFFFFF
    } else {
        argb
    }

    val outAlpha = (resolvedArgb ushr 24) and 0xFF
    val outR = (resolvedArgb ushr 16) and 0xFF
    val outG = (resolvedArgb ushr 8) and 0xFF
    val outB = resolvedArgb and 0xFF
    val luminance = (0.2126f * outR + 0.7152f * outG + 0.0722f * outB) / 255f
    val applyShadow = outAlpha >= 0x60 && luminance > 0.55f

    return FrostedGlassTextPaintStyle(
        colorArgb = resolvedArgb,
        applyEtchedShadow = applyShadow,
    )
}

internal const val GLASS_NATIVE_ID_PREFIX = "nsh:glass:"

/**
 * Resolves whether a node and its descendants render inside a frosted-glass optical context.
 * Activates automatically whenever an ancestor is already frosted OR the node itself declares a
 * localized frosted-glass capsule (`nativeID = "nsh:glass:*"`) inside a non-frosted window.
 */
internal fun resolveEffectiveFrostedGlassContext(
    parentInFrostedGlassContext: Boolean,
    nativeId: String?,
): Boolean = parentInFrostedGlassContext || (nativeId?.startsWith(GLASS_NATIVE_ID_PREFIX) == true)

internal data class TextColorSpanRun(
    val start: Int,
    val end: Int,
    val flags: Int,
    val colorArgb: Int,
)

internal data class FrostedSpanRewriteSpec(
    val start: Int,
    val end: Int,
    val flags: Int,
    val originalColorArgb: Int,
    val resolvedColorArgb: Int,
    val applyEtchedShadow: Boolean,
)

internal data class FrostedSpannedTextPlan(
    val spans: List<FrostedSpanRewriteSpec>,
    val hasColorChange: Boolean,
    val applyEtchedShadow: Boolean,
)

/**
 * Pure planner resolving lifted [ForegroundColorSpan] colors and etched shadow eligibility for
 * Android `Spanned` text layouts drawn inside a frosted-glass context.
 *
 * Android's `TextLine` invokes `ForegroundColorSpan.updateDrawState(workPaint)` per run, which
 * overrides `layout.paint.color` back to the span's original color (e.g. `#B6B6B6` or `#A2A5AD`)
 * while preserving `workPaint`'s shadow layer. Rewriting the spans in a cached `StaticLayout` copy
 * ensures every run receives frosted vibrancy lift without per-frame allocation.
 */
internal fun planFrostedSpannedText(
    textLength: Int,
    baseColorArgb: Int,
    overrideColorArgb: Int?,
    existingSpans: List<TextColorSpanRun>,
): FrostedSpannedTextPlan {
    if (overrideColorArgb != null) {
        val overrideStyle = resolveFrostedGlassTextPaintStyle(overrideColorArgb)
        val specs = existingSpans.map { run ->
            FrostedSpanRewriteSpec(
                start = run.start,
                end = run.end,
                flags = run.flags,
                originalColorArgb = run.colorArgb,
                resolvedColorArgb = overrideStyle.colorArgb,
                applyEtchedShadow = overrideStyle.applyEtchedShadow,
            )
        }
        return FrostedSpannedTextPlan(
            spans = specs,
            hasColorChange = specs.any { it.resolvedColorArgb != it.originalColorArgb },
            applyEtchedShadow = overrideStyle.applyEtchedShadow,
        )
    }

    val baseStyle = resolveFrostedGlassTextPaintStyle(baseColorArgb)
    if (existingSpans.isEmpty()) {
        return FrostedSpannedTextPlan(
            spans = emptyList(),
            hasColorChange = false,
            applyEtchedShadow = baseStyle.applyEtchedShadow,
        )
    }

    val specs = existingSpans.map { run ->
        val lifted = resolveFrostedGlassTextPaintStyle(run.colorArgb)
        FrostedSpanRewriteSpec(
            start = run.start,
            end = run.end,
            flags = run.flags,
            originalColorArgb = run.colorArgb,
            resolvedColorArgb = lifted.colorArgb,
            applyEtchedShadow = lifted.applyEtchedShadow,
        )
    }

    val anySpanWantsShadow = specs.any { it.applyEtchedShadow }
    val applyShadow = if (anySpanWantsShadow) {
        true
    } else {
        // Only fall back to base paint shadow if some part of the text is not covered by a color span
        // (so dark ink spans covering a whole light button never inherit an unwanted shadow).
        val coveredWhole = isRangeFullyCovered(textLength, existingSpans)
        !coveredWhole && baseStyle.applyEtchedShadow
    }

    return FrostedSpannedTextPlan(
        spans = specs,
        hasColorChange = specs.any { it.resolvedColorArgb != it.originalColorArgb },
        applyEtchedShadow = applyShadow,
    )
}

private fun isRangeFullyCovered(textLength: Int, spans: List<TextColorSpanRun>): Boolean {
    if (textLength <= 0) return spans.isNotEmpty()
    val sorted = spans.filter { it.end > it.start }.sortedBy { it.start }
    var coveredUntil = 0
    for (run in sorted) {
        if (run.start > coveredUntil) return false
        if (run.end > coveredUntil) coveredUntil = run.end
        if (coveredUntil >= textLength) return true
    }
    return coveredUntil >= textLength
}

internal data class ResolvedFrostedTextLayout(
    val layout: Layout,
    val applyEtchedShadow: Boolean,
)

/**
 * Builds and returns a cached [Layout] whose [ForegroundColorSpan]s have been lifted for
 * frosted-glass legibility when needed, reusing [source] with zero allocation when no span color
 * changes.
 */
internal fun resolveFrostedTextLayout(
    source: Layout,
    overrideColorArgb: Int?,
): ResolvedFrostedTextLayout {
    val spanned = source.text as? Spanned
    val existingSpans = if (spanned != null && spanned.isNotEmpty()) {
        spanned.getSpans(0, spanned.length, ForegroundColorSpan::class.java)
            ?.map { span ->
                TextColorSpanRun(
                    start = spanned.getSpanStart(span).coerceIn(0, spanned.length),
                    end = spanned.getSpanEnd(span).coerceIn(0, spanned.length),
                    flags = spanned.getSpanFlags(span),
                    colorArgb = span.foregroundColor,
                )
            }
            .orEmpty()
    } else {
        emptyList()
    }

    val plan = planFrostedSpannedText(
        textLength = source.text?.length ?: 0,
        baseColorArgb = source.paint.color,
        overrideColorArgb = overrideColorArgb,
        existingSpans = existingSpans,
    )

    if (!plan.hasColorChange || spanned == null) {
        return ResolvedFrostedTextLayout(
            layout = source,
            applyEtchedShadow = plan.applyEtchedShadow,
        )
    }

    val spannable = SpannableString(spanned)
    for (oldSpan in spannable.getSpans(0, spannable.length, ForegroundColorSpan::class.java)) {
        spannable.removeSpan(oldSpan)
    }
    for (spec in plan.spans) {
        if (spec.end > spec.start) {
            spannable.setSpan(
                ForegroundColorSpan(spec.resolvedColorArgb),
                spec.start,
                spec.end,
                spec.flags,
            )
        }
    }

    val copiedPaint = TextPaint(source.paint).apply {
        color = resolveFrostedGlassTextPaintStyle(overrideColorArgb ?: source.paint.color).colorArgb
    }
    val includePad = source.topPadding != 0 || source.bottomPadding != 0
    val lineCount = source.lineCount.coerceAtLeast(1)
    val hasEllipsis = (0 until lineCount).any { line -> source.getEllipsisCount(line) > 0 }

    val builder = StaticLayout.Builder
        .obtain(spannable, 0, spannable.length, copiedPaint, source.width.coerceAtLeast(0))
        .setAlignment(source.alignment)
        .setLineSpacing(source.spacingAdd, source.spacingMultiplier)
        .setIncludePad(includePad)
        .setEllipsizedWidth(source.ellipsizedWidth.coerceAtLeast(0))
    if (hasEllipsis) {
        builder.setMaxLines(lineCount)
        builder.setEllipsize(TextUtils.TruncateAt.END)
    }

    return ResolvedFrostedTextLayout(
        layout = builder.build(),
        applyEtchedShadow = plan.applyEtchedShadow,
    )
}

internal data class FrostedInputPaintStyle(
    val textColorArgb: Int,
    val textApplyEtchedShadow: Boolean,
    val placeholderColorArgb: Int,
    val placeholderApplyEtchedShadow: Boolean,
)

/**
 * Resolves input text and placeholder paint styles for `<TextInput>` nodes, applying frosted-glass
 * vibrancy lift and etched shadow when rendered inside a frosted-glass surface.
 */
internal fun resolveFrostedInputPaintStyle(
    rawTextColorArgb: Int?,
    rawPlaceholderColorArgb: Int?,
    inFrostedGlassContext: Boolean,
): FrostedInputPaintStyle {
    val baseTextArgb = rawTextColorArgb ?: 0xFFFFFFFF.toInt()
    if (!inFrostedGlassContext) {
        val defaultPhArgb = rawPlaceholderColorArgb ?: (((((baseTextArgb ushr 24) and 0xFF) * 0.45f).roundToInt().coerceIn(0, 255) shl 24) or (baseTextArgb and 0x00FFFFFF))
        return FrostedInputPaintStyle(
            textColorArgb = baseTextArgb,
            textApplyEtchedShadow = false,
            placeholderColorArgb = defaultPhArgb,
            placeholderApplyEtchedShadow = false,
        )
    }

    val textStyle = resolveFrostedGlassTextPaintStyle(baseTextArgb)
    val basePhArgb = rawPlaceholderColorArgb ?: (((((textStyle.colorArgb ushr 24) and 0xFF) * 0.45f).roundToInt().coerceIn(0, 255) shl 24) or (textStyle.colorArgb and 0x00FFFFFF))
    val phStyle = resolveFrostedGlassTextPaintStyle(basePhArgb)
    return FrostedInputPaintStyle(
        textColorArgb = textStyle.colorArgb,
        textApplyEtchedShadow = textStyle.applyEtchedShadow,
        placeholderColorArgb = phStyle.colorArgb,
        placeholderApplyEtchedShadow = phStyle.applyEtchedShadow,
    )
}

/**
 * Resolves the native Compose `SemanticsProperties.Text` string for a canvas-drawn text node.
 * Returns `null` when pointer/accessibility is blocked or an explicit `accessibilityLabel` is set.
 */
internal fun resolveTextSemanticsContent(
    rawText: String?,
    pointerEventsBlocked: Boolean,
    explicitAccessibilityLabel: String?,
): String? {
    if (pointerEventsBlocked) return null
    if (!explicitAccessibilityLabel.isNullOrEmpty()) return null
    return rawText?.takeIf { it.isNotEmpty() }
}

/**
 * Orthogonal modifier routing for pointer interaction, gaze hover chrome, and CSS pseudo-states:
 * - Click consumption (`combinedClickable`) and tap tracking bind only when `handlesPress` is true;
 * - Spatial gaze decoration binds to `isInteractive` (`handlesPress || Role::Button`);
 * - Pure `:hover` / `:active` visual decorators run via non-consuming `PointerEventPass.Initial`
 *   observers and never intercept parent presses.
 */
internal data class NodeInteractionRouting(
    val attachSpatialHoverChrome: Boolean,
    val attachHoverObserver: Boolean,
    val attachPassivePressObserver: Boolean,
    val attachTouchTracker: Boolean,
    val attachClickable: Boolean,
)

internal fun resolveNodeInteractionRouting(
    node: NodeState,
    selfAcceptsPointer: Boolean,
): NodeInteractionRouting {
    if (!selfAcceptsPointer) {
        return NodeInteractionRouting(
            attachSpatialHoverChrome = false,
            attachHoverObserver = false,
            attachPassivePressObserver = false,
            attachTouchTracker = false,
            attachClickable = false,
        )
    }
    return NodeInteractionRouting(
        attachSpatialHoverChrome = node.isInteractive,
        attachHoverObserver = node.wantsHover,
        attachPassivePressObserver = node.wantsPressedState && !node.handlesPress,
        attachTouchTracker = node.wantsTouch || node.handlesPress,
        attachClickable = node.handlesPress,
    )
}

internal fun nextPassivePressedState(
    currentPressed: Boolean,
    eventType: PointerEventType,
    anyPointerPressed: Boolean,
    withinBounds: Boolean,
): Boolean = when (eventType) {
    PointerEventType.Press -> withinBounds && anyPointerPressed
    PointerEventType.Move -> currentPressed && anyPointerPressed && withinBounds
    PointerEventType.Release, PointerEventType.Exit -> false
    else -> currentPressed && anyPointerPressed && withinBounds
}

/**
 * Renders an NSH window root (`rootNodeId`) natively in Jetpack Compose, reporting live window
 * bounds back to Taffy (`Native.resize` / `Native.rootSize`), hosting full-window `WindowRole.POPUP`
 * overlays owned by this window in exact parent coordinates, and delegating spatial decorations
 * (gaze hover, Z-axis pop-out, frosted glass) through [LocalSpatialDecorator].
 */
@Composable
fun NshWindowRootSurface(
    session: ComposeEngineSession,
    rootNodeId: Int = NodeTree.ROOT_ID,
    isFrostedGlassWindow: Boolean = true,
    renderOwnedPopups: Boolean = true,
    modifier: Modifier = Modifier,
    inFrostedGlassContext: Boolean = isFrostedGlassWindow,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wDp = maxWidth.value
        val hDp = maxHeight.value

        LaunchedEffect(rootNodeId, wDp, hDp) {
            if (wDp > 0f && hDp > 0f) {
                session.reportWindowBounds(rootNodeId, wDp, hDp)
                if (rootNodeId != NodeTree.ROOT_ID) {
                    SpatialJniBridge.dispatchEvent(session.nshView, rootNodeId, SpatialJniBridge.EVENT_SHOW, 0f, 0f, 0)
                }
            }
        }

        val rootNode = session.tree.observableNodes[rootNodeId]
        if (rootNode != null) {
            ComposeNodeSubtree(
                session = session,
                node = rootNode,
                isWindowRoot = true,
                isFrostedGlassWindow = isFrostedGlassWindow,
                windowWidthDp = wDp,
                windowHeightDp = hDp,
                inFrostedGlassContext = inFrostedGlassContext,
            )
        }

        // Render transient overlays/sheets/popups (`WindowRole.POPUP`) owned by this window at exact
        // parent-window bounds so anchored menus, bottom sheets, readers, and backdrops align 1:1.
        if (renderOwnedPopups) {
            val ownedPopups = session.windowHost.activeWindows.filter {
                it.role == WindowRole.POPUP && it.ownerRootId == rootNodeId
            }
            ownedPopups.forEachIndexed { idx, popup ->
                key(popup.rootNodeId) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(100f + idx),
                    ) {
                        NshWindowRootSurface(
                            session = session,
                            rootNodeId = popup.rootNodeId,
                            isFrostedGlassWindow = false,
                            renderOwnedPopups = false,
                            inFrostedGlassContext = inFrostedGlassContext,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun ComposeNodeSubtree(
    session: ComposeEngineSession,
    node: NodeState,
    isWindowRoot: Boolean = false,
    isFrostedGlassWindow: Boolean = false,
    windowWidthDp: Float = 0f,
    windowHeightDp: Float = 0f,
    pointerEventsBlocked: Boolean = false,
    glassRootTinted: Boolean = false,
    inFrostedGlassContext: Boolean = isFrostedGlassWindow,
) {
    val style = node.style
    if (style?.hidden == true) {
        Box(modifier = Modifier.size(0.dp))
        return
    }

    val frame = node.frame
    val density = LocalDensity.current
    val decorator = LocalSpatialDecorator.current
    val effectiveFrostedContext = resolveEffectiveFrostedGlassContext(
        parentInFrostedGlassContext = inFrostedGlassContext,
        nativeId = node.nativeId,
    )

    val peMode = node.pointerEvents
    val selfAcceptsPointer = !pointerEventsBlocked &&
        peMode != PointerEventsMode.NONE &&
        peMode != PointerEventsMode.BOX_NONE
    val childrenBlockPointer = pointerEventsBlocked ||
        peMode == PointerEventsMode.NONE ||
        peMode == PointerEventsMode.BOX_ONLY

    val radii = sanitizeCornerRadiiDp(style?.cornerRadiiDp, frame.widthDp, frame.heightDp)
    val maxRadius = radii?.maxOrNull() ?: 0f
    val shape = if (radii != null && maxRadius > 0f) {
        RoundedCornerShape(
            topStart = radii[0].dp,
            topEnd = radii[1].dp,
            bottomEnd = radii[2].dp,
            bottomStart = radii[3].dp,
        )
    } else {
        RectangleShape
    }

    val childOutset = if (isWindowRoot) {
        ChildOutsetDp.Zero
    } else {
        computeUnclippedChildOutsetDp(session.tree.observableNodes, node)
    }

    val interactionRouting = resolveNodeInteractionRouting(node, selfAcceptsPointer)
    val interactionSource = remember(node.id) { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    var isPassivePressed by remember(node.id) { mutableStateOf(false) }
    var isHovered by remember(node.id) { mutableStateOf(false) }
    val effectivePressed = isPressed || isPassivePressed
    val tapTracker = remember(node.id) { PointerTapTracker() }

    LaunchedEffect(node.id, effectivePressed, isHovered, node.trackedStates) {
        // STATE_PRESSED = 1, STATE_HOVERED = 2
        val tracked = node.trackedStates and 3
        if (tracked != 0) {
            val mask = ((if (effectivePressed) 1 else 0) or (if (isHovered) 2 else 0)) and tracked
            SpatialJniBridge.dispatchStates(session.nshView, node.id, mask)
        }
    }

    LaunchedEffect(node.id, isPressed) {
        val pressInBit = 1L shl SpatialJniBridge.EVENT_PRESS_IN
        val pressOutBit = 1L shl SpatialJniBridge.EVENT_PRESS_OUT
        val lx = if (tapTracker.hasPoint) tapTracker.localXDp else frame.widthDp * 0.5f
        val ly = if (tapTracker.hasPoint) tapTracker.localYDp else frame.heightDp * 0.5f
        val px = if (tapTracker.hasPoint) tapTracker.pageXDp else frame.xDp + lx
        val py = if (tapTracker.hasPoint) tapTracker.pageYDp else frame.yDp + ly
        if (isPressed && (node.eventsLow and pressInBit) != 0L) {
            SpatialJniBridge.dispatchPress(session.nshView, node.id, SpatialJniBridge.EVENT_PRESS_IN, lx, ly, px, py)
        } else if (!isPressed && (node.eventsLow and pressOutBit) != 0L) {
            SpatialJniBridge.dispatchPress(session.nshView, node.id, SpatialJniBridge.EVENT_PRESS_OUT, lx, ly, px, py)
        }
    }

    var mod: Modifier = if (isWindowRoot) {
        Modifier.fillMaxSize()
    } else {
        Modifier.size(
            width = (frame.widthDp.coerceAtLeast(0f) + childOutset.leftDp + childOutset.rightDp).dp,
            height = (frame.heightDp.coerceAtLeast(0f) + childOutset.topDp + childOutset.bottomDp).dp,
        )
    }

    // Spatial elevation & backdrop material via vendor-neutral SPI
    mod = decorator.decorateNode(
        modifier = mod,
        node = node,
        isHoveredOrPressed = effectivePressed || isHovered,
        isRootOfGlassWindow = isWindowRoot && isFrostedGlassWindow,
    )

    // Draw-phase animated transforms & opacity (`Native.afterBatch` / `Native.tick`) — zero recomposition!
    // Applied BEFORE spatial hover decoration so out-of-process gaze collision & hover layers track
    // the node's live animated position and visibility cleanly.
    val anim = node.animated
    mod = mod.graphicsLayer {
        val baseOpacity = style?.opacity ?: 1f
        alpha = if (anim.has(0)) anim.alpha else baseOpacity.coerceIn(0f, 1f)
        val tx = if (anim.has(1)) anim.txDp else (style?.txDp ?: 0f)
        val ty = if (anim.has(2)) anim.tyDp else (style?.tyDp ?: 0f)
        translationX = tx * density.density
        translationY = ty * density.density
        scaleX = if (anim.has(4)) anim.scaleX else (style?.scaleX ?: 1f)
        scaleY = if (anim.has(5)) anim.scaleY else (style?.scaleY ?: 1f)
        rotationZ = if (anim.has(6)) anim.rotateDeg else (style?.rotateDeg ?: 0f)
        rotationX = if (anim.has(8)) anim.rotateXDeg else (style?.rotateXDeg ?: 0f)
        rotationY = if (anim.has(9)) anim.rotateYDeg else (style?.rotateYDeg ?: 0f)
    }

    // Spatial gaze hover decoration (single-layer clipped highlight on cards, grouped scale + clipped
    // highlight on compact buttons). Only apply a separate `.clip(shape)` when `decorateInteractive`
    // did not already attach its rounded clip layer.
    val beforeInteractive = mod
    if (interactionRouting.attachSpatialHoverChrome) {
        mod = decorator.decorateInteractive(mod, node, radii, maxRadius)
    }

    if (mod === beforeInteractive && (style?.clipOverflow == true || maxRadius > 0f)) {
        mod = mod.clip(shape)
    } else if (mod !== beforeInteractive && style?.clipOverflow == true && maxRadius <= 0f) {
        mod = mod.clip(RectangleShape)
    }

    // Background fill: on a frosted-glass spatial window, only the outermost dark full-window root
    // wrapper applies a single calibrated smoked-glass tint (84% opacity); nested full-window dark
    // wrappers on the same base chain skip duplicate fills so they never stack into solid black,
    // while non-frosted overlay siblings (e.g., RouteTransition pages) stay 100% opaque.
    val isFullWindowWrapper = isFrostedGlassWindow && (
        isWindowRoot || (
            windowWidthDp > 0f && windowHeightDp > 0f &&
                frame.widthDp >= windowWidthDp * 0.96f &&
                frame.heightDp >= windowHeightDp * 0.96f
            )
        )
    val rawBg = if (anim.has(7)) anim.fillArgb else (style?.backgroundArgb ?: 0)
    val bgResolution = resolveFrostedGlassBackground(
        rawBg = rawBg,
        isFullWindowWrapper = isFullWindowWrapper,
        glassRootTinted = glassRootTinted,
    )
    if (bgResolution.color != null) {
        mod = mod.background(bgResolution.color, shape)
    }
    val nextGlassRootTinted = bgResolution.nextGlassRootTinted

    // Subtle 1dp spatial glass hairline rim on frosted-glass window roots (matches PICO OS 6 32dp window radius)
    if (isWindowRoot && isFrostedGlassWindow) {
        val rimShape = RoundedCornerShape(32.dp)
        mod = mod.border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                listOf(Color(0x28FFFFFF), Color(0x0DFFFFFF), Color(0x06FFFFFF))
            ),
            shape = rimShape,
        )
    }

    // CSS Gradients (linear, radial, conic)
    val gradients = style?.gradients
    if (!gradients.isNullOrEmpty()) {
        val densityVal = density.density
        mod = mod.drawBehind {
            drawDecodedGradients(gradients, densityVal)
        }
    }

    // Border
    val bw = style?.borderWidthsDp?.maxOrNull() ?: 0f
    val bc = if (anim.has(11)) anim.borderColorArgb else (style?.borderColorsArgb?.firstOrNull { (it ushr 24) != 0 } ?: 0)
    if (bw > 0f && (bc ushr 24) != 0) {
        mod = mod.border(bw.dp, Color(bc), shape)
    }

    // Accessibility & test tags (strictly isolated when pointerEvents == NONE or ancestor blocks pointers
    // so obscured background tabs never leak into Android / PICO OS 6 accessibility or ray trees)
    val a11yBlocked = pointerEventsBlocked || peMode == PointerEventsMode.NONE
    if (peMode == PointerEventsMode.NONE) {
        mod = mod.clearAndSetSemantics { hideFromAccessibility() }
    } else if (!a11yBlocked) {
        val a11yLabel = node.accessibilityLabelOverride ?: node.viewProps?.accessibilityLabel
        if (!a11yLabel.isNullOrEmpty()) {
            mod = mod.semantics { contentDescription = a11yLabel }
        }
        node.testId?.takeIf { it.isNotEmpty() }?.let { tag ->
            mod = mod.testTag(tag)
        }
    }

    // Hover event forwarding (`MOUSE_ENTER = 51`, `MOUSE_LEAVE = 52`, `STATE_HOVERED = 2`, used by
    // inline video card previews and hover states under PICO ray/pointer/mouse input).
    // Uses `PointerEventPass.Initial` without consuming so both parent cards (`VideoCard`) and child
    // hit surfaces (`CardPreview`) observe enter/exit symmetrically.
    if (interactionRouting.attachHoverObserver) {
        val densityVal = density.density
        val latestEventsLow by rememberUpdatedState(node.eventsLow)
        DisposableEffect(node.id) {
            onDispose {
                if (isHovered) {
                    isHovered = false
                    if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_MOUSE_LEAVE)) != 0L) {
                        SpatialJniBridge.dispatchEvent(
                            session.nshView,
                            node.id,
                            SpatialJniBridge.EVENT_MOUSE_LEAVE,
                            0f,
                            0f,
                            0,
                        )
                    }
                }
            }
        }
        mod = mod.pointerInput(node.id, densityVal) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull()
                    val localXDp = (change?.position?.x ?: 0f) / densityVal
                    val localYDp = (change?.position?.y ?: 0f) / densityVal
                    when (event.type) {
                        PointerEventType.Enter -> {
                            if (!isHovered) {
                                isHovered = true
                                if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_MOUSE_ENTER)) != 0L) {
                                    SpatialJniBridge.dispatchEvent(
                                        session.nshView,
                                        node.id,
                                        SpatialJniBridge.EVENT_MOUSE_ENTER,
                                        localXDp,
                                        localYDp,
                                        0,
                                    )
                                }
                            }
                        }
                        PointerEventType.Exit -> {
                            if (isHovered) {
                                isHovered = false
                                if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_MOUSE_LEAVE)) != 0L) {
                                    SpatialJniBridge.dispatchEvent(
                                        session.nshView,
                                        node.id,
                                        SpatialJniBridge.EVENT_MOUSE_LEAVE,
                                        localXDp,
                                        localYDp,
                                        0,
                                    )
                                }
                            }
                        }
                        else -> {}
                    }
                }
            }
        }
    }

    // Passive `:active` state forwarding (`STATE_PRESSED = 1` without press callbacks).
    // Observes `PointerEventPass.Initial` without calling `change.consume()` so parent pressables
    // continue receiving click/press events unimpeded.
    if (interactionRouting.attachPassivePressObserver) {
        DisposableEffect(node.id) {
            onDispose { isPassivePressed = false }
        }
        mod = mod.pointerInput(node.id) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull()
                    val anyPointerPressed = event.changes.any { it.pressed }
                    val withinBounds = if (change != null) {
                        val pos = change.position
                        pos.x >= 0f && pos.y >= 0f &&
                            pos.x <= size.width.toFloat() && pos.y <= size.height.toFloat()
                    } else {
                        false
                    }
                    val next = nextPassivePressedState(
                        currentPressed = isPassivePressed,
                        eventType = event.type,
                        anyPointerPressed = anyPointerPressed,
                        withinBounds = withinBounds,
                    )
                    if (next != isPassivePressed) {
                        isPassivePressed = next
                    }
                }
            }
        }
    }

    // Raw touch event forwarding (`Native.TOUCH = 39`, used by progress scrubbers, drag sheets,
    // player gesture surfaces, card preview hold gestures, and pager touch capture).
    // Coordinated via `session.touchOwnership` so only the deepest `wantsTouch` node dispatches a
    // single `Native.touch` stream per pointer (bubbling/capturing along `ancestorPath` in Rust) and
    // any coroutine cancellation or virtualized unmount always emits `phase = 3 (CANCEL)`.
    if (interactionRouting.attachTouchTracker) {
        var layoutCoords by remember(node.id) { mutableStateOf<LayoutCoordinates?>(null) }
        val densityVal = density.density
        if (node.wantsTouch) {
            DisposableEffect(node.id) {
                onDispose {
                    val leaked = session.touchOwnership.releaseAllForNode(node.id)
                    val now = SystemClock.uptimeMillis()
                    for (pid in leaked) {
                        SpatialJniBridge.dispatchSingleTouch(
                            session.nshView, 3, pid, node.id, null,
                            0f, 0f, 0f, 0f, now,
                        )
                    }
                }
            }
        }
        mod = mod
            .onGloballyPositioned { coords ->
                layoutCoords = coords
            }
            .pointerInput(node.id, node.wantsTouch, densityVal) {
                try {
                    awaitPointerEventScope {
                        var lockedAxis = TouchDragAxis.NONE
                        var consumingStream = false
                        var ancestorAxes = AncestorScrollAxes()
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull() ?: continue
                            val rawId = change.id.value
                            val localPos = change.position
                            val rootPos = layoutCoords
                                ?.takeIf { it.isAttached }
                                ?.localToRoot(localPos)
                                ?: Offset(
                                    x = (frame.xDp * densityVal) + localPos.x,
                                    y = (frame.yDp * densityVal) + localPos.y,
                                )
                            val localXDp = localPos.x / densityVal
                            val localYDp = localPos.y / densityVal
                            val pageXDp = rootPos.x / densityVal
                            val pageYDp = rootPos.y / densityVal
                            tapTracker.hasPoint = true
                            tapTracker.localXDp = localXDp
                            tapTracker.localYDp = localYDp
                            tapTracker.pageXDp = pageXDp
                            tapTracker.pageYDp = pageYDp

                            val uptime = SystemClock.uptimeMillis()
                            when (event.type) {
                                PointerEventType.Press -> {
                                    tapTracker.downXPx = localPos.x
                                    tapTracker.downYPx = localPos.y
                                    tapTracker.draggedBeyondSlop = false
                                    lockedAxis = TouchDragAxis.NONE
                                    consumingStream = false
                                    if (node.wantsTouch) {
                                        ancestorAxes = resolveAncestorScrollAxes(session.tree.observableNodes, node.id)
                                        val claimedId = session.touchOwnership.tryClaim(rawId, node.id)
                                        if (claimedId > 0) {
                                            val path = session.tree.ancestorPath(node.id)
                                            SpatialJniBridge.dispatchSingleTouch(
                                                session.nshView, 0, claimedId, node.id, path,
                                                pageXDp, pageYDp, localXDp, localYDp, uptime,
                                            )
                                        }
                                    }
                                }
                                PointerEventType.Move -> {
                                    val dxDp = (localPos.x - tapTracker.downXPx) / densityVal
                                    val dyDp = (localPos.y - tapTracker.downYPx) / densityVal
                                    if (!tapTracker.draggedBeyondSlop && hypot(dxDp, dyDp) > 8f) {
                                        tapTracker.draggedBeyondSlop = true
                                    }
                                    if (node.wantsTouch) {
                                        val ownedId = session.touchOwnership.ownedPointerId(rawId, node.id)
                                        if (ownedId > 0) {
                                            if (lockedAxis == TouchDragAxis.NONE) {
                                                lockedAxis = resolveLockedTouchAxis(dxDp, dyDp, slopDp = 8f)
                                                if (lockedAxis != TouchDragAxis.NONE) {
                                                    consumingStream = shouldConsumeClaimedTouch(lockedAxis, ancestorAxes)
                                                }
                                            }
                                            if (consumingStream) {
                                                change.consume()
                                            }
                                            SpatialJniBridge.dispatchSingleTouch(
                                                session.nshView, 1, ownedId, node.id, null,
                                                pageXDp, pageYDp, localXDp, localYDp, uptime,
                                            )
                                        }
                                    }
                                }
                                PointerEventType.Release -> {
                                    if (node.wantsTouch) {
                                        val releasedId = session.touchOwnership.release(rawId, node.id)
                                        if (releasedId > 0) {
                                            if (consumingStream) {
                                                change.consume()
                                            }
                                            SpatialJniBridge.dispatchSingleTouch(
                                                session.nshView, 2, releasedId, node.id, null,
                                                pageXDp, pageYDp, localXDp, localYDp, uptime,
                                            )
                                        }
                                    }
                                    lockedAxis = TouchDragAxis.NONE
                                    consumingStream = false
                                }
                                else -> {
                                    if (!change.pressed) {
                                        if (node.wantsTouch) {
                                            val cancelledId = session.touchOwnership.release(rawId, node.id)
                                            if (cancelledId > 0) {
                                                SpatialJniBridge.dispatchSingleTouch(
                                                    session.nshView, 3, cancelledId, node.id, null,
                                                    pageXDp, pageYDp, localXDp, localYDp, uptime,
                                                )
                                            }
                                        }
                                        lockedAxis = TouchDragAxis.NONE
                                        consumingStream = false
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    if (node.wantsTouch) {
                        val remaining = session.touchOwnership.releaseAllForNode(node.id)
                        val now = SystemClock.uptimeMillis()
                        for (pid in remaining) {
                            SpatialJniBridge.dispatchSingleTouch(
                                session.nshView, 3, pid, node.id, null,
                                0f, 0f, 0f, 0f, now,
                            )
                        }
                    }
                }
            }
    }

    // Pointer interaction (`PRESS`, `LONG_PRESS`)
    if (interactionRouting.attachClickable) {
        val wantsLongPress = (node.eventsLow and (1L shl SpatialJniBridge.EVENT_LONG_PRESS)) != 0L
        mod = mod.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = {
                if (node.wantsTouch && tapTracker.draggedBeyondSlop) {
                    tapTracker.draggedBeyondSlop = false
                    return@combinedClickable
                }
                val lx = if (tapTracker.hasPoint) tapTracker.localXDp else frame.widthDp * 0.5f
                val ly = if (tapTracker.hasPoint) tapTracker.localYDp else frame.heightDp * 0.5f
                val px = if (tapTracker.hasPoint) tapTracker.pageXDp else frame.xDp + lx
                val py = if (tapTracker.hasPoint) tapTracker.pageYDp else frame.yDp + ly
                SpatialJniBridge.dispatchPress(
                    session.nshView,
                    node.id,
                    SpatialJniBridge.EVENT_PRESS,
                    lx,
                    ly,
                    px,
                    py,
                )
            },
            onLongClick = if (wantsLongPress) {
                {
                    if (!node.wantsTouch || !tapTracker.draggedBeyondSlop) {
                        val lx = if (tapTracker.hasPoint) tapTracker.localXDp else frame.widthDp * 0.5f
                        val ly = if (tapTracker.hasPoint) tapTracker.localYDp else frame.heightDp * 0.5f
                        val px = if (tapTracker.hasPoint) tapTracker.pageXDp else frame.xDp + lx
                        val py = if (tapTracker.hasPoint) tapTracker.pageYDp else frame.yDp + ly
                        SpatialJniBridge.dispatchPress(
                            session.nshView,
                            node.id,
                            SpatialJniBridge.EVENT_LONG_PRESS,
                            lx,
                            ly,
                            px,
                            py,
                        )
                    }
                }
            } else null,
        )
    }

    when (node.kind) {
        NodeKinds.TEXT -> RenderTextNode(
            session = session,
            node = node,
            modifier = mod,
            pointerEventsBlocked = childrenBlockPointer,
            selfA11yBlocked = a11yBlocked,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.IMAGE -> RenderImageNode(
            session = session,
            node = node,
            modifier = mod,
            pointerEventsBlocked = childrenBlockPointer,
            selfA11yBlocked = a11yBlocked,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.CANVAS -> RenderCanvasNode(
            session = session,
            node = node,
            modifier = mod,
            pointerEventsBlocked = childrenBlockPointer,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.SCROLL -> RenderScrollNode(
            session = session,
            node = node,
            modifier = mod,
            pointerEventsBlocked = childrenBlockPointer,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.INPUT -> RenderInputNode(
            session = session,
            node = node,
            modifier = mod,
            pointerEventsBlocked = a11yBlocked,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.STACK -> RenderStackNode(
            session = session,
            node = node,
            modifier = mod,
            isFrostedGlassWindow = isFrostedGlassWindow,
            windowWidthDp = windowWidthDp,
            windowHeightDp = windowHeightDp,
            pointerEventsBlocked = childrenBlockPointer,
            glassRootTinted = nextGlassRootTinted,
            inFrostedGlassContext = effectiveFrostedContext,
        )
        NodeKinds.COMPONENT -> RenderComponentNode(session, node, mod, !selfAcceptsPointer || childrenBlockPointer)
        else -> RenderBoxChildren(
            session = session,
            node = node,
            modifier = mod,
            propagateGlassBackdrop = isFullWindowWrapper,
            windowWidthDp = windowWidthDp,
            windowHeightDp = windowHeightDp,
            pointerEventsBlocked = childrenBlockPointer,
            contentOffsetXDp = childOutset.leftDp,
            contentOffsetYDp = childOutset.topDp,
            glassRootTinted = nextGlassRootTinted,
            inFrostedGlassContext = effectiveFrostedContext,
        )
    }
}

/**
 * Places visible children at exact Rust/Taffy `dp` coordinates (`x, y, width, height`).
 * Filters hidden children BEFORE `Layout` so `measurables[index]` ALWAYS matches `visibleChildren[index]` 1:1.
 */
@Composable
private fun RenderBoxChildren(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    propagateGlassBackdrop: Boolean = false,
    windowWidthDp: Float = 0f,
    windowHeightDp: Float = 0f,
    pointerEventsBlocked: Boolean = false,
    contentOffsetXDp: Float = 0f,
    contentOffsetYDp: Float = 0f,
    glassRootTinted: Boolean = false,
    inFrostedGlassContext: Boolean = false,
) {
    val childIds = node.children.toList()
    if (childIds.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val visibleChildren = childIds.mapNotNull { id ->
        val child = session.tree.observableNodes[id]
        if (child != null && child.style?.hidden != true) child else null
    }
    if (visibleChildren.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val childOutsets = visibleChildren.map { child ->
        computeUnclippedChildOutsetDp(session.tree.observableNodes, child)
    }
    Layout(
        modifier = modifier,
        content = {
            visibleChildren.forEachIndexed { idx, child ->
                key(child.id) {
                    // Only the primary base child (idx == 0) inherits smoked glass translucency;
                    // stacked overlay siblings (idx > 0, e.g., RouteTransition pages) render 100%
                    // opaque so lower screens never bleed through.
                    val inheritGlass = propagateGlassBackdrop && idx == 0
                    ComposeNodeSubtree(
                        session = session,
                        node = child,
                        isFrostedGlassWindow = inheritGlass,
                        windowWidthDp = windowWidthDp,
                        windowHeightDp = windowHeightDp,
                        pointerEventsBlocked = pointerEventsBlocked,
                        glassRootTinted = if (inheritGlass) glassRootTinted else false,
                        inFrostedGlassContext = inFrostedGlassContext,
                    )
                }
            }
        }
    ) { measurables, constraints ->
        val count = minOf(measurables.size, visibleChildren.size)
        val placeables = ArrayList<androidx.compose.ui.layout.Placeable>(count)
        for (index in 0 until count) {
            val cf = visibleChildren[index].frame
            val co = childOutsets[index]
            val cw = ((cf.widthDp.coerceAtLeast(0f) + co.leftDp + co.rightDp).dp.toPx()).roundToInt()
            val ch = ((cf.heightDp.coerceAtLeast(0f) + co.topDp + co.bottomDp).dp.toPx()).roundToInt()
            placeables.add(measurables[index].measure(Constraints.fixed(cw, ch)))
        }
        val selfW = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val selfH = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        layout(selfW, selfH) {
            for (index in 0 until count) {
                val cf = visibleChildren[index].frame
                val co = childOutsets[index]
                placeables[index].place(
                    x = ((cf.xDp - co.leftDp + contentOffsetXDp).dp.toPx()).roundToInt(),
                    y = ((cf.yDp - co.topDp + contentOffsetYDp).dp.toPx()).roundToInt(),
                )
            }
        }
    }
}

/**
 * Draws NSH 2D vector `<Canvas>` nodes via NSH's own [SpatialJniBridge.CanvasHandle] (`CanvasPainter`),
 * guaranteeing 100% parity for all icons, spinners, custom shapes, and animated progress bars.
 */
@Composable
private fun RenderCanvasNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
    inFrostedGlassContext: Boolean = false,
) {
    val density = LocalDensity.current.density
    val handle = remember(node.id) { SpatialJniBridge.newCanvasHandle() }
    val appliedDrawingVersion = remember(node.id) { intArrayOf(-1) }
    val appliedSlotVersion = remember(node.id) { intArrayOf(-1) }

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Read versions inside draw lambda so Choreographer slot updates redraw without recomposition!
            val drawVer = node.canvasVersion
            val slotVer = node.canvasSlotVersion
            if (appliedDrawingVersion[0] != drawVer) {
                appliedDrawingVersion[0] = drawVer
                val cmds = node.canvasCommands
                val objs = node.canvasObjects
                if (cmds != null && objs != null) {
                    handle.setDrawing(cmds, objs)
                }
                for ((slot, value) in node.canvasSlots) {
                    handle.setSlot(slot, value)
                }
                appliedSlotVersion[0] = slotVer
            } else if (appliedSlotVersion[0] != slotVer) {
                appliedSlotVersion[0] = slotVer
                for ((slot, value) in node.canvasSlots) {
                    handle.setSlot(slot, value)
                }
            }
            if (!handle.isEmpty()) {
                val wPx = size.width.roundToInt()
                val hPx = size.height.roundToInt()
                if (wPx > 0 && hPx > 0) {
                    drawIntoCanvas { canvas ->
                        handle.paint(canvas.nativeCanvas, wPx, hPx, density)
                    }
                }
            }
        }
        if (node.children.isNotEmpty()) {
            RenderBoxChildren(
                session = session,
                node = node,
                modifier = Modifier.fillMaxSize(),
                pointerEventsBlocked = pointerEventsBlocked,
                inFrostedGlassContext = inFrostedGlassContext,
            )
        }
    }
}

/**
 * Draws the exact `android.text.StaticLayout` prepared by `TextLayouts.java` onto Compose's native
 * canvas — guaranteeing 100% identical glyph wrapping, CJK fallback, and baselines to Taffy!
 */
@Composable
private fun RenderTextNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
    selfA11yBlocked: Boolean = pointerEventsBlocked,
    inFrostedGlassContext: Boolean = false,
) {
    val textData = node.text
    val density = LocalDensity.current.density
    val anim = node.animated
    val androidLayout = textData?.layout as? Layout
    val explicitA11yLabel = node.accessibilityLabelOverride ?: node.viewProps?.accessibilityLabel
    val semanticText = resolveTextSemanticsContent(
        rawText = androidLayout?.text?.toString(),
        pointerEventsBlocked = selfA11yBlocked,
        explicitAccessibilityLabel = explicitA11yLabel,
    )
    val textModifier = if (semanticText != null) {
        modifier.semantics { text = AnnotatedString(semanticText) }
    } else {
        modifier
    }
    Box(modifier = textModifier) {
        if (textData != null && androidLayout != null) {
            val overrideColor = when {
                anim.has(12) -> anim.textColorArgb
                textData.hasUniformColor -> textData.uniformColorArgb
                else -> null
            }
            val frostedLayoutResult = remember(androidLayout, overrideColor, inFrostedGlassContext) {
                if (inFrostedGlassContext) {
                    resolveFrostedTextLayout(androidLayout, overrideColor)
                } else {
                    null
                }
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    nc.save()
                    nc.translate(textData.xDp * density, textData.yDp * density)
                    val layoutToDraw = frostedLayoutResult?.layout ?: androidLayout
                    val paint = layoutToDraw.paint
                    val prevColor = paint.color
                    val baseColor = overrideColor ?: prevColor
                    val frostedStyle = if (inFrostedGlassContext) {
                        resolveFrostedGlassTextPaintStyle(baseColor)
                    } else {
                        null
                    }
                    val effectiveColor = frostedStyle?.colorArgb ?: baseColor
                    val appliedShadow = if (inFrostedGlassContext) {
                        frostedLayoutResult?.applyEtchedShadow ?: (frostedStyle?.applyEtchedShadow == true)
                    } else {
                        false
                    }
                    if (effectiveColor != prevColor) {
                        paint.color = effectiveColor
                    }
                    if (appliedShadow) {
                        paint.setShadowLayer(
                            FROSTED_TEXT_ETCHED_SHADOW_RADIUS_DP * density,
                            0f,
                            FROSTED_TEXT_ETCHED_SHADOW_DY_DP * density,
                            FROSTED_TEXT_ETCHED_SHADOW_COLOR_ARGB,
                        )
                    }
                    try {
                        layoutToDraw.draw(nc)
                    } finally {
                        if (appliedShadow) {
                            paint.clearShadowLayer()
                        }
                        if (effectiveColor != prevColor) {
                            paint.color = prevColor
                        }
                        nc.restore()
                    }
                }
            }
        }
        if (node.children.isNotEmpty()) {
            RenderBoxChildren(
                session = session,
                node = node,
                modifier = Modifier.fillMaxSize(),
                pointerEventsBlocked = pointerEventsBlocked,
                inFrostedGlassContext = inFrostedGlassContext,
            )
        }
    }
}

@Composable
private fun RenderImageNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
    selfA11yBlocked: Boolean = pointerEventsBlocked,
    inFrostedGlassContext: Boolean = false,
) {
    val img = node.image
    val uri = img?.uri
    val density = LocalDensity.current.density
    val maxDimPx = max(node.frame.widthDp, node.frame.heightDp).times(density).roundToInt().coerceAtLeast(128)
    var bitmap by remember(uri, maxDimPx) {
        mutableStateOf<ImageBitmap?>(uri?.let { session.imageLoader.getCached(it, maxDimPx) })
    }

    LaunchedEffect(node.id, uri, maxDimPx) {
        if (uri.isNullOrEmpty()) {
            bitmap = null
            return@LaunchedEffect
        }
        val loaded = session.imageLoader.load(uri, maxDimPx, density)
        bitmap = loaded
        val wantsLoad = (node.eventsLow and (1L shl SpatialJniBridge.EVENT_LOAD)) != 0L
        val wantsError = (node.eventsLow and (1L shl SpatialJniBridge.EVENT_ERROR)) != 0L
        val wantsLoadEnd = (node.eventsLow and (1L shl SpatialJniBridge.EVENT_LOAD_END)) != 0L
        if (loaded != null) {
            SpatialJniBridge.dispatchImageLoad(
                session.nshView,
                node.id,
                loaded.width.toFloat(),
                loaded.height.toFloat(),
                wantsLoad,
                wantsLoadEnd,
            )
        } else {
            SpatialJniBridge.dispatchImageError(
                session.nshView,
                node.id,
                "Failed to decode image",
                wantsError,
                wantsLoadEnd,
            )
        }
    }

    val scale = when (img?.resizeMode ?: 0) {
        1 -> ContentScale.Fit        // Contain
        2 -> ContentScale.FillBounds // Stretch
        4 -> ContentScale.Inside     // Center
        else -> ContentScale.Crop    // Cover (default)
    }

    val tintFilter = node.style?.tintArgb?.takeIf { (it ushr 24) != 0 }?.let { ColorFilter.tint(Color(it)) }

    Box(modifier = modifier) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = if (selfA11yBlocked) null else (node.accessibilityLabelOverride ?: node.viewProps?.accessibilityLabel),
                contentScale = scale,
                colorFilter = tintFilter,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (node.children.isNotEmpty()) {
            RenderBoxChildren(
                session = session,
                node = node,
                modifier = Modifier.fillMaxSize(),
                pointerEventsBlocked = pointerEventsBlocked,
                inFrostedGlassContext = inFrostedGlassContext,
            )
        }
    }
}

/**
 * Scrollable viewport supporting NSH content culling (`Native.SCROLL`, `LOAD_MORE`, programmatic `scrollTo`).
 */
@Composable
private fun RenderScrollNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
    inFrostedGlassContext: Boolean = false,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current.density
    val horizontal = node.scrollHorizontal
    val enabled = node.scrollBehavior?.scrollEnabled ?: true

    val contentW = max(node.scrollContentWidthDp, node.frame.widthDp).coerceAtLeast(0f)
    val contentH = max(node.scrollContentHeightDp, node.frame.heightDp).coerceAtLeast(0f)

    val latestFrameH by rememberUpdatedState(node.frame.heightDp)
    val latestEventsLow by rememberUpdatedState(node.eventsLow)

    // Programmatic scroll (`scrollTo` / `scrollBy`) — waits briefly if layout hasn't grown maxValue yet.
    val trigger = node.scrollTargetTrigger
    var appliedTrigger by remember(node.id) { mutableIntStateOf(0) }
    LaunchedEffect(node.id, trigger, horizontal, density) {
        if (trigger == 0 || trigger == appliedTrigger) return@LaunchedEffect
        appliedTrigger = trigger
        val targetPx = ((if (horizontal) node.scrollTargetXDp else node.scrollTargetYDp) * density)
            .roundToInt()
            .coerceAtLeast(0)
        if (targetPx > scrollState.maxValue) {
            withTimeoutOrNull(250L) {
                snapshotFlow { scrollState.maxValue }.first { it >= targetPx }
            }
        }
        val clamped = targetPx.coerceAtMost(scrollState.maxValue)
        if (node.scrollTargetAnimated) scrollState.animateScrollTo(clamped)
        else scrollState.scrollTo(clamped)
        // Ensure JS receives the final offset and scroll-end signal cleanly after programmatic scroll.
        val finalDp = scrollState.value / density
        SpatialJniBridge.dispatchScroll(
            session.nshView,
            node.id,
            if (horizontal) finalDp else 0f,
            if (horizontal) 0f else finalDp,
        )
        SpatialJniBridge.dispatchScrollEnded(session.nshView, node.id)
    }

    // Report live scroll offset back to `nsh-core` so virtualized `<List>` updates visible cells!
    LaunchedEffect(node.id, horizontal, density) {
        var lastDispatchedPx = -1
        var wasInProgress = false
        snapshotFlow { scrollState.value to scrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (pxVal, inProgress) ->
                if (pxVal != lastDispatchedPx && (lastDispatchedPx >= 0 || pxVal > 0 || inProgress)) {
                    lastDispatchedPx = pxVal
                    val offsetDp = pxVal / density
                    val xDp = if (horizontal) offsetDp else 0f
                    val yDp = if (horizontal) 0f else offsetDp
                    SpatialJniBridge.dispatchScroll(session.nshView, node.id, xDp, yDp)
                    val maxPx = scrollState.maxValue
                    if (maxPx > 0 && pxVal >= maxPx - (latestFrameH * density * 0.5f).roundToInt()) {
                        if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_LOAD_MORE)) != 0L) {
                            SpatialJniBridge.dispatchEvent(session.nshView, node.id, SpatialJniBridge.EVENT_LOAD_MORE, 0f, 0f, 0)
                        }
                    }
                }
                if (inProgress && !wasInProgress) {
                    if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_SCROLL_DRAG_START)) != 0L) {
                        SpatialJniBridge.dispatchEvent(session.nshView, node.id, SpatialJniBridge.EVENT_SCROLL_DRAG_START, 0f, 0f, 0)
                    }
                } else if (!inProgress && wasInProgress) {
                    if ((latestEventsLow and (1L shl SpatialJniBridge.EVENT_SCROLL_DRAG_END)) != 0L) {
                        SpatialJniBridge.dispatchEvent(session.nshView, node.id, SpatialJniBridge.EVENT_SCROLL_DRAG_END, 0f, 0f, 0)
                    }
                    SpatialJniBridge.dispatchScrollEnded(session.nshView, node.id)
                }
                wasInProgress = inProgress
            }
    }

    val scrollMod = if (horizontal) {
        modifier.horizontalScroll(scrollState, enabled = enabled)
    } else {
        modifier.verticalScroll(scrollState, enabled = enabled)
    }

    Box(modifier = scrollMod) {
        RenderBoxChildren(
            session = session,
            node = node,
            modifier = Modifier.requiredSize(contentW.dp, contentH.dp),
            pointerEventsBlocked = pointerEventsBlocked,
            inFrostedGlassContext = inFrostedGlassContext,
        )
    }
}

@Composable
private fun RenderInputNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
    inFrostedGlassContext: Boolean = false,
) {
    val cfg = node.inputConfig
    var localText by remember(node.id) { mutableStateOf(node.inputValue) }
    var editCounter by remember(node.id) { mutableStateOf(node.inputEventCount) }
    val focusRequester = remember(node.id) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var autoFocused by remember(node.id) { mutableStateOf(false) }

    LaunchedEffect(node.inputValue, node.inputEventCount) {
        if (node.inputEventCount >= editCounter && node.inputValue != localText) {
            localText = node.inputValue
        }
    }

    LaunchedEffect(node.id, cfg?.autoFocus) {
        if (cfg?.autoFocus == true && !autoFocused && !pointerEventsBlocked) {
            autoFocused = true
            runCatching { focusRequester.requestFocus() }
        }
    }

    val focusTrigger = node.focusTrigger
    var appliedFocusTrigger by remember(node.id) { mutableIntStateOf(0) }
    LaunchedEffect(node.id, focusTrigger) {
        if (focusTrigger != 0 && focusTrigger != appliedFocusTrigger) {
            appliedFocusTrigger = focusTrigger
            runCatching { focusRequester.requestFocus() }
        }
    }

    val blurTrigger = node.blurTrigger
    var appliedBlurTrigger by remember(node.id) { mutableIntStateOf(0) }
    LaunchedEffect(node.id, blurTrigger) {
        if (blurTrigger != 0 && blurTrigger != appliedBlurTrigger) {
            appliedBlurTrigger = blurTrigger
            runCatching { focusManager.clearFocus() }
        }
    }

    val inputPaintStyle = resolveFrostedInputPaintStyle(
        rawTextColorArgb = cfg?.textColorArgb,
        rawPlaceholderColorArgb = cfg?.placeholderColorArgb,
        inFrostedGlassContext = inFrostedGlassContext,
    )
    val textColor = Color(inputPaintStyle.textColorArgb)
    val etchedShadow = Shadow(
        color = Color(FROSTED_TEXT_ETCHED_SHADOW_COLOR_ARGB),
        offset = Offset(0f, 1.5f),
        blurRadius = 4f,
    )
    val fontSize = (cfg?.fontSizeSp ?: 16f).sp
    val weight = FontWeight((cfg?.fontWeight ?: 400).coerceIn(100, 900))
    val fontStyle = if (cfg?.italic == true) FontStyle.Italic else FontStyle.Normal

    BasicTextField(
        value = localText,
        onValueChange = { next ->
            val limited = if (cfg != null && cfg.maxLength > 0 && next.length > cfg.maxLength) {
                next.take(cfg.maxLength)
            } else next
            localText = limited
            node.inputValue = limited
            editCounter += 1
            SpatialJniBridge.dispatchChangeText(session.nshView, node.id, limited, editCounter)
        },
        enabled = (cfg?.editable ?: true) && !pointerEventsBlocked,
        singleLine = !(cfg?.multiline ?: false),
        textStyle = TextStyle(
            color = textColor,
            fontSize = fontSize,
            fontWeight = weight,
            fontStyle = fontStyle,
            shadow = if (inputPaintStyle.textApplyEtchedShadow) etchedShadow else null,
        ),
        cursorBrush = SolidColor(textColor),
        visualTransformation = if (cfg?.secure == true) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            imeAction = if (cfg?.multiline == true) ImeAction.Default else ImeAction.Done
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                SpatialJniBridge.dispatchTextEvent(
                    session.nshView,
                    node.id,
                    SpatialJniBridge.EVENT_SUBMIT_EDITING,
                    localText,
                    editCounter,
                )
            }
        ),
        modifier = modifier
            .focusRequester(focusRequester)
            .onFocusChanged { st ->
                val kind = if (st.isFocused) SpatialJniBridge.EVENT_FOCUS else SpatialJniBridge.EVENT_BLUR
                SpatialJniBridge.dispatchEvent(session.nshView, node.id, kind, 0f, 0f, 0)
            },
        decorationBox = { inner ->
            Box(modifier = Modifier.fillMaxSize()) {
                if (localText.isEmpty() && !cfg?.placeholder.isNullOrEmpty()) {
                    val phColor = Color(inputPaintStyle.placeholderColorArgb)
                    androidx.compose.foundation.text.BasicText(
                        text = cfg?.placeholder ?: "",
                        style = TextStyle(
                            color = phColor,
                            fontSize = fontSize,
                            shadow = if (inputPaintStyle.placeholderApplyEtchedShadow) etchedShadow else null,
                        ),
                    )
                }
                inner()
            }
        }
    )
}

/** Stack navigator container: renders the top active screen in `node.children`. */
@Composable
private fun RenderStackNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    isFrostedGlassWindow: Boolean = false,
    windowWidthDp: Float = 0f,
    windowHeightDp: Float = 0f,
    pointerEventsBlocked: Boolean = false,
    glassRootTinted: Boolean = false,
    inFrostedGlassContext: Boolean = isFrostedGlassWindow,
) {
    val screens = node.children.toList()
    Box(modifier = modifier) {
        val topId = screens.lastOrNull()
        if (topId != null) {
            val screenNode = session.tree.observableNodes[topId]
            if (screenNode != null) {
                key(screenNode.id) {
                    ComposeNodeSubtree(
                        session = session,
                        node = screenNode,
                        isWindowRoot = true,
                        isFrostedGlassWindow = isFrostedGlassWindow,
                        windowWidthDp = windowWidthDp,
                        windowHeightDp = windowHeightDp,
                        pointerEventsBlocked = pointerEventsBlocked,
                        glassRootTinted = glassRootTinted,
                        inFrostedGlassContext = inFrostedGlassContext,
                    )
                }
            }
        }
    }
}

/**
 * Android View wrapper that strictly enforces CSS/NSH `pointerEvents: "none"` on embedded
 * `AndroidView` surfaces (such as `CardPreviewSurface` inline preview `TextureView`s) so native
 * views inside non-interactive overlays NEVER swallow gaze/pinch/touch clicks on parent cards.
 */
private class PointerPassthroughFrameLayout(context: Context) : FrameLayout(context) {
    var blockPointerEvents: Boolean = false

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (blockPointerEvents) return false
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchHoverEvent(event: MotionEvent?): Boolean {
        if (blockPointerEvents) return false
        return super.dispatchHoverEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent?): Boolean {
        if (blockPointerEvents) return false
        return super.dispatchGenericMotionEvent(event)
    }
}

/**
 * Renders either a first-class `@Composable` spatial component ([ComposeComponentFactory]) or a
 * registered `NshComponent` (`android.view.View`) via `AndroidView`.
 */
@Composable
private fun RenderComponentNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    pointerEventsBlocked: Boolean = false,
) {
    val name = node.componentName
    if (name.isNullOrEmpty()) {
        Box(modifier = modifier)
        return
    }
    val composeFactory = session.findComposeComponent(name)
    if (composeFactory != null) {
        Box(modifier = modifier) {
            composeFactory.Render(
                node = node,
                emit = { event, payload -> session.emitComponentEvent(node.id, event, payload) },
                reportSize = { w, h -> session.reportComponentSize(node.id, w, h) },
            )
        }
        return
    }

    val legacy = remember(node.id, name) { session.getOrCreateLegacyComponent(node.id, name) }
    val propsSnapshot = node.componentProps.toMap()
    LaunchedEffect(legacy, propsSnapshot) {
        if (legacy != null) {
            for ((k, v) in propsSnapshot) {
                legacy.setProp(k, v)
            }
        }
    }
    DisposableEffect(node.id, name) {
        onDispose { session.releaseLegacyComponent(node.id) }
    }

    if (legacy != null) {
        AndroidView(
            factory = { ctx ->
                PointerPassthroughFrameLayout(ctx).apply {
                    blockPointerEvents = pointerEventsBlocked
                    val child = legacy.view()
                    (child.parent as? android.view.ViewGroup)?.removeView(child)
                    addView(
                        child,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                        ),
                    )
                }
            },
            update = { wrapper ->
                wrapper.blockPointerEvents = pointerEventsBlocked
                wrapper.isClickable = !pointerEventsBlocked
                wrapper.isFocusable = !pointerEventsBlocked
            },
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier)
    }
}

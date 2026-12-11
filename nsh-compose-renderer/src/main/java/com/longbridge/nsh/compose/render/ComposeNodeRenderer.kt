package com.longbridge.nsh.compose.render

import android.text.Layout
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.longbridge.nsh.SpatialJniBridge
import com.longbridge.nsh.compose.protocol.NodeKinds
import com.longbridge.nsh.compose.protocol.PointerEventsMode
import com.longbridge.nsh.compose.tree.NodeState
import com.longbridge.nsh.compose.tree.NodeTree
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders an NSH window root (`rootNodeId`) natively in Jetpack Compose, reporting live window
 * bounds back to Taffy (`Native.resize` / `Native.rootSize`) and delegating spatial decorations
 * (gaze hover, Z-axis pop-out, frosted glass) through [LocalSpatialDecorator].
 */
@Composable
fun NshWindowRootSurface(
    session: ComposeEngineSession,
    rootNodeId: Int = NodeTree.ROOT_ID,
    isFrostedGlassWindow: Boolean = true,
    modifier: Modifier = Modifier,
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
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ComposeNodeSubtree(
    session: ComposeEngineSession,
    node: NodeState,
    isWindowRoot: Boolean = false,
    isFrostedGlassWindow: Boolean = false,
    windowWidthDp: Float = 0f,
    windowHeightDp: Float = 0f,
) {
    val style = node.style
    if (style?.hidden == true) return

    val frame = node.frame
    val density = LocalDensity.current
    val decorator = LocalSpatialDecorator.current

    val radii = style?.cornerRadiiDp
    val maxRadius = radii?.maxOrNull() ?: 0f
    val shape = if (radii != null && maxRadius > 0f) {
        RoundedCornerShape(
            topStart = radii[0].coerceAtLeast(0f).dp,
            topEnd = radii[1].coerceAtLeast(0f).dp,
            bottomEnd = radii[2].coerceAtLeast(0f).dp,
            bottomStart = radii[3].coerceAtLeast(0f).dp,
        )
    } else {
        RectangleShape
    }

    val interactionSource = remember(node.id) { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    LaunchedEffect(node.id, isPressed) {
        // STATE_PRESSED = 1
        if ((node.trackedStates and 1) != 0) {
            SpatialJniBridge.dispatchStates(session.nshView, node.id, if (isPressed) 1 else 0)
        }
        val pressInBit = 1L shl SpatialJniBridge.EVENT_PRESS_IN
        val pressOutBit = 1L shl SpatialJniBridge.EVENT_PRESS_OUT
        if (isPressed && (node.eventsLow and pressInBit) != 0L) {
            SpatialJniBridge.dispatchPress(session.nshView, node.id, SpatialJniBridge.EVENT_PRESS_IN, 0f, 0f, 0f, 0f)
        } else if (!isPressed && (node.eventsLow and pressOutBit) != 0L) {
            SpatialJniBridge.dispatchPress(session.nshView, node.id, SpatialJniBridge.EVENT_PRESS_OUT, 0f, 0f, 0f, 0f)
        }
    }

    var mod: Modifier = if (isWindowRoot) {
        Modifier.fillMaxSize()
    } else {
        Modifier.size(
            width = frame.widthDp.coerceAtLeast(0f).dp,
            height = frame.heightDp.coerceAtLeast(0f).dp,
        )
    }

    // Spatial elevation, backdrop material, and gaze hover via vendor-neutral SPI
    mod = decorator.decorateNode(
        modifier = mod,
        node = node,
        isHoveredOrPressed = isPressed,
        isRootOfGlassWindow = isWindowRoot && isFrostedGlassWindow,
    )

    if (node.isInteractive && node.pointerEvents != PointerEventsMode.NONE) {
        mod = decorator.decorateInteractive(mod, node, maxRadius)
    }

    // Draw-phase animated transforms & opacity (`Native.afterBatch` / `Native.tick`) — zero recomposition!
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

    if (style?.clipOverflow == true || maxRadius > 0f) {
        mod = mod.clip(shape)
    }

    // Background fill: on a frosted-glass spatial window, full-bleed opaque dark app backdrops
    // (such as root `<Screen>` / `<AppShell>` wrappers) become translucent smoked glass so PICO OS 6's
    // native `WindowContainer` passthrough blur shines through while keeping high text contrast!
    val isFullWindowWrapper = isFrostedGlassWindow && (
        isWindowRoot || (
            windowWidthDp > 0f && windowHeightDp > 0f &&
                frame.widthDp >= windowWidthDp * 0.96f &&
                frame.heightDp >= windowHeightDp * 0.96f
            )
        )
    val rawBg = if (anim.has(7)) anim.fillArgb else (style?.backgroundArgb ?: 0)
    if ((rawBg ushr 24) != 0) {
        val r = (rawBg ushr 16) and 0xFF
        val g = (rawBg ushr 8) and 0xFF
        val b = rawBg and 0xFF
        val isDarkOpaque = (rawBg ushr 24) >= 0xE8 && r <= 0x2C && g <= 0x30 && b <= 0x3C
        val bgColor = if (isFullWindowWrapper && isDarkOpaque) {
            Color(rawBg).copy(alpha = 0.56f)
        } else {
            Color(rawBg)
        }
        mod = mod.background(bgColor, shape)
    }

    // Border
    val bw = style?.borderWidthsDp?.maxOrNull() ?: 0f
    val bc = if (anim.has(11)) anim.borderColorArgb else (style?.borderColorsArgb?.firstOrNull { (it ushr 24) != 0 } ?: 0)
    if (bw > 0f && (bc ushr 24) != 0) {
        mod = mod.border(bw.dp, Color(bc), shape)
    }

    // Accessibility & test tags
    val a11yLabel = node.accessibilityLabelOverride ?: node.viewProps?.accessibilityLabel
    if (!a11yLabel.isNullOrEmpty()) {
        mod = mod.semantics { contentDescription = a11yLabel }
    }
    node.testId?.takeIf { it.isNotEmpty() }?.let { tag ->
        mod = mod.testTag(tag)
    }

    // Pointer interaction (`PRESS`, `LONG_PRESS`)
    if (node.isInteractive && node.pointerEvents != PointerEventsMode.NONE) {
        val wantsLongPress = (node.eventsLow and (1L shl SpatialJniBridge.EVENT_LONG_PRESS)) != 0L
        mod = mod.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = {
                SpatialJniBridge.dispatchPress(
                    session.nshView,
                    node.id,
                    SpatialJniBridge.EVENT_PRESS,
                    frame.widthDp * 0.5f,
                    frame.heightDp * 0.5f,
                    frame.xDp + frame.widthDp * 0.5f,
                    frame.yDp + frame.heightDp * 0.5f,
                )
            },
            onLongClick = if (wantsLongPress) {
                {
                    SpatialJniBridge.dispatchPress(
                        session.nshView,
                        node.id,
                        SpatialJniBridge.EVENT_LONG_PRESS,
                        frame.widthDp * 0.5f,
                        frame.heightDp * 0.5f,
                        frame.xDp + frame.widthDp * 0.5f,
                        frame.yDp + frame.heightDp * 0.5f,
                    )
                }
            } else null,
        )
    }

    when (node.kind) {
        NodeKinds.TEXT -> RenderTextNode(session, node, mod)
        NodeKinds.IMAGE -> RenderImageNode(session, node, mod)
        NodeKinds.SCROLL -> RenderScrollNode(session, node, mod)
        NodeKinds.INPUT -> RenderInputNode(session, node, mod)
        NodeKinds.STACK -> RenderStackNode(session, node, mod, isFrostedGlassWindow, windowWidthDp, windowHeightDp)
        NodeKinds.COMPONENT -> RenderComponentNode(session, node, mod)
        else -> RenderBoxChildren(
            session = session,
            node = node,
            modifier = mod,
            propagateGlassBackdrop = isFullWindowWrapper,
            windowWidthDp = windowWidthDp,
            windowHeightDp = windowHeightDp,
        )
    }
}

/** Places children at exact Rust/Taffy `dp` coordinates (`x, y, width, height`). */
@Composable
private fun RenderBoxChildren(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
    propagateGlassBackdrop: Boolean = false,
    windowWidthDp: Float = 0f,
    windowHeightDp: Float = 0f,
) {
    val childIds = node.children.toList()
    if (childIds.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val childNodes = childIds.mapNotNull { session.tree.observableNodes[it] }
    Layout(
        modifier = modifier,
        content = {
            for (child in childNodes) {
                key(child.id) {
                    ComposeNodeSubtree(
                        session = session,
                        node = child,
                        isFrostedGlassWindow = propagateGlassBackdrop,
                        windowWidthDp = windowWidthDp,
                        windowHeightDp = windowHeightDp,
                    )
                }
            }
        }
    ) { measurables, constraints ->
        val placeables = measurables.mapIndexed { index, measurable ->
            val cf = childNodes[index].frame
            val cw = (cf.widthDp.coerceAtLeast(0f).dp.toPx()).roundToInt()
            val ch = (cf.heightDp.coerceAtLeast(0f).dp.toPx()).roundToInt()
            measurable.measure(Constraints.fixed(cw, ch))
        }
        val selfW = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
        val selfH = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        layout(selfW, selfH) {
            placeables.forEachIndexed { index, placeable ->
                val cf = childNodes[index].frame
                placeable.place(
                    x = (cf.xDp.dp.toPx()).roundToInt(),
                    y = (cf.yDp.dp.toPx()).roundToInt(),
                )
            }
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
) {
    val textData = node.text
    val density = LocalDensity.current.density
    val anim = node.animated
    Box(modifier = modifier) {
        if (textData != null && textData.layout is Layout) {
            val androidLayout = textData.layout
            val overrideColor = when {
                anim.has(12) -> anim.textColorArgb
                textData.hasUniformColor -> textData.uniformColorArgb
                else -> null
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    nc.save()
                    nc.translate(textData.xDp * density, textData.yDp * density)
                    if (overrideColor != null) {
                        androidLayout.paint.color = overrideColor
                    }
                    androidLayout.draw(nc)
                    nc.restore()
                }
            }
        }
        if (node.children.isNotEmpty()) {
            RenderBoxChildren(session, node, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun RenderImageNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
) {
    val img = node.image
    val uri = img?.uri
    val density = LocalDensity.current.density
    var bitmap by remember(uri) {
        mutableStateOf<ImageBitmap?>(uri?.let { session.imageLoader.getCached(it) })
    }
    val maxDimPx = max(node.frame.widthDp, node.frame.heightDp).times(density).roundToInt().coerceAtLeast(128)

    LaunchedEffect(node.id, uri, maxDimPx) {
        if (uri.isNullOrEmpty()) {
            bitmap = null
            return@LaunchedEffect
        }
        val loaded = session.imageLoader.load(uri, maxDimPx, density)
        bitmap = loaded
        if (loaded != null) {
            if ((node.eventsLow and (1L shl SpatialJniBridge.EVENT_LOAD)) != 0L) {
                SpatialJniBridge.dispatchEventMap(
                    session.nshView,
                    node.id,
                    SpatialJniBridge.EVENT_LOAD,
                    arrayOf("width", "height"),
                    arrayOf<Any?>(loaded.width.toDouble(), loaded.height.toDouble()),
                )
            }
        } else if ((node.eventsLow and (1L shl SpatialJniBridge.EVENT_ERROR)) != 0L) {
            SpatialJniBridge.dispatchEventMap(
                session.nshView,
                node.id,
                SpatialJniBridge.EVENT_ERROR,
                arrayOf("error"),
                arrayOf<Any?>("Failed to decode image"),
            )
        }
    }

    val scale = when (img?.resizeMode ?: 0) {
        1 -> ContentScale.Fit      // Contain
        2 -> ContentScale.FillBounds // Stretch
        4 -> ContentScale.Inside   // Center
        else -> ContentScale.Crop  // Cover (default)
    }

    Box(modifier = modifier) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = node.viewProps?.accessibilityLabel,
                contentScale = scale,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (node.children.isNotEmpty()) {
            RenderBoxChildren(session, node, Modifier.fillMaxSize())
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
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current.density
    val horizontal = node.scrollHorizontal
    val enabled = node.scrollBehavior?.scrollEnabled ?: true

    val contentW = max(node.scrollContentWidthDp, node.frame.widthDp).coerceAtLeast(0f)
    val contentH = max(node.scrollContentHeightDp, node.frame.heightDp).coerceAtLeast(0f)

    // Programmatic scroll (`scrollTo` / `scrollBy`)
    val trigger = node.scrollTargetTrigger
    LaunchedEffect(node.id, trigger) {
        if (trigger == 0) return@LaunchedEffect
        val targetPx = ((if (horizontal) node.scrollTargetXDp else node.scrollTargetYDp) * density)
            .roundToInt()
            .coerceAtLeast(0)
        if (node.scrollTargetAnimated) scrollState.animateScrollTo(targetPx)
        else scrollState.scrollTo(targetPx)
    }

    // Report live scroll offset back to `nsh-core` so virtualized `<List>` updates visible cells!
    LaunchedEffect(node.id, horizontal, density, contentW, contentH, node.frame.widthDp, node.frame.heightDp) {
        snapshotFlow { scrollState.value to scrollState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (pxVal, inProgress) ->
                val offsetDp = pxVal / density
                val xDp = if (horizontal) offsetDp else 0f
                val yDp = if (horizontal) 0f else offsetDp
                SpatialJniBridge.dispatchScroll(
                    session.nshView,
                    node.id,
                    xDp,
                    yDp,
                )
                val maxPx = scrollState.maxValue
                if (maxPx > 0 && pxVal >= maxPx - (node.frame.heightDp * density * 0.5f).roundToInt()) {
                    if ((node.eventsLow and (1L shl SpatialJniBridge.EVENT_LOAD_MORE)) != 0L) {
                        SpatialJniBridge.dispatchEvent(session.nshView, node.id, SpatialJniBridge.EVENT_LOAD_MORE, 0f, 0f, 0)
                    }
                }
                if (!inProgress) {
                    SpatialJniBridge.dispatchScrollEnded(session.nshView, node.id)
                }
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
        )
    }
}

@Composable
private fun RenderInputNode(
    session: ComposeEngineSession,
    node: NodeState,
    modifier: Modifier,
) {
    val cfg = node.inputConfig
    var localText by remember(node.id) { mutableStateOf(node.inputValue) }
    var editCounter by remember(node.id) { mutableStateOf(node.inputEventCount) }

    LaunchedEffect(node.inputValue, node.inputEventCount) {
        if (node.inputEventCount >= editCounter && node.inputValue != localText) {
            localText = node.inputValue
        }
    }

    val textColor = cfg?.textColorArgb?.let { Color(it) } ?: Color.White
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
        enabled = cfg?.editable ?: true,
        singleLine = !(cfg?.multiline ?: false),
        textStyle = TextStyle(
            color = textColor,
            fontSize = fontSize,
            fontWeight = weight,
            fontStyle = fontStyle,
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
        modifier = modifier.onFocusChanged { st ->
            val kind = if (st.isFocused) SpatialJniBridge.EVENT_FOCUS else SpatialJniBridge.EVENT_BLUR
            SpatialJniBridge.dispatchEvent(session.nshView, node.id, kind, 0f, 0f, 0)
        },
        decorationBox = { inner ->
            Box(modifier = Modifier.fillMaxSize()) {
                if (localText.isEmpty() && !cfg?.placeholder.isNullOrEmpty()) {
                    val phColor = cfg?.placeholderColorArgb?.let { Color(it) } ?: textColor.copy(alpha = 0.45f)
                    androidx.compose.foundation.text.BasicText(
                        text = cfg?.placeholder ?: "",
                        style = TextStyle(color = phColor, fontSize = fontSize),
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
                    )
                }
            }
        }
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
            factory = { legacy.view() },
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier)
    }
}

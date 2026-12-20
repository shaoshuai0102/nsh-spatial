package com.longbridge.nsh.compose.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

enum class NshProtocolVersion {
    /** Official `longbridge/nsh` v0.8.1 binary batch layout. */
    V0_8_1,
    /** Official `longbridge/nsh` v0.9.0 binary batch layout (legacy default). */
    V0_9_0,
    /** Official `longbridge/nsh` v0.10.1 binary batch layout. */
    V0_10_1,
}

/**
 * Pure-Kotlin binary mount-batch decoder matching `crates/nsh-platform-android/src/encode.rs` (v0.8.1, v0.9.0 and v0.10.1).
 *
 * Every opcode consumes the exact byte count written by `encode.rs` so the stream stays aligned
 * across arbitrary production apps, while remaining 100% JVM-unit-testable with zero Android UI deps.
 */
object BatchDecoder {

    fun decode(
        bytes: ByteArray,
        objects: Array<Any?>,
        seq: Long,
        consumer: BatchConsumer,
        version: NshProtocolVersion = NshProtocolVersion.V0_9_0,
    ) {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        while (b.hasRemaining()) {
            when (val op = b.int) {
                MountOpcodes.CREATE -> consumer.onCreate(b.int, b.int)
                MountOpcodes.INSERT -> consumer.onInsert(b.int, b.int, b.int)
                MountOpcodes.REMOVE -> consumer.onRemove(b.int)
                MountOpcodes.DELETE -> consumer.onDelete(b.int)
                MountOpcodes.FRAME -> consumer.onFrame(b.int, b.float, b.float, b.float, b.float)
                MountOpcodes.VIEW_STYLE -> decodeStyle(b, consumer, version)
                MountOpcodes.TEXT -> decodeText(b, objects, consumer)
                MountOpcodes.EVENTS -> {
                    val id = b.int
                    val low = (b.int.toLong() and 0xffffffffL) or (b.int.toLong() shl 32)
                    val high = (b.int.toLong() and 0xffffffffL) or (b.int.toLong() shl 32)
                    consumer.onEvents(id, low, high)
                }
                MountOpcodes.IMAGE -> decodeImage(b, objects, consumer, version)
                MountOpcodes.SCROLL_CONFIG -> {
                    consumer.onScrollConfig(b.int, b.int != 0, b.int != 0, b.int, b.int != 0)
                }
                MountOpcodes.OVERFLOW -> {
                    consumer.onOverflow(b.int, b.int != 0, b.float, b.float, b.float, b.float)
                }
                MountOpcodes.TRACK_STATES -> consumer.onTrackStates(b.int, b.int)
                MountOpcodes.CANVAS -> {
                    val id = b.int
                    val words = b.int
                    val code = IntArray(words)
                    b.asIntBuffer().get(code)
                    b.position(b.position() + words * 4)
                    consumer.onCanvas(id, code, objects)
                }
                MountOpcodes.APPEARANCE -> consumer.onAppearance(b.int)
                MountOpcodes.LAYOUT_DIRECTION -> consumer.onLayoutDirection(b.int != 0)
                MountOpcodes.SCROLL_BEHAVIOR -> decodeScrollBehavior(b, consumer, version)
                MountOpcodes.SCROLL_CONTENT -> consumer.onScrollContent(b.int, b.float, b.float)
                MountOpcodes.SCROLL_BY -> consumer.onScrollBy(b.int, b.float, b.float)
                MountOpcodes.REFRESHING -> consumer.onRefreshing(b.int, b.int != 0)
                MountOpcodes.DYNAMIC -> consumer.onDynamicReset(b.int, seq)
                MountOpcodes.GESTURES -> {
                    val id = b.int
                    b.int // pan values handled by native animator
                    consumer.onGestures(id, b.int, b.int != 0, b.int != 0)
                }
                MountOpcodes.VIEW_PROPS -> decodeViewProps(b, objects, consumer, version)
                MountOpcodes.ACCESSIBILITY_LABEL -> {
                    consumer.onAccessibilityLabel(b.int, optObjString(objects, b.int))
                }
                MountOpcodes.SCREEN_CONFIG -> decodeScreenConfig(b, objects, consumer, version)
                MountOpcodes.NATIVE_PROPS -> skipNativeProps(b, objects)
                MountOpcodes.STICKY_CELLS -> {
                    val id = b.int
                    val n = b.int
                    val cells = IntArray(n)
                    val start = FloatArray(n)
                    val end = FloatArray(n)
                    for (i in 0 until n) {
                        cells[i] = b.int
                        start[i] = b.float
                        end[i] = b.float
                        if (version == NshProtocolVersion.V0_10_1) b.int // pinned, applied by the native animator
                    }
                    consumer.onStickyCells(id, cells, start, end)
                }
                MountOpcodes.MODAL_CONFIG -> {
                    consumer.onModalConfig(b.int, b.int, b.int, b.int != 0, b.int != 0)
                }
                MountOpcodes.LAYOUT_ANIMATION -> {
                    skipTransition(b)
                    skipTransition(b)
                    skipTransition(b)
                }
                MountOpcodes.INPUT -> decodeInput(b, objects, consumer)
                MountOpcodes.INPUT_VALUE -> {
                    val id = b.int
                    val text = (objects[b.int] as? String) ?: ""
                    val count = b.int
                    consumer.onInputValue(id, text, count)
                }
                MountOpcodes.INPUT_CONTENT -> {
                    consumer.onInputContent(b.int, b.float, b.float, b.float, b.float)
                }
                MountOpcodes.COMMAND -> decodeCommand(b, objects, seq, consumer, version)
                MountOpcodes.COMPONENT -> {
                    val id = b.int
                    val name = optObjString(objects, b.int) ?: ""
                    consumer.onComponent(id, name)
                }
                MountOpcodes.SHADER -> {
                    b.int; b.int; b.int; b.float; b.int
                }
                MountOpcodes.SHADER_TRANSITION -> {
                    b.int; b.float
                }
                MountOpcodes.SHADER_INPUT -> {
                    b.int
                }
                MountOpcodes.NAV_SHADER -> {
                    b.int; b.int
                }
                MountOpcodes.COMPONENT_PROP_SLOTS -> {
                    val id = b.int
                    val n = b.int
                    val names = Array(n) { optObjString(objects, b.int) ?: "" }
                    consumer.onComponentPropSlots(id, names, seq)
                }
                MountOpcodes.COMPONENT_PROPS -> {
                    val id = b.int
                    val count = b.int
                    val props = ArrayList<Pair<String, String?>>(count)
                    for (i in 0 until count) {
                        val name = optObjString(objects, b.int) ?: ""
                        val json = optObjString(objects, b.int)
                        props.add(name to json)
                    }
                    consumer.onComponentProps(id, props, seq)
                }
                MountOpcodes.GPU_VIEW -> {
                    if (version != NshProtocolVersion.V0_10_1) unknownOpcode(op, b)
                    b.int // node ID; the Compose backend does not present upstream GPU textures
                }
                else -> unknownOpcode(op, b)
            }
        }
        consumer.onBatchEnd(seq)
    }

    private fun unknownOpcode(op: Int, buffer: ByteBuffer): Nothing =
        throw IllegalStateException("nsh-compose: unknown mount opcode $op at offset ${buffer.position() - 4}")

    private fun decodeStyle(b: ByteBuffer, consumer: BatchConsumer, version: NshProtocolVersion) {
        val id = b.int
        val background = b.int
        val radii = floatArrayOf(b.float, b.float, b.float, b.float)
        val continuous = b.int != 0
        val borderWidths = floatArrayOf(b.float, b.float, b.float, b.float)
        val borderColors = intArrayOf(b.int, b.int, b.int, b.int)
        val borderStyle = b.int
        val opacity = b.float
        val overflow = b.int != 0
        val tx = b.float
        val ty = b.float
        val sx = b.float
        val sy = b.float
        val rotate = b.float
        val rotateX = b.float
        val rotateY = b.float
        val perspective = b.float
        val hasTint = b.int != 0
        val tintRaw = b.int
        val elevation = b.float
        b.int; b.float // originXFraction, originX
        b.int; b.float // originYFraction, originY
        b.int // backfaceHidden
        b.int // hasClip
        for (i in 0 until 12) b.float // clipPath

        // Effects (`Effects.java` `read`)
        val shadowCount = b.int
        var firstShadowBlur = 0f
        var firstShadowColor = 0
        for (i in 0 until shadowCount) {
            b.float; b.float // dx, dy
            val blur = b.float
            b.float // spread
            val color = b.int
            val inset = b.int != 0
            if (i == 0 && !inset) {
                firstShadowBlur = blur
                firstShadowColor = color
            }
        }
        val gradients = readGradients(b) // gradients
        skipGradients(b) // masks
        skipFilters(b) // filters
        val backdropBlurDp = readFiltersBlur(b) // backdrop
        b.int // blend
        b.float; b.int; b.int; b.float // outlineWidth, outlineColor, outlineStyle, outlineOffset
        val hidden = b.int != 0
        b.int // cursor
        b.int; b.float; b.float; b.int // transitionProps, duration, delay, spring
        for (i in 0 until 4) b.float // transitionEasing
        b.int; b.float; b.float // keyframes, animationDuration, animationDelay
        for (i in 0 until 4) b.float // animationEasing
        b.int // iterations
        val animationFrameRate = if (version == NshProtocolVersion.V0_10_1) b.float else 0f
        val glass = if (version == NshProtocolVersion.V0_10_1) {
            val effect = when (val value = b.int) {
                0 -> GlassEffect.NONE
                1 -> GlassEffect.REGULAR
                2 -> GlassEffect.CLEAR
                else -> error("nsh-compose: unknown glass effect $value on node $id")
            }
            val tint = optColor(b)
            val interactive = b.int != 0
            DecodedGlass(effect, tint, interactive)
        } else {
            DecodedGlass.None
        }

        consumer.onStyle(
            DecodedStyle(
                id = id,
                backgroundArgb = background,
                cornerRadiiDp = radii,
                continuousCorners = continuous,
                borderWidthsDp = borderWidths,
                borderColorsArgb = borderColors,
                borderStyle = borderStyle,
                opacity = opacity,
                clipOverflow = overflow,
                txDp = tx,
                tyDp = ty,
                scaleX = sx,
                scaleY = sy,
                rotateDeg = rotate,
                rotateXDeg = rotateX,
                rotateYDeg = rotateY,
                perspective = perspective,
                tintArgb = if (hasTint) tintRaw else null,
                elevationDp = elevation,
                hidden = hidden,
                backdropBlurDp = backdropBlurDp,
                boxShadowBlurDp = firstShadowBlur,
                boxShadowColorArgb = firstShadowColor,
                gradients = gradients,
                animationFrameRate = animationFrameRate,
                glass = glass,
            )
        )
    }

    private fun readGradients(b: ByteBuffer): List<DecodedGradient> {
        val count = b.int
        if (count <= 0) return emptyList()
        val list = ArrayList<DecodedGradient>(count)
        for (i in 0 until count) {
            val kind = b.int
            var angle = 0f
            var right = false
            var bottom = false
            var circle = false
            var size = 0
            var gx = 0.5f
            var gy = 0.5f
            when (kind) {
                0 -> {
                    angle = b.float
                    b.int
                    b.int
                }
                1 -> {
                    b.float
                    right = b.int != 0
                    bottom = b.int != 0
                }
                2 -> {
                    circle = b.int != 0
                    size = b.int
                    gx = b.float
                    gy = b.float
                }
                else -> {
                    angle = b.float
                    gx = b.float
                    gy = b.float
                }
            }
            val repeating = b.int != 0
            val rawStops = b.int
            val written = rawStops < 0
            val stops = abs(rawStops)
            val colors = IntArray(stops)
            val positions = FloatArray(stops)
            val units = if (written) IntArray(stops) else null
            val values = if (written) FloatArray(stops) else null
            for (k in 0 until stops) {
                colors[k] = b.int
                val v = b.float
                if (written) {
                    units!![k] = b.int
                    values!![k] = v
                } else {
                    positions[k] = v
                }
            }
            list.add(
                DecodedGradient(
                    kind = kind,
                    angle = angle,
                    right = right,
                    bottom = bottom,
                    circle = circle,
                    size = size,
                    x = gx,
                    y = gy,
                    repeating = repeating,
                    colors = colors,
                    positions = positions,
                    units = units,
                    values = values,
                )
            )
        }
        return list
    }

    private fun skipGradients(b: ByteBuffer) {
        val count = b.int
        for (i in 0 until count) {
            when (b.int) {
                0 -> { b.float; b.int; b.int }
                1 -> { b.float; b.int; b.int }
                2 -> { b.int; b.int; b.float; b.float }
                else -> { b.float; b.float; b.float }
            }
            b.int // repeating
            val rawStops = b.int
            val written = rawStops < 0
            val stops = abs(rawStops)
            for (k in 0 until stops) {
                b.int // color
                b.float // value / pos
                if (written) b.int // unit
            }
        }
    }

    private fun skipFilters(b: ByteBuffer) {
        readFiltersBlur(b)
    }

    private fun readFiltersBlur(b: ByteBuffer): Float {
        b.int // hasMatrix
        for (i in 0 until 20) b.float
        val blur = b.float
        b.int // hasShadow
        b.float; b.float; b.float; b.int // dx, dy, shadowBlur, shadowColor
        return blur
    }

    private fun decodeText(b: ByteBuffer, objects: Array<Any?>, consumer: BatchConsumer) {
        val id = b.int
        val layout = objects[b.int]
        val x = b.float; val y = b.float; val w = b.float; val h = b.float
        val links = b.int
        val linkRanges = IntArray(links * 3)
        val linkEvents = LongArray(links)
        for (i in 0 until links) {
            linkRanges[i * 3] = b.int
            linkRanges[i * 3 + 1] = b.int
            linkRanges[i * 3 + 2] = b.int
            linkEvents[i] = (b.int.toLong() and 0xffffffffL) or (b.int.toLong() shl 32)
            b.int; b.int
        }
        val selectable = b.int
        val selectionColor = optColor(b)
        val uniform = b.int != 0
        val uniformColor = b.int
        val copies = b.int
        for (i in 0 until copies) {
            b.int; b.int
        }
        consumer.onText(
            DecodedText(
                id = id,
                layout = layout,
                xDp = x,
                yDp = y,
                widthDp = w,
                heightDp = h,
                selectable = selectable,
                selectionColorArgb = selectionColor,
                hasUniformColor = uniform,
                uniformColorArgb = uniformColor,
                linkRanges = linkRanges,
                linkEventMasks = linkEvents,
            )
        )
    }

    private fun decodeImage(b: ByteBuffer, objects: Array<Any?>, consumer: BatchConsumer, version: NshProtocolVersion) {
        val id = b.int
        val uriIdx = b.int
        val mode = b.int
        val placeholder = optString(b, objects)
        val blur = b.float
        val fade = b.float
        val xFlags = b.int
        val x = b.float
        val yFlags = b.int
        val y = b.float
        val sourceFlags = b.int
        val pixelated = version == NshProtocolVersion.V0_10_1 && b.int != 0
        consumer.onImage(
            DecodedImage(
                id = id,
                uri = optObjString(objects, uriIdx),
                resizeMode = mode,
                placeholder = placeholder,
                blurDp = blur,
                fadeMs = fade,
                positionX = x,
                positionXFlags = xFlags,
                positionY = y,
                positionYFlags = yFlags,
                pixelated = pixelated,
                sourceIsPixelBuffer = version == NshProtocolVersion.V0_10_1 && (sourceFlags and 1) != 0,
            )
        )
    }

    private fun decodeScrollBehavior(b: ByteBuffer, consumer: BatchConsumer, version: NshProtocolVersion) {
        val id = b.int
        val paging = b.int != 0
        val interval = b.float
        val offsets = FloatArray(b.int) { b.float }
        val alignment = b.int
        val deceleration = b.float
        val enabled = b.int != 0
        val bounces = b.int != 0
        val top = b.float; val right = b.float; val bottom = b.float; val left = b.float
        b.int; b.int // taps, oneStep
        b.int; b.float; b.float; b.int; b.int; b.int // zooms..center
        b.int; b.float // ownIndicator, indicatorHeight
        b.float; b.float; b.float; b.float // barTop..barLeft
        val (fadingEdgeStart, fadingEdgeEnd) = if (version == NshProtocolVersion.V0_10_1) {
            b.float to b.float
        } else {
            0f to 0f
        }
        consumer.onScrollBehavior(
            DecodedScrollBehavior(
                id = id,
                paging = paging,
                snapIntervalDp = interval,
                snapOffsetsDp = offsets,
                snapAlignment = alignment,
                deceleration = deceleration,
                scrollEnabled = enabled,
                bounces = bounces,
                insetTopDp = top,
                insetRightDp = right,
                insetBottomDp = bottom,
                insetLeftDp = left,
                fadingEdgeStartDp = fadingEdgeStart,
                fadingEdgeEndDp = fadingEdgeEnd,
            )
        )
    }

    private fun decodeViewProps(
        b: ByteBuffer,
        objects: Array<Any?>,
        consumer: BatchConsumer,
        version: NshProtocolVersion,
    ) {
        val id = b.int
        val pointerEvents = b.int
        val slop = floatArrayOf(b.float, b.float, b.float, b.float)
        val accessible = b.int
        val label = optObjString(objects, b.int)
        val hint = optObjString(objects, b.int)
        val role = b.int
        val state = b.int
        if (b.int != 0) {
            b.float; b.float; b.float; b.int
        }
        b.int // hidden
        b.int // liveRegion
        val actions = b.int
        for (i in 0 until actions) {
            b.int; b.int
        }
        val testId = optObjString(objects, b.int)
        val nativeId = optObjString(objects, b.int)
        val longPressDelay = b.float
        val ripple = b.int
        if ((ripple and 1) != 0) {
            optColor(b)
            b.float
        }
        if (b.int != 0) {
            b.float; b.float; b.float; b.float; b.int; b.int
        }
        b.int // selectableView
        b.int // continuesText
        val menuCount = b.int
        for (i in 0 until menuCount) {
            b.int; b.int; b.int
        }
        val captureMode = b.int
        if (captureMode == 2) { // KeyCaptures.KEYS
            val count = b.int
            for (i in 0 until count) {
                b.int; b.int
            }
        }
        val focusable = b.int
        b.int // keyParent
        if (version != NshProtocolVersion.V0_8_1) {
            b.int // sheetScrollHandoff (added in v0.9.0)
        }
        consumer.onViewProps(
            DecodedViewProps(
                id = id,
                pointerEvents = pointerEvents,
                hitSlopDp = slop,
                accessible = accessible,
                accessibilityLabel = label,
                accessibilityHint = hint,
                accessibilityRole = role,
                accessibilityState = state,
                testId = testId,
                nativeId = nativeId,
                longPressDelayMs = longPressDelay,
                focusable = focusable,
            )
        )
    }

    private fun decodeScreenConfig(b: ByteBuffer, objects: Array<Any?>, consumer: BatchConsumer, version: NshProtocolVersion) {
        val id = b.int
        val title = optObjString(objects, b.int)
        val shown = b.int != 0
        b.int // largeTitles (iOS)
        val transparent = b.int != 0
        val backgroundOnScroll = version == NshProtocolVersion.V0_10_1 && b.int != 0
        val tint = optColor(b)
        val background = optColor(b)
        val titleColor = optColor(b)
        val backVisible = b.int != 0
        b.int // gesture
        val preventBack = b.int != 0
        val animation = b.int
        val left = b.int
        val right = b.int
        val titleView = b.int
        val headerHeight = b.float
        val backTitle = optObjString(objects, b.int)
        val centerTitle = b.int == 1
        val hidesBottomBar = b.int != 0
        consumer.onScreenConfig(
            DecodedScreenConfig(
                id = id,
                title = title,
                headerShown = shown,
                headerTransparent = transparent,
                headerBackgroundOnScroll = backgroundOnScroll,
                tintArgb = tint,
                backgroundArgb = background,
                titleColorArgb = titleColor,
                backVisible = backVisible,
                preventBack = preventBack,
                animation = animation,
                leftViewId = left,
                rightViewId = right,
                titleViewId = titleView,
                headerHeightDp = headerHeight,
                backTitle = backTitle,
                centerTitle = centerTitle,
                hidesBottomBar = hidesBottomBar,
            )
        )
    }

    private fun decodeInput(b: ByteBuffer, objects: Array<Any?>, consumer: BatchConsumer) {
        val id = b.int
        val size = b.float
        val weight = b.int
        val italic = b.int != 0
        val color = b.int
        val familyIdx = b.int
        val spacing = b.float
        val align = b.int
        val placeholder = (objects[b.int] as? String) ?: ""
        val placeholderColor = optColor(b)
        val secure = b.int != 0
        val keyboard = b.int
        val returnKey = b.int
        b.int // capitalize
        b.int // autoCorrect
        val multiline = b.int != 0
        val maxLength = b.int
        val editable = b.int != 0
        val autoFocus = b.int != 0
        b.int // selectOnFocus
        b.int; b.int // hasSelection, selection
        b.int; b.int // hasCaret, caret
        b.int // submit
        optString(b, objects) // autofill
        b.int // inputRtl
        b.int // caretHidden
        b.int // pasteInserts
        b.int // pasteMaxSize
        b.int; b.int // scrollbarVisible, reportScroll
        optString(b, objects) // fontFeatures
        consumer.onInputConfig(
            DecodedInputConfig(
                id = id,
                fontSizeSp = size,
                fontWeight = weight,
                italic = italic,
                textColorArgb = color,
                fontFamily = optObjString(objects, familyIdx),
                letterSpacing = spacing,
                textAlign = align,
                placeholder = placeholder,
                placeholderColorArgb = placeholderColor,
                secure = secure,
                keyboardType = keyboard,
                returnKeyType = returnKey,
                multiline = multiline,
                maxLength = maxLength,
                editable = editable,
                autoFocus = autoFocus,
            )
        )
    }

    private fun skipNativeProps(b: ByteBuffer, objects: Array<Any?>) {
        b.int // id
        when (b.int) {
            3 -> {
                when (b.int) {
                    1 -> { b.int }
                    2 -> { b.int; optString(b, objects) }
                    else -> {}
                }
                optString(b, objects); optString(b, objects); optString(b, objects)
                b.int; b.int; b.int; b.int
                optString(b, objects); optString(b, objects)
            }
            4 -> {
                optString(b, objects); optString(b, objects)
                b.int; b.int; b.float; b.float; b.int; b.int; b.int; b.float; b.int
            }
            else -> throw IllegalStateException("nsh-compose: unknown native props kind")
        }
    }

    private fun skipTransition(b: ByteBuffer) {
        if (b.int == 0) return
        val curve = b.int
        b.float // damping
        if (curve == 6) {
            val n = b.int
            for (i in 0 until n) b.float
        }
        if (curve == 7) {
            for (i in 0 until 4) b.float
        }
        b.int; b.float; b.float
    }

    private fun decodeCommand(
        b: ByteBuffer,
        objects: Array<Any?>,
        seq: Long,
        consumer: BatchConsumer,
        version: NshProtocolVersion,
    ) {
        val id = b.int
        when (b.int) {
            0 -> consumer.onCommand(DecodedCommand.Focus(id), seq)
            1 -> consumer.onCommand(DecodedCommand.Blur(id), seq)
            2 -> consumer.onCommand(DecodedCommand.ScrollTo(id, b.float, b.float, b.int != 0), seq)
            3 -> consumer.onCommand(DecodedCommand.ExitApp, seq)
            24 -> consumer.onCommand(DecodedCommand.DefaultBack, seq)
            4, 5, 6, 7 -> {}
            8, 9 -> { b.int }
            46 -> {
                b.int
                val count = b.int
                for (i in 0 until count) { b.int; b.int }
            }
            10 -> { b.float }
            11 -> { b.int; b.int; b.int }
            12 -> {
                val dialogId = b.int
                val title = optString(b, objects)
                val message = optString(b, objects)
                val cancelable = b.int != 0
                val sheet = b.int != 0
                val n = b.int
                val texts = ArrayList<String>(n)
                val styles = IntArray(n)
                for (i in 0 until n) {
                    texts.add((objects[b.int] as? String) ?: "")
                    styles[i] = b.int
                }
                if (b.int != 0) {
                    b.int; optString(b, objects); b.int; b.int
                }
                consumer.onCommand(
                    DecodedCommand.Dialog(dialogId, title, message, cancelable, sheet, texts, styles),
                    seq
                )
            }
            60 -> consumer.onCommand(DecodedCommand.CloseDialog(b.int), seq)
            14 -> { b.int }
            15 -> {}
            16 -> { b.int; b.int }
            49 -> { b.float; b.float; b.float; b.float; b.int }
            51 -> { b.int; b.int; b.int; b.int; b.int }
            52 -> { b.int }
            50, 62, 69, 70, 18 -> {}
            21 -> {
                val name = optObjString(objects, b.int) ?: ""
                val json = optObjString(objects, b.int)
                consumer.onCommand(DecodedCommand.ComponentCommand(id, name, json), seq)
            }
            20 -> { b.float; b.int; b.float; b.float; b.int }
            22 -> consumer.onCommand(DecodedCommand.SetClipboardText((objects[b.int] as? String) ?: ""), seq)
            56 -> {
                val text = (objects[b.int] as? String) ?: ""
                b.int // html
                consumer.onCommand(DecodedCommand.SetClipboardText(text), seq)
            }
            25 -> { b.int; b.int; b.int; b.float; b.int }
            57 -> { b.int; b.int; b.int; b.int }
            45 -> { b.int; b.int; b.int; b.int }
            27 -> { for (i in 0 until 10) b.int }
            28 -> { b.int; b.int }
            30 -> { b.int }
            55 -> {
                b.int; b.int; b.int; b.float; b.int
                val words = b.int
                b.position(b.position() + words * 4)
            }
            44 -> skipNotificationCommand(b)
            47 -> skipAudioCommand(b, version)
            26 -> consumer.onCommand(DecodedCommand.OpenUrl(b.int, (objects[b.int] as? String) ?: ""), seq)
            67 -> { b.int; b.int }
            66 -> { b.int }
            68 -> { b.int }
            63 -> { b.int }
            23 -> consumer.onCommand(DecodedCommand.ReadClipboardText(b.int, b.int != 0), seq)
            19 -> { b.int; b.int }
            65, 64, 17 -> { b.int }
            48 -> consumer.onCommand(DecodedCommand.Haptic(b.int), seq)
            54 -> { b.int }
            -1 -> {}
        }
    }

    private fun skipNotificationCommand(b: ByteBuffer) {
        when (b.int) {
            0 -> { b.int; b.int }
            1 -> { b.int; b.int; b.int; b.int; b.int; b.int }
            2, 4 -> { b.int }
            3, 5, -1 -> {}
        }
    }

    private fun skipAudioCommand(b: ByteBuffer, version: NshProtocolVersion) {
        when (b.int) {
            0 -> { b.int; b.int; b.int; b.int }
            1 -> {
                b.int // id
                if (version != NshProtocolVersion.V0_8_1) {
                    b.int; b.int; b.int // url, maxBytes, maxDuration
                }
            }
            2 -> { b.int; b.float; b.float }
            3, 4, 6, 7, 8, 11 -> { b.int }
            5 -> { b.int; b.int; b.float; b.float; b.int }
            9 -> { b.int; b.int }
            10 -> { b.int; b.float; b.float; b.int }
        }
    }

    private fun optColor(b: ByteBuffer): Int? {
        val set = b.int != 0
        val color = b.int
        return if (set) color else null
    }

    private fun optString(b: ByteBuffer, objects: Array<Any?>): String? = optObjString(objects, b.int)

    private fun optObjString(objects: Array<Any?>, index: Int): String? =
        if (index >= 0 && index < objects.size) objects[index] as? String else null
}

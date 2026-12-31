package com.longbridge.nsh.compose.protocol

/**
 * Typed Sink receiving decoded mutations from [BatchDecoder].
 *
 * Decouples wire decoding (`encode.rs` binary format) from tree state and rendering so both
 * unit tests and alternative window hosts can consume batches directly without JNI or Android UI.
 */
interface BatchConsumer {
    fun onCreate(id: Int, kind: Int)
    fun onInsert(parentId: Int, childId: Int, beforeId: Int)
    fun onRemove(id: Int)
    fun onDelete(id: Int)
    fun onFrame(id: Int, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float)
    fun onStyle(style: DecodedStyle)
    fun onText(text: DecodedText)
    fun onEvents(id: Int, maskLow: Long, maskHigh: Long)
    fun onImage(image: DecodedImage)
    fun onScrollConfig(id: Int, horizontal: Boolean, indicator: Boolean, keyboardDismiss: Int, mirrored: Boolean)
    fun onScrollBehavior(behavior: DecodedScrollBehavior)
    fun onScrollContent(id: Int, widthDp: Float, heightDp: Float)
    fun onScrollBy(id: Int, dxDp: Float, dyDp: Float)
    fun onRefreshing(id: Int, refreshing: Boolean)
    fun onStickyCells(id: Int, cellIds: IntArray, startDp: FloatArray, endDp: FloatArray)
    fun onOverflow(id: Int, hasBounds: Boolean, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float)
    fun onTrackStates(id: Int, statesMask: Int)
    fun onDynamicReset(id: Int, seq: Long)
    fun onGestures(id: Int, panAxis: Int, pinch: Boolean, rotation: Boolean)
    fun onViewProps(props: DecodedViewProps)
    fun onAccessibilityLabel(id: Int, label: String?)
    fun onScreenConfig(config: DecodedScreenConfig)
    fun onModalConfig(id: Int, animation: Int, presentation: Int, translucent: Boolean, closeOnEscape: Boolean)
    fun onInputConfig(config: DecodedInputConfig)
    fun onInputValue(id: Int, text: String, eventCount: Int)
    fun onInputContent(id: Int, xDp: Float, yDp: Float, widthDp: Float, heightDp: Float)
    fun onCanvas(id: Int, commands: IntArray, objects: Array<Any?>)
    fun onComponent(id: Int, name: String)
    fun onComponentPropSlots(id: Int, slotNames: Array<String>, seq: Long)
    fun onComponentProps(id: Int, propsJson: List<Pair<String, String?>>, seq: Long)
    fun onAppearance(appearance: Int)
    fun onLayoutDirection(rtl: Boolean)
    fun onCommand(cmd: DecodedCommand, seq: Long)
    fun onBatchEnd(seq: Long) {}
}

data class DecodedGradient(
    val kind: Int, // 0 = angle linear, 1 = corner linear, 2 = radial, 3 = conic
    val angle: Float = 0f,
    val right: Boolean = false,
    val bottom: Boolean = false,
    val circle: Boolean = false,
    val size: Int = 0,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val repeating: Boolean = false,
    val colors: IntArray,
    val positions: FloatArray,
    val units: IntArray? = null,
    val values: FloatArray? = null,
)

enum class GlassEffect { NONE, REGULAR, CLEAR }

data class DecodedGlass(val effect: GlassEffect, val tintArgb: Int?, val interactive: Boolean) {
    companion object {
        val None = DecodedGlass(GlassEffect.NONE, null, false)
    }
}

data class DecodedStyle(
    val id: Int,
    val backgroundArgb: Int,
    val cornerRadiiDp: FloatArray, // TL, TR, BR, BL
    val continuousCorners: Boolean,
    val borderWidthsDp: FloatArray, // T, R, B, L
    val borderColorsArgb: IntArray, // T, R, B, L
    val borderStyle: Int,
    val opacity: Float,
    val clipOverflow: Boolean,
    val txDp: Float,
    val tyDp: Float,
    val scaleX: Float,
    val scaleY: Float,
    val rotateDeg: Float,
    val rotateXDeg: Float,
    val rotateYDeg: Float,
    val perspective: Float,
    val tintArgb: Int?,
    val elevationDp: Float,
    val hidden: Boolean,
    val backdropBlurDp: Float,
    val boxShadowBlurDp: Float,
    val boxShadowColorArgb: Int,
    val gradients: List<DecodedGradient> = emptyList(),
    val animationFrameRate: Float = 0f,
    val glass: DecodedGlass = DecodedGlass.None,
)

data class DecodedText(
    val id: Int,
    val layout: Any?,
    val xDp: Float,
    val yDp: Float,
    val widthDp: Float,
    val heightDp: Float,
    val selectable: Int,
    val selectionColorArgb: Int?,
    val hasUniformColor: Boolean,
    val uniformColorArgb: Int,
    val linkRanges: IntArray,
    val linkEventMasks: LongArray,
)

data class DecodedImage(
    val id: Int,
    val uri: String?,
    val resizeMode: Int,
    val placeholder: String?,
    val blurDp: Float,
    val fadeMs: Float,
    val positionX: Float,
    val positionXFlags: Int,
    val positionY: Float,
    val positionYFlags: Int,
    val pixelated: Boolean = false,
    val sourceIsPixelBuffer: Boolean = false,
)

data class DecodedScrollBehavior(
    val id: Int,
    val paging: Boolean,
    val snapIntervalDp: Float,
    val snapOffsetsDp: FloatArray,
    val snapAlignment: Int,
    val deceleration: Float,
    val scrollEnabled: Boolean,
    val bounces: Boolean,
    val insetTopDp: Float,
    val insetRightDp: Float,
    val insetBottomDp: Float,
    val insetLeftDp: Float,
    val fadingEdgeStartDp: Float = 0f,
    val fadingEdgeEndDp: Float = 0f,
)

data class DecodedViewProps(
    val id: Int,
    val pointerEvents: Int,
    val hitSlopDp: FloatArray,
    val accessible: Int,
    val accessibilityLabel: String?,
    val accessibilityHint: String?,
    val accessibilityRole: Int,
    val accessibilityState: Int,
    val testId: String?,
    val nativeId: String?,
    val longPressDelayMs: Float,
    val focusable: Int,
    val disabled: Boolean = false,
)

data class DecodedScreenConfig(
    val id: Int,
    val title: String?,
    val headerShown: Boolean,
    val headerTransparent: Boolean,
    val tintArgb: Int?,
    val backgroundArgb: Int?,
    val titleColorArgb: Int?,
    val backVisible: Boolean,
    val preventBack: Boolean,
    val animation: Int,
    val leftViewId: Int,
    val rightViewId: Int,
    val titleViewId: Int,
    val headerHeightDp: Float,
    val backTitle: String?,
    val centerTitle: Boolean,
    val hidesBottomBar: Boolean,
    val headerBackgroundOnScroll: Boolean = false,
)

data class DecodedInputConfig(
    val id: Int,
    val fontSizeSp: Float,
    val fontWeight: Int,
    val italic: Boolean,
    val textColorArgb: Int,
    val fontFamily: String?,
    val letterSpacing: Float,
    val textAlign: Int,
    val placeholder: String,
    val placeholderColorArgb: Int?,
    val secure: Boolean,
    val keyboardType: Int,
    val returnKeyType: Int,
    val multiline: Boolean,
    val maxLength: Int,
    val editable: Boolean,
    val autoFocus: Boolean,
    val lineHeightSp: Float = 0f,
)

sealed interface DecodedCommand {
    data class Focus(val id: Int) : DecodedCommand
    data class Blur(val id: Int) : DecodedCommand
    data class ScrollTo(val id: Int, val xDp: Float, val yDp: Float, val animated: Boolean) : DecodedCommand
    data object ExitApp : DecodedCommand
    data object DefaultBack : DecodedCommand
    data class ComponentCommand(val id: Int, val name: String, val argsJson: String?) : DecodedCommand
    data class SetClipboardText(val text: String) : DecodedCommand
    data class ReadClipboardText(val requestId: Int, val hasOnly: Boolean) : DecodedCommand
    data class OpenUrl(val requestId: Int, val url: String) : DecodedCommand
    data class Dialog(
        val dialogId: Int,
        val title: String?,
        val message: String?,
        val cancelable: Boolean,
        val sheet: Boolean,
        val buttonTexts: List<String>,
        val buttonStyles: IntArray,
    ) : DecodedCommand
    data class CloseDialog(val dialogId: Int) : DecodedCommand
    data class Haptic(val kind: Int) : DecodedCommand
}

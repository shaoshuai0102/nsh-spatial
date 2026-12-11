package com.longbridge.nsh.compose.render

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.longbridge.nsh.compose.protocol.DecodedGradient
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders decoded CSS gradients (`DecodedGradient`) onto Compose's native Android Canvas,
 * matching `com.longbridge.nsh.Decor`'s linear, radial, and conic gradient semantics.
 */
internal fun DrawScope.drawDecodedGradients(
    gradients: List<DecodedGradient>,
    density: Float,
) {
    if (gradients.isEmpty()) return
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // CSS background-image layers draw bottom-to-top (last in list first).
        for (i in gradients.lastIndex downTo 0) {
            val shader = buildGradientShader(gradients[i], w, h, density) ?: continue
            paint.shader = shader
            nc.drawRect(0f, 0f, w, h, paint)
        }
    }
}

private fun buildGradientShader(
    g: DecodedGradient,
    w: Float,
    h: Float,
    density: Float,
): Shader? {
    val count = g.colors.size
    if (count == 0) return null
    val tile = if (g.repeating) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP

    if (count == 1) {
        val c = g.colors[0]
        return LinearGradient(0f, 0f, w, 0f, intArrayOf(c, c), floatArrayOf(0f, 1f), tile)
    }

    return when (g.kind) {
        0, 1 -> {
            val dx: Float
            val dy: Float
            if (g.kind == 0) {
                val rad = g.angle * (PI.toFloat() / 180f)
                dx = sin(rad)
                dy = -cos(rad)
            } else {
                val ux = if (g.right) h else -h
                val uy = if (g.bottom) w else -w
                val len = hypot(ux.toDouble(), uy.toDouble()).toFloat().coerceAtLeast(1e-4f)
                dx = ux / len
                dy = uy / len
            }
            val halfLen = 0.5f * (abs(w * dx) + abs(h * dy)).coerceAtLeast(1f)
            val fullLen = halfLen * 2f
            val cx = w * 0.5f
            val cy = h * 0.5f
            val x0 = cx - halfLen * dx
            val y0 = cy - halfLen * dy
            val x1 = cx + halfLen * dx
            val y1 = cy + halfLen * dy
            val positions = resolveStopPositions(g, fullLen, density)
            LinearGradient(x0, y0, x1, y1, g.colors, positions, tile)
        }
        2 -> {
            val cx = g.x * w
            val cy = g.y * h
            val rx: Float
            val ry: Float
            when (g.size) {
                0 -> { // closest-side
                    rx = min(cx, w - cx)
                    ry = min(cy, h - cy)
                }
                1 -> { // closest-corner
                    val sx = min(cx, w - cx)
                    val sy = min(cy, h - cy)
                    if (g.circle) {
                        val r = hypot(sx.toDouble(), sy.toDouble()).toFloat()
                        rx = r; ry = r
                    } else {
                        rx = sx * 1.4142135f
                        ry = sy * 1.4142135f
                    }
                }
                2 -> { // farthest-side
                    rx = max(cx, w - cx)
                    ry = max(cy, h - cy)
                }
                else -> { // farthest-corner
                    val sx = max(cx, w - cx)
                    val sy = max(cy, h - cy)
                    if (g.circle) {
                        val r = hypot(sx.toDouble(), sy.toDouble()).toFloat()
                        rx = r; ry = r
                    } else {
                        rx = sx * 1.4142135f
                        ry = sy * 1.4142135f
                    }
                }
            }
            val radiusX = (if (g.circle) min(rx, ry).takeIf { g.size == 0 } ?: max(rx, ry) else rx).coerceAtLeast(1f)
            val radiusY = (if (g.circle) radiusX else ry).coerceAtLeast(1f)
            val positions = resolveStopPositions(g, radiusX, density)
            val shader = RadialGradient(cx, cy, radiusX, g.colors, positions, tile)
            if (!g.circle && abs(radiusX - radiusY) > 0.5f) {
                val m = Matrix()
                m.setScale(1f, radiusY / radiusX, cx, cy)
                shader.setLocalMatrix(m)
            }
            shader
        }
        else -> { // conic
            val cx = g.x * w
            val cy = g.y * h
            val positions = resolveStopPositions(g, 360f, 1f)
            val shader = SweepGradient(cx, cy, g.colors, positions)
            val m = Matrix()
            m.setRotate(g.angle - 90f, cx, cy)
            shader.setLocalMatrix(m)
            shader
        }
    }
}

private fun resolveStopPositions(
    g: DecodedGradient,
    lineLengthPx: Float,
    density: Float,
): FloatArray {
    val n = g.colors.size
    val out = FloatArray(n)
    val units = g.units
    val values = g.values
    if (units == null || values == null) {
        val src = g.positions
        for (i in 0 until n) {
            out[i] = if (i < src.size) src[i].coerceIn(0f, 1f) else i.toFloat() / max(1, n - 1)
        }
    } else {
        val defined = BooleanArray(n)
        for (i in 0 until n) {
            val u = if (i < units.size) units[i] else 0
            val v = if (i < values.size) values[i] else 0f
            when (u) {
                1 -> { // percentage / fraction
                    out[i] = v
                    defined[i] = true
                }
                2 -> { // length in dp -> px / lineLengthPx
                    out[i] = (v * density) / lineLengthPx.coerceAtLeast(1f)
                    defined[i] = true
                }
                else -> {
                    defined[i] = false
                }
            }
        }
        if (!defined[0]) {
            out[0] = 0f
            defined[0] = true
        }
        if (!defined[n - 1]) {
            out[n - 1] = 1f
            defined[n - 1] = true
        }
        var lastDefined = 0
        for (i in 1 until n) {
            if (defined[i]) {
                val gap = i - lastDefined
                if (gap > 1) {
                    val start = out[lastDefined]
                    val end = out[i]
                    for (k in 1 until gap) {
                        out[lastDefined + k] = start + (end - start) * (k.toFloat() / gap)
                    }
                }
                lastDefined = i
            }
        }
    }
    var prev = 0f
    for (i in 0 until n) {
        val clamped = out[i].coerceIn(prev, 1f)
        out[i] = clamped
        prev = clamped
    }
    return out
}

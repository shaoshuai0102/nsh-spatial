package io.nsh.spatial.pico

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val mainWindowGlassShape = RoundedCornerShape(32.dp)

internal fun Modifier.mainWindowShade(): Modifier =
    drawWithCache {
        val ink = Color(0xFF090A0D)
        val focus = Brush.radialGradient(
            0f to ink.copy(alpha = 0.155f),
            0.46f to ink.copy(alpha = 0.225f),
            1f to ink.copy(alpha = 0.375f),
            center = Offset(size.width * 0.64f, size.height * 0.56f),
            radius = size.width * 0.60f,
        )
        val edgeShade = Brush.verticalGradient(
            0f to ink.copy(alpha = 0.155f),
            0.33f to ink.copy(alpha = 0f),
            0.68f to ink.copy(alpha = 0f),
            1f to ink.copy(alpha = 0.095f),
        )
        onDrawBehind {
            drawRect(focus)
            drawRect(edgeShade)
        }
    }

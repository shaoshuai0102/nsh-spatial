package io.nsh.spatial.pico

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.MaterialHighlight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val DefaultDockAccent = Color(0xFFE5A00D)

internal object PicoSpatialDockGlassTokens {
    val TrackMaterial: Material = Material.Regular
    val TrackMaterialHighlight: MaterialHighlight = MaterialHighlight.Automatic
    val TrackWarmSubstrateTop = Color(0x54787066)
    val TrackWarmSubstrateBottom = Color(0x685C544B)
    val TrackTintTop = Color(0x18FFFFFF)
    val TrackTintBottom = Color(0x00FFFFFF)
    val TrackBorderTop = Color(0x82FFFFFF)
    val TrackBorderBottom = Color(0x38FFFFFF)
    val SelectedPillTop = Color(0x52FFFFFF)
    val SelectedPillBottom = Color(0x34FFFFFF)
    val SelectedPillBorder = Color(0x78FFFFFF)
    val SelectedFg = Color.White
    val IdleFg = Color(0xEBFFFFFF)
    val BadgeSelectedBg = Color(0x38FFFFFF)
    val BadgeIdleBg = Color(0x2CFFFFFF)
    val BadgeFg = Color.White
    val DotBadgeColor = Color.White
    val IconEtchedShadow = Color(0x661C1712)
    val TextEtchedShadow = Color(0x741E1813)
}

/**
 * Primary spatial navigation dock positioned outside the **top center edge** of the main
 * `WindowContainer` (`z = +16dp`, gap `18dp`), conforming to PICO OS 6 / visionOS luminous
 * frosted white-glass design language:
 * - Primary app navigation (`TabBar` placement) sits above the main window, leaving the bottom edge
 *   unobstructed for PICO OS system drag handles and secondary windows.
 * - Uses native `Augment` + hardware frosted glass (`Material.Regular` + `MaterialHighlight.Automatic`)
 *   layered with a luminous warm pearl-white sheen and 1dp top-lit Fresnel rim.
 * - Active items use a glowing translucent milk-white pill with crisp pure-white labels/icons and
 *   subtle etched optical shadows so legibility holds even against bright white pass-through walls.
 */
@Composable
internal fun PicoSpatialTopNavigationDock(
    items: List<SpatialToolbarItem>,
    accentColor: Color = DefaultDockAccent,
    onSelect: (String) -> Unit,
) {
    if (items.isEmpty()) return
    Augment(
        anchor = NormalizedPoint3D(0.5f, 0f, 0f),
        alignment = AugmentContentAlignment.BottomCenter,
        offset = DpOffset3D(0.dp, (-18).dp, 16.dp),
        cornerRadius = 28.dp,
        enableMaterialBackground = false,
    ) {
        val capsule = RoundedCornerShape(999.dp)
        Row(
            modifier = Modifier
                .clip(capsule)
                .backgroundMaterial(
                    enable = true,
                    style = PicoSpatialDockGlassTokens.TrackMaterial,
                    highlight = PicoSpatialDockGlassTokens.TrackMaterialHighlight,
                )
                .background(
                    Brush.verticalGradient(
                        listOf(
                            PicoSpatialDockGlassTokens.TrackWarmSubstrateTop,
                            PicoSpatialDockGlassTokens.TrackWarmSubstrateBottom,
                        ),
                    ),
                    capsule,
                )
                .background(
                    Brush.verticalGradient(
                        listOf(
                            PicoSpatialDockGlassTokens.TrackTintTop,
                            PicoSpatialDockGlassTokens.TrackTintBottom,
                        ),
                    ),
                    capsule,
                )
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(
                            PicoSpatialDockGlassTokens.TrackBorderTop,
                            PicoSpatialDockGlassTokens.TrackBorderBottom,
                        ),
                    ),
                    shape = capsule,
                )
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (item in items) {
                SpatialDockNavButton(
                    item = item,
                    accentColor = accentColor,
                    onClick = { onSelect(item.id) },
                )
            }
        }
    }
}

@Composable
private fun SpatialDockNavButton(
    item: SpatialToolbarItem,
    @Suppress("UNUSED_PARAMETER") accentColor: Color,
    onClick: () -> Unit,
) {
    val pill = RoundedCornerShape(999.dp)
    val fg = if (item.selected) {
        PicoSpatialDockGlassTokens.SelectedFg
    } else {
        PicoSpatialDockGlassTokens.IdleFg
    }
    val etchedTextStyle = TextStyle(
        shadow = Shadow(
            color = PicoSpatialDockGlassTokens.TextEtchedShadow,
            offset = Offset(0f, 1.5f),
            blurRadius = 4f,
        ),
    )

    val buttonModifier = Modifier
        .height(44.dp)
        .picoRoundedHoverEffect(shape = pill, hoverScale = 1.06f)
        .let { base ->
            if (item.selected) {
                base
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                PicoSpatialDockGlassTokens.SelectedPillTop,
                                PicoSpatialDockGlassTokens.SelectedPillBottom,
                            ),
                        ),
                        pill,
                    )
                    .border(
                        width = 1.dp,
                        color = PicoSpatialDockGlassTokens.SelectedPillBorder,
                        shape = pill,
                    )
            } else {
                base.background(Color.Transparent, pill)
            }
        }
        .clickable(onClick = onClick)
        .padding(horizontal = 16.dp)

    Row(
        modifier = buttonModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SpatialDockIcon(
            iconKey = item.icon ?: item.id,
            selected = item.selected,
            tint = fg,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = item.label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
            style = etchedTextStyle,
        )
        if (!item.badge.isNullOrBlank()) {
            val badgeBg = if (item.selected) {
                PicoSpatialDockGlassTokens.BadgeSelectedBg
            } else {
                PicoSpatialDockGlassTokens.BadgeIdleBg
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeBg)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.badge,
                    color = PicoSpatialDockGlassTokens.BadgeFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = etchedTextStyle,
                )
            }
        } else if (item.dotBadge) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(PicoSpatialDockGlassTokens.DotBadgeColor),
            )
        }
    }
}

/**
 * Crisp geometric vector icons drawn at native resolution (consistent ~1.8dp stroke, rounded caps)
 * with a subtle 1dp etched optical shadow beneath the luminous white glyph.
 */
@Composable
private fun SpatialDockIcon(
    iconKey: String,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val shadowOffsetY = 1.dp.toPx()
        translate(left = 0f, top = shadowOffsetY) {
            drawSpatialDockIconGlyph(
                iconKey = iconKey,
                selected = selected,
                tint = PicoSpatialDockGlassTokens.IconEtchedShadow,
            )
        }
        drawSpatialDockIconGlyph(
            iconKey = iconKey,
            selected = selected,
            tint = tint,
        )
    }
}

private fun DrawScope.drawSpatialDockIconGlyph(
    iconKey: String,
    selected: Boolean,
    tint: Color,
) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = w * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val boldStroke = Stroke(width = w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val style = if (selected) Fill else stroke

    when (iconKey.lowercase()) {
            "library", "grid" -> {
                // 2x2 rounded grid
                val gap = w * 0.14f
                val cell = (w - gap * 3f) / 2f
                val cr = CornerRadius(cell * 0.28f, cell * 0.28f)
                val x0 = gap * 0.9f
                val x1 = x0 + cell + gap * 1.1f
                val y0 = gap * 0.9f
                val y1 = y0 + cell + gap * 1.1f
                drawRoundRect(tint, Offset(x0, y0), Size(cell, cell), cr, style = style)
                drawRoundRect(tint, Offset(x1, y0), Size(cell, cell), cr, style = style)
                drawRoundRect(tint, Offset(x0, y1), Size(cell, cell), cr, style = style)
                drawRoundRect(tint, Offset(x1, y1), Size(cell, cell), cr, style = style)
            }
            "random", "recommend", "spark" -> {
                // Four-point sparkle star
                val path = Path().apply {
                    moveTo(w * 0.50f, h * 0.08f)
                    quadraticTo(w * 0.54f, h * 0.46f, w * 0.92f, h * 0.50f)
                    quadraticTo(w * 0.54f, h * 0.54f, w * 0.50f, h * 0.92f)
                    quadraticTo(w * 0.46f, h * 0.54f, w * 0.08f, h * 0.50f)
                    quadraticTo(w * 0.46f, h * 0.46f, w * 0.50f, h * 0.08f)
                    close()
                }
                drawPath(path, tint, style = style)
            }
            "explore", "compass" -> {
                // Discovery compass ring + pointer diamond
                val r = w * 0.40f
                drawCircle(tint, radius = r, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                val needle = Path().apply {
                    moveTo(w * 0.65f, h * 0.35f)
                    lineTo(w * 0.55f, h * 0.55f)
                    lineTo(w * 0.35f, h * 0.65f)
                    lineTo(w * 0.45f, h * 0.45f)
                    close()
                }
                drawPath(needle, tint, style = Fill)
            }
            "downloads", "download" -> {
                // Downward arrow into tray
                drawLine(tint, Offset(w * 0.50f, h * 0.16f), Offset(w * 0.50f, h * 0.64f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                val arrow = Path().apply {
                    moveTo(w * 0.30f, h * 0.48f)
                    lineTo(w * 0.50f, h * 0.68f)
                    lineTo(w * 0.70f, h * 0.48f)
                }
                drawPath(arrow, tint, style = stroke)
                val tray = Path().apply {
                    moveTo(w * 0.18f, h * 0.72f)
                    lineTo(w * 0.18f, h * 0.84f)
                    lineTo(w * 0.82f, h * 0.84f)
                    lineTo(w * 0.82f, h * 0.72f)
                }
                drawPath(tray, tint, style = stroke)
            }
            "home" -> {
                // House roof + walls
                if (selected) {
                    val house = Path().apply {
                        moveTo(w * 0.50f, h * 0.14f)
                        lineTo(w * 0.86f, h * 0.46f)
                        lineTo(w * 0.76f, h * 0.46f)
                        lineTo(w * 0.76f, h * 0.84f)
                        lineTo(w * 0.24f, h * 0.84f)
                        lineTo(w * 0.24f, h * 0.46f)
                        lineTo(w * 0.14f, h * 0.46f)
                        close()
                    }
                    drawPath(house, tint, style = Fill)
                } else {
                    val roof = Path().apply {
                        moveTo(w * 0.14f, h * 0.48f)
                        lineTo(w * 0.50f, h * 0.16f)
                        lineTo(w * 0.86f, h * 0.48f)
                    }
                    val walls = Path().apply {
                        moveTo(w * 0.24f, h * 0.44f)
                        lineTo(w * 0.24f, h * 0.84f)
                        lineTo(w * 0.76f, h * 0.84f)
                        lineTo(w * 0.76f, h * 0.44f)
                    }
                    drawPath(roof, tint, style = stroke)
                    drawPath(walls, tint, style = stroke)
                }
            }
            "search" -> {
                // Magnifying glass lens + handle
                val s = if (selected) boldStroke else stroke
                drawCircle(tint, radius = w * 0.27f, center = Offset(w * 0.44f, h * 0.44f), style = s)
                drawLine(
                    color = tint,
                    start = Offset(w * 0.64f, h * 0.64f),
                    end = Offset(w * 0.86f, h * 0.86f),
                    strokeWidth = s.width,
                    cap = StrokeCap.Round,
                )
            }
            "play", "video" -> {
                // Play triangle
                val tri = Path().apply {
                    moveTo(w * 0.28f, h * 0.18f)
                    lineTo(w * 0.82f, h * 0.50f)
                    lineTo(w * 0.28f, h * 0.82f)
                    close()
                }
                drawPath(tri, tint, style = style)
            }
            "star", "favorite" -> {
                // Five-point star
                val cx = w * 0.50f
                val cy = h * 0.52f
                val outerR = w * 0.41f
                val innerR = w * 0.18f
                val star = Path().apply {
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) outerR else innerR
                        val angle = (-90.0 + i * 36.0) * PI / 180.0
                        val px = cx + (r * cos(angle)).toFloat()
                        val py = cy + (r * sin(angle)).toFloat()
                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                    }
                    close()
                }
                drawPath(star, tint, style = style)
            }
            "settings" -> {
                // Gear ring + 8 radial teeth + center bore
                val cx = w * 0.50f
                val cy = h * 0.50f
                val s = if (selected) boldStroke else stroke
                drawCircle(tint, radius = w * 0.27f, center = Offset(cx, cy), style = s)
                drawCircle(tint, radius = w * 0.10f, center = Offset(cx, cy), style = if (selected) Fill else stroke)
                for (i in 0 until 8) {
                    val angle = i * 45.0 * PI / 180.0
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    drawLine(
                        color = tint,
                        start = Offset(cx + w * 0.30f * cosA, cy + h * 0.30f * sinA),
                        end = Offset(cx + w * 0.43f * cosA, cy + h * 0.43f * sinA),
                        strokeWidth = s.width,
                        cap = StrokeCap.Round,
                    )
                }
            }
            else -> {
                // User profile silhouette ("mine" / default)
                drawCircle(tint, radius = w * 0.19f, center = Offset(w * 0.50f, h * 0.32f), style = style)
                val shoulders = Path().apply {
                    moveTo(w * 0.20f, h * 0.84f)
                    quadraticTo(w * 0.24f, h * 0.58f, w * 0.50f, h * 0.58f)
                    quadraticTo(w * 0.76f, h * 0.58f, w * 0.80f, h * 0.84f)
                }
                drawPath(shoulders, tint, style = if (selected) Fill else stroke)
            }
        }
}

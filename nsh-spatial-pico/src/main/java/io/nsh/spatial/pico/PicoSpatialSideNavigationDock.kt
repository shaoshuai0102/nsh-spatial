package io.nsh.spatial.pico

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment

@Composable
internal fun PicoSpatialSideNavigationDock(
    items: List<SpatialToolbarItem>,
    onSelect: (String) -> Unit,
) {
    if (items.isEmpty()) return
    Augment(
        anchor = NormalizedPoint3D(0f, 0.5f, 0f),
        alignment = AugmentContentAlignment.CenterRight,
        offset = DpOffset3D((-16).dp, 0.dp, 16.dp),
        cornerRadius = 36.dp,
        enableMaterialBackground = false,
        focusable = false,
    ) {
        val capsule = RoundedCornerShape(999.dp)
        LazyColumn(
            modifier = Modifier
                .width(74.dp)
                .heightIn(max = 436.dp)
                .clip(capsule)
                .backgroundMaterial(
                    enable = true,
                    style = PicoSpatialDockGlassTokens.TrackMaterial,
                    highlight = PicoSpatialDockGlassTokens.TrackMaterialHighlight,
                )
                .background(PicoSpatialDockGlassTokens.TrackNeutralSubstrate, capsule)
                .selectableGroup(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(items, key = { it.id }) { item ->
                SideNavigationButton(item = item, onClick = { onSelect(item.id) })
            }
        }
    }
}

@Composable
private fun SideNavigationButton(item: SpatialToolbarItem, onClick: () -> Unit) {
    val shape = RoundedCornerShape(26.dp)
    val tint = if (item.selected) PicoSpatialDockGlassTokens.SelectedFg else PicoSpatialDockGlassTokens.IdleFg
    val modifier = Modifier
        .size(width = 62.dp, height = 60.dp)
        .picoRoundedHoverEffect(shape = shape, hoverScale = 1f)
    Column(
        modifier = (if (item.selected) modifier.background(PicoSpatialDockGlassTokens.SelectedPillBg) else modifier)
            .selectable(selected = item.selected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = item.label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        SpatialDockIcon(
            iconKey = item.icon ?: item.id,
            selected = item.selected,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = sideToolbarShortLabel(item.label),
            modifier = Modifier.clearAndSetSemantics {},
            color = tint,
            fontSize = 13.sp,
            fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

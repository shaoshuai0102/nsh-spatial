package io.nsh.spatial.pico

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal fun parseSpatialToolbarItems(data: Any?): List<SpatialToolbarItem>? {
    val rawItems = (data as? Map<*, *>)?.get("items") as? List<*> ?: return null
    return rawItems.mapNotNull { entry ->
        val item = entry as? Map<*, *> ?: return@mapNotNull null
        val id = item["id"] as? String ?: return@mapNotNull null
        SpatialToolbarItem(
            id = id,
            label = item["label"] as? String ?: id,
            selected = item["selected"] as? Boolean ?: false,
            badge = item["badge"] as? String,
            icon = item["icon"] as? String,
            dotBadge = item["dotBadge"] as? Boolean ?: false,
        )
    }
}

internal fun showSpatialNavigation(
    hasTopItems: Boolean,
    isStageActive: Boolean,
    isMainWindowSuppressed: Boolean,
): Boolean = hasTopItems && !isStageActive && !isMainWindowSuppressed

internal class PicoSideToolbarState {
    private data class Publication(val items: List<SpatialToolbarItem>, val ownerId: String?)

    private var publication by mutableStateOf<Publication?>(null)
    private var pending: Publication? = null
    private var lastTopId: String? = null

    fun updateTopSelection(items: List<SpatialToolbarItem>) {
        val next = items.firstOrNull { it.selected }?.id ?: return
        if (next == lastTopId) return
        lastTopId = next
        publication = pending?.takeIf { it.ownerId == next }
            ?: publication?.takeIf { it.ownerId == null }?.copy(ownerId = next)
        pending = null
    }

    fun setFromHost(data: Any?): Boolean {
        val payload = data as? Map<*, *> ?: return false
        val items = parseSpatialToolbarItems(payload) ?: return false
        val ownerId = payload["ownerId"]
        if (ownerId != null && (ownerId !is String || ownerId.isBlank())) return false
        if (items.isEmpty()) {
            if (ownerId == null || publication?.ownerId == ownerId) publication = null
            if (ownerId == null || pending?.ownerId == ownerId) pending = null
        } else {
            val uniqueItems = items.filter { it.id.isNotBlank() }.distinctBy { it.id }
            val update = Publication(uniqueItems, ownerId as? String ?: lastTopId)
            if (ownerId == null || ownerId == lastTopId) {
                publication = update
            } else {
                pending = update
            }
        }
        return true
    }

    fun itemsFor(topItems: List<SpatialToolbarItem>): List<SpatialToolbarItem> {
        val current = publication ?: return emptyList()
        val topId = topItems.firstOrNull { it.selected }?.id
        return if (topItems.isNotEmpty() && (current.ownerId == null || current.ownerId == topId)) {
            current.items
        } else {
            emptyList()
        }
    }
}

internal fun sideToolbarShortLabel(label: String): String {
    val visibleCharacters = label.codePointCount(0, label.length).coerceAtMost(2)
    return label.substring(0, label.offsetByCodePoints(0, visibleCharacters))
}

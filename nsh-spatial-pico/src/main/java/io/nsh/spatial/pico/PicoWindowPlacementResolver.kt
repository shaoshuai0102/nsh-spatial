package io.nsh.spatial.pico

import com.longbridge.nsh.window.WindowDefaults
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowPlacementPolicy
import com.longbridge.nsh.window.WindowRole

internal enum class ResolvedContainerPlacementKind {
    /** Anchor to the right edge of [ResolvedContainerPlacement.anchorContainerId] by [ResolvedContainerPlacement.offsetDp]. */
    RIGHT_OF_ANCHOR,
    /** Delegate initial placement to PICO OS default / centered gaze placement (`Placement.none()`). */
    SYSTEM_NONE,
}

internal data class ResolvedContainerPlacement(
    val kind: ResolvedContainerPlacementKind,
    val anchorContainerId: String? = null,
    val offsetDp: Float = 0f,
)

/**
 * Pure placement resolver shared uniformly across all planar PICO `WindowContainer` roles
 * (`SECONDARY_CONTAINER_ID` and `MEDIA_CONTAINER_ID`).
 */
internal object PicoWindowPlacementResolver {

    fun defaultPolicyForRole(role: WindowRole): WindowPlacementPolicy =
        if (role == WindowRole.SECONDARY) {
            WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT
        } else {
            WindowPlacementPolicy.DEFAULT
        }

    fun resolve(
        role: WindowRole,
        descriptor: WindowDescriptor?,
        availableContainerIds: List<String>,
        excludedContainerIds: Set<String> = emptySet(),
    ): ResolvedContainerPlacement {
        val policy = descriptor?.placement ?: defaultPolicyForRole(role)
        if (policy != WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT) {
            return ResolvedContainerPlacement(ResolvedContainerPlacementKind.SYSTEM_NONE)
        }
        val anchorId = availableContainerIds.firstOrNull { id ->
            id.isNotBlank() &&
                id != PicoSpatialRuntime.SECONDARY_CONTAINER_ID &&
                id != PicoSpatialRuntime.MEDIA_CONTAINER_ID &&
                id !in excludedContainerIds
        }
        if (anchorId == null) {
            return ResolvedContainerPlacement(ResolvedContainerPlacementKind.SYSTEM_NONE)
        }
        val offsetDp = (descriptor?.anchorOffsetDp ?: WindowDefaults.ANCHOR_OFFSET_DP).coerceAtLeast(0f)
        return ResolvedContainerPlacement(
            kind = ResolvedContainerPlacementKind.RIGHT_OF_ANCHOR,
            anchorContainerId = anchorId,
            offsetDp = offsetDp,
        )
    }
}

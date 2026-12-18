package io.nsh.spatial.pico

import com.longbridge.nsh.window.WindowDefaults
import com.longbridge.nsh.window.WindowDescriptor
import com.longbridge.nsh.window.WindowPlacementPolicy
import com.longbridge.nsh.window.WindowRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PicoWindowPlacementResolverTest {

    @Test
    fun `MEDIA_PANEL honors SIDE_BY_SIDE_RIGHT, CENTERED, FLOATING, and DEFAULT policies consistently`() {
        val available = listOf(
            "companion_hud",
            PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
            PicoSpatialRuntime.MEDIA_CONTAINER_ID,
            "default_main_container",
        )
        val companions = setOf("companion_hud")

        // 1. Default MEDIA_PANEL (no descriptor) -> SYSTEM_NONE
        assertEquals(
            ResolvedContainerPlacement(ResolvedContainerPlacementKind.SYSTEM_NONE),
            PicoWindowPlacementResolver.resolve(
                role = WindowRole.MEDIA_PANEL,
                descriptor = null,
                availableContainerIds = available,
                excludedContainerIds = companions,
            ),
        )

        // 2. Explicit SIDE_BY_SIDE_RIGHT on MEDIA_PANEL anchors right of primary container with custom offset
        val rightMedia = WindowDescriptor(
            windowKey = "cinema-side",
            rootNodeId = 10,
            role = WindowRole.MEDIA_PANEL,
            placement = WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT,
            anchorOffsetDp = 44f,
        )
        assertEquals(
            ResolvedContainerPlacement(
                kind = ResolvedContainerPlacementKind.RIGHT_OF_ANCHOR,
                anchorContainerId = "default_main_container",
                offsetDp = 44f,
            ),
            PicoWindowPlacementResolver.resolve(
                role = WindowRole.MEDIA_PANEL,
                descriptor = rightMedia,
                availableContainerIds = available,
                excludedContainerIds = companions,
            ),
        )

        // 3. Explicit CENTERED / DEFAULT / FLOATING on MEDIA_PANEL -> SYSTEM_NONE
        for (policy in listOf(
            WindowPlacementPolicy.CENTERED,
            WindowPlacementPolicy.DEFAULT,
            WindowPlacementPolicy.FLOATING,
        )) {
            val desc = WindowDescriptor(
                windowKey = "cinema-$policy",
                rootNodeId = 11,
                role = WindowRole.MEDIA_PANEL,
                placement = policy,
            )
            val resolved = PicoWindowPlacementResolver.resolve(
                role = WindowRole.MEDIA_PANEL,
                descriptor = desc,
                availableContainerIds = available,
                excludedContainerIds = companions,
            )
            assertEquals(ResolvedContainerPlacementKind.SYSTEM_NONE, resolved.kind)
            assertNull(resolved.anchorContainerId)
        }
    }

    @Test
    fun `SECONDARY defaults to SIDE_BY_SIDE_RIGHT, clamps negative offset, and falls back when no primary anchor exists`() {
        val available = listOf(
            "companion_hud",
            "default_main_container",
            PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
        )
        val companions = setOf("companion_hud")

        // Default SECONDARY uses SIDE_BY_SIDE_RIGHT with default anchorOffsetDp
        val defaultResolved = PicoWindowPlacementResolver.resolve(
            role = WindowRole.SECONDARY,
            descriptor = null,
            availableContainerIds = available,
            excludedContainerIds = companions,
        )
        assertEquals(
            ResolvedContainerPlacement(
                kind = ResolvedContainerPlacementKind.RIGHT_OF_ANCHOR,
                anchorContainerId = "default_main_container",
                offsetDp = WindowDefaults.ANCHOR_OFFSET_DP,
            ),
            defaultResolved,
        )

        // Negative offset clamps cleanly to 0f
        val negOffsetDesc = WindowDescriptor(
            windowKey = "inspector",
            rootNodeId = 20,
            role = WindowRole.SECONDARY,
            placement = WindowPlacementPolicy.SIDE_BY_SIDE_RIGHT,
            anchorOffsetDp = -12f,
        )
        assertEquals(
            0f,
            PicoWindowPlacementResolver.resolve(
                role = WindowRole.SECONDARY,
                descriptor = negOffsetDesc,
                availableContainerIds = available,
                excludedContainerIds = companions,
            ).offsetDp,
            0.001f,
        )

        // When only excluded/self containers exist, safely falls back to SYSTEM_NONE
        assertEquals(
            ResolvedContainerPlacement(ResolvedContainerPlacementKind.SYSTEM_NONE),
            PicoWindowPlacementResolver.resolve(
                role = WindowRole.SECONDARY,
                descriptor = negOffsetDesc,
                availableContainerIds = listOf(
                    "companion_hud",
                    PicoSpatialRuntime.SECONDARY_CONTAINER_ID,
                    PicoSpatialRuntime.MEDIA_CONTAINER_ID,
                ),
                excludedContainerIds = companions,
            ),
        )
    }
}

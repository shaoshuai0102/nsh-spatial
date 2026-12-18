package io.nsh.spatial.pico

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoCompanionWindowTrackerTest {

    private data class FakeContainer(
        val isWindow: Boolean,
        val name: String?,
        val tag: String?,
        val throwOnTagRead: Boolean = false,
    )

    private val fakeReader = object : PicoSdkContainerCompat.ContainerTagReader {
        override fun isWindowContainer(container: Any): Boolean = (container as FakeContainer).isWindow

        override fun getName(container: Any): String? = (container as FakeContainer).name

        override fun readTag(container: Any): String? {
            val fake = container as FakeContainer
            if (fake.throwOnTagRead) {
                throw IllegalStateException("unreadable tag metadata")
            }
            return fake.tag
        }
    }

    @Test
    fun `first show opens directly without restore and subsequent show restores existing container`() {
        val tracker = PicoCompanionWindowTracker()

        // First open with SDK reporting ABSENT -> OPEN_NEW (zero restoreWindowContainerForce calls)
        assertEquals(
            CompanionShowAction.OPEN_NEW,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.ABSENT,
            ),
        )
        // First open even if SDK presence is UNKNOWN -> OPEN_NEW (never blindly calls restore)
        assertEquals(
            CompanionShowAction.OPEN_NEW,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.UNKNOWN,
            ),
        )

        tracker.markOpened("stage_hud_container", "stage_hud")
        assertTrue(tracker.hasLocalRecord("stage_hud_container", "stage_hud"))

        // Subsequent show while container exists in SDK -> RESTORE_EXISTING
        assertEquals(
            CompanionShowAction.RESTORE_EXISTING,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.PRESENT,
            ),
        )
        // Subsequent show when SDK probe is UNKNOWN but local record exists -> RESTORE_EXISTING
        assertEquals(
            CompanionShowAction.RESTORE_EXISTING,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.UNKNOWN,
            ),
        )

        // If container was externally destroyed (SDK reports ABSENT), drop stale local record and OPEN_NEW
        assertEquals(
            CompanionShowAction.OPEN_NEW,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.ABSENT,
            ),
        )
        assertFalse(tracker.hasLocalRecord("stage_hud_container", "stage_hud"))
    }

    @Test
    fun `hide skips absent companion container and close clears local record`() {
        val tracker = PicoCompanionWindowTracker()

        assertEquals(
            CompanionHideAction.SKIP_ABSENT,
            tracker.resolveHideAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.ABSENT,
            ),
        )
        assertEquals(
            CompanionHideAction.SKIP_ABSENT,
            tracker.resolveHideAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.UNKNOWN,
            ),
        )

        tracker.markOpened("stage_hud_container", "stage_hud")
        assertEquals(
            CompanionHideAction.MINIMIZE_OR_CLOSE,
            tracker.resolveHideAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.PRESENT,
            ),
        )

        tracker.markClosed("stage_hud_container", "stage_hud")
        assertFalse(tracker.hasLocalRecord("stage_hud_container", "stage_hud"))
        assertEquals(
            CompanionShowAction.OPEN_NEW,
            tracker.resolveShowAction(
                containerId = "stage_hud_container",
                tag = "stage_hud",
                sdkPresence = PicoSdkContainerCompat.ContainerPresence.UNKNOWN,
            ),
        )
    }

    @Test
    fun `probeMatchingContainer accurately distinguishes PRESENT, ABSENT, and UNKNOWN`() {
        // Empty registry -> ABSENT
        assertEquals(
            PicoSdkContainerCompat.ContainerPresence.ABSENT,
            PicoSdkContainerCompat.probeMatchingContainer(emptyList<Any>(), "hud", "stage_hud", fakeReader),
        )

        val liveContainers = listOf(
            FakeContainer(isWindow = false, name = "hud", tag = "stage_hud"), // non-window (e.g. Stage) ignored
            FakeContainer(isWindow = true, name = "main_window", tag = null),
            FakeContainer(isWindow = true, name = "hud", tag = "other_tag"),
        )

        // Name matches but tag differs -> ABSENT
        assertEquals(
            PicoSdkContainerCompat.ContainerPresence.ABSENT,
            PicoSdkContainerCompat.probeMatchingContainer(liveContainers, "hud", "stage_hud", fakeReader),
        )
        // Null tag matches any window container with same name -> PRESENT
        assertEquals(
            PicoSdkContainerCompat.ContainerPresence.PRESENT,
            PicoSdkContainerCompat.probeMatchingContainer(liveContainers, "hud", null, fakeReader),
        )
        // Exact name + tag match -> PRESENT
        assertEquals(
            PicoSdkContainerCompat.ContainerPresence.PRESENT,
            PicoSdkContainerCompat.probeMatchingContainer(liveContainers, "hud", "other_tag", fakeReader),
        )

        // Same-name window container whose tag metadata cannot be read -> UNKNOWN (safe fallback)
        val unreadable = listOf(
            FakeContainer(isWindow = true, name = "hud", tag = "stage_hud", throwOnTagRead = true),
        )
        assertEquals(
            PicoSdkContainerCompat.ContainerPresence.UNKNOWN,
            PicoSdkContainerCompat.probeMatchingContainer(unreadable, "hud", "stage_hud", fakeReader),
        )
    }
}

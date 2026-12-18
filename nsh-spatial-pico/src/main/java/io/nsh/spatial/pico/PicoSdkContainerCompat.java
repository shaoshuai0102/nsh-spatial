package io.nsh.spatial.pico;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import androidx.annotation.Nullable;
import com.pico.spatial.core.container.SpatialContainer;
import com.pico.spatial.core.container.SpatialContainerApis;
import com.pico.spatial.core.container.SpatialContainerManager;
import com.pico.spatial.core.container.SpatialContainerType;
import com.pico.spatial.ui.platform.containers.SpatialNavigator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import kotlin.jvm.functions.Function0;

/**
 * Package-private Java interop shim encapsulating PICO Spatial SDK 6.3.4 container internals.
 *
 * <p>Must remain in Java (`javac`) because `kotlinc` forbids cross-module calls to Kotlin
 * {@code internal} accessors mangled with {@code $spatialsdk_core_core}. Centralizing these hooks
 * inside {@code io.nsh.spatial.pico} eliminates every {@code $spatialsdk_core_core} leak from
 * downstream host applications and resolves PICO SDK's {@code "There is no stage open"} failure
 * when restoring 2D {@code WindowContainer}s after a {@code Stage} has already closed.
 */
final class PicoSdkContainerCompat {

    interface StageOpenCheckerSlot {
        @Nullable
        Function0<Boolean> get();

        void set(Function0<Boolean> checker);
    }

    interface CheckedAction<T> {
        T run();
    }

    private static final Object STAGE_CHECKER_LOCK = new Object();
    private static final Function0<Boolean> ALWAYS_OPEN_CHECKER = () -> Boolean.TRUE;

    static final StageOpenCheckerSlot DEFAULT_STAGE_CHECKER_SLOT = new StageOpenCheckerSlot() {
        @Override
        @Nullable
        public Function0<Boolean> get() {
            return SpatialContainerApis.INSTANCE.getStageOpenChecker$spatialsdk_core_core();
        }

        @Override
        public void set(Function0<Boolean> checker) {
            SpatialContainerApis.INSTANCE.setStageOpenChecker$spatialsdk_core_core(checker);
        }
    };

    private PicoSdkContainerCompat() {}

    static <T> T withStageOpenOverride(StageOpenCheckerSlot slot, CheckedAction<T> action) {
        synchronized (STAGE_CHECKER_LOCK) {
            Function0<Boolean> previous = null;
            boolean slotReadable = false;
            try {
                previous = slot.get();
                slotReadable = true;
                slot.set(ALWAYS_OPEN_CHECKER);
            } catch (Throwable ignored) {
                // Non-spatial JVM environment or uninitialized SDK state; proceed directly with action.
            }
            try {
                return action.run();
            } finally {
                if (slotReadable && previous != null) {
                    try {
                        slot.set(previous);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    static <T> T withStageOpenOverride(CheckedAction<T> action) {
        return withStageOpenOverride(DEFAULT_STAGE_CHECKER_SLOT, action);
    }

    static boolean restoreWindowContainerForce(String containerName, @Nullable String tag) {
        try {
            Boolean ok = withStageOpenOverride(
                    () -> SpatialContainerManager.restoreWindowContainer(containerName, tag)
            );
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean restoreWindowContainerForce(SpatialNavigator navigator) {
        if (navigator == null) return false;
        try {
            Boolean ok = withStageOpenOverride(navigator::restoreWindowContainer);
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean restoreWindowContainerForce(
            SpatialNavigator navigator,
            String containerName,
            @Nullable String tag
    ) {
        if (navigator == null) return false;
        try {
            Boolean ok = withStageOpenOverride(
                    () -> navigator.restoreWindowContainer(containerName, tag)
            );
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean minimizeWindowContainerSafe(String containerName, @Nullable String tag) {
        try {
            Boolean ok = withStageOpenOverride(
                    () -> SpatialContainerManager.minimizeWindowContainer(containerName, tag)
            );
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean minimizeWindowContainerSafe(SpatialNavigator navigator) {
        if (navigator == null) return false;
        try {
            Boolean ok = withStageOpenOverride(navigator::minimizeWindowContainer);
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean minimizeWindowContainerSafe(
            SpatialNavigator navigator,
            String containerName,
            @Nullable String tag
    ) {
        if (navigator == null) return false;
        try {
            Boolean ok = withStageOpenOverride(
                    () -> navigator.minimizeWindowContainer(containerName, tag)
            );
            return Boolean.TRUE.equals(ok);
        } catch (Throwable t) {
            return false;
        }
    }

    static int restoreAllRegisteredPlanarContainers(@Nullable Set<String> excludedContainerNames) {
        List<SpatialContainer> snapshot = snapshotRegisteredPlanarContainers(excludedContainerNames);
        if (snapshot.isEmpty()) return 0;
        return withStageOpenOverride(() -> {
            int restoredCount = 0;
            for (SpatialContainer container : snapshot) {
                try {
                    int id = container.getContainerId$spatialsdk_core_core();
                    if (SpatialContainerManager.restoreWindowContainerById(id)) {
                        restoredCount++;
                    }
                } catch (Throwable ignored) {
                }
            }
            return restoredCount;
        });
    }

    static boolean minimizeAllRegisteredPlanarContainers(@Nullable Set<String> excludedContainerNames) {
        List<SpatialContainer> snapshot = snapshotRegisteredPlanarContainers(excludedContainerNames);
        if (snapshot.isEmpty()) return false;
        return withStageOpenOverride(() -> {
            boolean allOk = true;
            for (SpatialContainer container : snapshot) {
                try {
                    int id = container.getContainerId$spatialsdk_core_core();
                    if (!SpatialContainerManager.minimizeWindowContainerById(id)) {
                        allOk = false;
                    }
                } catch (Throwable t) {
                    allOk = false;
                }
            }
            return allOk;
        });
    }

    private static List<SpatialContainer> snapshotRegisteredPlanarContainers(
            @Nullable Set<String> excludedContainerNames
    ) {
        List<SpatialContainer> result = new ArrayList<>();
        try {
            HashMap<Integer, SpatialContainer> map =
                    SpatialContainerManager.INSTANCE.getContainers$spatialsdk_core_core();
            if (map == null || map.isEmpty()) return result;
            Collection<SpatialContainer> values = new ArrayList<>(map.values());
            for (SpatialContainer container : values) {
                if (container == null) continue;
                if (container.getType() != SpatialContainerType.WINDOW_CONTAINER) continue;
                String name = container.getName();
                if (excludedContainerNames != null && name != null && excludedContainerNames.contains(name)) {
                    continue;
                }
                result.add(container);
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    static void closeStageById(String stageId) {
        if (stageId == null || stageId.isEmpty()) return;
        try {
            SpatialContainerManager.closeStage(stageId);
        } catch (Throwable ignored) {
        }
    }

    static void openWindowContainer(
            Context context,
            String containerName,
            @Nullable String tag,
            @Nullable Bundle bundle
    ) {
        if (context == null || containerName == null) return;
        try {
            SpatialContainerManager.openWindowContainer(context, containerName, tag, bundle);
        } catch (Throwable ignored) {
        }
    }

    static void closeWindowContainer(String containerName, @Nullable String tag) {
        if (containerName == null) return;
        try {
            SpatialContainerManager.closeWindowContainer(containerName, tag);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    static SpatialContainer tryRetrieveContainer(@Nullable Activity activity) {
        if (activity == null) return null;
        try {
            return SpatialContainerManager.retrieveSpatialContainer(activity, null);
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    static String getDefaultContainerName() {
        try {
            return SpatialContainerManager.INSTANCE.getDefaultContainerName$spatialsdk_core_core();
        } catch (Throwable t) {
            return null;
        }
    }
}

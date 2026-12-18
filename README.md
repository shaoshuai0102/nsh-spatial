# nsh-spatial

**Upstream-aligned Android multi-window kernel, vendor-neutral Jetpack Compose renderer, and PICO OS 6 Spatial XR runtime for [NSH (Native Shell)](https://github.com/longbridge/nsh) (`v0.6.0`).**

Write your app once in TSX (sharing 100% of business logic, reactive signals, layouts, and signed `.nshpkg` OTA across Web, iOS, Android Phone/Tablet, Android TV, and Spatial XR), and unlock native **multi-window Android / XR workspaces** and **100% Jetpack Compose Spatial UI** on **PICO OS 6.3+**—with frosted-glass `WindowContainer`s, out-of-process eye-gaze hover (`spatialHoverEffect`), explicit 3D Z-axis elevation, floating `Augment` navigation docks, companion HUD containers, and Full Space `Stage` (2D/3D Curved IMAX Cinema, 180°/360° VR Dome, or custom `@Composable` Stage scenes).

## Why `nsh-spatial`?

Upstream `longbridge/nsh` keeps a single imperative Android `View` renderer (`Mounter.java`) in core while defining a general multi-window architecture in `docs/dev/window-model.md` (see [longbridge/nsh#5013](https://github.com/longbridge/nsh/issues/5013)).

`nsh-spatial v0.6.0` bridges both worlds **without forking a single line of NSH Rust code**:

1. **Anchored on official prebuilt `libnsh.so` (`v0.9.0`)**: Downloads and SHA-256-verifies the official `nsh-embed-android.zip` release artifact, preserving all non-UI JNI helpers (`Native`, `TextLayouts`, `Net`, `Images`, `Audio`, `Permissions`, `NshTrust`, `NshPackage`).
2. **Pure Android Multi-Window Kernel (`:nsh-window-android`)**: A standalone pure-Android library (**zero** Jetpack Compose plugin/dependencies, **zero** `com.pico.*` imports) implementing `WindowRegistry`, `PlatformWindowDriver`, `MultiWindowStageTracker`, and `AndroidMultiWindowLifecycle`—ready to merge 1:1 into upstream `nsh-platform-android`.
3. **100% Vendor-Neutral Jetpack Compose Renderer (`:nsh-compose-renderer`)**: Decodes `encode.rs`'s binary mount batches directly into a fine-grained Compose `SnapshotState` tree laid out with Rust/Taffy exact coordinates and orthogonal passive `:hover`/`:active` pointer routing (**zero** `com.pico.*` imports).
4. **Closed-Loop PICO OS 6 Spatial Runtime (`:nsh-spatial-pico`)**: Implements `PlatformWindowDriver` on PICO Spatial SDK `6.3.4` with race-free `N`-window coexistence (plus opt-in `singletonRoleSlot`), Java-encapsulated SDK container recovery (`PicoSdkContainerCompat`), companion HUD window management, debounced multi-Activity lifecycle closure, and first-class custom `Stage` & `extraContainers` mounting.
5. **Zero Duplicated TSX Code (`packages/nsh-spatial` `0.6.0`)**: Splits platform-neutral multi-window primitives (`src/window.tsx`: `<AppWindow>`, `focusAppWindow`, `closeAppWindow`, `appWindow.*` protocol with automatic `spatial.window.*` fallback) from spatial extensions (`src/spatial.ts`), keeping `<SpatialWindow>` as a 100% compatible alias.

## 4-Layer Modular Architecture

Mechanical boundary invariants are enforced on every build by `WindowArchitectureBoundaryTest`:

| Layer / Module | Artifact | Description |
|---|---|---|
| `:nsh-window-android` | `nsh-window-android-0.6.0.aar` | **Pure Android multi-window kernel** (`com.longbridge.nsh.window`): `WindowRole`, `WindowPlacementPolicy`, `WindowSpec`, `WindowDescriptor`, `WindowRegistry`, `PlatformWindowDriver`, `MultiWindowStageTracker`, `AndroidMultiWindowLifecycle`. Zero Compose & zero PICO dependencies. |
| `:nsh-compose-renderer` | `nsh-compose-renderer-embed-0.6.0.aar` | **Vendor-neutral Jetpack Compose renderer** (`com.longbridge.nsh.compose`): `BatchDecoder`, `NodeTree`, `ComposeNodeRenderer`, `SpatialDecorator` SPI, and `AppWindowHost` reactive bridge. Zero `com.pico.*` imports. |
| `:nsh-spatial-pico` | `nsh-spatial-pico-0.6.0.aar` | **PICO Spatial SDK `6.3.4` adapter** (`io.nsh.spatial.pico`): `PicoSpatialRuntime`, `mountNshSpatialApp` (with custom `stageContent` & `extraContainers`), `PicoStageVideoController`, `PicoSpatialDecorator`, `PicoSdkContainerCompat`. |
| `packages/nsh-spatial` | `nsh-spatial@0.6.0` | **TypeScript/TSX progressive SDK**: `src/window.tsx` (`<AppWindow>`, `appWindow.*`), `src/spatial.ts` (`openSpatialStage`, `setSpatialToolbar`), `src/index.tsx` (`<SpatialWindow>` alias). |
| `sample-app` | `sample-app-debug.apk` | Runnable PICO OS 6.3.4 Spatial Demo APK showcasing frosted glass, 3D Z-axis hover cards, multi-window inspector panels, top `Augment` navigation dock, and Full Space VR stage. |

- [Multi-Window Contract & Upstream Mapping](docs/window-contract.md)
- [Spatial Architecture & VR Multi-Window Best Practices](docs/architecture.md)

## Quick Start

```bash
# 1. Run full unit test suite (architecture boundary fences, WindowRegistry, lifecycle, BatchDecoder, Stage gestures)
./gradlew testDebugUnitTest

# 2. Build release AARs & sample APK
./gradlew :sample-app:assembleDebug \
  :nsh-window-android:assembleRelease \
  :nsh-compose-renderer:packageEmbedReleaseAar \
  :nsh-spatial-pico:assembleRelease
```

## Requirements

- Android SDK Platform 35, JDK 17+
- PICO Spatial SDK `6.3.4` (fetched automatically from Volcengine Maven for `:nsh-spatial-pico`)
- Upstream NSH `v0.9.0` (fetched & SHA-256 verified automatically by Gradle)

## License

Apache-2.0. Built on top of the binary ABI of [longbridge/nsh](https://github.com/longbridge/nsh) (Apache-2.0).

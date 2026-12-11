# nsh-spatial

**Native Jetpack Compose + PICO OS 6 Spatial XR renderer and multi-window runtime for [NSH (Native Shell)](https://github.com/longbridge/nsh).**

Write your app once in TSX (sharing 100% of business logic, state, layouts, and signed `.nshpkg` OTA across Web, iOS, Android Phone/Tablet, Android TV, and Spatial XR), and render it **100% natively in Jetpack Compose Spatial UI** on **PICO Space Pro (PICO OS 6.3+)**—with frosted glass `WindowContainer`s, out-of-process eye-gaze hover (`spatialHoverEffect`), true 3D Z-axis elevation (`zOffset`), floating `Augment` bars, **multi-window (`WindowContainer` per root)**, and Full Space `Stage` (2D Cinema & 180°/360° SBS VR video).

## Why `nsh-spatial`?

Upstream `longbridge/nsh` keeps a single imperative Android `View` renderer (`Mounter.java`) in core and declined adding a second Jetpack Compose renderer (see [longbridge/nsh#5013](https://github.com/longbridge/nsh/issues/5013)).

`nsh-spatial` solves this **without forking a single line of NSH Rust code**:

1. **Anchored on official prebuilt `libnsh.so` (`v0.9.0`)**: Downloads and SHA-256-verifies the official `nsh-embed-android.zip` release artifact, keeping all non-UI JNI helpers (`Native`, `TextLayouts`, `Net`, `Images`, `Audio`, `Permissions`, `NshTrust`, `NshPackage`).
2. **100% Pure Jetpack Compose Spatial UI Renderer (`SpatialComposeMounter`)**: Intercepts `NshView.submit(byte[], Object[], long)` and decodes `encode.rs`'s little-endian mount batches directly into a fine-grained Compose snapshot state tree laid out with Rust/Taffy exact coordinates—zero `android.view.View` / `ComposeView` nesting overhead.
3. **True Multi-Window Spatial Runtime (`SpatialRuntime`)**: Leverages NSH's built-in `Native.rootSize(handle, rootId, w, h, ...)` multi-root layout support so a single JS/Taffy engine drives:
   - Primary frosted-glass `WindowContainer` (`ROOT_ID = 0`) + floating `Augment` navigation rail;
   - Unlimited independent, movable, resizable secondary `WindowContainer`s (e.g., side-by-side Detail, Queue, or floating 2D Video window);
   - Full Space `Stage` (`StageStyle.Full` / `StageStyle.Progressive` dimming) for 2D Cinema and 180°/360° stereoscopic VR video (`VideoComponent` + `SurfaceRenderTexture` + pluggable `Media3`/`ExoPlayer`).
4. **Zero Duplicated TSX Code (`packages/nsh-spatial`)**: Progressive-enhancement TypeScript helpers gracefully degrade on 2D targets (Web, iOS, Android Phone/TV) while unlocking native multi-window, glass, 3D card pop-out, and Full Space VR on PICO OS 6.

## Upstream-Aligned Modular Architecture

Designed explicitly to align with `longbridge/nsh`'s layering philosophy (`docs/dev/window-model.md`, `nshm` platform extensions) so vendor-neutral layers can be upstreamed cleanly without vendor SDK lock-in:

| Module | Description |
|---|---|
| `nsh-compose-renderer` | **100% vendor-neutral** Android Jetpack Compose renderer & multi-window host (`AppWindowHost`, `BatchDecoder`, `NodeTree`, `ComposeNodeRenderer`, `SpatialDecorator` SPI). Zero `com.pico.*` imports (enforced by unit test). |
| `nsh-spatial-pico` | PICO Spatial SDK `6.3.4` platform extension (`PicoSpatialDecorator`, `PicoSpatialRuntime`, multi-`WindowContainer`, floating `Toolbar` ornament, `SpatialPopup`, Full Space `Stage` + procedural 180° VR hemisphere & curved IMAX `VideoComponent` meshes). |
| `packages/nsh-spatial` | Vendor-neutral TypeScript/TSX progressive spatial API (`isSpatialHost`, `SpatialWindow`, `setSpatialToolbar`, `openSpatialStage`, `spatialElevationId`). |
| `sample-app` | Runnable PICO OS 6.3.4 Spatial Demo APK showcasing frosted glass, 3D Z-axis hover cards, multi-window detail panels, floating `Toolbar` ornament, and Full Space 180° SBS VR stage. |
| `docs/architecture.md` | Full architecture, binary batch protocol mapping, and VR/Spatial multi-window best practices. |

## Quick Start

```bash
# 1. Fetch official NSH v0.9.0 runtime & run unit tests (BatchDecoder, Multi-Window model, Vendor-Neutral boundary)
./gradlew :nsh-compose-renderer:testDebugUnitTest

# 2. Build the PICO OS 6.3.4 sample APK
./gradlew :sample-app:assembleDebug

# 3. Run on PICO Emulator 6.3
pico-cli emulator start --avd Pico_Emulator_6_3
adb install -r sample-app/build/outputs/apk/debug/sample-app-debug.apk
```

## Requirements

- Android SDK Platform 35, JDK 17+
- PICO Spatial SDK `6.3.4` (fetched automatically from Volcengine Maven)
- PICO OS 6.3+ device (e.g., PICO Space Pro) or PICO Emulator `6.3.0`
- Upstream NSH `v0.9.0` (fetched & SHA-256 verified automatically by Gradle)

## License

Apache-2.0. Built on top of the binary ABI of [longbridge/nsh](https://github.com/longbridge/nsh) (Apache-2.0).

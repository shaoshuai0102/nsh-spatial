# nsh-spatial

**Upstream-aligned Android multi-window kernel, vendor-neutral Jetpack Compose renderer, and PICO OS 6 Spatial XR runtime for [NSH (Native Shell)](https://github.com/longbridge/nsh) (`v0.9.0`).**

Write your app once in TSX (sharing 100% of business logic, reactive signals, layouts, and signed `.nshpkg` OTA across Web, iOS, Android Phone/Tablet, Android TV, and Spatial XR), and unlock native **multi-window Android / XR workspaces** and **100% Jetpack Compose Spatial UI** on **PICO OS 6.3+**—with frosted-glass `WindowContainer`s, out-of-process eye-gaze hover (`spatialHoverEffect`), explicit 3D Z-axis elevation, floating `Augment` navigation docks, companion HUD containers, and Full Space `Stage` (2D/3D Curved IMAX Cinema, 180°/360° VR Dome, or custom `@Composable` Stage scenes).

## Why `nsh-spatial`?

Upstream `longbridge/nsh` keeps a single imperative Android `View` renderer (`Mounter.java`) in core while defining a general multi-window architecture in `docs/dev/window-model.md` (see [longbridge/nsh#5013](https://github.com/longbridge/nsh/issues/5013)).

`nsh-spatial` bridges both worlds **without forking a single line of NSH Rust code**:

1. **Anchored on official prebuilt `libnsh.so` (`v0.12.0`)**: Downloads and SHA-256-verifies the official `nsh-embed-android.zip` release artifact, preserving all non-UI JNI helpers (`Native`, `TextLayouts`, `Net`, `Images`, `Audio`, `Permissions`, `NshTrust`, `NshPackage`).
2. **Pure Android Multi-Window Kernel (`:nsh-window-android`)**: A standalone pure-Android library (**zero** Jetpack Compose plugin/dependencies, **zero** `com.pico.*` imports) implementing `WindowRegistry`, `PlatformWindowDriver`, `MultiWindowStageTracker`, and `AndroidMultiWindowLifecycle`—ready to merge 1:1 into upstream `nsh-platform-android`.
3. **100% Vendor-Neutral Jetpack Compose Renderer (`:nsh-compose-renderer`)**: Decodes `encode.rs`'s binary mount batches directly into a fine-grained Compose `SnapshotState` tree laid out with Rust/Taffy exact coordinates and orthogonal passive `:hover`/`:active` pointer routing (**zero** `com.pico.*` imports).
4. **Closed-Loop PICO OS 6 Spatial Runtime (`:nsh-spatial-pico`)**: Implements `PlatformWindowDriver` on PICO Spatial SDK `6.3.4` with race-free `N`-window coexistence (plus opt-in `singletonRoleSlot`), Java-encapsulated SDK container recovery (`PicoSdkContainerCompat`), companion HUD window management, debounced multi-Activity lifecycle closure, and first-class custom `Stage` & `extraContainers` mounting.
5. **Zero Duplicated TSX Code (`packages/nsh-spatial`)**: Splits platform-neutral multi-window primitives (`src/window.tsx`: `<AppWindow>`, `focusAppWindow`, `closeAppWindow`, `appWindow.*` protocol with automatic `spatial.window.*` fallback) from spatial extensions (`src/spatial.ts`), keeping `<SpatialWindow>` as a 100% compatible alias.

## 4-Layer Modular Architecture

Mechanical boundary invariants are enforced on every build by `WindowArchitectureBoundaryTest`:

| Layer / Module | Artifact | Description |
|---|---|---|
| `:nsh-window-android` | `nsh-window-android-0.9.0.aar` | **Pure Android multi-window kernel** (`com.longbridge.nsh.window`): `WindowRole`, `WindowPlacementPolicy`, `WindowSpec`, `WindowDescriptor`, `WindowRegistry`, `PlatformWindowDriver`, `MultiWindowStageTracker`, `AndroidMultiWindowLifecycle`. Zero Compose & zero PICO dependencies. |
| `:nsh-compose-renderer` | `nsh-compose-renderer-embed-0.9.0.aar` | **Vendor-neutral Jetpack Compose renderer** (`com.longbridge.nsh.compose`): `BatchDecoder`, `NodeTree`, `ComposeNodeRenderer`, `SpatialDecorator` SPI, and `AppWindowHost` reactive bridge. Zero `com.pico.*` imports. |
| `:nsh-spatial-pico` | `nsh-spatial-pico-0.9.0.aar` | **PICO Spatial SDK `6.3.4` adapter** (`io.nsh.spatial.pico`): `PicoSpatialRuntime`, `mountNshSpatialApp` (with custom `stageContent` & `extraContainers`), `PicoStageVideoController`, `PicoSpatialDecorator`, `PicoSdkContainerCompat`. |
| `packages/nsh-spatial` | `nsh-spatial@0.7.0` | **TypeScript/TSX progressive SDK**: `src/window.tsx` (`<AppWindow>`, `appWindow.*`), `src/spatial.ts` (`openSpatialStage`, `setSpatialToolbar`), `src/index.tsx` (`<SpatialWindow>` alias). |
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

## Android runtime and PICO glass

Use the Java helpers and `libnsh.so` from the same official NSH release. The embed AAR provides the
Compose `NshView`, so remove `NshView.class` and `NshView$*.class` from the host's official NSH AAR.
The runtime selects its default protocol from the installed Java helpers. Hosts can pin the protocol
explicitly and receive an error before engine creation if the helper signature disagrees.

| Host NSH runtime | Protocol | PICO `host.params.nativeGlass` |
|---|---|---|
| `v0.12.0` | `NshProtocolVersion.V0_12_0` | `1` when published via `buildSpatialCapabilities` |
| `v0.10.1` | `NshProtocolVersion.V0_10_1` | `1` when published via `buildSpatialCapabilities` |
| `v0.9.0` | `NshProtocolVersion.V0_9_0` | Absent |

```kotlin
import com.longbridge.nsh.compose.protocol.NshProtocolVersion
import io.nsh.spatial.pico.PicoSpatialRuntime

val runtime = PicoSpatialRuntime(application, NshProtocolVersion.V0_12_0, false)
val nsh = runtime.session.nshView
nsh.setParams(runtime.buildSpatialCapabilities(extraParams))
check(nsh.loadAssetBundle("nsh"))
// Pass the same runtime to mountNshSpatialApp(runtime = runtime, ...).
```

With v0.12.0, the single-argument launcher reads `nsh/assets/nsh-updater.json`. A signed
`.nshpkg` downloaded by `nsh/updater` can replace the running app in the same session via
`restartToPackage()`. Legacy v0.9.0 and v0.10.1 hosts retain the explicit
`loadAssetBundle("nsh", true)` entry for package loading.

On PICO, `glassEffect: "regular"` selects Vibrant Regular and `"clear"` selects Vibrant Thin.
Each node resolves one material, in order of official glass, `nsh:glass:*`, and `backdropFilter`.
The PICO dark palette uses a single #090A0D tint at 65% for independent glass surfaces. An explicit
`glassTintColor` supplies that tint instead. The `interactive` token enables an active material
highlight. Use a transparent TSX background to show the material. An opaque background covers it.

Main and glass-enabled secondary window roots retain their window surface and text treatment in
both frosted and translucent modes. Independent menus and media controls select their own material.
The `nativeID` elevation, legacy glass thicknesses, and window material switches keep their existing APIs.

The v0.12.0 decoder handles the Android batch layout, including the new style, text, input, image,
navigation, and command records. The Compose backend renders its existing window, glass, and scroll
surfaces and handles the new disabled flag on interactive nodes. Shared-element transitions, polygon
clipping, skew, GPU textures, and native Android web, media-session, and notification commands are
consumed for batch alignment. Their presentation is outside the current Compose backend.

## Requirements

- Android SDK Platform 35, JDK 17+
- PICO Spatial SDK `6.3.4` (fetched automatically from Volcengine Maven for `:nsh-spatial-pico`)
- Upstream NSH `v0.12.0` (fetched & SHA-256 verified automatically by Gradle). Embed hosts can also supply official NSH `v0.10.1` or `v0.9.0`.

## License

Apache-2.0. Built on top of the binary ABI of [longbridge/nsh](https://github.com/longbridge/nsh) (Apache-2.0).

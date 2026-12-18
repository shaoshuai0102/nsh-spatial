# `nsh-spatial` Architecture & Spatial Multi-Window Best Practices (`v0.6.0`)

## 1. Zero-Fork 4-Layer Architecture (Anchored on `longbridge/nsh v0.9.0`)

```
TSX App Bundle (.nshpkg / assets/nsh) + packages/nsh-spatial (0.6.0)
  ├── src/window.tsx   — <AppWindow>, focusAppWindow, closeAppWindow, appWindow.* IPC
  └── src/spatial.ts   — setSpatialToolbar, openSpatialStage, spatialElevationId
        │  (QuickJS + SolidJS signals + Taffy Flexbox/Grid + StaticLayout measurement)
        ▼
  libnsh.so (official prebuilt v0.9.0, unmodified)
        │  JNI: NshView.submit(byte[] ops, Object[] objects, long seq)
        │       Native.afterBatch(seq) / Native.tick(nowNs)
        │       Native.resize(handle, w, h) / Native.rootSize(handle, nodeId, w, h, ...)
        ▼
  Layer 1 · :nsh-window-android (Pure Android SDK + Kotlin, ZERO Compose, ZERO PICO)
  ├── WindowModel                 — WindowRole, WindowPlacementPolicy, WindowSpec, WindowDescriptor
  ├── WindowRegistry              — Race-free spec lookup, N-window coexistence / singletonRoleSlot
  ├── PlatformWindowDriver        — OS windowing SPI (open/update/close/focus/minimize/restore)
  ├── MultiWindowStageTracker     — Transition grace, backgrounded Stage vs planar conflict, Dock debounce
  └── AndroidMultiWindowLifecycle — WeakReference<Activity> tracking & 650ms foreground state machine
        │
        ▼
  Layer 2 · :nsh-compose-renderer (Vendor-neutral Jetpack Compose, ZERO PICO)
  ├── BatchDecoder                — Decodes all 39 NSH opcodes (CREATE=0..NAV_SHADER=38)
  ├── NodeTree & AppWindowHost    — Fine-grained Compose SnapshotState + WindowRegistry bridge
  └── ComposeNodeRenderer         — Taffy exact layout, passive :hover/:active routing, SpatialDecorator SPI
        │
        ▼
  Layer 3 · :nsh-spatial-pico (PICO Spatial SDK 6.3.4)
  ├── PicoSdkContainerCompat.java — Package-private Java interop (eliminates $spatialsdk_core_core leaks)
  ├── PicoSpatialDecorator        — spatialHoverEffect, explicit Z elevation, Vibrant frosted glass
  └── PicoSpatialRuntime          — PlatformWindowDriver + Stage & companion container lifecycle:
      ├── DefaultWindowContainer("main")                   [Planar, Frosted Glass + Top Augment Dock]
      ├── WindowContainer("nsh_secondary_window", tag=key) [Planar, N Concurrent Movable Windows]
      ├── WindowContainer("nsh_media_window", tag=key)     [Planar, Borderless Floating Media Surface]
      ├── extraContainers (registered companion HUDs)      [Excluded from planar sweep & auto-closed]
      └── Stage("nsh_immersive_stage")                     [Built-in or custom stageContent Composable]
```

See [docs/window-contract.md](window-contract.md) for the complete cross-layer contract, wire protocol, and 1:1 mapping to upstream `longbridge/nsh` `docs/dev/window-model.md`.

### Why zero Rust fork works
In `longbridge/nsh v0.9.0`, `crates/nsh-platform-android/src/java.rs` binds only to `com.longbridge.nsh.NshView` and 7 non-UI utility classes (`TextLayouts`, `Net`, `Permissions`, `Activities`, `Picker`, `NativeProxy`, `NativeReceiver`). None of the legacy `View` rendering classes (`Mounter.java`, `Box.java`, `ScrollBox.java`, `ModalHost.java`) are referenced by `libnsh.so`.

Furthermore, `Native.rootSize(handle, nodeId, w, h, top, right, bottom, left)` is already built into `libnsh.so v0.9.0`. Every NSH `<Modal>` promoted by `<AppWindow>` receives its own independent Taffy layout pass whenever its backing OS window or `WindowContainer` is created or resized.

---

## 2. VR / Spatial Computing Multi-Window Best Practices

Designed for **PICO OS 6.3.4+** (high-PPD eye-tracking + hand pinch, ~1.75m ergonomic viewing plane):

### 2.1 Ergonomic Spatial Hierarchy (Shared Space vs. Full Space)
| Mode | Space State | Container | Best Practice |
|---|---|---|---|
| **Primary Workspace** | Shared Space | `DefaultWindowContainer("main")` | **1280×800 dp** Planar window at ~1.75m, `enableMaterialBackground = true` (`Material.Regular`), single outer smoked-glass root tint so passthrough light bleeds naturally without double-tinting nested wrappers. |
| **Primary Navigation** | Shared Space | Top-edge `Augment` Dock | Anchor primary tab navigation above the main glass frame (`z = +16dp`, gap `18dp`), leaving bottom and right edges unobstructed for OS drag bars and side-by-side secondary windows. |
| **Secondary Windows** | Shared Space | `WindowContainer("nsh_secondary_window", tag = key)` | **Independent movable side-by-side windows** (vendor-neutral default **960×720 dp**, `SIDE_BY_SIDE_RIGHT` at `56dp` offset). Supports arbitrary `N` concurrent windows, or opt-in `singletonRoleSlot = true` when an app prefers a single inspector slot. |
| **Floating 2D Media** | Shared Space | `WindowContainer("nsh_media_window", tag = key)` | **Borderless floating media surface** (`enableMaterialBackground = false`, default **1440×810 dp**) for watching 2D content alongside workspace windows. |
| **Companion HUDs** | Full / Shared | `extraContainers` + `registerCompanionWindow(id)` | Floating companion `WindowContainer`s excluded from planar workspace restore sweeps and secondary anchor candidates, and closed automatically upon exiting `Stage`. |
| **Full Space Stage** | Full Space | `Stage("nsh_immersive_stage")` | Either the built-in 2D/3D Curved IMAX & 180°/360° VR Dome scene (`PicoStageVideoController`) or a host-supplied `stageContent: @Composable () -> Unit` mounted cleanly in the single registered `Stage`. |

### 2.2 Eye-Gaze, Pointer Routing & Depth Rules
1. **Orthogonal passive pseudo-state routing**: Pure CSS `:hover` and `:active` decorators observe pointer passes passively (`PointerEventPass.Initial`) without attaching `combinedClickable` or nested `spatialHoverEffect` colliders, ensuring child visual decorators never steal parent clicks.
2. **Explicit 3D Z-axis elevation**: Reserve `spatialElevationId(zDp)` (`nsh:z:<dp>`) for intentional elevated surfaces so 2D cards never occlude popups, menus, or sticky headers.
3. **No double frosted glass**: Never stack `Modifier.backgroundMaterial` on the root of a `WindowContainer` that already has `enableMaterialBackground = true`.
4. **Deterministic Stage / Dock lifecycle**: Route Activity `onStart` / `onResume` / `onStop` / `onDestroy`, system Back (`handleBack`), and incoming intents (`handleIncomingIntent`) through `PicoSpatialRuntime` so Stage transitions, backgrounded Stage wake-up conflicts, and 650ms debounced foreground state work deterministically.

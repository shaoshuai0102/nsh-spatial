# Multi-Window Architecture & Upstream Contract

## 1. Design Goal: 4 Orthogonal Layers Ready for `longbridge/nsh` Upstream Convergence

`nsh-spatial` decouples Android multi-window management, Jetpack Compose rendering, vendor-specific Spatial XR runtime adapters, and TypeScript progressive primitives into four strictly orthogonal layers:

```
┌─────────────────────────────────────────────────────────────────────────┐
│ Layer 4 · packages/nsh-spatial (TypeScript / TSX)                       │
│   ├── src/window.tsx  — Vendor-neutral <AppWindow>, appWindow.* IPC     │
│   ├── src/spatial.ts  — Progressive Spatial XR / Stage primitives       │
│   └── src/index.tsx   — Unified entry + <SpatialWindow> compat alias    │
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │ NSH binary mount batches + host IPC
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Layer 3 · :nsh-spatial-pico (io.nsh.spatial.pico)                       │
│   PICO Spatial SDK 6.3.4 PlatformWindowDriver, multi-WindowContainer,   │
│   companion HUD containers, PicoSdkContainerCompat (Java), Full Space   │
│   Stage (custom stageContent & extraContainers SPI)                     │
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │ api(project(":nsh-compose-renderer"))
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Layer 2 · :nsh-compose-renderer (com.longbridge.nsh.compose)            │
│   100% vendor-neutral Jetpack Compose renderer (BatchDecoder, NodeTree, │
│   ComposeNodeRenderer, SpatialDecorator SPI, AppWindowHost bridge).     │
│   ZERO com.pico.* imports.                                              │
└───────────────────────────────────┬─────────────────────────────────────┘
                                    │ api(project(":nsh-window-android"))
                                    ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Layer 1 · :nsh-window-android (com.longbridge.nsh.window)               │
│   Pure Android multi-window kernel (1:1 prototype for upstream          │
│   crates/nsh-platform-android): WindowRole, WindowPlacementPolicy,      │
│   WindowSpec, WindowDescriptor, WindowRegistry, PlatformWindowDriver,   │
│   MultiWindowStageTracker, AndroidMultiWindowLifecycle.                 │
│   ZERO Jetpack Compose plugin/imports. ZERO com.pico.* imports.         │
└─────────────────────────────────────────────────────────────────────────┘
```

Because `:nsh-window-android` depends **exclusively** on the Android SDK, Kotlin standard library, and `androidx.core:core-ktx` / `androidx.annotation`, it can be merged directly into upstream `longbridge/nsh`'s imperative `View`-based `nsh-platform-android` (for Android Tablet/Desktop Freeform, DeX, ChromeOS, and Android XR) without pulling in Jetpack Compose or any vendor XR SDK.

---

## 2. Mapping to Upstream `longbridge/nsh` (`docs/dev/window-model.md`)

| Upstream `window-model.md` Concept | `:nsh-window-android` / `:nsh-compose-renderer` Implementation |
|---|---|
| **Single invisible App Host** owns QuickJS, reactive signals, and process lifetime | Single process-wide `NshView` (`libnsh.so` handle) + `WindowRegistry`; closing any secondary window never terminates the JS runtime |
| **Peer Window Roots** (`"main"` is simply conventional root `1`, not a privileged engine owner) | `WindowRole.MAIN` (`rootNodeId = 1`), `WindowRole.SECONDARY`, `WindowRole.MEDIA_PANEL`, and `WindowRole.POPUP` tracked uniformly as `WindowDescriptor` entries |
| **Independent per-window Taffy layout viewport** | `MAIN` reports live `dp` bounds via `Native.resize(handle, w, h)`; every secondary/media/popup root reports live `dp` bounds via `Native.rootSize(handle, rootNodeId, w, h, 0, 0, 0, 0)` |
| **Non-fatal window close lifecycle** | Native window close dispatches `Native.EVENT_REQUEST_CLOSE` to `descriptor.rootNodeId` and emits `appWindow.closed` (`{ id, windowId }`) |
| **Multi-window coexistence vs. singleton role slots** | `WindowRegistry` supports `N` concurrent secondary/media windows by default; same-role sibling eviction runs **only** when `WindowSpec.singletonRoleSlot == true` |
| **Progressive single-window fallback** | On Web, iOS, and single-window Android Phone/TV hosts (`multiWindow !== 1`), `<AppWindow>` renders as a standard NSH `<Dialog>` / `<Modal>` with zero duplicated TSX |

---

## 3. Wire Protocol & Capability Negotiation

### 3.1 Host Capabilities (`host.params`)

Multi-window hosts publish:

| Key | Value | Semantics |
|---|---|---|
| `multiWindow` | `1` | Host promotes tagged `<Modal>` roots into independent OS windows |
| `appWindowProtocol` | `1` | Host supports vendor-neutral `appWindow.*` methods, events, and `nsh:app-window:` tags (`v0.6.0+`) |
| `spatial` | `1` | Optional: host provides 3D spatial decorators (`nsh:z:<dp>`, `nsh:glass:<style>`) |
| `picoSpatial` | `1` | Optional: host runs on PICO Spatial SDK |
| `vrStage` | `1` | Optional: host supports Full Space `Stage` (`spatial.stage.*`) |
| `windowMaterialProtocol` | `1` | PICO runtime supports live planar window material changes (`v0.7.0+`) |
| `sideToolbarProtocol` | `1` | PICO runtime supports a native side toolbar (`v0.7.0+`) |

### 3.2 Root Promotion Tags (Dual-Prefix Compatibility)

`WindowRegistry` simultaneously recognizes platform-neutral and legacy spatial prefixes on `<Dialog testID="...">` or `<View nativeID="...">`:

- Secondary window (`WindowRole.SECONDARY`): `nsh:app-window:<key>` and `nsh:window:<key>` (vendor-neutral default `960 × 720 dp`, `frostedGlass = true`, `SIDE_BY_SIDE_RIGHT`, `anchorOffsetDp = 56f`).
- Media panel (`WindowRole.MEDIA_PANEL`): `nsh:app-media-window:<key>` and `nsh:media-window:<key>` (vendor-neutral default `1440 × 810 dp`, `frostedGlass = false`, `DEFAULT` placement).
- Unprefixed `<Modal>` / `<Dialog>`: remains a transient `WindowRole.POPUP` anchored to its enclosing parent window (`ownerRootId`).

### 3.3 Host RPC Methods & Events

`PicoSpatialRuntime` registers both `appWindow.*` and legacy `spatial.window.*` handlers, and `packages/nsh-spatial/src/window.tsx` automatically falls back from `appWindow.*` to `spatial.window.*` when talking to older `0.5.x` hosts:

- **JS → Host RPC**:
  - `appWindow.configure` / `spatial.window.configure`: `{ id, role, title, width, height, frostedGlass, capturesDirectionalInput, singletonRoleSlot, placement, anchorOffsetDp, hideMainWhileOpen }`
  - `appWindow.focus` / `spatial.window.focus`: `{ id, windowId }`
  - `appWindow.close` / `spatial.window.close`: `{ id, windowId }`
- **Host → JS Events**:
  - `appWindow.closed` & `spatial.window.closed`: `{ id, windowId }` (emitted when a secondary/media window `Activity` is permanently destroyed outside configuration changes)
  - `appWindow.back` & `spatial.window.back`: `{ id, windowId }` (emitted and consumed when Back is pressed while a secondary/media window holds focus)
  - `appWindow.input` & `spatial.window.input`: `{ id, windowId, action }` (dispatched via `emitWindowInput(windowId, action)` when `isActiveWindowCapturingDirectionalInput()` is true)

### 3.4 PICO Material and Side Toolbar

- With `windowMaterialProtocol === 1`, call `spatial.material.set` with `{ mode: 'frosted' | 'translucent' }`. The runtime starts in `frosted` mode. A valid request returns `true` and updates native backdrop blur for the main window and managed secondary windows configured with `frostedGlass`. An invalid mode returns `false`. Main window shading and glass-aware text stay active in both modes. Media surfaces, navigation docks, and local glass decorations follow their own surface policies.
- With `sideToolbarProtocol === 1`, call `spatial.sideToolbar.set` with `{ ownerId?, items: [{ id, label?, icon?, selected? }] }`. Use the selected top-level toolbar item ID for `ownerId`. An empty `items` array clears the publication for that owner. Omitting `ownerId` also supports the items-only call. Icons include `video`, `image`, `person`, `grid`, and `layers`.
- Selections emit `spatial.sideToolbar.select` with `{ id }`. The side toolbar is hidden without a top toolbar, while the main window is suppressed, or while Stage is active.

---

## 4. Cross-Layer Mechanical Invariants

Enforced on every test run by `WindowArchitectureBoundaryTest.kt`:

1. **Zero Compose / Zero PICO in `:nsh-window-android`**: `nsh-window-android/build.gradle.kts` and `src/main` must never enable the Compose compiler plugin or import `androidx.compose.*` or `com.pico.*`.
2. **Zero PICO in `:nsh-compose-renderer`**: `nsh-compose-renderer/src/main` must never import `com.pico.*`.
3. **Zero Downstream Business Leakage**: Production sources across `:nsh-window-android`, `:nsh-compose-renderer`, `:nsh-spatial-pico`, and `packages/nsh-spatial/src` must never contain downstream app window IDs, package/brand names, or legacy bespoke window dimensions.
4. **Race-Free `WindowSpec` Resolution**: `WindowRegistry.declareWindowSpec(spec)` indexes exclusively by `spec.key` (never guessing dimensions from unrelated open windows) and synchronously updates any already-mounted `WindowDescriptor` with the same `key`, firing `Listener.onWindowUpdated` and `PlatformWindowDriver.updateWindow`.
5. **Debounced Multi-Activity Foreground Aggregation**: `AndroidMultiWindowLifecycle` aggregates `STARTED` state across all planar windows and the immersive `Stage` with a configurable `650ms` all-stopped debounce, preventing false background flaps during window focus switches or Stage transitions.
6. **Zero `$spatialsdk_core_core` / `$nsh_spatial_pico_release` Leakage**: PICO SDK internal container hooks are encapsulated inside package-private `PicoSdkContainerCompat.java` (`javac`), `PicoStageVideoController.bindSurface` / `unbindSurface` are `public`, and `mountNshSpatialApp` provides first-class `stageContent` and `extraContainers` parameters over a single `Stage` registration.
7. **Reference-Counted Primary Window Suppression & Uniform Planar Placement (`v0.6.1+`)**:
   - `WindowSpec.hideMainWhileOpen` / `WindowDescriptor.hideMainWhileOpen` (default `false`) drives `MainWindowSuppressionCoordinator` to temporarily minimize the primary window and hide its top `Augment` dock while any suppressing secondary/media window is open, reliably restoring the primary window once all suppressing windows close (including system-initiated `Activity.onDestroy`) while respecting Full Space `Stage` exclusivity;
   - Both `SECONDARY_CONTAINER_ID` and `MEDIA_CONTAINER_ID` share `PicoWindowPlacementResolver` so `WindowPlacementPolicy` (`SIDE_BY_SIDE_RIGHT`, `DEFAULT` / `system_default`, `CENTERED`, `FLOATING`) applies uniformly across all planar window roles;
   - `showCompanionWindow` probes live SDK containers via `PicoSdkContainerCompat.probeLiveWindowContainer` + `PicoCompanionWindowTracker`, opening first-time companion windows directly without emitting `IllegalStateException: There is no matched window` error stacks.

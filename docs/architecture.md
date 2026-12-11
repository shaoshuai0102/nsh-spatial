# `nsh-spatial` Architecture & VR Multi-Window Best Practices

## 1. Zero-Fork Binary-ABI Architecture (Anchored on `longbridge/nsh v0.9.0`)

```
TSX App Bundle (.nshpkg / assets/nsh)
        │  (QuickJS + SolidJS signals + Taffy Flexbox/Grid + StaticLayout measurement)
        ▼
  libnsh.so (official prebuilt v0.9.0, unmodified)
        │  JNI: NshView.submit(byte[] ops, Object[] objects, long seq)
        │       Native.afterBatch(seq) / Native.tick(nowNs)
        │       Native.rootSize(handle, nodeId, w, h, top, right, bottom, left)
        ▼
  nsh-spatial-core (Kotlin + Jetpack Compose + PICO Spatial SDK 6.3.4)
  ├── BatchDecoder          — decodes all 39 opcodes (CREATE=0..NAV_SHADER=38)
  ├── SpatialNodeStore      — fine-grained Compose SnapshotState per node
  ├── SpatialComposeRenderer— 100% Compose Spatial UI (Taffy exact Layout,
  │                           spatialHoverEffect, zOffset 3D pop-out,
  │                           backgroundMaterial frosted glass, StaticLayout text,
  │                           virtualized Scroll/List, Choreographer graphicsLayer anims)
  └── SpatialRuntime        — single process-wide runtime driving N spatial containers:
      ├── DefaultWindowContainer("main")            [Planar, Frosted Glass + Augment Rail]
      ├── WindowContainer("nsh_secondary", tag=id)  [Planar, Independent Movable Window]
      ├── WindowContainer("nsh_cinema_2d", tag=id)  [Planar, Borderless Floating Video]
      └── Stage("nsh_stage")                        [Full/Progressive Space: 180° SBS VR / IMAX]
```

### Why zero Rust fork works
In `longbridge/nsh v0.9.0`, `crates/nsh-platform-android/src/java.rs` only binds to `com.longbridge.nsh.NshView` (15 methods) and 7 non-UI utility classes (`TextLayouts`, `Net`, `Permissions`, `Activities`, `Picker`, `NativeProxy`, `NativeReceiver`). None of the imperative `View` rendering classes (`Mounter.java`, `Box.java`, `ScrollBox.java`, `ModalHost.java`) are referenced by `libnsh.so`.

Furthermore, `Native.rootSize(handle, nodeId, w, h, top, right, bottom, left)` is already exposed in `libnsh.so v0.9.0`. Every NSH `<Modal>` (or `<SpatialWindow>` backed by a modal root) receives its own independent Taffy layout pass whenever its backing PICO `WindowContainer` is created or resized!

---

## 2. VR / Spatial Computing Multi-Window Best Practices

Designed specifically for **PICO Space Pro** (Dual 3840×3552 Micro-OLED, 45+ PPD, eye-tracking + hand pinch, 1.75m default ergonomic viewing plane) and PICO OS 6.3.4:

### 2.1 Ergonomic Spatial Hierarchy (Shared Space vs. Full Space)
| Mode | Space State | Container | Best Practice |
|---|---|---|---|
| **Browse & Discover** | Shared Space | `DefaultWindowContainer("main")` | **1280×800 dp** Planar window at ~1.75m, `enableMaterialBackground = true` (`Material.Regular`), transparent NSH root so passthrough light bleeds naturally through frosted glass. Avoid stacking a second full-screen `backgroundMaterial` inside the window (PICO 6.3 performance rule). |
| **Primary Navigation** | Shared Space | `Augment` (Leading / Bottom) | Anchor primary tab rail outside the main glass frame (`anchor = NormalizedPoint3D(0f, 0.5f, 0.02f)` or bottom center), floating slightly forward in Z. Keeps 100% of main window real estate for media grids and gives persistent gaze-accessible navigation. |
| **Detail / Inspector / Queue** | Shared Space | Secondary `WindowContainer("nsh_secondary", tag = key)` | **Independent movable side-by-side window** (default **960×780 dp**, `resizeType = ContentMinSize`). Opening a video's detail or actor profile spawns/reuses a secondary window (`tag = "detail"` or `tag = "detail:<id>"`) so the user keeps their library scroll position on the left while reading details, actors, and reviews on the right. Closing the window dispatches `Native.REQUEST_CLOSE` back to TSX. |
| **Casual 2D Watch** | Shared Space | `WindowContainer("nsh_cinema_2d", tag = "player")` | **Borderless floating screen** (`enableMaterialBackground = false`, `worldScaleType = Fixed`, aspect-ratio matched to real video `width/height`, default **1440×810 dp**) with a bottom floating `Augment` playback toolbar. Lets the user watch 2D videos alongside passthrough or browse the library simultaneously. |
| **Immersive 2D Theater** | Full Space | `Stage("nsh_stage")` (`StageStyle.Progressive`) | Opens a giant curved/flat cinema plane (`VideoComponent` + `SurfaceRenderTexture` + Media3 `ExoPlayer`) with adjustable passthrough dimming (`immersion = 0..100`, default `85`) and an ergonomic floating playback/subtitle HUD positioned ~15° below eye level (`1.5m` distance) that auto-hides during playback. |
| **4K/8K 180° SBS VR Video** | Full Space | `Stage("nsh_stage")` (`StageStyle.Full`) | Opens Full Space (`immersion = 100`) projecting `SurfaceRenderTexture` onto a 180° hemisphere mesh (`MaterialCullingMode.FRONT`, `VideoDimensionMode.SIDE_BY_SIDE`), reusing Media3 hardware decoding + 1GiB local Range cache. Supports `LocalSpatialContainerRecenterManager` so system recenter aligns both dome and HUD cleanly. |

### 2.2 Eye-Gaze & 3D Depth Tactility Rules
1. **Out-of-process gaze privacy**: Never attempt to read raw gaze coordinates in TSX. Every interactive NSH node (`PRESS` / `LONG_PRESS` / `PRESS_IN` event bit or `spatialHover` prop) automatically receives `Modifier.spatialHoverEffect()` in `SpatialComposeRenderer`.
2. **True 3D Z-axis card pop-out**: Media cards and featured tiles use `SpatialHoverEffectGroup` + `Modifier.zOffset {}` (and `CustomHover` scale `1.04x` + subtle Z elevation `12dp..24dp`), giving genuine binocular parallax when scanned by eye gaze or pointer ray—without clipping parent bounds.
3. **No double frosted glass**: Never apply `Modifier.backgroundMaterial` to a full-size child inside a `WindowContainer` that already has `enableMaterialBackground = true`. Reserve `Material.Thin` / `Material.Thick` for elevated floating pills, popups (`SpatialPopup`), and `Augment` bars.
4. **Comfortable VR touch targets & gesture adaptation**:
   - Minimum gaze/pinch hit target ≥ `48dp` (prefer `56dp` for primary actions);
   - Disable phone-only assumptions (`codeScanner`, forced portrait/landscape orientation locking, swipe-only playback gestures); expose explicit gaze-friendly seek/skip/speed/immersive buttons in the floating `Augment` control bar;
   - Place VR subtitles at a comfortable stereo convergence depth (~`2.0m`, slightly below center gaze) to prevent eye strain.

### 2.3 Zero Duplicated App Code Principle
Apps do **not** fork screens for PICO:
- `host.params.spatial === 1` and `host.params.multiWindow === 1` are declared by `SpatialRuntime`;
- Existing screens (Library, Explore, Recommendations, Detail, Queue, Settings) remain single-source TSX;
- On 2D targets, `<SpatialWindow>` renders as a normal `<Modal>` / overlay; on `nsh-spatial`, the exact same component mounts into an independent PICO `WindowContainer` whose live bounds flow back into Taffy via `Native.rootSize`.

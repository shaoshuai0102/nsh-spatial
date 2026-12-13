import { host, View, type JSX } from "nsh";
import { Dialog } from "nsh/base";

export type SpatialWindowRole = "secondary" | "media";

export type SpatialProjectionMode =
  | "cinema_2d"
  | "cinema_3d_sbs"
  | "cinema_3d_ou"
  | "vr_180_sbs"
  | "vr_180_ou"
  | "vr_360_sbs"
  | "vr_360_ou"
  | "vr_360_mono";

export interface SpatialToolbarItem {
  id: string;
  label: string;
  selected?: boolean;
  badge?: string;
  icon?: string;
  dotBadge?: boolean;
}

export interface SpatialStageOptions {
  mode: SpatialProjectionMode;
  title?: string;
  subtitle?: string;
  playing?: boolean;
  positionMs?: number;
  durationMs?: number;
  /** 0..100 progressive passthrough dimming (100 = full virtual space). */
  immersion?: number;
  aspectRatio?: number;
}

export interface SpatialStageEvent {
  action: "play" | "pause" | "seekMs" | "skipMs" | "modeChange" | "prevVideo" | "nextVideo" | "closed";
  value?: unknown;
}

function paramsRecord(): Record<string, unknown> {
  if (!host.available()) return {};
  const raw = host.params as unknown;
  return raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
}

/** Whether the current host is a Spatial XR runtime (`nsh-spatial`). */
export function isSpatialHost(): boolean {
  return paramsRecord().spatial === 1;
}

/** Whether the current host supports independent multi-window `WindowContainer` roots. */
export function supportsSpatialMultiWindow(): boolean {
  return paramsRecord().multiWindow === 1;
}

/** Whether the current host supports Full Space immersive 180°/360° VR & 2D Cinema stages. */
export function supportsSpatialStage(): boolean {
  return paramsRecord().vrStage === 1;
}

/**
 * Returns `nativeID` metadata giving any NSH `<View>` or `<Pressable>` explicit 3D Z-axis
 * elevation (`dp`) or PICO Vibrant frosted-glass material on `nsh-spatial`, while remaining a
 * zero-cost string attribute on 2D targets (Web, iOS, Android Phone/TV).
 */
export function spatialElevationId(zDp: number): string {
  return `nsh:z:${zDp}`;
}

export function spatialGlassId(style: "thin" | "regular" | "thick" | "thickest" = "regular"): string {
  return `nsh:glass:${style}`;
}

export const SPATIAL_NO_HOVER_ID = "nsh:hover:none";

export function spatialNoHoverId(): string {
  return SPATIAL_NO_HOVER_ID;
}

/**
 * Progressive multi-window container aligned with NSH's `<Window>` / `<Modal>` model.
 *
 * - On `nsh-spatial` (PICO OS 6 / Spatial XR): spawns or reuses an independent, freely movable and
 *   resizable `WindowContainer` whose live bounds report back to Taffy via `Native.rootSize`!
 * - On 2D targets (Web, iOS, Android Phone/Tablet/TV): gracefully renders as a standard NSH `<Modal>`
 *   with zero duplicate page or business code.
 */
export function SpatialWindow(props: {
  id: string;
  visible: boolean;
  role?: SpatialWindowRole;
  title?: string;
  width?: number;
  height?: number;
  frostedGlass?: boolean;
  onRequestClose?: () => void;
  children?: JSX.Element;
}) {
  const role = props.role ?? "secondary";
  if (isSpatialHost() && props.visible) {
    void host.call("spatial.window.configure", {
      id: props.id,
      role,
      title: props.title ?? null,
      width: props.width ?? (role === "media" ? 1440 : 620),
      height: props.height ?? (role === "media" ? 810 : 780),
      frostedGlass: props.frostedGlass ?? role !== "media",
    }).catch(() => undefined);
  }
  const prefix = role === "media" ? "nsh:media-window:" : "nsh:window:";
  const tag = `${prefix}${props.id}`;
  return (
    <Dialog
      open={props.visible}
      testID={tag}
      animation="fade"
      onCancel={props.onRequestClose}
      onClose={props.onRequestClose}
      style={{ flex: 1 }}
    >
      <View nativeID={tag} style={{ flex: 1 }}>
        {props.children}
      </View>
    </Dialog>
  );
}

/**
 * Updates the native top-edge smoked-glass spatial navigation dock anchored above the primary
 * frosted-glass window. No-ops cleanly on non-spatial hosts.
 */
export function setSpatialToolbar(items: SpatialToolbarItem[]): void {
  if (!isSpatialHost()) return;
  void host.call("spatial.toolbar.set", { items }).catch(() => undefined);
}

export function onSpatialToolbarSelect(handler: (id: string) => void): () => void {
  return host.on("spatial.toolbar.select", (payload: unknown) => {
    const id = payload && typeof payload === "object" ? (payload as Record<string, unknown>).id : null;
    if (typeof id === "string") handler(id);
  });
}

/** Opens Full Space (`Stage`) for 180°/360° SBS VR or 2D Curved IMAX Cinema viewing. */
export async function openSpatialStage(options: SpatialStageOptions): Promise<boolean> {
  if (!supportsSpatialStage()) return false;
  try {
    await host.call("spatial.stage.open", options);
    return true;
  } catch {
    return false;
  }
}

export function updateSpatialStage(options: Partial<SpatialStageOptions>): void {
  if (!supportsSpatialStage()) return;
  void host.call("spatial.stage.update", options).catch(() => undefined);
}

export async function closeSpatialStage(): Promise<void> {
  if (!supportsSpatialStage()) return;
  try {
    await host.call("spatial.stage.close", {});
  } catch {
    // ignore
  }
}

export function onSpatialStageEvent(handler: (event: SpatialStageEvent) => void): () => void {
  return host.on("spatial.stage.event", (payload: unknown) => {
    if (!payload || typeof payload !== "object") return;
    const rec = payload as Record<string, unknown>;
    if (typeof rec.action === "string") {
      handler({
        action: rec.action as SpatialStageEvent["action"],
        value: rec.value,
      });
    }
  });
}

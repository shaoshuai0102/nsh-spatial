import { host } from "nsh";
import { readHostParams } from "./window";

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

/** Whether the current host is a Spatial XR runtime (`nsh-spatial`). */
export function isSpatialHost(): boolean {
  return readHostParams().spatial === 1;
}

/** Whether the current host is backed specifically by PICO Spatial SDK (`picoSpatial === 1`). */
export function isPicoSpatialHost(): boolean {
  return readHostParams().picoSpatial === 1;
}

/** Whether the current host supports Full Space immersive 180°/360° VR & 2D Cinema stages. */
export function supportsSpatialStage(): boolean {
  return readHostParams().vrStage === 1;
}

/**
 * Returns `nativeID` metadata giving any NSH `<View>` or `<Pressable>` explicit 3D Z-axis
 * elevation (`dp`) on Spatial XR hosts, while remaining a zero-cost string attribute on 2D targets.
 */
export function spatialElevationId(zDp: number): string {
  return `nsh:z:${zDp}`;
}

/**
 * Returns `nativeID` metadata requesting native frosted-glass backdrop material on Spatial XR hosts.
 */
export function spatialGlassId(style: "thin" | "regular" | "thick" | "thickest" = "regular"): string {
  return `nsh:glass:${style}`;
}

export const SPATIAL_NO_HOVER_ID = "nsh:hover:none";

export function spatialNoHoverId(): string {
  return SPATIAL_NO_HOVER_ID;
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

import {
  AppWindow,
  supportsMultiWindow,
  type AppWindowRole,
} from "./window";

export * from "./window";
export * from "./spatial";

/** Backward-compatible alias for [AppWindowRole]. */
export type SpatialWindowRole = AppWindowRole;

/** Backward-compatible alias for [AppWindow]. */
export const SpatialWindow = AppWindow;

/** Backward-compatible alias for [supportsMultiWindow]. */
export const supportsSpatialMultiWindow = supportsMultiWindow;

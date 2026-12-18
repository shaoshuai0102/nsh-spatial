import { host, View, type JSX } from "nsh";
import { Dialog } from "nsh/base";

export type AppWindowRole = "secondary" | "media";

export type AppWindowPlacement =
  | "default"
  | "side_by_side_right"
  | "centered"
  | "floating";

export interface ConfigureAppWindowOptions {
  id: string;
  role?: AppWindowRole;
  title?: string | null;
  width?: number;
  height?: number;
  frostedGlass?: boolean;
  capturesDirectionalInput?: boolean;
  singletonRoleSlot?: boolean;
  placement?: AppWindowPlacement;
  anchorOffsetDp?: number;
  hideMainWhileOpen?: boolean;
}

export interface AppWindowProps {
  id: string;
  visible: boolean;
  role?: AppWindowRole;
  title?: string;
  width?: number;
  height?: number;
  frostedGlass?: boolean;
  capturesDirectionalInput?: boolean;
  singletonRoleSlot?: boolean;
  placement?: AppWindowPlacement;
  anchorOffsetDp?: number;
  hideMainWhileOpen?: boolean;
  onRequestClose?: () => void;
  children?: JSX.Element;
}

export interface AppWindowLifecycleEvent {
  id: string;
  windowId: string;
}

export interface AppWindowInputEvent {
  id: string;
  windowId: string;
  action: string;
}

const DEFAULT_SECONDARY_WIDTH_DP = 960;
const DEFAULT_SECONDARY_HEIGHT_DP = 720;
const DEFAULT_MEDIA_WIDTH_DP = 1440;
const DEFAULT_MEDIA_HEIGHT_DP = 810;

export function readHostParams(): Record<string, unknown> {
  if (!host.available()) return {};
  const raw = host.params as unknown;
  return raw && typeof raw === "object" ? (raw as Record<string, unknown>) : {};
}

/** Whether the embedding host advertises the vendor-neutral `appWindow.*` wire protocol (`v0.6.0+`). */
export function supportsAppWindowProtocol(): boolean {
  return readHostParams().appWindowProtocol === 1;
}

/** Whether the embedding host supports independent multi-window roots (`multiWindow=1` or `appWindowProtocol=1`). */
export function supportsMultiWindow(): boolean {
  const params = readHostParams();
  return params.multiWindow === 1 || params.appWindowProtocol === 1;
}

async function callWindowMethod(
  method: "configure" | "focus" | "close",
  payload: Record<string, unknown>,
): Promise<boolean> {
  if (!supportsMultiWindow()) return false;
  if (supportsAppWindowProtocol()) {
    try {
      const res = await host.call(`appWindow.${method}`, payload);
      return res !== false;
    } catch {
      // Automatic fallback to legacy `spatial.window.*` handler if an older bridge is present.
    }
  }
  try {
    const res = await host.call(`spatial.window.${method}`, payload);
    return res !== false;
  } catch {
    return false;
  }
}

/** Pre-declares or updates a window's dimensions, placement, and input capture policy by `id`. */
export function configureAppWindow(options: ConfigureAppWindowOptions): Promise<boolean> {
  const role = options.role ?? "secondary";
  return callWindowMethod("configure", {
    id: options.id,
    role,
    title: options.title ?? null,
    width: options.width ?? (role === "media" ? DEFAULT_MEDIA_WIDTH_DP : DEFAULT_SECONDARY_WIDTH_DP),
    height: options.height ?? (role === "media" ? DEFAULT_MEDIA_HEIGHT_DP : DEFAULT_SECONDARY_HEIGHT_DP),
    frostedGlass: options.frostedGlass ?? role !== "media",
    capturesDirectionalInput: options.capturesDirectionalInput ?? false,
    singletonRoleSlot: options.singletonRoleSlot ?? false,
    placement: options.placement ?? (role === "secondary" ? "side_by_side_right" : "default"),
    anchorOffsetDp: options.anchorOffsetDp ?? 56,
    hideMainWhileOpen: options.hideMainWhileOpen ?? false,
  });
}

/** Brings an existing window (`"main"` or a secondary/media window `id`) to the front and restores visibility. */
export function focusAppWindow(id: string): Promise<boolean> {
  return callWindowMethod("focus", { id, windowId: id });
}

/** Requests closing an open secondary or media window by `id` without terminating the app host. */
export function closeAppWindow(id: string): Promise<boolean> {
  return callWindowMethod("close", { id, windowId: id });
}

/** Subscribes to system/user back presses occurring inside a secondary or media window. */
export function onAppWindowBack(handler: (event: AppWindowLifecycleEvent) => void): () => void {
  const channel = supportsAppWindowProtocol() ? "appWindow.back" : "spatial.window.back";
  return host.on(channel, (payload: unknown) => {
    if (!payload || typeof payload !== "object") return;
    const rec = payload as Record<string, unknown>;
    const id = typeof rec.id === "string" ? rec.id : typeof rec.windowId === "string" ? rec.windowId : null;
    if (id) handler({ id, windowId: id });
  });
}

/** Subscribes to native window destruction notifications for secondary or media windows. */
export function onAppWindowClosed(handler: (event: AppWindowLifecycleEvent) => void): () => void {
  const channel = supportsAppWindowProtocol() ? "appWindow.closed" : "spatial.window.closed";
  return host.on(channel, (payload: unknown) => {
    if (!payload || typeof payload !== "object") return;
    const rec = payload as Record<string, unknown>;
    const id = typeof rec.id === "string" ? rec.id : typeof rec.windowId === "string" ? rec.windowId : null;
    if (id) handler({ id, windowId: id });
  });
}

/** Subscribes to directional or custom hardware input events routed to a specific `windowId`. */
export function onAppWindowInput(handler: (event: AppWindowInputEvent) => void): () => void {
  const channel = supportsAppWindowProtocol() ? "appWindow.input" : "spatial.window.input";
  return host.on(channel, (payload: unknown) => {
    if (!payload || typeof payload !== "object") return;
    const rec = payload as Record<string, unknown>;
    const id = typeof rec.id === "string" ? rec.id : typeof rec.windowId === "string" ? rec.windowId : null;
    const action = typeof rec.action === "string" ? rec.action : null;
    if (id && action) {
      handler({ id, windowId: id, action });
    }
  });
}

/**
 * Platform-neutral progressive multi-window container aligned with upstream NSH's
 * `docs/dev/window-model.md` specification.
 *
 * - On multi-window hosts (Desktop, Android Freeform/XR, PICO OS 6): promotes the modal root into
 *   an independent movable & resizable OS window whose live `dp` bounds report back to Taffy via
 *   `Native.rootSize`.
 * - On single-window targets (Web, iOS, Android Phone/TV): gracefully renders as a standard NSH
 *   `<Dialog>` / `<Modal>` with zero duplicated application code.
 */
export function AppWindow(props: AppWindowProps) {
  const role = props.role ?? "secondary";
  if (supportsMultiWindow() && props.visible) {
    void configureAppWindow({
      id: props.id,
      role,
      title: props.title ?? null,
      width: props.width,
      height: props.height,
      frostedGlass: props.frostedGlass,
      capturesDirectionalInput: props.capturesDirectionalInput,
      singletonRoleSlot: props.singletonRoleSlot,
      placement: props.placement,
      anchorOffsetDp: props.anchorOffsetDp,
      hideMainWhileOpen: props.hideMainWhileOpen,
    });
  }
  const useNeutralPrefix = supportsAppWindowProtocol();
  const prefix =
    role === "media"
      ? useNeutralPrefix
        ? "nsh:app-media-window:"
        : "nsh:media-window:"
      : useNeutralPrefix
        ? "nsh:app-window:"
        : "nsh:window:";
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

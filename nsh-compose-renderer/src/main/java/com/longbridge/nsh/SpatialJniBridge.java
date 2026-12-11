package com.longbridge.nsh;

import android.content.Context;
import android.graphics.Canvas;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Package-private bridge exposing {@link Native}, {@link Json}, {@link CanvasPainter}, and
 * {@link NshComponentContext} to the {@code com.longbridge.nsh.compose} Kotlin runtime without
 * duplicating JNI bindings.
 */
public final class SpatialJniBridge {
    private SpatialJniBridge() {}

    /**
     * Wrapper around NSH's package-private {@link CanvasPainter} so Compose can render every
     * {@code <Canvas>} node (icons, spinners, progress bars, custom 2D vector drawings) identically
     * to the legacy Android View mounter, including Choreographer-driven slot animations.
     */
    public static final class CanvasHandle {
        private final CanvasPainter painter = new CanvasPainter();

        public List<String> setDrawing(int[] commands, Object[] objects) {
            return painter.setDrawing(commands, objects);
        }

        public boolean setSlot(int slot, float value) {
            return painter.setSlot(slot, value);
        }

        public boolean isEmpty() {
            return painter.isEmpty();
        }

        public void paint(Canvas canvas, int widthPx, int heightPx, float density) {
            if (widthPx > 0 && heightPx > 0 && !painter.isEmpty()) {
                painter.paint(canvas, widthPx, heightPx, density);
            }
        }
    }

    public static CanvasHandle newCanvasHandle() {
        return new CanvasHandle();
    }

    public static final int EVENT_PRESS = Native.PRESS;
    public static final int EVENT_LONG_PRESS = Native.LONG_PRESS;
    public static final int EVENT_PAN_START = Native.PAN_START;
    public static final int EVENT_PAN_END = Native.PAN_END;
    public static final int EVENT_REFRESH = Native.REFRESH;
    public static final int EVENT_LOAD_MORE = Native.LOAD_MORE;
    public static final int EVENT_SCROLL_END = Native.SCROLL_END;
    public static final int EVENT_LOAD = Native.LOAD;
    public static final int EVENT_ERROR = Native.ERROR;
    public static final int EVENT_LOAD_END = Native.LOAD_END;
    public static final int EVENT_CHANGE_TEXT = Native.CHANGE_TEXT;
    public static final int EVENT_SUBMIT_EDITING = Native.SUBMIT_EDITING;
    public static final int EVENT_FOCUS = Native.FOCUS;
    public static final int EVENT_BLUR = Native.BLUR;
    public static final int EVENT_PRESS_IN = Native.PRESS_IN;
    public static final int EVENT_PRESS_OUT = Native.PRESS_OUT;
    public static final int EVENT_LAYOUT = Native.LAYOUT;
    public static final int EVENT_DISMISS = Native.DISMISS;
    public static final int EVENT_REQUEST_CLOSE = Native.REQUEST_CLOSE;
    public static final int EVENT_SHOW = Native.SHOW;
    public static final int EVENT_INSETS = Native.INSETS;
    public static final int EVENT_BACK_PRESS = Native.BACK_PRESS;
    public static final int EVENT_SCROLL = Native.SCROLL;
    public static final int EVENT_SCROLL_DRAG_START = Native.SCROLL_DRAG_START;
    public static final int EVENT_SCROLL_DRAG_END = Native.SCROLL_DRAG_END;
    public static final int EVENT_DIALOG = Native.DIALOG;
    public static final int EVENT_TOUCH = Native.TOUCH;
    public static final int EVENT_CONTENT_SIZE_CHANGE = Native.CONTENT_SIZE_CHANGE;
    public static final int EVENT_NATIVE_EVENT = Native.NATIVE_EVENT;
    public static final int EVENT_MOUSE_ENTER = Native.MOUSE_ENTER;
    public static final int EVENT_MOUSE_LEAVE = Native.MOUSE_LEAVE;
    public static final int EVENT_PRESS_OUTSIDE = Native.PRESS_OUTSIDE;
    public static final int EVENT_CANCEL = Native.CANCEL;

    public static void resizeMain(NshView view, float widthDp, float heightDp) {
        long h = view.handle;
        if (h != 0 && widthDp > 0f && heightDp > 0f) {
            Native.resize(h, widthDp, heightDp);
        }
    }

    public static void resizeRoot(
            NshView view,
            int rootNodeId,
            float widthDp,
            float heightDp,
            float topDp,
            float rightDp,
            float bottomDp,
            float leftDp
    ) {
        long h = view.handle;
        if (h != 0 && widthDp > 0f && heightDp > 0f) {
            Native.rootSize(h, rootNodeId, widthDp, heightDp, topDp, rightDp, bottomDp, leftDp);
            int packed = (Math.round(leftDp) << 16) | (Math.round(rightDp) & 0xffff);
            Native.event(h, rootNodeId, Native.INSETS, null, packed, topDp, bottomDp);
        }
    }

    public static void publishEnvironment(
            NshView view,
            Context context,
            float density,
            float fontScale,
            boolean dark,
            int idiom,
            int appState
    ) {
        long h = view.handle;
        if (h == 0) return;
        float[] values = new float[18];
        values[6] = fontScale > 0f ? fontScale : 1f;
        values[9] = density > 0f ? density : 2f;
        values[11] = android.os.Build.VERSION.SDK_INT;
        values[12] = idiom; // 0 phone, 1 pad, 3 TV (pad/wide desktop-like idiom fits Spatial Planar)
        values[13] = appState; // 0 resumed, 1 paused, 2 stopped
        values[14] = android.text.format.DateFormat.is24HourFormat(context) ? 1f : 0f;
        values[15] = 2f; // Wi-Fi
        Locale locale = Locale.getDefault();
        String tag = locale.toLanguageTag();
        String tz = TimeZone.getDefault().getID();
        Native.environment(h, values, dark, tag, tz, tag, tag);
    }

    public static void dispatchEvent(NshView view, int nodeId, int kind, float x, float y, int count) {
        long h = view.handle;
        if (h != 0) Native.event(h, nodeId, kind, null, count, x, y);
    }

    public static void dispatchTextEvent(NshView view, int nodeId, int kind, String text, int count) {
        long h = view.handle;
        if (h != 0) Native.event(h, nodeId, kind, text != null ? text : "", count, 0f, 0f);
    }

    public static void dispatchPress(
            NshView view,
            int nodeId,
            int kind,
            float localX,
            float localY,
            float rootX,
            float rootY
    ) {
        long h = view.handle;
        if (h != 0) {
            Native.press(h, nodeId, kind, localX, localY, rootX, rootY, 0, 0);
        }
    }

    public static void dispatchEventMap(
            NshView view,
            int nodeId,
            int kind,
            String[] keys,
            Object[] values
    ) {
        long h = view.handle;
        if (h != 0) Native.eventMap(h, nodeId, kind, keys, values);
    }

    public static void dispatchScroll(
            NshView view,
            int nodeId,
            float xDp,
            float yDp
    ) {
        long h = view.handle;
        if (h != 0) {
            float[] outputs = Native.scroll(h, nodeId, xDp, yDp, 0);
            view.forwardAnimationOutputs(outputs);
        }
    }

    public static void dispatchScrollEnded(NshView view, int nodeId) {
        long h = view.handle;
        if (h != 0) {
            float[] outputs = Native.scrollEnded(h, nodeId);
            view.forwardAnimationOutputs(outputs);
        }
    }

    public static void dispatchChangeText(NshView view, int nodeId, String text, int count) {
        dispatchTextEvent(view, nodeId, Native.CHANGE_TEXT, text, count);
    }

    public static void emitComponentEvent(NshView view, int nodeId, String eventName, String json) {
        view.componentEvent(nodeId, eventName, json);
    }

    public static void reportComponentSize(NshView view, int nodeId, float widthDp, float heightDp) {
        view.componentSize(nodeId, widthDp, heightDp);
    }

    public static void dispatchStates(NshView view, int nodeId, int statesMask) {
        long h = view.handle;
        if (h != 0) Native.states(h, nodeId, statesMask);
    }

    public static void dispatchImageLoad(
            NshView view,
            int nodeId,
            float widthPx,
            float heightPx,
            boolean wantsLoad,
            boolean wantsLoadEnd
    ) {
        long h = view.handle;
        if (h == 0) return;
        if (wantsLoad) {
            Native.event(h, nodeId, Native.LOAD, null, 0, widthPx, heightPx);
        }
        if (wantsLoadEnd) {
            Native.event(h, nodeId, Native.LOAD_END, null, 0, 0f, 0f);
        }
    }

    public static void dispatchImageError(
            NshView view,
            int nodeId,
            String errorMessage,
            boolean wantsError,
            boolean wantsLoadEnd
    ) {
        long h = view.handle;
        if (h == 0) return;
        if (wantsError) {
            Native.event(h, nodeId, Native.ERROR, errorMessage != null ? errorMessage : "Failed to decode image", 0, 0f, 0f);
        }
        if (wantsLoadEnd) {
            Native.event(h, nodeId, Native.LOAD_END, null, 0, 0f, 0f);
        }
    }

    public static void dispatchSingleTouch(
            NshView view,
            int phase,
            int pointerId,
            int targetId,
            int[] ancestorPath,
            float pageXDp,
            float pageYDp,
            float localXDp,
            float localYDp,
            long uptimeMs
    ) {
        long h = view.handle;
        if (h == 0) return;
        int[] ids = new int[]{pointerId};
        int[] targets = new int[]{targetId};
        int[] pathLens = new int[]{phase == 0 && ancestorPath != null ? ancestorPath.length : 0};
        int[] flatPaths = phase == 0 && ancestorPath != null ? ancestorPath : new int[0];
        float[] floats = new float[]{pageXDp, pageYDp, localXDp, localYDp, 1f, 0f, 0f, 0f, 0f, 0f};
        double[] history = new double[0];
        boolean[] changed = new boolean[]{true};
        Native.touch(h, phase, ids, targets, pathLens, flatPaths, floats, history, changed, uptimeMs, 0);
    }

    public static void dispatchDialogResult(NshView view, int dialogId, int buttonIndex) {
        long h = view.handle;
        if (h != 0) {
            Native.event(h, 1, Native.DIALOG, null, dialogId, (float) buttonIndex, 0f);
        }
    }

    public static byte[] readAsset(NshView view, String uri) {
        if (view == null || uri == null) return null;
        return view.readAsset(uri);
    }

    public static byte[] imageBytes(NshView view, String uri) {
        long h = view.handle;
        if (h == 0 || uri == null) return null;
        return Native.imageBytes(h, uri);
    }

    public static byte[] rasterizeSvg(byte[] svgBytes, int maxPx, float density, int[] outSize, float[] outIntrinsic) {
        return Native.svg(svgBytes, maxPx, density, outSize, outIntrinsic);
    }

    public static Object parseJson(String json) {
        return json != null ? Json.parse(json) : null;
    }

    public static String stringifyJson(Object value) {
        return Json.stringify(value);
    }

    public static NshComponentContext newComponentContext(NshView view, int nodeId) {
        return new NshComponentContext(view, nodeId);
    }

    public static boolean loadAssetBundleWithPackages(NshView view, String dir) {
        return view.loadAssetBundle(dir, true);
    }
}

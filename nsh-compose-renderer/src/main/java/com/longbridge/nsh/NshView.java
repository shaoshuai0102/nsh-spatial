package com.longbridge.nsh;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.widget.FrameLayout;

import com.longbridge.nsh.compose.protocol.NshProtocolVersion;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spatial Compose JNI peer for official {@code libnsh.so} (v0.9.0 and v0.10.1).
 *
 * <p>Preserves the exact JNI callback contract expected by {@code crates/nsh-platform-android/src/java.rs}
 * while bypassing the legacy Android View {@code Mounter.java} completely: every mount batch from
 * {@code encode.rs} is forwarded to {@link SpatialSink} for 100% Jetpack Compose + PICO Spatial UI
 * rendering across one or more {@code WindowContainer}s and Full Space {@code Stage}s.
 */
public class NshView extends FrameLayout {
    private static final String TAG = "NshSpatialView";
    private static final int SHARE_TEXT = 106; // Native.SHARE_TEXT since v0.10.1.

    public interface ErrorListener {
        void onError(String message);
    }

    public interface HostHandler {
        void handle(Object data, NshHostReply reply);
    }

    public interface OpenUrlHandler {
        boolean openUrl(String url);
    }

    public interface ScrollWatcher {
        void onAttached(NshScrollHandle handle);
        void onDetached();
    }

    /** Receiver for all mount batches, animation outputs, and lifecycle hooks from {@code libnsh.so}. */
    public interface SpatialSink {
        void onSubmit(byte[] ops, Object[] objects, long seq);
        void onAnimationOutputs(float[] outputs);
        void onAppStopped();
        void onError(String message);
        View resolveNativeView(int nodeId);
        void onComponentRegistered(String name, NshComponent.Factory factory);
    }

    /** Package-private native handle accessed by sibling helpers in {@code com.longbridge.nsh}. */
    long handle;
    long keyboardDuration = 250;
    Box screen;
    final android.util.SparseArray<Object> navFrames = new android.util.SparseArray<>();

    private final Object hostLock = new Object();
    private final Handler main = Handler.createAsync(Looper.getMainLooper());
    private final Map<String, HostHandler> hostHandlers = new ConcurrentHashMap<>();
    private final Map<String, NshComponent.Factory> componentFactories = new ConcurrentHashMap<>();
    private volatile OpenUrlHandler openUrlHandler;
    private volatile ErrorListener errorListener;
    private volatile SpatialSink spatialSink;
    private volatile WeakReference<Activity> presentingActivityRef = new WeakReference<>(null);
    private volatile File assetDir;
    private volatile String assetApk;
    private volatile float density;
    private float uiScale = 1f;
    private Runnable environmentPublisher;
    private boolean ticking;
    private boolean jsFrameScheduled;

    private final Choreographer.FrameCallback animFrameCallback = frameTimeNanos -> {
        ticking = false;
        long h = handle;
        if (h == 0) return;
        float[] outputs = Native.tick(h, frameTimeNanos);
        SpatialSink sink = spatialSink;
        if (sink != null && outputs != null && outputs.length > 0) {
            sink.onAnimationOutputs(outputs);
        }
        if (outputs != null && outputs.length > 0 && outputs[0] != 0f) {
            requestFrames();
        }
    };

    private final Choreographer.FrameCallback jsFrameCallback = frameTimeNanos -> {
        jsFrameScheduled = false;
        long h = handle;
        if (h != 0) {
            Native.frame(h);
        }
    };

    public NshView(Context context) {
        this(context, false);
    }

    public NshView(Context context, boolean trace) {
        this(context, trace, null, null);
    }

    NshView(Context context, boolean trace, File dataDir, File cacheDir) {
        this(context, trace, dataDir, cacheDir, 0);
    }

    /** The constructor used by the v0.12.0 JNI host for a Rust AppView. */
    NshView(Context context, long making) {
        this(context, false, null, null, making);
    }

    private NshView(Context context, boolean trace, File dataDir, File cacheDir, long making) {
        super(context.getApplicationContext());
        Context app = context.getApplicationContext();
        if (context instanceof Activity) {
            presentingActivityRef = new WeakReference<>((Activity) context);
        }
        TextLayouts.cacheDir = app.getCacheDir();
        Permissions.track(context);
        density = app.getResources().getDisplayMetrics().density;
        File support = dataDir != null ? dataDir : new File(app.getFilesDir(), "nsh");
        File cache = cacheDir != null ? cacheDir : new File(app.getCacheDir(), "nsh");
        support.mkdirs();
        cache.mkdirs();
        handle = SpatialRuntimeAbi.create(
            this, density, trace, support.getAbsolutePath(), cache.getAbsolutePath(), making);
    }

    public void setSpatialSink(SpatialSink sink) {
        this.spatialSink = sink;
        if (sink != null) {
            for (Map.Entry<String, NshComponent.Factory> e : componentFactories.entrySet()) {
                sink.onComponentRegistered(e.getKey(), e.getValue());
            }
        }
    }

    public void setPresentingActivity(Activity activity) {
        presentingActivityRef = new WeakReference<>(activity);
    }

    public long nativeHandle() {
        return handle;
    }

    public float currentDensity() {
        return density;
    }

    /** Sets the host UI zoom on v0.10.1 and newer. Call on the UI thread. */
    public void setUiScale(float scale) {
        uiScale = Float.isFinite(scale) && scale > 0f ? Math.max(0.5f, Math.min(3f, scale)) : 1f;
        if (environmentPublisher != null) {
            environmentPublisher.run();
        } else {
            Context context = getContext();
            android.content.res.Configuration configuration = context.getResources().getConfiguration();
            boolean dark = (configuration.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
            SpatialEnvironment.publish(this, context, density, configuration.fontScale, dark, 0, 0);
        }
    }

    float uiScale() {
        return uiScale;
    }

    void setEnvironmentPublisher(Runnable publisher) {
        environmentPublisher = publisher;
        publisher.run();
    }

    public void setErrorListener(ErrorListener listener) {
        this.errorListener = listener;
    }

    public boolean setGrantedCapabilities(String capabilitiesJson) {
        long h = handle;
        return h != 0 && Native.setGranted(h, capabilitiesJson);
    }

    public void setLimits(int memoryMb, int stackKb, int loadMs, int callMs, int maxNodes) {
        long h = handle;
        if (h != 0) Native.setLimits(h, memoryMb, stackKb, loadMs, callMs, maxNodes);
    }

    public void setContentCulling(boolean enabled) {
        long h = handle;
        if (h != 0) Native.setContentCulling(h, enabled);
    }

    public void setStorageDirectory(File dir) {
        long h = handle;
        if (h != 0) Native.setStorage(h, dir != null ? dir.getAbsolutePath() : null);
    }

    public void setCacheOptions(NshCacheOptions options) {
        long h = handle;
        if (h == 0 || options == null) return;
        Native.setCache(
                h,
                options.location,
                options.directory == null ? null : options.directory.getPath(),
                options.images,
                options.imagesMaxMegabytes
        );
    }

    public void setThemeOverrides(String json) {
        long h = handle;
        if (h != 0) {
            String error = Native.setThemeOverrides(h, json);
            if (error != null) throw new IllegalArgumentException(error);
        }
    }

    public void registerFont(byte[] data) {
        long h = handle;
        if (h != 0 && data != null) {
            String error = Native.registerFont(h, data);
            if (error != null) throw new IllegalArgumentException(error);
        }
    }

    public void registerComponent(String name, NshComponent.Factory factory) {
        if (name == null || factory == null) return;
        if (name.startsWith("nsh/")) {
            Log.w(TAG, "native component `" + name + "` is reserved by NSH");
            return;
        }
        componentFactories.put(name, factory);
        long h = handle;
        if (h != 0) {
            Native.componentJavaRegistered(h, name);
        }
        SpatialSink sink = spatialSink;
        if (sink != null) sink.onComponentRegistered(name, factory);
    }

    public NshComponent.Factory findComponentFactory(String name) {
        return componentFactories.get(name);
    }

    public void watchScroll(String key, ScrollWatcher watcher) {
        // Spatial Compose renderer manages scroll state directly in SpatialNodeStore.
    }

    public boolean setParams(Object params) {
        String json = params == null ? null : Json.stringify(params);
        synchronized (hostLock) {
            long h = handle;
            if (h == 0) return false;
            return Native.setHostParams(h, json);
        }
    }

    public boolean send(String name, Object data) {
        if (name == null) return false;
        String json = data == null ? null : Json.stringify(data);
        synchronized (hostLock) {
            long h = handle;
            if (h == 0) return false;
            return Native.sendHostEvent(h, name, json);
        }
    }

    public void handle(String name, HostHandler handler) {
        if (name == null) return;
        if (handler == null) hostHandlers.remove(name);
        else hostHandlers.put(name, handler);
        long h = handle;
        if (h != 0) {
            Native.setHostHandler(h, name, handler != null);
        }
    }

    public void setOpenUrlHandler(OpenUrlHandler handler) {
        this.openUrlHandler = handler;
        long h = handle;
        if (h != 0) {
            Native.setOpenUrlHandler(h, handler != null);
        }
    }

    public boolean loadBundleFile(File file) {
        if (handle == 0 || file == null || !file.isFile()) return false;
        boolean bytecode = file.getName().endsWith(".nshc");
        boolean current = SpatialRuntimeAbi.protocol() == NshProtocolVersion.V0_12_0;
        if (current && bytecode) {
            reportError("bytecode only loads from APK assets or a signed package; load bundle.js");
            return false;
        }
        try {
            File dir = file.getParentFile();
            assetDir = dir;
            assetApk = null;
            byte[] code = readAllBytes(new FileInputStream(file));
            String caps = readOptionalText(dir != null ? new File(dir, "capabilities.json") : null);
            String app = readOptionalText(dir != null ? new File(dir, "app.json") : null);
            String updater = !current && dir != null ? readOptionalText(new File(dir, "nsh-updater.json")) : null;
            SpatialRuntimeAbi.load(handle, code, bytecode, null, caps, app, updater, null, null);
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed to load bundle file " + file, e);
            return false;
        }
    }

    public boolean loadAssetBundle(String assetDirPath) {
        return loadAssetBundle(assetDirPath, SpatialRuntimeAbi.protocol() == NshProtocolVersion.V0_12_0);
    }

    public boolean loadAssetBundle(String assetDirPath, boolean withPackages) {
        if (handle == 0 || assetDirPath == null) return false;
        assetApk = assetDirPath;
        assetDir = null;
        try {
            String base = assetDirPath.endsWith("/") ? assetDirPath.substring(0, assetDirPath.length() - 1) : assetDirPath;
            byte[] code = readApkAsset(base + "/bundle.nshc");
            boolean bytecode = code != null;
            if (code == null) {
                code = readApkAsset(base + "/app.nshc");
                bytecode = code != null;
            }
            if (code == null) code = readApkAsset(base + "/bundle.js");
            if (code == null) code = readApkAsset(base + "/app.js");
            if (code == null) {
                Log.e(TAG, "No bundle.nshc or bundle.js found in assets/" + base);
                return false;
            }
            String caps = readApkAssetText(base + "/capabilities.json");
            String app = readApkAssetText(base + "/app.json");
            String updater = withPackages ? readApkAssetText(base + "/assets/nsh-updater.json") : null;
            boolean current = SpatialRuntimeAbi.protocol() == NshProtocolVersion.V0_12_0;
            if (withPackages && !current && updater == null) {
                updater = readApkAssetText(base + "/nsh-updater.json");
            }
            SpatialRuntimeAbi.load(handle, code, bytecode, null, caps, app, updater, null,
                current && withPackages ? base : null);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to load asset bundle " + assetDirPath, e);
            return false;
        }
    }

    /** Called by the v0.12.0 updater on the UI thread to reopen the APK launcher in place. */
    void relaunch(String dir) {
        loadAssetBundle(dir);
    }

    public boolean loadInlineCode(String jsCode, String capabilitiesJson, String appJson) {
        if (handle == 0 || jsCode == null) return false;
        byte[] bytes = jsCode.getBytes(StandardCharsets.UTF_8);
        SpatialRuntimeAbi.load(handle, bytes, false, null, capabilitiesJson, appJson, null, null, null);
        return true;
    }

    public void runPackage(NshPackage pkg) {
        if (handle == 0 || pkg == null) return;
        Native.runPackage(handle, pkg.take());
    }

    /** Called by {@code Native.runPackage} before a signed OTA package starts. */
    void usePackageAssets(String dir) {
        assetApk = null;
        assetDir = dir != null ? new File(dir) : null;
    }

    public void openUrl(String url) {
        long h = handle;
        if (h != 0 && url != null) {
            Native.eventMap(h, 1, Native.URL_SCHEME, new String[]{"url"}, new Object[]{url});
        }
    }

    /** Delivers Android shared text through NSH's openText event. */
    public void openText(String text, String subject) {
        long h = handle;
        if (h != 0 && text != null && !text.isEmpty()
                && SpatialRuntimeAbi.protocol().getSupportsNativeGlass()) {
            Native.eventMap(h, 1, SHARE_TEXT, new String[]{"text", "subject"},
                new Object[]{text, subject == null ? "" : subject});
        }
    }

    public void handleUrlSchemeIntent(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getDataString() != null) {
            openUrl(intent.getDataString());
        }
    }

    public void handleNotificationIntent(Intent intent) {
        SpatialRuntimeAbi.handleNotificationIntent(getContext(), intent);
    }

    public boolean handleBack() {
        long h = handle;
        if (h == 0) return false;
        Native.event(h, 1, Native.BACK_PRESS, null, 0, 0f, 0f);
        return true;
    }

    public void destroy() {
        long h;
        synchronized (hostLock) {
            h = handle;
            handle = 0;
        }
        if (h != 0) {
            main.post(() -> {
                Choreographer.getInstance().removeFrameCallback(animFrameCallback);
                Choreographer.getInstance().removeFrameCallback(jsFrameCallback);
            });
            Native.destroy(h);
        }
    }

    // --- Package-private helpers called by NshComponentContext & SpatialJniBridge ---

    void componentEvent(int id, String name, String json) {
        synchronized (hostLock) {
            long h = handle;
            if (h != 0) {
                Native.componentEvent(h, id, name, json);
            }
        }
    }

    void componentSize(int id, float widthDp, float heightDp) {
        synchronized (hostLock) {
            long h = handle;
            if (h != 0) {
                Native.componentSize(h, id, widthDp, heightDp);
            }
        }
    }

    void componentFocusMove(int id, boolean forward) {
        main.post(() -> {
            if (handle == 0) return;
            View component = nativeView(id);
            if (component == null) return;
            int direction = forward ? View.FOCUS_FORWARD : View.FOCUS_BACKWARD;
            View next = component.focusSearch(direction);
            if (next != null && next != component) next.requestFocus(direction);
        });
    }

    void forwardAnimationOutputs(float[] outputs) {
        if (outputs == null || outputs.length == 0) return;
        SpatialSink sink = spatialSink;
        if (sink != null) {
            sink.onAnimationOutputs(outputs);
        }
        if (outputs[0] != 0f) {
            requestFrames();
        }
    }

    void requestFrames() {
        if (ticking || handle == 0) return;
        ticking = true;
        main.post(() -> {
            if (handle != 0) {
                Choreographer.getInstance().postFrameCallback(animFrameCallback);
            } else {
                ticking = false;
            }
        });
    }

    // --- JNI callbacks invoked by libnsh.so (crates/nsh-platform-android/src/java.rs) ---

    void submit(byte[] ops, Object[] objects, long seq) {
        main.post(() -> {
            if (handle == 0) return;
            SpatialSink sink = spatialSink;
            if (sink != null) {
                sink.onSubmit(ops, objects, seq);
            }
            float[] outputs = Native.afterBatch(handle, seq);
            if (sink != null && outputs != null && outputs.length > 0) {
                sink.onAnimationOutputs(outputs);
            }
            if (outputs != null && outputs.length > 0 && outputs[0] != 0f) {
                requestFrames();
            }
        });
    }

    void reportError(String message) {
        Log.e(TAG, "NSH error: " + message);
        main.post(() -> {
            ErrorListener listener = errorListener;
            if (listener != null) listener.onError(message);
            SpatialSink sink = spatialSink;
            if (sink != null) sink.onError(message);
        });
    }

    /** Error callback used by the v0.12.0 runtime. */
    void reportError(int kind, String message, String stack) {
        if (stack != null && !stack.isEmpty()) Log.e(TAG, stack);
        reportError(message);
    }

    byte[] readAsset(String uri) {
        if (uri == null) return null;
        String clean = uri.startsWith("asset:/") ? uri.substring(7) : uri;
        if (clean.startsWith("/")) clean = clean.substring(1);
        File dir = assetDir;
        if (dir != null) {
            File target = new File(dir, clean);
            if (target.isFile()) {
                try {
                    return readAllBytes(new FileInputStream(target));
                } catch (IOException ignored) {}
            }
            File nested = new File(new File(dir, "assets"), clean);
            if (nested.isFile()) {
                try {
                    return readAllBytes(new FileInputStream(nested));
                } catch (IOException ignored) {}
            }
        }
        String apk = assetApk;
        if (apk != null) {
            String base = apk.endsWith("/") ? apk.substring(0, apk.length() - 1) : apk;
            byte[] data = readApkAsset(base + "/assets/" + clean);
            if (data != null) return data;
            return readApkAsset(base + "/" + clean);
        }
        return null;
    }

    void requestJsFrame() {
        main.post(() -> {
            if (jsFrameScheduled || handle == 0) return;
            jsFrameScheduled = true;
            Choreographer.getInstance().postFrameCallback(jsFrameCallback);
        });
    }

    void runMainThreadTasks() {
        main.post(() -> {
            long h = handle;
            if (h != 0) Native.runMainThreadTasks(h);
        });
    }

    void keyboardSettled() {
        // Handled natively in Compose IME insets.
    }

    View nativeView(int id) {
        SpatialSink sink = spatialSink;
        return sink != null ? sink.resolveNativeView(id) : null;
    }

    Activity presentingActivity() {
        return presentingActivityRef.get();
    }

    void shaderFrame(int id, ByteBuffer pixels, int width, int height, boolean replaceChildren, float overflow) {
        // Optional shader frame callback; no-op in initial spatial compose renderer.
    }

    boolean[] shadersInSight(int[] ids) {
        return new boolean[ids != null ? ids.length : 0];
    }

    void gpuReady() {
        main.post(this::requestFrames);
    }

    void appStopped() {
        main.post(() -> {
            SpatialSink sink = spatialSink;
            if (sink != null) sink.onAppStopped();
        });
    }

    void hostMessage(String name, String json, long call) {
        main.post(() -> {
            HostHandler handler = hostHandlers.get(name);
            NshHostReply reply = new NshHostReply(call);
            if (handler == null) {
                reply.reject("the embedding app handles no \"" + name + "\"");
                return;
            }
            Object parsed = json != null ? Json.parse(json) : null;
            handler.handle(parsed, reply);
        });
    }

    void openUrlMessage(String url, long request) {
        main.post(() -> {
            OpenUrlHandler handler = openUrlHandler;
            boolean handled = false;
            try {
                handled = handler != null && handler.openUrl(url);
                if (!handled && url != null) {
                    Activity act = presentingActivityRef.get();
                    if (act != null) {
                        try {
                            act.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                            handled = true;
                        } catch (Exception e) {
                            Log.w(TAG, "Failed to open URL " + url, e);
                        }
                    }
                }
            } finally {
                Native.openUrlReply(request, handled);
            }
        });
    }

    void devStatus(String status) {
        Log.i(TAG, "Dev status: " + status);
    }

    public void devError(String title, String message, boolean prose) {
        Log.e(TAG, "Dev error [" + title + "]: " + message);
    }

    // --- Package-private compatibility stubs for sibling helpers & R8 whole-program analysis ---

    Mounter mounter() {
        return null;
    }

    android.view.accessibility.AccessibilityManager accessibility() {
        return (android.view.accessibility.AccessibilityManager)
                getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
    }

    public boolean connectDevServer(String url) {
        long h = handle;
        return h != 0 && Native.connectDevServer(h, url);
    }

    public void runRustApp(String dir) {
        assetApk = dir;
        assetDir = null;
        long h = handle;
        if (h != 0) Native.runRust(h);
    }

    void useStandaloneLimits() {
        long h = handle;
        if (h != 0) Native.setStandaloneLimits(h);
    }

    void ownSystemBars() {}

    void setBackHandling(boolean wanted) {}

    void backCancelled() {}

    void keyboardFromModal(int px) {}

    boolean canMove() {
        return false;
    }

    void leaveActivity() {}

    void enterActivity(Activity activity) {
        setPresentingActivity(activity);
    }

    float safeTop() { return 0f; }
    float safeRight() { return 0f; }
    float safeBottom() { return 0f; }
    float safeLeft() { return 0f; }

    void setMediaSource(android.media.MediaPlayer player, String uri) throws IOException {
        if (uri != null && !uri.startsWith("asset:/")) {
            player.setDataSource(getContext(), android.net.Uri.parse(uri));
        }
    }

    // --- Asset reading utilities ---

    private byte[] readApkAsset(String path) {
        try (InputStream ins = getContext().getAssets().open(path)) {
            return readAllBytes(ins);
        } catch (IOException e) {
            return null;
        }
    }

    private String readApkAssetText(String path) {
        byte[] bytes = readApkAsset(path);
        return bytes != null ? new String(bytes, StandardCharsets.UTF_8) : null;
    }

    private static String readOptionalText(File file) throws IOException {
        if (file == null || !file.isFile()) return null;
        return new String(readAllBytes(new FileInputStream(file)), StandardCharsets.UTF_8);
    }

    private static byte[] readAllBytes(InputStream ins) throws IOException {
        try (InputStream in = ins; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}

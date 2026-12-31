package com.longbridge.nsh;

import android.content.Context;
import android.content.Intent;
import com.longbridge.nsh.compose.protocol.NshProtocolVersion;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** JNI declarations resolved from the official Java helpers paired with the host's libnsh.so. */
final class SpatialRuntimeAbi {
    private static final Method CREATE_012 = find("create", NshView.class, float.class,
        boolean.class, String.class, String.class, long.class);
    private static final Method LOAD_012 = find("load", long.class, byte[].class, boolean.class,
        String.class, String.class, String.class, String.class, String.class, String.class);
    private static final Method CREATE_LEGACY = find("create", NshView.class, float.class,
        boolean.class, String.class, String.class);
    private static final Method LOAD_LEGACY = find("load", long.class, byte[].class, boolean.class,
        String.class, String.class, String.class, String.class);
    static final Method ENVIRONMENT = find("environment", long.class, float[].class, boolean.class,
        String.class, String.class, String.class, String.class, String.class, int[].class);
    static final Method ENVIRONMENT_LEGACY = find("environment", long.class, float[].class,
        boolean.class, String.class, String.class, String.class, String.class);

    private static final Method TOUCH_012 = find("touch", long.class, int.class, int[].class, int[].class,
        int[].class, int[].class, float[].class, double[].class, boolean.class, boolean[].class,
        long.class, int.class);
    private static final Method TOUCH_LEGACY = find("touch", long.class, int.class, int[].class, int[].class,
        int[].class, int[].class, float[].class, double[].class, boolean[].class, long.class, int.class);
    private static final Method NOTIFICATION_012 = find(Notifications.class, "handleIntent", Context.class,
        Intent.class);
    private static final Method NOTIFICATION_LEGACY = find(Notifications.class, "handleIntent", Intent.class);

    private SpatialRuntimeAbi() {}

    static NshProtocolVersion protocol() {
        if (CREATE_012 != null && LOAD_012 != null && ENVIRONMENT != null) {
            return NshProtocolVersion.V0_12_0;
        }
        if (CREATE_LEGACY != null && LOAD_LEGACY != null) {
            if (ENVIRONMENT != null) return NshProtocolVersion.V0_10_1;
            if (ENVIRONMENT_LEGACY != null) return NshProtocolVersion.V0_9_0;
        }
        throw new IllegalStateException("Unsupported NSH runtime JNI declarations: Native.create/load/environment");
    }

    static long create(NshView view, float density, boolean trace, String dataDir, String cacheDir, long making) {
        if (protocol() == NshProtocolVersion.V0_12_0) {
            return (Long) invoke(CREATE_012, view, density, trace, dataDir, cacheDir, making);
        }
        return (Long) invoke(CREATE_LEGACY, view, density, trace, dataDir, cacheDir);
    }

    static void load(long handle, byte[] code, boolean bytecode, String sourceMap, String capabilities,
                     String app, String updater, String extensions, String assetDirectory) {
        if (protocol() == NshProtocolVersion.V0_12_0) {
            invoke(LOAD_012, handle, code, bytecode, sourceMap, capabilities, app, updater, extensions,
                assetDirectory);
        } else {
            invoke(LOAD_LEGACY, handle, code, bytecode, sourceMap, capabilities, app, updater);
        }
    }

    static void touch(long handle, int phase, int[] ids, int[] targets, int[] pathLengths, int[] paths,
                      float[] coords, double[] samples, boolean[] changed, long uptimeMs) {
        if (protocol() == NshProtocolVersion.V0_12_0) {
            invoke(TOUCH_012, handle, phase, ids, targets, pathLengths, paths, coords, samples,
                false, changed, uptimeMs, 0);
        } else {
            invoke(TOUCH_LEGACY, handle, phase, ids, targets, pathLengths, paths, coords, samples,
                changed, uptimeMs, 0);
        }
    }

    static void handleNotificationIntent(Context context, Intent intent) {
        if (protocol() == NshProtocolVersion.V0_12_0) {
            invoke(NOTIFICATION_012, context, intent);
        } else {
            invoke(NOTIFICATION_LEGACY, intent);
        }
    }

    private static Method find(String name, Class<?>... parameters) {
        return find(Native.class, name, parameters);
    }

    private static Method find(Class<?> owner, String name, Class<?>... parameters) {
        try {
            return owner.getDeclaredMethod(name, parameters);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    static Object invoke(Method method, Object... args) {
        try {
            return method.invoke(null, args);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot access NSH JNI: " + method.getName(), e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new IllegalStateException("NSH JNI failed: " + method.getName(), cause);
        }
    }
}

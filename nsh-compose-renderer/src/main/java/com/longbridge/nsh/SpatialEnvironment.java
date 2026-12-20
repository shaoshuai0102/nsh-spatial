package com.longbridge.nsh;

import android.content.Context;
import android.os.Build;
import android.text.format.DateFormat;
import com.longbridge.nsh.compose.protocol.NshProtocolVersion;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;

/** Adapts to the environment JNI declaration in the host's official NSH classes.jar. */
final class SpatialEnvironment {
    private static final Class<?>[] LEGACY_PARAMETERS = {
        long.class, float[].class, boolean.class,
        String.class, String.class, String.class, String.class,
    };
    private static final Method CURRENT = find(
        long.class, float[].class, boolean.class,
        String.class, String.class, String.class, String.class, String.class, int[].class
    );
    private static final Method LEGACY = CURRENT == null ? find(LEGACY_PARAMETERS) : null;

    private SpatialEnvironment() {}

    static NshProtocolVersion defaultProtocol() {
        if (CURRENT != null) return NshProtocolVersion.V0_10_1;
        if (LEGACY != null) return NshProtocolVersion.V0_9_0;
        throw new IllegalStateException("Unsupported NSH runtime JNI declaration: Native.environment");
    }

    static void checkProtocol(NshProtocolVersion version) {
        if ((version == NshProtocolVersion.V0_10_1) != (defaultProtocol() == NshProtocolVersion.V0_10_1)) {
            throw new IllegalArgumentException("NSH mount protocol " + version + " is incompatible with the "
                + defaultProtocol() + " Android runtime");
        }
    }

    static void publish(NshView view, Context context, float density, float fontScale,
                        boolean dark, int idiom, int appState) {
        long handle = view.handle;
        if (handle == 0) return;

        boolean current = defaultProtocol() == NshProtocolVersion.V0_10_1;
        float[] values = new float[current ? 19 : 18];
        values[6] = fontScale > 0f ? fontScale : 1f;
        values[9] = density > 0f ? density : 2f;
        values[11] = Build.VERSION.SDK_INT;
        values[12] = idiom;
        values[13] = appState;
        values[14] = DateFormat.is24HourFormat(context) ? 1f : 0f;
        values[15] = 2f; // Wi-Fi
        String locale = Locale.getDefault().toLanguageTag();
        String timezone = TimeZone.getDefault().getID();

        if (current) {
            values[18] = view.uiScale();
            String languages = context.getResources().getConfiguration().getLocales().toLanguageTags();
            String regional = Locale.getDefault(Locale.Category.FORMAT).toLanguageTag();
            java.text.DateFormat dateFormat = DateFormat.getDateFormat(context);
            String shortDate = dateFormat instanceof SimpleDateFormat
                ? ((SimpleDateFormat) dateFormat).toPattern() : "";
            int[] accent = Build.VERSION.SDK_INT >= 31 ? new int[] {
                context.getColor(android.R.color.system_accent1_600),
                context.getColor(android.R.color.system_accent1_200),
            } : null;
            invoke(CURRENT, handle, values, dark, locale, timezone, languages, regional, shortDate, accent);
        } else {
            invoke(LEGACY, handle, values, dark, locale, timezone, locale, locale);
        }
    }

    private static Method find(Class<?>... parameters) {
        try {
            return Native.class.getDeclaredMethod("environment", parameters);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static void invoke(Method method, Object... args) {
        try {
            method.invoke(null, args);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot access NSH environment JNI", e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error) throw (Error) cause;
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            throw new IllegalStateException("Cannot publish NSH environment", cause);
        }
    }
}

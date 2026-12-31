package com.longbridge.nsh;

import android.content.Context;
import android.os.Build;
import android.text.format.DateFormat;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import com.longbridge.nsh.compose.protocol.NshProtocolVersion;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;

/** Adapts to the environment JNI declaration in the host's official NSH classes.jar. */
final class SpatialEnvironment {
    private static final float[] FONT_CURVE_SIZES = {8, 10, 12, 14, 18, 20, 24, 30, 100};

    private SpatialEnvironment() {}

    static void publish(NshView view, Context context, float density, float fontScale,
                        boolean dark, int idiom, int appState) {
        long handle = view.handle;
        if (handle == 0) return;

        NshProtocolVersion protocol = SpatialRuntimeAbi.protocol();
        boolean hasUiScale = protocol.getSupportsNativeGlass();
        boolean hasFontCurve = protocol == NshProtocolVersion.V0_12_0;
        int baseSize = hasUiScale ? 19 : 18;
        float[] values = new float[baseSize + (hasFontCurve ? FONT_CURVE_SIZES.length : 0)];
        values[6] = fontScale > 0f ? fontScale : 1f;
        values[9] = density > 0f ? density : 2f;
        values[11] = Build.VERSION.SDK_INT;
        values[12] = idiom;
        values[13] = appState;
        values[14] = DateFormat.is24HourFormat(context) ? 1f : 0f;
        values[15] = 2f; // Wi-Fi
        String locale = Locale.getDefault().toLanguageTag();
        String timezone = TimeZone.getDefault().getID();

        if (hasUiScale) {
            values[18] = view.uiScale();
            if (hasFontCurve && Build.VERSION.SDK_INT >= 34 && fontScale != 1f
                    && fontScale == context.getResources().getConfiguration().fontScale) {
                DisplayMetrics metrics = context.getResources().getDisplayMetrics();
                for (int i = 0; i < FONT_CURVE_SIZES.length; i++) {
                    values[baseSize + i] = TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, FONT_CURVE_SIZES[i], metrics) / metrics.density;
                }
            }
            String languages = context.getResources().getConfiguration().getLocales().toLanguageTags();
            String regional = Locale.getDefault(Locale.Category.FORMAT).toLanguageTag();
            java.text.DateFormat dateFormat = DateFormat.getDateFormat(context);
            String shortDate = dateFormat instanceof SimpleDateFormat
                ? ((SimpleDateFormat) dateFormat).toPattern() : "";
            int[] accent = Build.VERSION.SDK_INT >= 31 ? new int[] {
                context.getColor(android.R.color.system_accent1_600),
                context.getColor(android.R.color.system_accent1_200),
            } : null;
            SpatialRuntimeAbi.invoke(SpatialRuntimeAbi.ENVIRONMENT, handle, values, dark, locale, timezone,
                languages, regional, shortDate, accent);
        } else {
            SpatialRuntimeAbi.invoke(SpatialRuntimeAbi.ENVIRONMENT_LEGACY, handle, values, dark, locale, timezone,
                locale, locale);
        }
    }
}

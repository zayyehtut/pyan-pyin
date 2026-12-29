package app.pyanpyin.extension.youtube.shadowing;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists user preferences for Shadowing Mode.
 * NOTE: Active on/off state is intentionally NOT persisted — every new video starts OFF.
 */
public final class ShadowingSettings {

    public enum PauseMode {
        AUTO_12X("1.2\u00d7", "Auto 1.2\u00d7 (fast)", 1.2f, 1500L, 10000L),
        AUTO_13X("1.3\u00d7", "Auto 1.3\u00d7 (recommended)", 1.3f, 1500L, 11000L),
        AUTO_15X("1.5\u00d7", "Auto 1.5\u00d7 (relaxed)", 1.5f, 1800L, 13000L),
        WAIT_FOR_TAP("Tap", "Wait for Tap", 0f, 0L, 0L),
        OFF("Off", "No Auto-Pause", 0f, 0L, 0L);

        public final String shortLabel;
        public final String displayName;
        public final float multiplier;
        public final long minMs;
        public final long maxMs;

        PauseMode(String shortLabel, String displayName, float multiplier, long minMs, long maxMs) {
            this.shortLabel = shortLabel;
            this.displayName = displayName;
            this.multiplier = multiplier;
            this.minMs = minMs;
            this.maxMs = maxMs;
        }

        public static PauseMode fromName(String name) {
            if (name != null) {
                for (PauseMode mode : values()) {
                    if (mode.name().equals(name)) {
                        return mode;
                    }
                }
            }
            return AUTO_13X;
        }
    }

    private static final String PREFS_NAME = "pyanpyin_shadowing";
    private static final String KEY_PAUSE_MODE = "pause_mode";
    private static final String KEY_BLIND_MODE = "blind_mode";

    private ShadowingSettings() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static PauseMode getPauseMode(Context context) {
        if (context == null) return PauseMode.AUTO_13X;
        return PauseMode.fromName(prefs(context).getString(KEY_PAUSE_MODE, PauseMode.AUTO_13X.name()));
    }

    public static void setPauseMode(Context context, PauseMode mode) {
        if (context == null || mode == null) return;
        prefs(context).edit().putString(KEY_PAUSE_MODE, mode.name()).apply();
    }

    public static boolean isBlindMode(Context context) {
        if (context == null) return false;
        return prefs(context).getBoolean(KEY_BLIND_MODE, false);
    }

    public static void setBlindMode(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_BLIND_MODE, enabled).apply();
    }
}

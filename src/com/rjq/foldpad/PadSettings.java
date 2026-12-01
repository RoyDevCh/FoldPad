package com.rjq.foldpad;

import android.content.Context;
import android.content.SharedPreferences;

/** Shared defaults and migration for installations made before the video preset. */
final class PadSettings {
    static final String FILE = "foldpad";
    final float sensitivity;
    final int sizeDp, opacity, bottomDp, marginDp, cursorDp;
    final boolean leftHanded, unfoldedOnly, hideForKeyboard;

    static SharedPreferences preferences(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        if (preferences.getInt("settingsVersion", 0) < 2) {
            SharedPreferences.Editor editor = preferences.edit();
            if (preferences.getInt("padSize", 190) == 190) editor.putInt("padSize", 112);
            if (preferences.getInt("padAlpha", 12) == 12) editor.putInt("padAlpha", 24);
            if (preferences.getInt("padOffset", 190) == 190) editor.putInt("padOffset", 166);
            editor.putInt("settingsVersion", 2).apply();
        }
        return preferences;
    }

    PadSettings(SharedPreferences preferences) {
        float stored = preferences.getFloat("sens", 2.2f);
        sensitivity = Float.isNaN(stored) ? 2.2f : Math.max(1f, Math.min(5f, stored));
        sizeDp = bounded(preferences.getInt("padSize", 112), 84, 260);
        opacity = bounded(preferences.getInt("padAlpha", 24), 8, 60);
        bottomDp = bounded(preferences.getInt("padOffset", 166), 0, 500);
        marginDp = bounded(preferences.getInt("padMargin", 42), 0, 160);
        cursorDp = bounded(preferences.getInt("cursorSize", 18), 12, 36);
        leftHanded = preferences.getBoolean("left", false);
        unfoldedOnly = preferences.getBoolean("unfoldedOnly", true);
        hideForKeyboard = preferences.getBoolean("hideForKeyboard", true);
    }

    static void reset(SharedPreferences preferences) {
        preferences.edit().putFloat("sens", 2.2f).putInt("padSize", 112)
                .putInt("padAlpha", 24).putInt("padOffset", 166).putInt("padMargin", 42)
                .putInt("cursorSize", 18).putBoolean("left", false)
                .putBoolean("unfoldedOnly", true).apply();
    }

    private static int bounded(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}

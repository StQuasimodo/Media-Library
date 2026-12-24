package io.mycinema.tv;

import android.content.Context;
import android.content.SharedPreferences;

/** A subtitle offset belongs to one playback resource and version. Positive values delay the cue. */
final class SubtitleTiming {
    static final String STORE = "tv-subtitle-timing";
    private static final int LIMIT_MS = 60_000;

    private final SharedPreferences settings;
    private final String resource;

    SubtitleTiming(Context context, String mediaKey, String variant) {
        settings = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        resource = CloudProgressData.key(mediaKey, variant);
    }

    private String key(boolean secondary) { return resource + (secondary ? "/secondary" : "/primary"); }

    int delay(boolean secondary) { return clamp(settings.getInt(key(secondary), 0)); }

    void save(boolean secondary, int delayMs) {
        String key = key(secondary);
        if (delayMs == 0) settings.edit().remove(key).apply();
        else settings.edit().putInt(key, clamp(delayMs)).apply();
    }

    static int clamp(int delayMs) { return Math.max(-LIMIT_MS, Math.min(LIMIT_MS, delayMs)); }
}

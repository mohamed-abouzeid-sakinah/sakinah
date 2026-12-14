package com.sakinah.quran;

import android.content.Context;
import android.content.SharedPreferences;

/** Keeps the last schedule handed over by the web app so alarms survive a reboot. */
final class ScheduleStore {

    private static final String PREFS = "sakinah_alarms";
    private static final String KEY_JSON = "schedule";
    private static final String KEY_SAVED_AT = "saved_at";

    private ScheduleStore() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void save(Context ctx, String json) {
        prefs(ctx).edit()
                .putString(KEY_JSON, json)
                .putLong(KEY_SAVED_AT, System.currentTimeMillis())
                .apply();
    }

    static String load(Context ctx) {
        return prefs(ctx).getString(KEY_JSON, null);
    }

    static long savedAt(Context ctx) {
        return prefs(ctx).getLong(KEY_SAVED_AT, 0L);
    }

    static void clear(Context ctx) {
        prefs(ctx).edit().remove(KEY_JSON).apply();
    }
}

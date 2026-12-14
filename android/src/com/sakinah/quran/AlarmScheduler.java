package com.sakinah.quran;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Turns the week of prayer times sent by the web app into exact alarms.
 * Nothing is computed here: the app's own prayer engine calculates the times
 * offline in JavaScript and hands over absolute timestamps.
 */
final class AlarmScheduler {

    static final String ACTION_ALARM = "com.sakinah.quran.PRAYER_ALARM";
    private static final long MAX_AHEAD_MS = 8L * 24 * 60 * 60 * 1000;

    private AlarmScheduler() {
    }

    static boolean canScheduleExact(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        return am != null && am.canScheduleExactAlarms();
    }

    /**
     * Schedules every future item in the payload and returns how many were
     * actually armed. Items already in the past, too far ahead, or rejected by
     * the system are not counted.
     */
    static int scheduleAll(Context ctx, String json) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        if (am == null || json == null) {
            return 0;
        }
        boolean exact = canScheduleExact(ctx);
        long now = System.currentTimeMillis();
        String rootRoute = routeOf(json);
        String rootSound = soundOf(json);
        int count = 0;

        JSONArray items = itemsOf(json);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) {
                continue;
            }
            long at = item.optLong("at", 0L);
            String id = item.optString("id", "");
            if (id.length() == 0 || at <= now + 1000L || at > now + MAX_AHEAD_MS) {
                continue;
            }
            String route = item.optString("route", rootRoute);
            String sound = Notifier.normalizeSound(item.optString("sound", rootSound));
            PendingIntent pi = pendingIntent(ctx, id,
                    item.optString("title", "حان وقت الصلاة"),
                    item.optString("body", ""), route, sound);
            try {
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                }
                count++;
            } catch (SecurityException e) {
                // Exact alarms revoked between the check and the call.
                try {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                    count++;
                } catch (RuntimeException ignored) {
                    // give up on this item
                }
            }
        }
        return count;
    }

    /** Cancels every alarm from the stored schedule and forgets it. */
    static int cancelAll(Context ctx) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        String json = ScheduleStore.load(ctx);
        int count = 0;
        if (am != null && json != null) {
            JSONArray items = itemsOf(json);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String id = item.optString("id", "");
                if (id.length() == 0) {
                    continue;
                }
                am.cancel(pendingIntent(ctx, id, "", "", "", Notifier.SOUND_SILENT));
                count++;
            }
        }
        ScheduleStore.clear(ctx);
        return count;
    }

    /** Re-arms the stored schedule (after reboot, clock change or app update). */
    static void rescheduleFromStore(Context ctx) {
        String json = ScheduleStore.load(ctx);
        if (json != null) {
            scheduleAll(ctx, json);
        }
    }

    private static PendingIntent pendingIntent(Context ctx, String id, String title, String body,
                                               String route, String sound) {
        Intent intent = new Intent(ctx, PrayerAlarmReceiver.class)
                .setAction(ACTION_ALARM)
                .putExtra("id", id)
                .putExtra("title", title)
                .putExtra("body", body)
                .putExtra("route", route)
                .putExtra("sound", sound);
        int requestCode = id.hashCode() & 0x0FFFFFFF;
        return PendingIntent.getBroadcast(ctx, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static JSONArray itemsOf(String json) {
        try {
            JSONArray items = new JSONObject(json).optJSONArray("items");
            return items == null ? new JSONArray() : items;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static String routeOf(String json) {
        try {
            return new JSONObject(json).optString("route", "#/prayer");
        } catch (Exception e) {
            return "#/prayer";
        }
    }

    private static String soundOf(String json) {
        try {
            return Notifier.normalizeSound(new JSONObject(json).optString("sound", Notifier.SOUND_ADHAN));
        } catch (Exception e) {
            return Notifier.SOUND_ADHAN;
        }
    }
}

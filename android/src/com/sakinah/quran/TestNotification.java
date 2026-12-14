package com.sakinah.quran;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The "try the notification" test button.
 *
 * It goes through the same path a real prayer time takes - an alarm, then
 * PrayerAlarmReceiver, then Notifier - so the channel, the adhan sound and the
 * layout the user sees are exactly the ones a prayer notification uses.
 */
final class TestNotification {

    static final String ID = "test-notification";
    static final int DEFAULT_DELAY_SECONDS = 5;

    private static final String DEFAULT_TITLE = "حان وقت الصلاة";
    private static final String DEFAULT_BODY = "إشعار تجريبي من التطبيق";
    private static final String DEFAULT_ROUTE = "#/prayer";

    private TestNotification() {
    }

    /** Reads the page's optional fields; an empty payload means "all defaults". */
    static JSONObject params(String json) {
        if (json == null || json.trim().length() == 0) {
            return new JSONObject();
        }
        try {
            JSONObject parsed = new JSONObject(json);
            return parsed == null ? new JSONObject() : parsed;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    /** Arms the test notification. False means the alarm could not be set. */
    static boolean arm(Context ctx, JSONObject params) {
        try {
            JSONObject safe = params == null ? new JSONObject() : params;
            int delay = safe.optInt("delaySeconds", DEFAULT_DELAY_SECONDS);
            if (delay < 1) {
                delay = 1;
            }
            String sound = Notifier.normalizeSound(safe.optString("sound", Notifier.SOUND_ADHAN));
            JSONObject item = new JSONObject();
            item.put("id", ID);
            item.put("at", System.currentTimeMillis() + delay * 1000L);
            item.put("title", safe.optString("title", DEFAULT_TITLE));
            item.put("body", safe.optString("body", DEFAULT_BODY));
            item.put("route", safe.optString("route", DEFAULT_ROUTE));
            item.put("sound", sound);

            JSONArray items = new JSONArray();
            items.put(item);
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("sound", sound);
            root.put("route", item.optString("route"));
            root.put("items", items);

            // scheduleAll does not touch the stored week, so a test never
            // disturbs the real prayer schedule.
            return AlarmScheduler.scheduleAll(ctx, root.toString()) > 0;
        } catch (Exception e) {
            return false;
        }
    }
}

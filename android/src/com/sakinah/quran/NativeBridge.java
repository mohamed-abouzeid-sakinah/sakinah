package com.sakinah.quran;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

/**
 * The object exposed to the page as window.SakinahNative.
 *
 * schedule(json) / cancelAll() / canNotify() / requestPermission() /
 * testNotification(json) / openExactAlarmSettings() / openNotificationSettings()
 */
public class NativeBridge {

    private final MainActivity activity;

    NativeBridge(MainActivity activity) {
        this.activity = activity;
    }

    @JavascriptInterface
    public String schedule(String json) {
        JSONObject out = new JSONObject();
        try {
            if (json == null || json.length() == 0) {
                throw new IllegalArgumentException("empty payload");
            }
            JSONObject root = new JSONObject(json);
            if (root.optInt("version", 0) != 1) {
                throw new IllegalArgumentException("unsupported version");
            }
            int scheduled = AlarmScheduler.scheduleAll(activity, json);
            ScheduleStore.save(activity, json);
            out.put("ok", true);
            out.put("scheduled", scheduled);
            out.put("exact", AlarmScheduler.canScheduleExact(activity));
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("error", String.valueOf(e.getMessage()));
            } catch (Exception ignored) {
                return "{\"ok\":false,\"error\":\"unknown\"}";
            }
        }
        return out.toString();
    }

    @JavascriptInterface
    public String cancelAll() {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", true);
            out.put("cancelled", AlarmScheduler.cancelAll(activity));
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":\"cancel failed\"}";
        }
        return out.toString();
    }

    @JavascriptInterface
    public String canNotify() {
        JSONObject out = new JSONObject();
        try {
            out.put("supported", true);
            out.put("granted", notificationsGranted(activity));
            out.put("permission", permissionState(activity));
            out.put("canPrompt", activity.canPromptForNotifications());
            out.put("exact", AlarmScheduler.canScheduleExact(activity));
        } catch (Exception e) {
            return "{\"supported\":true,\"granted\":false,\"permission\":\"denied\",\"canPrompt\":false,\"exact\":false}";
        }
        return out.toString();
    }

    /**
     * Asks for the notification permission. If it is already granted this
     * returns immediately without showing anything. When Android will no
     * longer show the system dialog (the user denied before), the reply sets
     * openSettings so the page can send them to the app's settings instead.
     */
    @JavascriptInterface
    public String requestPermission() {
        String state = permissionState(activity);
        boolean canPrompt = activity.canPromptForNotifications();
        if (!"granted".equals(state) && canPrompt) {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    activity.requestNotificationPermission();
                }
            });
            return "{\"ok\":true,\"permission\":\"" + state + "\",\"openSettings\":false}";
        }
        boolean openSettings = !"granted".equals(state);
        return "{\"ok\":true,\"permission\":\"" + state + "\",\"openSettings\":" + openSettings + "}";
    }

    /**
     * Shows one real notification through the prayer path, for testing on the
     * device. When the permission is still missing it is asked for first, and
     * the notification is armed as soon as the user allows it.
     */
    @JavascriptInterface
    public String testNotification(String json) {
        if (activity == null) {
            return "{\"ok\":false,\"error\":\"no activity\"}";
        }
        JSONObject out = new JSONObject();
        JSONObject params = TestNotification.params(json);
        int delay = params.optInt("delaySeconds", TestNotification.DEFAULT_DELAY_SECONDS);
        if (delay < 1) {
            delay = 1;
        }
        try {
            if (notificationsGranted(activity)) {
                boolean armed = TestNotification.arm(activity, params);
                out.put("ok", armed);
                out.put("scheduled", armed);
                out.put("permission", "granted");
                out.put("delaySeconds", delay);
                if (!armed) {
                    out.put("error", "could not arm the alarm");
                }
                return out.toString();
            }
            if (activity.canPromptForNotifications()) {
                activity.holdTestNotification(params);
                out.put("ok", true);
                out.put("scheduled", true);
                out.put("pendingPermission", true);
                out.put("permission", permissionState(activity));
                out.put("delaySeconds", delay);
                return out.toString();
            }
            out.put("ok", false);
            out.put("error", "notifications_disabled");
            out.put("permission", permissionState(activity));
            return out.toString();
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
        }
    }

    /** Opens the Android 12+ screen where the user allows exact alarms. */
    @JavascriptInterface
    public String openExactAlarmSettings() {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                activity.openExactAlarmSettings();
            }
        });
        return "{\"ok\":true}";
    }

    /** Opens this app's notification settings, for when the dialog is spent. */
    @JavascriptInterface
    public String openNotificationSettings() {
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                activity.openNotificationSettings();
            }
        });
        return "{\"ok\":true}";
    }

    static boolean notificationsGranted(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return nm.areNotificationsEnabled();
    }

    static String permissionState(Context ctx) {
        if (notificationsGranted(ctx)) {
            return "granted";
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return MainActivity.wasPermissionAsked(ctx) ? "denied" : "default";
        }
        return "denied";
    }
}

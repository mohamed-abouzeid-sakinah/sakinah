package com.sakinah.quran;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires at a prayer time and posts the notification. */
public class PrayerAlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !AlarmScheduler.ACTION_ALARM.equals(intent.getAction())) {
            return;
        }
        String id = intent.getStringExtra("id");
        String title = intent.getStringExtra("title");
        String body = intent.getStringExtra("body");
        String route = intent.getStringExtra("route");
        String sound = intent.getStringExtra("sound");
        Notifier.show(context,
                id == null || id.length() == 0 ? "prayer" : id,
                title == null || title.length() == 0 ? "حان وقت الصلاة" : title,
                body == null ? "" : body,
                route == null || route.length() == 0 ? "#/prayer" : route,
                Notifier.normalizeSound(sound),
                System.currentTimeMillis());
    }
}

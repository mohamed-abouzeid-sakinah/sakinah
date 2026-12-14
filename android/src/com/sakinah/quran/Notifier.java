package com.sakinah.quran;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

/**
 * Builds the prayer notification. The channel is picked from the payload's
 * sound setting ("adhan" plays the app's own adhan clip, anything else is a
 * silent channel), because Android fixes a channel's sound when it is created.
 */
final class Notifier {

    static final String CHANNEL_ADHAN = "prayer_times_adhan";
    static final String CHANNEL_SILENT = "prayer_times_silent";
    static final String SOUND_ADHAN = "adhan";
    static final String SOUND_SILENT = "silent";

    private Notifier() {
    }

    static String normalizeSound(String sound) {
        return SOUND_ADHAN.equalsIgnoreCase(sound) ? SOUND_ADHAN : SOUND_SILENT;
    }

    /** Creates the channel for this sound once and returns its id. */
    static String ensureChannel(Context ctx, String sound) {
        String normalized = normalizeSound(sound);
        boolean adhan = SOUND_ADHAN.equals(normalized);
        String channelId = adhan ? CHANNEL_ADHAN : CHANNEL_SILENT;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return channelId;
        }
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(channelId) != null) {
            return channelId;
        }
        NotificationChannel channel = new NotificationChannel(
                channelId,
                adhan ? "مواقيت الصلاة (أذان)" : "مواقيت الصلاة (صامت)",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("تنبيه عند دخول وقت الصلاة");
        channel.enableVibration(true);
        if (adhan) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            channel.setSound(adhanUri(ctx), attrs);
        } else {
            channel.setSound(null, null);
        }
        nm.createNotificationChannel(channel);
        return channelId;
    }

    static Uri adhanUri(Context ctx) {
        return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://"
                + ctx.getPackageName() + "/" + R.raw.adhan);
    }

    @SuppressWarnings("deprecation")
    static void show(Context ctx, String tag, String title, String body, String route, String sound, long at) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        String channelId = ensureChannel(ctx, sound);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra(MainActivity.EXTRA_ROUTE, route);
        open.putExtra(MainActivity.EXTRA_FROM_NOTIFICATION, true);
        PendingIntent contentIntent = PendingIntent.getActivity(
                ctx, tag.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, channelId)
                : new Notification.Builder(ctx);
        builder.setSmallIcon(R.drawable.ic_stat_sakinah)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(contentIntent)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH)
                .setWhen(at > 0 ? at : System.currentTimeMillis())
                .setShowWhen(true);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            if (SOUND_ADHAN.equals(normalizeSound(sound))) {
                builder.setSound(adhanUri(ctx));
            } else {
                builder.setSound(null);
                builder.setDefaults(0);
            }
        }
        try {
            nm.notify(tag, 0x5A4C, builder.build());
        } catch (SecurityException ignored) {
            // Notification permission revoked between scheduling and firing.
        }
    }
}

package com.sakinah.quran;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowNotificationManager;

import java.util.ArrayList;
import java.util.List;

/** Runs the alarm and notification code against the real Android framework classes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PrayerNotificationTest {

    private Context ctx;
    private AlarmManager alarms;
    private ShadowAlarmManager shadowAlarms;
    private NotificationManager notifications;
    private ShadowNotificationManager shadowNotifications;

    @Before
    public void setUp() {
        ctx = RuntimeEnvironment.getApplication();
        alarms = ctx.getSystemService(AlarmManager.class);
        shadowAlarms = Shadows.shadowOf(alarms);
        notifications = ctx.getSystemService(NotificationManager.class);
        shadowNotifications = Shadows.shadowOf(notifications);
    }

    private String payload(long... offsetsMs) {
        long now = System.currentTimeMillis();
        StringBuilder items = new StringBuilder();
        for (int i = 0; i < offsetsMs.length; i++) {
            if (i > 0) {
                items.append(',');
            }
            items.append("{\"id\":\"p").append(i).append("\",\"at\":").append(now + offsetsMs[i])
                    .append(",\"name\":\"الفجر\",\"title\":\"حان وقت صلاة الفجر\"")
                    .append(",\"body\":\"القاهرة · ٥:٢٠ ص\"}");
        }
        return "{\"version\":1,\"city\":\"القاهرة\",\"route\":\"#/prayer\",\"sound\":\"adhan\",\"items\":["
                + items + "]}";
    }

    private void clearAlarms() {
        List<ShadowAlarmManager.ScheduledAlarm> copy =
                new ArrayList<ShadowAlarmManager.ScheduledAlarm>(shadowAlarms.getScheduledAlarms());
        for (ShadowAlarmManager.ScheduledAlarm a : copy) {
            alarms.cancel(a.operation);
        }
    }

    @Test
    public void armsOnlyFutureItems() {
        int armed = AlarmScheduler.scheduleAll(ctx, payload(-600000L, 3600000L, 7200000L));
        assertEquals("past item must be skipped", 2, armed);
        assertEquals(2, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void armedAlarmsAreWakeupAlarms() {
        AlarmScheduler.scheduleAll(ctx, payload(600000L));
        ShadowAlarmManager.ScheduledAlarm alarm = shadowAlarms.getScheduledAlarms().get(0);
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type);
        assertTrue(alarm.triggerAtTime > System.currentTimeMillis());
    }

    @Test
    public void itemsBeyondAWeekAreIgnored() {
        int armed = AlarmScheduler.scheduleAll(ctx, payload(9L * 24 * 60 * 60 * 1000));
        assertEquals(0, armed);
    }

    @Test
    public void cancelAllClearsAlarmsAndStore() {
        String json = payload(3600000L, 7200000L);
        AlarmScheduler.scheduleAll(ctx, json);
        ScheduleStore.save(ctx, json);
        assertEquals(2, shadowAlarms.getScheduledAlarms().size());

        int cancelled = AlarmScheduler.cancelAll(ctx);

        assertEquals(2, cancelled);
        assertTrue(shadowAlarms.getScheduledAlarms().isEmpty());
        assertNull("stored payload must be dropped", ScheduleStore.load(ctx));
    }

    @Test
    public void bootReceiverRearmsStoredSchedule() {
        ScheduleStore.save(ctx, payload(3600000L, 7200000L));
        clearAlarms();
        assertEquals("alarms are gone before the broadcast", 0, shadowAlarms.getScheduledAlarms().size());

        new BootReceiver().onReceive(ctx, new Intent(Intent.ACTION_BOOT_COMPLETED));

        assertEquals("boot must re-arm the stored week", 2, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void timezoneChangeAlsoRearms() {
        ScheduleStore.save(ctx, payload(3600000L));
        clearAlarms();
        new BootReceiver().onReceive(ctx, new Intent(Intent.ACTION_TIMEZONE_CHANGED));
        assertEquals(1, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void unrelatedBroadcastDoesNothing() {
        ScheduleStore.save(ctx, payload(3600000L));
        clearAlarms();
        new BootReceiver().onReceive(ctx, new Intent(Intent.ACTION_SCREEN_ON));
        assertEquals(0, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void alarmFiresANotificationOnTheAdhanChannel() {
        Intent intent = new Intent(ctx, PrayerAlarmReceiver.class)
                .setAction(AlarmScheduler.ACTION_ALARM)
                .putExtra("id", "fajr-test")
                .putExtra("title", "حان وقت صلاة الفجر")
                .putExtra("body", "القاهرة · ٥:٢٠ ص")
                .putExtra("route", "#/prayer")
                .putExtra("sound", "adhan");

        new PrayerAlarmReceiver().onReceive(ctx, intent);

        assertEquals(1, shadowNotifications.size());
        Notification notification = shadowNotifications.getAllNotifications().get(0);
        assertEquals("حان وقت صلاة الفجر",
                notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString());
        assertEquals("القاهرة · ٥:٢٠ ص",
                notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString());
        assertEquals(Notifier.CHANNEL_ADHAN, notification.getChannelId());
        assertNotNull("tapping it must open the app", notification.contentIntent);
    }

    @Test
    public void silentSoundUsesTheSilentChannel() {
        Intent intent = new Intent(ctx, PrayerAlarmReceiver.class)
                .setAction(AlarmScheduler.ACTION_ALARM)
                .putExtra("id", "fajr-silent")
                .putExtra("title", "حان وقت صلاة الفجر")
                .putExtra("sound", "silent");

        new PrayerAlarmReceiver().onReceive(ctx, intent);

        assertEquals(Notifier.CHANNEL_SILENT,
                shadowNotifications.getAllNotifications().get(0).getChannelId());
    }

    @Test
    public void receiverIgnoresForeignBroadcasts() {
        new PrayerAlarmReceiver().onReceive(ctx, new Intent("com.example.SOMETHING_ELSE"));
        assertEquals(0, shadowNotifications.size());
    }

    @Test
    public void adhanChannelCarriesTheAppSoundAndSilentDoesNot() {
        Notifier.ensureChannel(ctx, Notifier.SOUND_ADHAN);
        Notifier.ensureChannel(ctx, Notifier.SOUND_SILENT);

        NotificationChannel adhan = notifications.getNotificationChannel(Notifier.CHANNEL_ADHAN);
        NotificationChannel silent = notifications.getNotificationChannel(Notifier.CHANNEL_SILENT);

        assertNotNull(adhan);
        assertNotNull(silent);
        assertNotNull("adhan channel must have a sound", adhan.getSound());
        assertEquals(NotificationManager.IMPORTANCE_HIGH, adhan.getImportance());
        assertNull("silent channel must have no sound", silent.getSound());
    }

    @Test
    public void testNotificationUsesTheSamePathAsAPrayerTime() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        clearAlarms();

        String reply = new NativeBridge(activity).testNotification(
                "{\"title\":\"تجربة\",\"body\":\"نص تجريبي\",\"delaySeconds\":5}");

        assertTrue(reply.contains("\"ok\":true"));
        assertTrue(reply.contains("\"scheduled\":true"));
        assertEquals(1, shadowAlarms.getScheduledAlarms().size());
        ShadowAlarmManager.ScheduledAlarm alarm = shadowAlarms.getScheduledAlarms().get(0);
        assertTrue("the test notification is delayed, not posted at once",
                alarm.triggerAtTime > System.currentTimeMillis() + 3000);

        // The receiver is not declared in a manifest here, so hand its intent
        // to the receiver directly, exactly as the alarm would on a device.
        Intent fired = Shadows.shadowOf(alarm.operation).getSavedIntent();
        new PrayerAlarmReceiver().onReceive(ctx, fired);

        assertEquals(1, shadowNotifications.size());
        Notification shown = shadowNotifications.getAllNotifications().get(0);
        assertEquals("تجربة", shown.extras.getCharSequence(Notification.EXTRA_TITLE).toString());
        assertEquals("نص تجريبي", shown.extras.getCharSequence(Notification.EXTRA_TEXT).toString());
        assertEquals("same channel as a prayer time", Notifier.CHANNEL_ADHAN, shown.getChannelId());
    }

    @Test
    public void testNotificationAsksForPermissionBeforeShowingAnything() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        clearAlarms();

        String reply = new NativeBridge(activity).testNotification("");

        assertTrue(reply.contains("\"pendingPermission\":true"));
        assertEquals("nothing may be armed before the user allows it",
                0, shadowAlarms.getScheduledAlarms().size());
        ShadowActivity.PermissionsRequest request = Shadows.shadowOf(activity).getLastRequestedPermission();
        assertNotNull(request);

        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                new int[]{PackageManager.PERMISSION_GRANTED});

        assertEquals("granting it arms the held notification",
                1, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void testNotificationReportsWhenNotificationsAreBlocked() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication())
                .denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        // The dialog is spent: asked before, and Android will not show it again.
        activity.getSharedPreferences(MainActivity.PREFS_UI, Context.MODE_PRIVATE)
                .edit().putBoolean("asked_notifications", true).commit();
        clearAlarms();

        String reply = new NativeBridge(activity).testNotification("");

        assertTrue(reply.contains("\"ok\":false"));
        assertTrue(reply.contains("notifications_disabled"));
        assertEquals(0, shadowAlarms.getScheduledAlarms().size());
    }

    @Test
    public void bridgeRejectsBadPayloadsWithoutTouchingTheActivity() {
        NativeBridge bridge = new NativeBridge(null);
        assertTrue(bridge.schedule("").contains("\"ok\":false"));
        assertTrue(bridge.schedule("{\"version\":2,\"items\":[]}").contains("\"ok\":false"));
        assertTrue(bridge.schedule("not json").contains("\"ok\":false"));
        assertFalse(bridge.schedule("not json").contains("\"ok\":true"));
    }
}

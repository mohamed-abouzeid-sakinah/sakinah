# Sakinah Android wrapper

This folder turns the web app in the repository root into an installable
Android APK. The site files themselves are **not** modified: `build-apk.sh`
copies `index.html`, `data/`, `assets/`, `icons/`, `manifest.webmanifest` and
`sw.js` into `assets/www/` inside the APK, byte for byte.

## How it works

* `MainActivity.java` hosts a single `WebView`.
* Requests for `https://appassets.androidplatform.net/...` are answered from
  `assets/www/` inside the APK through `shouldInterceptRequest`, so the page
  gets a normal secure origin (fetch, localStorage, the Cache API and relative
  paths all behave as on the web) while every byte comes from the device.
* No network is used at runtime. The manifest asks only for the notification and
  alarm permissions, plus an optional location the page may request; refusing
  the location leaves the app fully working from the chosen city.
* Back button navigates web history; links to other sites open in the browser.

## Build

```bash
export ANDROID_HOME=$HOME/android-sdk   # SDK with build-tools + one platform
./android/build-apk.sh
```

Output: `android/build/sakinah-<version>-debug.apk`, signed with a locally
generated debug key (`android/debug.keystore`, not committed).

No Gradle, no Maven, no downloads during the build: `aapt2` links resources and
assets, `javac` compiles, `d8` dexes, `zipalign` aligns, `apksigner` signs.

## Publishing to Google Play later

Play needs a signed **AAB**, not an APK, plus a permanent upload key that is
backed up. That key must be created and stored before the first upload; the
debug keystore here is only for sideloading.

## Prayer-time notifications

The app computes prayer times in JavaScript; the shell only turns the schedule
it sends into alarms. No prayer maths lives in Java.

The page talks to `window.SakinahNative` (absent on the web, so feature-detect
with `typeof window.SakinahNative === 'object'`):

| Method | Returns |
| --- | --- |
| `schedule(json)` | `{"ok":true,"scheduled":N,"exact":true\|false}` |
| `cancelAll()` | `{"ok":true,"cancelled":N}` |
| `canNotify()` | `{"supported":true,"granted":bool,"permission":"granted\|denied\|default","canPrompt":bool,"exact":bool}` |
| `requestPermission()` | `{"ok":true,"permission":"...","openSettings":bool}` |
| `testNotification(json)` | `{"ok":true,"scheduled":true,"permission":"...","delaySeconds":5}` or `{"ok":false,"error":"..."}` |
| `openExactAlarmSettings()` | `{"ok":true}` |
| `openNotificationSettings()` | `{"ok":true}` |

Payload (`version` must be 1):

```json
{
  "version": 1,
  "city": "القاهرة",
  "route": "#/prayer",
  "sound": "adhan",
  "items": [
    { "id": "fajr-2026-12-12", "at": 1796982480000,
      "name": "الفجر", "title": "حان وقت صلاة الفجر",
      "body": "القاهرة · ٥:٢٠ ص" }
  ]
}
```

* `at` is an absolute epoch timestamp in milliseconds; `id` must be stable and
  unique (it is the PendingIntent key, so reusing it replaces that alarm).
* `sound` is `adhan` (default) or `silent`; per-item `sound` overrides it. The
  adhan clip is the app's own `assets/audio/adhan.mp3`, copied to `res/raw` at
  build time.
* `scheduled` is the number of alarms actually armed, so a payload with past or
  rejected items reports the real count.
* After a permission request the shell calls
  `window.SakinahNativeEvent.onPermission("granted"|"denied")`, and keeps
  `window.SakinahNativeEvent = {available:true, permission:"..."}` up to date.

The last payload is stored in SharedPreferences and re-armed on `BOOT_COMPLETED`,
`TIME_SET`, `TIMEZONE_CHANGED` and `MY_PACKAGE_REPLACED`, because Android drops
alarms on all of those.

### Test notification

`testNotification(json)` posts one real notification through the same path a
prayer time takes (alarm, then `PrayerAlarmReceiver`, then the prayer channel and
the adhan sound), so a test on the device shows and sounds like the real thing.
Every field is optional: `title`, `body`, `route`, `sound` and `delaySeconds`
(default 5). It arms its own alarm id, so it never touches the stored prayer
week.

Without the notification permission the shell asks for it first, keeps the test
pending, arms it as soon as the user allows it, and reports the outcome through
`window.SakinahNativeEvent.onTestNotification(true|false)`. When notifications
are blocked it answers `{"ok":false,"error":"notifications_disabled"}` so the
page can offer `openNotificationSettings()`.

### Location

The page may call `navigator.geolocation`. The shell asks Android for the
location permission at that moment and passes the user's answer to the WebView;
a refusal is returned quietly and the app keeps working from the chosen city.
The shell never shows its own dialog text.

### Known limits

* Doze still delays `setExactAndAllowWhileIdle` by roughly 10-15 minutes in deep
  sleep; it is a reminder, not a clock.
* Some manufacturers' battery managers kill background apps; the user has to
  allow the app to run in the background.
* Force stopping the app cancels its alarms until it is opened again.
* Android 13+ needs the user's notification permission; Android 12+ needs the
  exact-alarm toggle, otherwise alarms fall back to inexact (`exact:false`).
* Location is optional and only used when the page asks for it. Refusing it, or
  choosing approximate location, leaves the app working from the chosen city.

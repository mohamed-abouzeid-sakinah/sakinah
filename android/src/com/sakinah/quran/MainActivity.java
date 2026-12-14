package com.sakinah.quran;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.GeolocationPermissions;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;

/**
 * Offline shell for the Sakinah web app.
 *
 * The whole site (index.html, data/, assets/, icons/) is packaged under
 * assets/www/ and served to the WebView from a reserved https origin through
 * shouldInterceptRequest. That gives the page a normal secure origin so
 * fetch(), localStorage and relative paths behave exactly as they do on the
 * web, while every byte comes from inside the APK. No network is used.
 *
 * The app's prayer times are computed in JavaScript; this shell only turns the
 * schedule it sends into exact alarms and notifications.
 */
public class MainActivity extends Activity {

    /** Reserved domain that Android apps intercept for their own assets. */
    private static final String HOST = "appassets.androidplatform.net";
    private static final String BASE_URL = "https://" + HOST + "/";
    private static final String ASSET_PREFIX = "www/";
    private static final String BRAND = "#0B3D2E";
    private static final String FALLBACK_URL = "file:///android_asset/" + ASSET_PREFIX + "index.html";

    static final String EXTRA_ROUTE = "route";
    static final String EXTRA_FROM_NOTIFICATION = "fromNotification";

    static final String PREFS_UI = "sakinah_ui";
    private static final String KEY_ASKED_NOTIFICATIONS = "asked_notifications";
    private static final String KEY_ASKED_LOCATION = "asked_location";
    private static final int REQ_NOTIFICATIONS = 1001;
    static final int REQ_LOCATION = 1002;

    private WebView web;
    private boolean fallbackTried;
    /** A test notification waiting for the user's permission answer. */
    private JSONObject heldTestNotification;
    /** Holds the WebView's geolocation prompt while Android asks the user. */
    private final GeolocationGate geoGate = new GeolocationGate();

    /**
     * Android 15 and newer draw every app edge to edge once it targets API 35
     * or higher, so the status and navigation bars would sit on top of the
     * page. Pad the WebView by the system bar and cutout insets instead, with
     * the brand colour showing behind the bars. The sideload build targets API
     * 34 and keeps its ordinary inset window, so this returns immediately
     * there and that build looks exactly as it did.
     */
    private void applySystemBarInsets(final View root) {
        if (getApplicationInfo().targetSdkVersion < 35) {
            return;
        }
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int left, top, right, bottom;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    left = bars.left;
                    top = bars.top;
                    right = bars.right;
                    bottom = bars.bottom;
                } else {
                    left = insets.getSystemWindowInsetLeft();
                    top = insets.getSystemWindowInsetTop();
                    right = insets.getSystemWindowInsetRight();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                web.setPadding(left, top, right, bottom);
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int brand = Color.parseColor(BRAND);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(brand);

        web = new WebView(this);
        web.setBackgroundColor(brand);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        // Lets the page call navigator.geolocation. The grant itself is decided
        // in ChromeClient below, never silently.
        s.setGeolocationEnabled(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            s.setSafeBrowsingEnabled(false);
        }

        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setWebViewClient(new LocalContentClient());
        web.setWebChromeClient(new ChromeClient());
        web.addJavascriptInterface(new NativeBridge(this), "SakinahNative");
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        applySystemBarInsets(root);

        // Both channels exist up front so they show in the system settings.
        Notifier.ensureChannel(this, Notifier.SOUND_ADHAN);
        Notifier.ensureChannel(this, Notifier.SOUND_SILENT);

        String route = routeFromIntent(getIntent());
        // A notification tap carries a route, so start clean instead of restoring
        // an older page state and racing the hash change against the load.
        boolean restored = route == null && saved != null && web.restoreState(saved) != null;
        if (!restored) {
            web.loadUrl(BASE_URL + "index.html" + (route == null ? "" : route));
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String route = routeFromIntent(intent);
        if (route != null) {
            navigate(route);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The user may have changed notification or alarm settings outside the app.
        emitAvailability();
        // ...or granted location in system settings while the page was waiting.
        resolvePendingGeolocation();
    }

    private static String routeFromIntent(Intent intent) {
        if (intent == null) {
            return null;
        }
        String route = intent.getStringExtra(EXTRA_ROUTE);
        if (route == null || route.length() == 0) {
            return null;
        }
        if (route.startsWith("#")) {
            return route;
        }
        return route.startsWith("/") ? "#" + route : "#/" + route;
    }

    private void navigate(final String route) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) {
                    return;
                }
                String js = "(function(){try{location.hash=" + JSONObject.quote(route) + ";}catch(e){}})();";
                web.evaluateJavascript(js, null);
            }
        });
    }

    // ---------------------------------------------------------------- bridge

    /** Tells the page that the native bridge exists and what it may do. */
    void emitAvailability() {
        final String state = NativeBridge.permissionState(this);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) {
                    return;
                }
                String js = "(function(){try{"
                        + "var e=window.SakinahNativeEvent;"
                        + "if(!e||typeof e!=='object'){window.SakinahNativeEvent={};e=window.SakinahNativeEvent;}"
                        + "if(!e||typeof e!=='object')return;"
                        + "e.available=true;e.permission=" + JSONObject.quote(state) + ";"
                        + "}catch(x){}})();";
                web.evaluateJavascript(js, null);
            }
        });
    }

    /** Reports the answer to a permission request back to the page. */
    private void emitPermissionResult() {
        final String state = NativeBridge.permissionState(this);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) {
                    return;
                }
                String js = "(function(){try{"
                        + "var e=window.SakinahNativeEvent;"
                        + "if(!e||typeof e!=='object'){window.SakinahNativeEvent={};e=window.SakinahNativeEvent;}"
                        + "if(!e||typeof e!=='object')return;"
                        + "e.available=true;e.permission=" + JSONObject.quote(state) + ";"
                        + "if(typeof e.onPermission==='function')e.onPermission(" + JSONObject.quote(state) + ");"
                        + "}catch(x){}})();";
                web.evaluateJavascript(js, null);
            }
        });
    }

    static boolean wasPermissionAsked(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE);
        return p.getBoolean(KEY_ASKED_NOTIFICATIONS, false);
    }

    /** Asks for notifications on Android 13+, or points at the exact-alarm toggle. */
    void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        emitPermissionResult();
    }

    /** True while Android will still show the notification permission dialog. */
    boolean canPromptForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (NativeBridge.notificationsGranted(this)) {
            return false;
        }
        if (!wasPermissionAsked(this)) {
            return true;
        }
        return shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS);
    }

    /** Opens the Android 12+ toggle that allows exact alarms. */
    boolean openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        AlarmManager am = getSystemService(AlarmManager.class);
        if (am != null && am.canScheduleExactAlarms()) {
            return false;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName())));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Opens this app's notification settings (used when the dialog is spent). */
    boolean openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            return true;
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            emitPermissionResult();
            finishHeldTestNotification();
        } else if (requestCode == REQ_LOCATION) {
            resolvePendingGeolocation();
        }
    }

    /** Keeps a test notification until the permission dialog is answered. */
    void holdTestNotification(final JSONObject params) {
        heldTestNotification = params;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                requestNotificationPermission();
            }
        });
    }

    /** Arms a held test notification, or reports that it was refused. */
    private void finishHeldTestNotification() {
        final JSONObject params = heldTestNotification;
        if (params == null) {
            return;
        }
        heldTestNotification = null;
        final boolean armed = NativeBridge.notificationsGranted(this)
                && TestNotification.arm(this, params);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) {
                    return;
                }
                String js = "(function(){try{"
                        + "var e=window.SakinahNativeEvent;"
                        + "if(!e||typeof e!=='object'){window.SakinahNativeEvent={};e=window.SakinahNativeEvent;}"
                        + "if(e&&typeof e.onTestNotification==='function')e.onTestNotification(" + armed + ");"
                        + "}catch(x){}})();";
                web.evaluateJavascript(js, null);
            }
        });
    }

    // ---------------------------------------------------------- geolocation

    /** True when the app holds either location permission the page can use. */
    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** True while Android would still show the location permission dialog. */
    private boolean canAskForLocation() {
        if (hasLocationPermission()) {
            return false;
        }
        SharedPreferences p = getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE);
        if (!p.getBoolean(KEY_ASKED_LOCATION, false)) {
            return true;
        }
        return shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                || shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION);
    }

    /**
     * Answers the page's geolocation request. A WebView refuses every request
     * unless the app answers it here, which the page reports as "User denied
     * Geolocation". Refusing is harmless: the app falls back to the chosen city.
     */
    private void onGeolocationPrompt(String origin, GeolocationPermissions.Callback callback) {
        if (hasLocationPermission()) {
            callback.invoke(origin, true, false);
            return;
        }
        if (!canAskForLocation()) {
            // Refused before, or blocked in settings: answer quietly.
            callback.invoke(origin, false, false);
            return;
        }
        geoGate.hold(origin, callback);
        getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ASKED_LOCATION, true).apply();
        requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
    }

    /** Answers a prompt that was waiting for the user's permission decision. */
    private void resolvePendingGeolocation() {
        if (!geoGate.isPending()) {
            return;
        }
        geoGate.resolve(hasLocationPermission());
    }

    /** Gives the WebView the prompt callback it is waiting for. */
    private final class ChromeClient extends WebChromeClient {

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                       GeolocationPermissions.Callback callback) {
            onGeolocationPrompt(origin, callback);
        }

        @Override
        public void onGeolocationPermissionsHidePrompt() {
            geoGate.resolve(false);
        }
    }

    // ------------------------------------------------------------- web view

    private final class LocalContentClient extends WebViewClient {

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (url == null || !HOST.equals(url.getHost())) {
                return null;
            }
            return serveFromAssets(url, request.getRequestHeaders());
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            if (url == null || HOST.equals(url.getHost())) {
                return false;
            }
            openExternally(url);
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            emitAvailability();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
            // Last resort only: if the intercepted origin somehow fails, show the
            // bundled page from file:// so the user still sees the app.
            if (request == null || !request.isForMainFrame() || fallbackTried) {
                return;
            }
            fallbackTried = true;
            web.loadUrl(FALLBACK_URL);
        }
    }

    private void openExternally(Uri url) {
        if (url == null) {
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, url));
        } catch (ActivityNotFoundException ignored) {
            // No browser installed; stay in the app.
        }
    }

    private WebResourceResponse serveFromAssets(Uri url, Map<String, String> headers) {
        String path = url.getPath();
        if (path == null || path.length() == 0) {
            path = "/";
        }
        String rel = path.startsWith("/") ? path.substring(1) : path;
        rel = decode(rel);
        if (rel.length() == 0 || rel.endsWith("/")) {
            rel = rel + "index.html";
        }
        if (rel.contains("..")) {
            return notFound();
        }

        byte[] data = readAsset(ASSET_PREFIX + rel);
        if (data == null) {
            return notFound();
        }

        String mime = mimeType(rel);
        String range = header(headers, "Range");
        if (range != null) {
            WebResourceResponse ranged = rangeResponse(data, mime, range);
            if (ranged != null) {
                return ranged;
            }
        }

        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", mime);
        h.put("Accept-Ranges", "bytes");
        h.put("Cache-Control", "no-store");
        return new WebResourceResponse(mime, "utf-8", 200, "OK", h, new ByteArrayInputStream(data));
    }

    private WebResourceResponse rangeResponse(byte[] data, String mime, String range) {
        String spec = range.trim();
        if (!spec.startsWith("bytes=")) {
            return null;
        }
        spec = spec.substring(6).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        String startStr = spec.substring(0, dash).trim();
        String endStr = spec.substring(dash + 1).trim();
        int total = data.length;
        int start;
        int end;
        try {
            if (startStr.length() == 0) {
                int n = Integer.parseInt(endStr);
                if (n <= 0) {
                    return null;
                }
                start = Math.max(0, total - n);
                end = total - 1;
            } else {
                start = Integer.parseInt(startStr);
                end = endStr.length() == 0 ? total - 1 : Integer.parseInt(endStr);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (start < 0 || start >= total || end < start) {
            return null;
        }
        if (end > total - 1) {
            end = total - 1;
        }
        int len = end - start + 1;
        byte[] slice = new byte[len];
        System.arraycopy(data, start, slice, 0, len);

        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", mime);
        h.put("Accept-Ranges", "bytes");
        h.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
        h.put("Content-Length", String.valueOf(len));
        return new WebResourceResponse(mime, "utf-8", 206, "Partial Content", h, new ByteArrayInputStream(slice));
    }

    private byte[] readAsset(String path) {
        InputStream in = null;
        try {
            in = getAssets().open(path);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(8192, in.available()));
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // nothing to do
                }
            }
        }
    }

    private static String header(Map<String, String> headers, String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return value;
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    private static WebResourceResponse notFound() {
        Map<String, String> h = new HashMap<String, String>();
        h.put("Content-Type", "text/plain; charset=utf-8");
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", h,
                new ByteArrayInputStream(new byte[0]));
    }

    private static String mimeType(String path) {
        String p = path.toLowerCase();
        int dot = p.lastIndexOf('.');
        String ext = dot < 0 ? "" : p.substring(dot + 1);
        if (ext.equals("html") || ext.equals("htm")) return "text/html";
        if (ext.equals("js") || ext.equals("mjs")) return "application/javascript";
        if (ext.equals("css")) return "text/css";
        if (ext.equals("json") || ext.equals("webmanifest")) return "application/json";
        if (ext.equals("png")) return "image/png";
        if (ext.equals("jpg") || ext.equals("jpeg")) return "image/jpeg";
        if (ext.equals("webp")) return "image/webp";
        if (ext.equals("gif")) return "image/gif";
        if (ext.equals("svg")) return "image/svg+xml";
        if (ext.equals("ico")) return "image/x-icon";
        if (ext.equals("mp3")) return "audio/mpeg";
        if (ext.equals("m4a") || ext.equals("aac")) return "audio/mp4";
        if (ext.equals("ogg") || ext.equals("oga")) return "audio/ogg";
        if (ext.equals("wav")) return "audio/wav";
        if (ext.equals("woff")) return "font/woff";
        if (ext.equals("woff2")) return "font/woff2";
        if (ext.equals("ttf")) return "font/ttf";
        if (ext.equals("otf")) return "font/otf";
        if (ext.equals("txt")) return "text/plain";
        if (ext.equals("xml")) return "application/xml";
        if (ext.equals("pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        // Release a prompt still waiting, so the WebView is never left hanging.
        geoGate.resolve(false);
        heldTestNotification = null;
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) {
            web.saveState(outState);
        }
    }
}

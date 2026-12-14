package com.sakinah.quran;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.GeolocationPermissions;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowWebView;

/**
 * The page asks the WebView for a location. Without an answer from the app the
 * WebView refuses and the page reports "User denied Geolocation", so these
 * tests pin down the four paths: already allowed, ask the user, refused, and
 * allowed later from system settings.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GeolocationTest {

    private ShadowApplication app;

    /** Records what the page was told. */
    private static final class Recorder implements GeolocationPermissions.Callback {
        String origin;
        Boolean allow;
        int calls;

        @Override
        public void invoke(String origin, boolean allow, boolean retain) {
            this.origin = origin;
            this.allow = allow;
            this.calls++;
        }
    }

    @Before
    public void setUp() {
        app = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        app.denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION);
        RuntimeEnvironment.getApplication()
                .getSharedPreferences(MainActivity.PREFS_UI, Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    private ActivityController<MainActivity> launch() {
        return Robolectric.buildActivity(MainActivity.class).setup();
    }

    private static WebView webView(android.app.Activity activity) {
        return find(activity.findViewById(android.R.id.content));
    }

    private static WebView find(View v) {
        if (v instanceof WebView) {
            return (WebView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView found = find(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static WebChromeClient chrome(android.app.Activity activity) {
        return Shadows.shadowOf(webView(activity)).getWebChromeClient();
    }

    @Test
    public void allowedPermissionIsPassedStraightToThePage() {
        app.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        MainActivity activity = launch().get();

        Recorder page = new Recorder();
        chrome(activity).onGeolocationPermissionsShowPrompt("https://appassets.androidplatform.net/", page);

        assertEquals(1, page.calls);
        assertTrue(page.allow);
        assertNull(Shadows.shadowOf(activity).getLastRequestedPermission());
    }

    @Test
    public void withoutPermissionAndroidIsAskedAndThePageWaits() {
        MainActivity activity = launch().get();

        Recorder page = new Recorder();
        chrome(activity).onGeolocationPermissionsShowPrompt("https://appassets.androidplatform.net/", page);

        assertEquals(0, page.calls);
        ShadowActivity.PermissionsRequest request = Shadows.shadowOf(activity).getLastRequestedPermission();
        assertNotNull(request);
        assertEquals(MainActivity.REQ_LOCATION, request.requestCode);
        assertEquals(2, request.requestedPermissions.length);

        app.grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION);
        activity.onRequestPermissionsResult(MainActivity.REQ_LOCATION, request.requestedPermissions,
                new int[]{PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_GRANTED});

        assertEquals(1, page.calls);
        assertTrue(page.allow);
    }

    @Test
    public void aRefusalIsReportedQuietlyAndNotAskedAgain() {
        MainActivity activity = launch().get();

        Recorder page = new Recorder();
        chrome(activity).onGeolocationPermissionsShowPrompt("https://appassets.androidplatform.net/", page);
        activity.onRequestPermissionsResult(MainActivity.REQ_LOCATION,
                new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION},
                new int[]{PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_DENIED});

        assertEquals(1, page.calls);
        assertFalse(page.allow);

        Recorder later = new Recorder();
        chrome(activity).onGeolocationPermissionsShowPrompt("https://appassets.androidplatform.net/", later);
        assertEquals(1, later.calls);
        assertFalse(later.allow);
    }

    @Test
    public void grantingInSettingsAnswersTheWaitingPage() {
        ActivityController<MainActivity> controller = launch();
        MainActivity activity = controller.get();

        Recorder page = new Recorder();
        chrome(activity).onGeolocationPermissionsShowPrompt("https://appassets.androidplatform.net/", page);
        assertEquals(0, page.calls);

        // The user leaves for system settings, allows location, and comes back.
        app.grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION);
        controller.pause().resume();

        assertEquals(1, page.calls);
        assertTrue(page.allow);
    }

    @Test
    public void gateAnswersOnceAndSupersedesAnOlderPrompt() {
        GeolocationGate gate = new GeolocationGate();
        Recorder first = new Recorder();
        Recorder second = new Recorder();

        gate.hold("a", first);
        assertTrue(gate.isPending());
        assertEquals("a", gate.pendingOrigin());

        gate.hold("b", second);
        assertEquals(1, first.calls);
        assertFalse(first.allow);

        assertTrue(gate.resolve(true));
        assertEquals(1, second.calls);
        assertTrue(second.allow);
        assertEquals("b", second.origin);
        assertFalse(gate.isPending());
        assertFalse(gate.resolve(true));
    }
}

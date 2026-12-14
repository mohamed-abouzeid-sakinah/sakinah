package com.sakinah.quran;

import android.webkit.GeolocationPermissions;

/**
 * Holds the WebView's geolocation prompt while Android asks the user for the
 * runtime permission.
 *
 * A WebView hands over one callback per prompt and waits for it to be
 * answered. The callback is kept here until the permission result arrives, so
 * the page gets a definite answer instead of the default refusal.
 */
final class GeolocationGate {

    private GeolocationPermissions.Callback pending;
    private String origin;

    boolean isPending() {
        return pending != null;
    }

    String pendingOrigin() {
        return origin;
    }

    /** Keeps the prompt. An older unanswered one is refused. */
    void hold(String origin, GeolocationPermissions.Callback callback) {
        GeolocationPermissions.Callback previous = pending;
        String previousOrigin = this.origin;
        this.pending = callback;
        this.origin = origin;
        if (previous != null) {
            invoke(previous, previousOrigin, false);
        }
    }

    /** Answers the held prompt. Returns false when nothing was waiting. */
    boolean resolve(boolean allow) {
        GeolocationPermissions.Callback callback = pending;
        String heldOrigin = origin;
        pending = null;
        origin = null;
        if (callback == null) {
            return false;
        }
        invoke(callback, heldOrigin, allow);
        return true;
    }

    private static void invoke(GeolocationPermissions.Callback callback, String origin, boolean allow) {
        try {
            // retain=false: the next visit asks again, and the app answers from
            // the permission it actually holds at that moment.
            callback.invoke(origin, allow, false);
        } catch (RuntimeException ignored) {
            // The WebView can already be gone while the app is closing.
        }
    }
}

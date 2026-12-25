package se.autopanel.link;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import java.util.Arrays;
import java.util.HashSet;

/** Runs before the app itself starts and sets it up once, so its setup guide is never needed. */
public class Seed extends ContentProvider {
    static final int VERSION = 1;

    @Override public boolean onCreate() {
        Context c = getContext();
        SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (p.getInt("autopanel-seed", 0) >= VERSION) return true;
        p.edit()
            // No guide, notices or questions of its own
            .putBoolean("has-accepted-disclaimer", true)
            .putBoolean("has-completed-setup-wizard", true)
            .putInt("onboarding-version", 99)
            .putBoolean("rename_notice_shown_v2", true)
            .putBoolean("aa174_notice_shown", true)
            .putBoolean("gesture_hint_shown", true)
            .putBoolean("show-toast-messages", false)
            .putInt("native-driver-selection-mode", 0)
            // AutoPanel may configure it
            .putBoolean("allow-external-configuration", true)
            // Cable, wireless and CarPlay box, all at once
            .putStringSet("connection-modes", new HashSet<String>(Arrays.asList("usb", "wifi")))
            .putInt("wifi-connection-mode", 3)
            .putString("projection-platform", "both")
            .putBoolean("carplay-box-enabled", true)
            .putBoolean("native-aa-enable-bluetooth", true)
            .putBoolean("auto-connect-single-usb", true)
            .putBoolean("reopen-on-reconnection", true)
            // Picture: light on the processor, follows the tablet's rotation
            .putInt("screen-orientation", 0)
            .putInt("fullscreen-mode", 1)
            .putString("video-codec", "H.264")
            .putInt("fps-limit", 30)
            .putBoolean("show-over-lock-screen", true)
            .putString("vehicle-display-name", "AutoPanel")
            // Exit in Android Auto goes to AutoPanel and keeps the phone connected
            .putInt("aa-exit-action", 0)
            .putInt("left-two-finger-gesture", 0)
            .putInt("right-two-finger-gesture", 0)
            .putInt("left-tap-two-finger-gesture", 0)
            .putInt("right-tap-two-finger-gesture", 0)
            .putInt("autopanel-seed", VERSION)
            .commit();
        for (SharedPreferences d : new SharedPreferences[]{p,
                deviceStorage(c).getSharedPreferences("settings_device_protected", Context.MODE_PRIVATE)}) {
            d.edit().putBoolean("listen-for-usb-devices", true)
                .putBoolean("auto-request-usb-permission", true)
                .putBoolean("usb-connect-on-plug-in", true)
                .putBoolean("auto-start-on-usb", true).commit();
        }
        return true;
    }

    /** Context.createDeviceProtectedStorageContext(), which the build's API 23 stubs lack. */
    private static Context deviceStorage(Context c) {
        try { return (Context) Context.class.getMethod("createDeviceProtectedStorageContext").invoke(c); }
        catch (Exception e) { return c; }
    }

    @Override public Cursor query(Uri u, String[] a, String b, String[] c, String d) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}

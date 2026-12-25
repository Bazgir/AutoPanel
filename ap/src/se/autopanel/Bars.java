package se.autopanel;

import android.content.Context;
import android.util.Log;

/** Keeps the notification shade shut. The system holds this for as long as AutoPanel's process lives. */
final class Bars {
    private static final int DISABLE = 0x00010000 // expand
            | 0x00020000 | 0x00040000 | 0x00100000 // icons, alerts, system info
            | 0x00200000 | 0x00400000 | 0x01000000 | 0x00800000 | 0x02000000; // home, back, recents, clock, search
    private static final int DISABLE2 = 1 | 4; // quick settings, shade

    static void lock(Context c) {
        try {
            Object m = c.getApplicationContext().getSystemService("statusbar");
            m.getClass().getMethod("disable", int.class).invoke(m, DISABLE);
            m.getClass().getMethod("disable2", int.class).invoke(m, DISABLE2);
        } catch (Exception e) { Log.w(MainActivity.TAG, "status bar", e); }
    }

    private Bars() { }
}

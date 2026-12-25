package se.autopanel;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.UserManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Keeps foreign apps out. A virus on Android is an app, so with no way to add one there is little left for it to use. */
final class Guard {
    private Guard() { }

    /** While on, nothing can be installed: not from a file, a web page or a computer. AutoPanel's own updates lift it for a moment. */
    static boolean block(Context c, boolean on) {
        try { ((UserManager) c.getSystemService(Context.USER_SERVICE)).setUserRestriction(UserManager.DISALLOW_INSTALL_APPS, on); return true; }
        catch (SecurityException e) { Log.w(MainActivity.TAG, "install lock", e); return false; }
    }

    static boolean blocked(Context c) {
        return ((UserManager) c.getSystemService(Context.USER_SERVICE)).hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS);
    }

    static boolean wanted(Context c) { return c.getSharedPreferences("autopanel", Context.MODE_PRIVATE).getBoolean("installLock", true); }

    /** Apps that did not come with this system. */
    static List<ApplicationInfo> foreign(Context c) {
        List<ApplicationInfo> l = new ArrayList<ApplicationInfo>();
        for (ApplicationInfo a : c.getPackageManager().getInstalledApplications(0))
            if ((a.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) l.add(a);
        return l;
    }

    /** Whether anything but AutoPanel may read the screen or press buttons. */
    static boolean othersControl(Context c) {
        String s = android.provider.Settings.Secure.getString(c.getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (s != null) for (String x : s.split(":")) if (!x.isEmpty() && !x.startsWith(c.getPackageName() + "/")) return true;
        return false;
    }
}

package se.autopanel;

import android.app.ActivityManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.format.Formatter;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;


import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The settings pages, in the launcher's own look. Android's settings are only needed for rare things. */
final class Setup {
    private final MainActivity a;
    private String pinOnce;

    Setup(MainActivity a) { this.a = a; }

    interface Pick { void at(int index); }
    interface Flip { void to(boolean on) throws Exception; }

    View page(int p) {
        switch (p) {
            case MainActivity.SCREEN: return screen();
            case MainActivity.SOUND: return sound();
            case MainActivity.PICTURE: return picture();
            case MainActivity.TIME: return time();
            case MainActivity.APPS: return apps();
            case MainActivity.STORAGE: return storage();
            case MainActivity.SECURITY: return security();
            case MainActivity.ABOUT: return about();
            case MainActivity.ANDROID: return android();
            default: return menu();
        }
    }

    // ------------------------------------------------------------ building blocks

    private void open(LinearLayout l, String name, String note, final int page) {
        LinearLayout it = a.ui.item(name, note, Files.arrow(a.ui));
        a.tap(it, new Runnable() { @Override public void run() { a.show(page); } });
        a.add(l, it);
    }

    private void flip(LinearLayout l, String name, String note, boolean on, final Flip f) {
        a.add(l, a.ui.item(name, note, a.ui.toggle(on, new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean v) {
                try { f.to(v); } catch (Exception e) { Log.w(MainActivity.TAG, "setting", e); a.toast("This could not be changed"); a.show(a.page); }
            }
        })));
    }

    private void choice(LinearLayout l, String[] labels, int now, final Pick pick) {
        LinearLayout r = a.ui.row();
        for (int i = 0; i < labels.length; i++) {
            final int n = i;
            r.addView(a.ui.button(labels[i], i == now, new View.OnClickListener() { @Override public void onClick(View v) { pick.at(n); } }),
                    a.ui.lp(0, 64, 1, i == 0 ? 0 : 10, 0));
        }
        a.add(l, r);
    }

    private int global(String k, int d) { return Settings.Global.getInt(a.getContentResolver(), k, d); }
    private int system(String k, int d) { return Settings.System.getInt(a.getContentResolver(), k, d); }

    /** A slider that acts only when Use is pressed, because the whole screen changes size with it. */
    private void size(LinearLayout l, String name, String help, final int min, int max, final int step, int now, final String auto, final Pick use) {
        LinearLayout p = a.ui.panel();
        final TextView t = a.ui.text(name + ": " + (now == 0 ? "automatic" : now + " DPI"), 20, a.ui.INK);
        p.addView(t);
        p.addView(a.ui.text(help, 16, a.ui.MUTED));
        final int[] v = {now == 0 ? (min + max) / 2 / step * step : Math.max(min, Math.min(max, now))};
        final String n = name;
        SeekBar s = a.ui.slider((max - min) / step, (v[0] - min) / step, new Ui.Slide() {
            @Override public void to(int x) { v[0] = min + x * step; t.setText(n + ": " + v[0] + " DPI"); }
        });
        p.addView(s, a.ui.lp(-1, -2, 0, 0, 6));
        LinearLayout r = a.ui.row();
        r.addView(a.ui.button("Use this size", true, new View.OnClickListener() { @Override public void onClick(View x) { use.at(v[0]); } }), a.ui.lp(0, 60, 1, 0, 0));
        r.addView(a.ui.button(auto, false, new View.OnClickListener() { @Override public void onClick(View x) { use.at(0); } }), a.ui.lp(0, 60, 1, 10, 0));
        p.addView(r, a.ui.lp(-1, -2, 0, 0, 8));
        a.add(l, p);
    }

    // ------------------------------------------------------------ menu

    private View menu() {
        LinearLayout l = a.list("Settings");
        LinearLayout r = a.ui.row();
        r.addView(a.ui.button("Restart or power off", false, new View.OnClickListener() { @Override public void onClick(View v) { a.powerMenu(); } }), a.ui.lp(0, 68, 1, 0, 0));
        l.addView(r, a.ui.lp(-1, -2, 0, 0, 12));
        open(l, "Wi-Fi", "Networks and passwords", MainActivity.WIFI);
        open(l, "Screen", "Brightness, colours, size (DPI), rotation, sleep in the car", MainActivity.SCREEN);
        open(l, "Sound", "Volume", MainActivity.SOUND);
        open(l, "Android Auto picture", "Size (DPI), sharpness, smoothness", MainActivity.PICTURE);
        open(l, "Security", global(Settings.Global.ADB_ENABLED, 0) != 0 ? "USB debugging is on" : "Safety check, blocked apps, USB", MainActivity.SECURITY);
        open(l, "Update AutoPanel", "Version " + a.version(a.getPackageName()), MainActivity.UPDATE);
        open(l, "Apps", null, MainActivity.APPS);
        open(l, "Storage and memory", null, MainActivity.STORAGE);
        open(l, "Date and time", null, MainActivity.TIME);
        open(l, "About and help", "Versions, problem report", MainActivity.ABOUT);
        open(l, "Android settings", "Language, keyboard, mobile network", MainActivity.ANDROID);
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ screen

    private View screen() {
        LinearLayout l = a.list("Screen");
        LinearLayout p = a.ui.panel();
        p.addView(a.ui.text("Brightness", 20, a.ui.INK));
        p.addView(a.brightness(), a.ui.lp(-1, -2, 0, 0, 0));
        a.add(l, p);
        size(l, "Size", "Larger numbers make text and buttons larger everywhere on this tablet.", 130, 240, 10,
                a.getResources().getDisplayMetrics().densityDpi, "Normal size", new Pick() { @Override public void at(int d) { density(d); } });
        a.heading(l, "Colours");
        choice(l, new String[]{"Dark at night", "Light", "Dark"}, a.prefs.getInt("theme", MainActivity.DARK), new Pick() {
            @Override public void at(int i) { a.setTheme2(i); }
        });
        a.heading(l, "Button colour");
        swatches(l, Palette.ACCENTS, "accent", Palette.accent(a));
        a.heading(l, "Background");
        swatches(l, Palette.GROUNDS, "ground", Palette.ground(a));
        a.heading(l, "Rotation");
        int rot = system(Settings.System.USER_ROTATION, 0);
        choice(l, new String[]{"As I hold it", "Always wide", "Always tall"}, a.rotates() ? 0 : rot == 1 || rot == 3 ? 1 : 2, new Pick() {
            @Override public void at(int i) { a.setRotation(i == 0 ? -1 : i == 1 ? Surface.ROTATION_90 : Surface.ROTATION_0); }
        });
        flip(l, "Turn while a phone is connected", "Android Auto disconnects for a moment and connects again each time the tablet turns between wide and tall. Off keeps the picture still.",
                a.prefs.getBoolean("turnLive", false), new Flip() {
            @Override public void to(boolean on) { a.prefs.edit().putBoolean("turnLive", on).commit(); a.hold(!on && a.live()); a.show(MainActivity.SCREEN); }
        });
        a.heading(l, "In the car");
        flip(l, "Sleep when the car is off", "When the charger loses power the tablet sleeps. When power comes back it wakes and connects the phone. Use a socket that turns off with the car.",
                CarPower.on(a.prefs), new Flip() {
            @Override public void to(boolean on) { a.prefs.edit().putBoolean("carSleep", on).putBoolean("carOff", false).commit(); a.show(MainActivity.SCREEN); }
        });
        if (CarPower.on(a.prefs)) {
            int d = CarPower.delay(a.prefs);
            choice(l, new String[]{"After 30 seconds", "After 2 minutes", "After 10 minutes"}, d == 30 ? 0 : d == 120 ? 1 : 2, new Pick() {
                @Override public void at(int i) { a.prefs.edit().putInt("carDelay", CarPower.DELAYS[i]).commit(); a.show(MainActivity.SCREEN); }
            });
            String last = a.prefs.getString("lastSleep", "");
            if (!last.isEmpty()) l.addView(a.ui.text("Last sleep: " + last, 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 12));
        }
        a.heading(l, "Turn the screen off after");
        final int[] ms = {60000, 300000, 900000, 1800000};
        int now = system(Settings.System.SCREEN_OFF_TIMEOUT, 60000), at = -1;
        for (int i = 0; i < ms.length; i++) if (ms[i] == now) at = i;
        choice(l, new String[]{"1 minute", "5 minutes", "15 minutes", "30 minutes"}, at, new Pick() {
            @Override public void at(int i) {
                if (a.canWrite()) { Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, ms[i]); a.show(MainActivity.SCREEN); }
            }
        });
        flip(l, "Stay on while charging", null, global(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0, new Flip() {
            @Override public void to(boolean on) { Settings.Global.putInt(a.getContentResolver(), Settings.Global.STAY_ON_WHILE_PLUGGED_IN, on ? 7 : 0); }
        });
        return a.ui.scroll(l);
    }

    /** Three in a row, so the names fit at every size and way the tablet is held. */
    private void swatches(LinearLayout l, String[] names, final String key, int now) {
        LinearLayout r = null;
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            if (i % 3 == 0) { r = a.ui.row(); a.add(l, r); }
            boolean accent = key.equals("accent");
            int[] c = accent ? Palette.accentColors(i) : Palette.groundColors(i, a.ui.dark);
            r.addView(a.ui.swatch(names[i], c[0], accent ? c[1] : a.ui.INK, i == now, new View.OnClickListener() {
                @Override public void onClick(View v) { a.setColor(key, n); }
            }), a.ui.lp(0, 64, 1, i % 3 == 0 ? 0 : 10, 0));
        }
        for (int i = names.length; i % 3 != 0; i++) r.addView(new View(a), a.ui.lp(0, 64, 1, 10, 0));
    }

    /** What Android's own "Display size" does. 0 goes back to the tablet's normal size. */
    private void density(int dpi) {
        try {
            Object wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
            Class<?> k = Class.forName("android.view.IWindowManager");
            MainActivity.comeBack = MainActivity.SCREEN;
            if (dpi == 0) k.getMethod("clearForcedDisplayDensityForUser", int.class, int.class).invoke(wm, 0, 0);
            else k.getMethod("setForcedDisplayDensityForUser", int.class, int.class, int.class).invoke(wm, 0, dpi, 0);
        } catch (Exception e) {
            Log.w(MainActivity.TAG, "density", e);
            MainActivity.comeBack = MainActivity.HOME;
            a.toast("Change it under Display size here");
            a.start(new Intent(Settings.ACTION_DISPLAY_SETTINGS));
        }
    }

    // ------------------------------------------------------------ sound

    private View sound() {
        LinearLayout l = a.list("Sound");
        final AudioManager m = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        int[] s = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_NOTIFICATION};
        String[] n = {"Music and navigation", "Calls", "Notifications"};
        LinearLayout p = a.ui.panel();
        for (int i = 0; i < s.length; i++) {
            final int k = s[i];
            p.addView(a.ui.text(n[i], 20, a.ui.INK), a.ui.lp(-2, -2, 0, 0, i == 0 ? 0 : 12));
            p.addView(a.ui.slider(m.getStreamMaxVolume(k), m.getStreamVolume(k), new Ui.Slide() {
                @Override public void to(int x) { try { m.setStreamVolume(k, x, 0); } catch (SecurityException e) { Log.w(MainActivity.TAG, e); } }
            }), a.ui.lp(-1, -2, 0, 0, 0));
        }
        a.add(l, p);
        flip(l, "Click when I touch buttons", null, system(Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0, new Flip() {
            @Override public void to(boolean on) { if (a.canWrite()) Settings.System.putInt(a.getContentResolver(), Settings.System.SOUND_EFFECTS_ENABLED, on ? 1 : 0); }
        });
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ Android Auto picture

    private void auto(String name, int value) {
        a.prefs.edit().putInt(name, value).commit();
        Picture.send(a, a.prefs);
        a.restartLink();
        a.show(MainActivity.PICTURE);
    }

    private View picture() {
        LinearLayout l = a.list("Android Auto picture");
        final boolean tall = Picture.tall(a);
        size(l, tall ? "Size when tall" : "Size when wide", (tall ? "Automatic is already the largest size Android Auto allows when tall. Smaller numbers fit more on the screen."
                : "Larger numbers make text and buttons larger on the phone's picture. Smaller numbers fit more on the screen.")
                + " Turn the tablet to set the size for " + (tall ? "wide." : "tall."), Picture.MIN, Picture.max(tall), Picture.STEP,
                a.prefs.getInt(Picture.key(tall), 0), "Automatic", new Pick() { @Override public void at(int d) { auto(Picture.key(tall), d); } });
        String told = a.prefs.getString("told", "");
        if (!told.isEmpty()) l.addView(a.ui.text("Sent to the phone last time: " + told, 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 12));
        a.heading(l, "Sharpness");
        choice(l, new String[]{tall ? "Lighter (720p)" : "Lighter (480p)", "Normal (720p)", "Sharpest (1080p)"}, a.prefs.getInt("aaRes2", Picture.P720) - 1, new Pick() {
            @Override public void at(int i) { auto("aaRes2", i + 1); }
        });
        l.addView(a.ui.text("Normal suits this screen. Sharpest is more than twice the work for the tablet.", 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 12));
        a.heading(l, "Movement");
        final int fps = a.prefs.getInt("aaFps", 30);
        choice(l, new String[]{"Steady (30 per second)", "Smooth (60 per second)"}, fps == 60 ? 1 : 0, new Pick() {
            @Override public void at(int i) { auto("aaFps", i == 1 ? 60 : 30); }
        });
        l.addView(a.ui.text("If the picture stutters, choose Steady first and Lighter second.", 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 12));
        if (a.live()) a.add(l, a.ui.button("Disconnect the phone", false, new View.OnClickListener() { @Override public void onClick(View v) { a.send("ACTION_DISCONNECT", null); } }));
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ time

    private View time() {
        LinearLayout l = a.list("Date and time");
        flip(l, "Set the time by itself", "Needs a Wi-Fi network with internet now and then.", global(Settings.Global.AUTO_TIME, 1) != 0, new Flip() {
            @Override public void to(boolean on) { Settings.Global.putInt(a.getContentResolver(), Settings.Global.AUTO_TIME, on ? 1 : 0); }
        });
        flip(l, "24-hour clock", null, android.text.format.DateFormat.is24HourFormat(a), new Flip() {
            @Override public void to(boolean on) {
                if (a.canWrite()) Settings.System.putString(a.getContentResolver(), Settings.System.TIME_12_24, on ? "24" : "12");
            }
        });
        a.add(l, a.ui.item("Time zone", java.util.TimeZone.getDefault().getID().replace('_', ' '), a.ui.button("Change", false, a.go(Settings.ACTION_DATE_SETTINGS))));
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ apps

    private View apps() {
        final PackageManager pm = a.getPackageManager();
        LinearLayout l = a.list("Apps");
        List<ResolveInfo> r = a.launchable();
        Collections.sort(r, new ResolveInfo.DisplayNameComparator(pm));
        int n = 0;
        for (final ResolveInfo x : r) {
            final String pkg = x.activityInfo.packageName;
            if (pkg.equals(a.getPackageName()) || pkg.equals(MainActivity.OHU) || pkg.equals("com.android.settings")) continue;
            n++;
            boolean mine = (x.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            LinearLayout it = a.ui.item(x.loadLabel(pm), mine ? "Part of the system" : "Installed by you", mine ? Files.arrow(a.ui)
                    : a.ui.button("Uninstall", false, new View.OnClickListener() {
                @Override public void onClick(View v) { a.start(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg))); }
            }));
            a.tap(it, new Runnable() { @Override public void run() { a.launch(x); } });
            a.add(l, it);
        }
        if (n == 0) a.add(l, a.ui.item("No other apps", "AutoPanel has everything it needs.", null));
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ storage

    private View storage() {
        LinearLayout l = a.list("Storage and memory");
        final ActivityManager am = (ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(m);
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        a.add(l, a.ui.item("Memory", Formatter.formatShortFileSize(a, m.availMem) + " free of " + Formatter.formatShortFileSize(a, m.totalMem),
                a.ui.button("Free up", true, new View.OnClickListener() { @Override public void onClick(View v) {
                    a.freeMemory();
                    a.handler.postDelayed(new Runnable() { @Override public void run() { a.refresh(MainActivity.STORAGE); } }, 1200);
                } })));
        LinearLayout st = a.ui.item("Storage", Formatter.formatShortFileSize(a, s.getAvailableBytes()) + " free of " + Formatter.formatShortFileSize(a, s.getTotalBytes()), Files.arrow(a.ui));
        a.tap(st, new Runnable() { @Override public void run() { a.show(MainActivity.FILES); } });
        a.add(l, st);
        l.addView(a.ui.text("Memory is freed by itself each time a phone connects.", 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 12));
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ security

    private View security() {
        if (pinOnce != null) return a.keypad(pinOnce.isEmpty() ? "Choose a PIN, at least 4 digits" : "Enter it once more", new MainActivity.Entered() {
            @Override public void pin(String p) {
                a.typed = "";
                if (pinOnce.isEmpty()) pinOnce = p;
                else if (pinOnce.equals(p)) { a.prefs.edit().putString("pin", Pin.make(p)).remove("pinWrong").remove("pinWait").commit(); pinOnce = null; a.unlock(); a.toast("The PIN is on"); }
                else { pinOnce = null; a.toast("The two were not the same. The PIN was not changed."); }
                a.show(MainActivity.SECURITY);
            }
        });
        LinearLayout l = a.list("Security");
        List<ApplicationInfo> foreign = Guard.foreign(a);
        boolean others = Guard.othersControl(a);
        a.heading(l, "Safety check");
        if (foreign.isEmpty() && !others) a.add(l, a.ui.item("Nothing foreign found", "Every app here came with AutoPanel, and nothing else can read or control the screen.", null));
        if (others) a.add(l, a.ui.item("Something else can control the screen", "An accessibility service that is not AutoPanel's is on.", a.ui.button("Look", true, a.go(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        for (final ApplicationInfo x : foreign) a.add(l, a.ui.item(x.loadLabel(a.getPackageManager()), "Did not come with AutoPanel: " + x.packageName, a.ui.button("Uninstall", true, new View.OnClickListener() {
            @Override public void onClick(View v) { a.start(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + x.packageName))); }
        })));
        flip(l, "Block new apps", "Nothing can be installed, not even from a computer. AutoPanel's own updates still work.", Guard.blocked(a), new Flip() {
            @Override public void to(boolean on) throws Exception {
                if (!Guard.block(a, on)) throw new Exception("refused");
                a.prefs.edit().putBoolean("installLock", on).apply();
            }
        });
        a.heading(l, "USB");
        flip(l, "Show files on a computer", "The tablet shows up in File Explorer when it is plugged in and the screen is on.", mtp(), new Flip() {
            @Override public void to(boolean on) throws Exception {
                Object m = a.getSystemService(Context.USB_SERVICE);
                m.getClass().getMethod("setScreenUnlockedFunctions", long.class).invoke(m, on ? 4L : 0L);
            }
        });
        flip(l, "PIN for Files and Settings", "Phones still connect without it. If you forget the PIN, the tablet has to be erased.", a.hasPin(), new Flip() {
            @Override public void to(boolean on) {
                if (on) pinOnce = ""; else a.prefs.edit().remove("pin").apply();
                a.typed = "";
                a.show(MainActivity.SECURITY);
            }
        });
        flip(l, "USB debugging", "Lets a computer you approve control everything. Turn it on only while you need it.", global(Settings.Global.ADB_ENABLED, 0) != 0, new Flip() {
            @Override public void to(boolean on) { Settings.Global.putInt(a.getContentResolver(), Settings.Global.ADB_ENABLED, on ? 1 : 0); }
        });
        a.heading(l, "Always on");
        String fw = Settings.Global.getString(a.getContentResolver(), "autopanel_firewall");
        boolean on = fw != null && fw.contains("iptables on") && fw.contains("ip6tables on");
        a.add(l, a.ui.item(on ? "Firewall is on" : "Firewall is not running", on ? "Other devices on your Wi-Fi cannot connect to this tablet, except for Android Auto and updates by FTP." : "Restart the tablet. If it stays like this, save a report.", null));
        a.add(l, a.ui.item("Bluetooth is hidden", "Others can see the tablet only while Add a phone or Add a car is open. Other pairing requests are refused.", null));
        a.add(l, a.ui.item("Updates are checked", "Only updates signed with your key are accepted, and never an older version.", null));
        a.add(l, a.ui.item("Android security updates", "This Android has fixes up to " + Build.VERSION.SECURITY_PATCH + ". Do not add accounts or open web pages on it.", null));
        return a.ui.scroll(l);
    }

    private boolean mtp() {
        try { Object m = a.getSystemService(Context.USB_SERVICE); return ((Long) m.getClass().getMethod("getScreenUnlockedFunctions").invoke(m) & 4L) != 0; }
        catch (Exception e) { Log.w(MainActivity.TAG, "usb", e); return false; }
    }

    void forgetPin() { pinOnce = null; }

    // ------------------------------------------------------------ about

    private View about() {
        LinearLayout l = a.list("About and help");
        a.add(l, a.ui.item("Something is wrong?", "Saves a report in Downloads that you can send to whoever helps you.", a.ui.button("Save report", true, new View.OnClickListener() {
            @Override public void onClick(View v) { a.saveReport(); }
        })));
        a.add(l, a.ui.item("AutoPanel " + a.version(a.getPackageName()), Build.DISPLAY, null));
        a.add(l, a.ui.item("Phone connection", "Open Headunit " + a.version(MainActivity.OHU) + ", free software (AGPL)", null));
        a.add(l, a.ui.item("Android " + Build.VERSION.RELEASE, "Security fixes up to " + Build.VERSION.SECURITY_PATCH, null));
        a.add(l, a.ui.item(a.batteryText(), "On for " + SystemClock.elapsedRealtime() / 3600000 + " h " + SystemClock.elapsedRealtime() / 60000 % 60 + " min", null));
        return a.ui.scroll(l);
    }

    // ------------------------------------------------------------ the rest of Android

    private View android() {
        LinearLayout l = a.list("Android settings");
        l.addView(a.ui.text("These open Android's own pages. Use Home at the bottom to come back.", 17, a.ui.MUTED), a.ui.lp(-1, -2, 0, 2, 10));
        String[][] r = {{"Language", Settings.ACTION_LOCALE_SETTINGS}, {"Keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS}, {"Mobile network", Settings.ACTION_DATA_ROAMING_SETTINGS},
                {"Location", Settings.ACTION_LOCATION_SOURCE_SETTINGS}, {"Battery", Intent.ACTION_POWER_USAGE_SUMMARY}, {"Developer options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS}, {"Everything", Settings.ACTION_SETTINGS}};
        for (final String[] x : r) {
            LinearLayout it = a.ui.item(x[0], null, Files.arrow(a.ui));
            a.tap(it, new Runnable() { @Override public void run() { a.start(new Intent(x[1])); } });
            a.add(l, it);
        }
        return a.ui.scroll(l);
    }
}

package se.autopanel;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    static final String TAG = "AutoPanel";
    // The connection service. Its package id and class prefix differ on purpose upstream.
    static final String OHU = "com.andrerinas.headunitrevived";
    static final String OHU_NS = "com.andrerinas.openheadunit";
    static final String OHU_STATE = OHU + ".SESSION_STATE";

    static final int HOME = 0, PHONES = 1, FILES = 2, SETTINGS = 3;
    static final int WIFI = 10, SCREEN = 11, SOUND = 12, PICTURE = 13, TIME = 14, APPS = 15, STORAGE = 16, SECURITY = 17, UPDATE = 18, ABOUT = 19, ANDROID = 20;
    static final String[] NAMES = {"Home", "Phones", "Files", "Settings"};
    static final int AUTO = 0, LIGHT = 1, DARK = 2;

    Ui ui;
    SharedPreferences prefs;
    Handler handler = new Handler();
    int page = HOME;
    static int comeBack = HOME; // the page to return to when Android rebuilds this screen
    Files files;
    Setup setup;
    FrameLayout content;
    TextView[] nav = new TextView[NAMES.length];
    TextView clock, date;

    // Connection, as the person sees it
    String session = "";
    String waitingFor;      // name of the phone being connected to, or null
    boolean failed;
    boolean armed;          // the wireless side has been asked to listen for known phones
    // Pairing
    long pairingUntil;
    String pairingNote;
    boolean pairingCar;     // "Add a car" is open rather than "Add a phone"
    CarSound car;

    // ------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("autopanel", MODE_PRIVATE);
        ui = new Ui(this, isDark());
        files = new Files(this);
        setup = new Setup(this);
        car = new CarSound(this); // the first page already asks it which devices are cars
        page = comeBack;
        comeBack = HOME;
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                StringWriter w = new StringWriter();
                e.printStackTrace(new PrintWriter(w));
                prefs.edit().putString("crash", w.toString()).commit();
                if (old != null) old.uncaughtException(t, e);
            }
        });
        // This is the only home screen: if it crashed, start with a page that cannot, or the tablet is locked out.
        String crash = prefs.getString("crash", null);
        if (crash != null) { safeMode(crash); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        if (builtIn()) {
            firstStart();
            Bars.lock(this);
            if (!Updater.isBusy()) Guard.block(this, Guard.wanted(this));
            handler.postDelayed(new Runnable() { @Override public void run() { restRadio(); } }, 30000);
        }
        build();
        applyTheme();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
        IntentFilter f = new IntentFilter(OHU_STATE);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        registerReceiver(always, f);
        IntentFilter pair = new IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST);
        pair.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY);
        registerReceiver(pairing, pair);
        alwaysOn = true;
        me = this;
        if (prefs.getBoolean("asleep", false)) {
            applying = true; // CarPower says when the car is on; without it, carry on by ourselves
            handler.postDelayed(new Runnable() { @Override public void run() { if (applying && !prefs.getBoolean("asleep", false)) carStarted(); } }, 45000);
        }
        Picture.migrate(prefs);
        wasTall = Picture.tall(this);
        if (!applying) Picture.send(this, prefs);
        getApplicationContext().registerComponentCallbacks(turning);
        // Left over from a session that ended without a word: askState() settles it when the service answers.
        if (prefs.getBoolean("held", false)) handler.postDelayed(new Runnable() { @Override public void run() { if (!live()) hold(false); } }, 20000);
    }

    /** The screen itself hears nothing while Android Auto covers it, but the app does. */
    final android.content.ComponentCallbacks turning = new android.content.ComponentCallbacks() {
        @Override public void onConfigurationChanged(Configuration c) {
            boolean tall = Picture.tall(MainActivity.this);
            if (tall == wasTall) return;
            wasTall = tall;
            if (!applying) Picture.send(MainActivity.this, prefs);
        }
        @Override public void onLowMemory() { }
    };
    boolean wasTall;

    /** Runs while Android Auto covers this screen too. */
    final BroadcastReceiver always = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (OHU_STATE.equals(i.getAction())) onSession(str(i.getStringExtra("state")), str(i.getStringExtra("reason")));
            else if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_ON) {
                nameTablet();
                armed = false;
                listenForPhones();
                car.connect(6000, 6);
            } else if (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_TURNING_OFF) car.close();
        }
    };
    boolean alwaysOn;

    /** While "Add a phone" is open the person has already said yes, so the tablet does not ask again. */
    final BroadcastReceiver pairing = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (!isPairing()) {
                // No one here asked to add a phone, so a request from outside is turned down without a question.
                BluetoothDevice x = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (!builtIn() || x == null) return;
                CarSound.refuse(x);
                abortBroadcast();
                if (listening) toast(name(x) + " wants to pair. Open Phones and tap " + (CarSound.audio(x) ? "Add a car." : "Add a phone."));
                return;
            }
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            int variant = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, -1);
            if (d != null && (pairingCar || CarSound.audio(d))) {
                BluetoothAdapter.getDefaultAdapter().cancelDiscovery();
                choosing = pairingCar = true;
                if (car.ask(d, variant, i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1))) abortBroadcast();
                return;
            }
            if (d == null || (variant != 2 && variant != 3)) return; // 2 compares a number, 3 only asks yes or no
            try {
                BluetoothAdapter.getDefaultAdapter().cancelDiscovery();
                choosing = true;
                if (!d.setPairingConfirmation(true)) return;
                int key = i.getIntExtra(BluetoothDevice.EXTRA_PAIRING_KEY, -1);
                pairingNote = "Tap Pair on " + name(d) + (variant == 2 && key >= 0 ? ". It shows " + String.format("%06d", key) + "." : ".");
                abortBroadcast();
                refresh(PHONES);
            } catch (Exception e) { Log.w(TAG, "pairing", e); }
        }
    };

    final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = str(i.getAction());
            if (Intent.ACTION_TIME_TICK.equals(a) || Intent.ACTION_TIME_CHANGED.equals(a) || Intent.ACTION_TIMEZONE_CHANGED.equals(a)) {
                if (isDark() != ui.dark) applyTheme(); else tick();
            } else if (BluetoothDevice.ACTION_FOUND.equals(a) || BluetoothDevice.ACTION_NAME_CHANGED.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                BluetoothClass k = d == null ? null : d.getBluetoothClass();
                if (d == null || d.getName() == null || k == null || k.getMajorDeviceClass() != (pairingCar ? BluetoothClass.Device.Major.AUDIO_VIDEO : BluetoothClass.Device.Major.PHONE)
                        || d.getBondState() != BluetoothDevice.BOND_NONE || nearby.contains(d)) return;
                nearby.add(d);
                refresh(PHONES);
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)) {
                if (isPairing() && pairingNote == null && !choosing) handler.postDelayed(new Runnable() { @Override public void run() { find(); } }, 1500);
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(a)) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int now = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0);
                if (now != BluetoothDevice.BOND_BONDING) car.dismiss();
                if (d != null && now == BluetoothDevice.BOND_BONDED && isPairing() && pairingCar && !CarSound.phone(d)) {
                    stopPairing();
                    toast(name(d) + " is added");
                    car.added(d);
                    show(PHONES);
                } else if (d != null && now == BluetoothDevice.BOND_BONDED && isPairing()) {
                    stopPairing();
                    show(HOME);
                    waitingFor = name(d);
                    refresh(HOME);
                    final BluetoothDevice bonded = d;
                    // Both sides still read each other's services for a moment after pairing
                    handler.postDelayed(new Runnable() { @Override public void run() {
                        if (iphone(bonded)) { waitingFor = null; apple = true; refresh(HOME); }
                        else if (waitingFor != null && !live()) connect(bonded);
                    } }, 5000);
                } else {
                    if (now == BluetoothDevice.BOND_NONE && isPairing() && choosing) { choosing = false; pairingNote = null; find(); }
                    refresh(PHONES);
                }
            } else { refresh(HOME); refresh(a.startsWith("android.net.wifi") ? WIFI : PHONES); }
        }
    };
    boolean listening;

    @Override protected void onStart() {
        super.onStart();
        if (content == null) return;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_TIME_TICK);
        f.addAction(Intent.ACTION_TIME_CHANGED);
        f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        registerReceiver(events, f);
        listening = true;
    }

    @Override protected void onStop() {
        super.onStop();
        if (listening) { unregisterReceiver(events); listening = false; }
        if (!((PowerManager) getSystemService(POWER_SERVICE)).isInteractive()) unlockedUntil = 0;
        stopPairing();
        if (page == UPDATE) { stopFtp(); show(UPDATE); }
    }

    @Override protected void onDestroy() {
        stopFtp();
        if (alwaysOn) { unregisterReceiver(always); unregisterReceiver(pairing); getApplicationContext().unregisterComponentCallbacks(turning); }
        handler.removeCallbacksAndMessages(null);
        if (me == this) me = null;
        if (car != null) car.close();
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        PowerService.launcherInFront();
        if (content == null) return;
        nameTablet();
        askState();
        listenForPhones();
        if (isDark() != ui.dark) applyTheme(); else show(page);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (content != null && i.hasCategory(Intent.CATEGORY_HOME)) show(HOME);
    }

    @Override public void onBackPressed() { if (content == null || page == HOME) return; if (page == FILES && files.up()) return; show(page >= 10 ? SETTINGS : HOME); }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (content != null) { build(); show(page); }
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    boolean builtIn() { return (getApplicationInfo().flags & ApplicationInfo.FLAG_SYSTEM) != 0; }

    /** Defaults no one should have to set by hand. Runs once per version, so later choices are kept. */
    void firstStart() {
        int done = prefs.getInt("defaults", 0);
        if (done >= 4) return;
        android.content.ContentResolver r = getContentResolver();
        String svc = getPackageName() + "/" + PowerService.class.getName();
        try {
            if (done < 1) {
                Settings.Secure.putInt(r, Settings.Secure.LOCATION_MODE, 3);
                Settings.Global.putFloat(r, Settings.Global.WINDOW_ANIMATION_SCALE, 0);
                Settings.Global.putFloat(r, Settings.Global.TRANSITION_ANIMATION_SCALE, 0);
                Settings.Global.putFloat(r, Settings.Global.ANIMATOR_DURATION_SCALE, 0);
                Settings.Global.putInt(r, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 7);
            }
            Settings.Secure.putString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, svc);
            Settings.Secure.putInt(r, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            Settings.Global.putInt(r, "heads_up_notifications_enabled", 0);
            // Nothing should look for networks or sync behind the phone's picture
            for (String k : new String[]{"wifi_scan_always_enabled", "ble_scan_always_enabled", "wifi_networks_available_notification_on", "wifi_wakeup_enabled", "adb_wifi_enabled"}) Settings.Global.putInt(r, k, 0);
            android.content.ContentResolver.setMasterSyncAutomatically(false);
            // A computer on the USB cable gets full control while this is on, so it starts off
            if (done < 3) Settings.Global.putInt(r, Settings.Global.ADB_ENABLED, 0);
            if (Settings.Secure.getInt(r, Settings.Secure.LOCATION_MODE, 0) == 0) Settings.Secure.putInt(r, Settings.Secure.LOCATION_MODE, 3);
        } catch (Exception e) { Log.w(TAG, "secure defaults", e); }
        try {
            if (done < 1) {
                Settings.System.putInt(r, Settings.System.SCREEN_OFF_TIMEOUT, 300000);
                Settings.System.putString(r, Settings.System.TIME_12_24, "24");
            }
            if (done < 2) Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, 1);
        } catch (Exception e) { Log.w(TAG, "system defaults", e); }
        if (done < 2) { setBluetooth(true); wifiManager().setWifiEnabled(true); }
        if (done < 3) new Thread("wallpaper") {
            @Override public void run() {
                // One dark pixel instead of a full-screen picture that is always in memory and never seen
                try {
                    android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
                    b.eraseColor(0xff12171a);
                    android.app.WallpaperManager.getInstance(MainActivity.this).setBitmap(b);
                } catch (Exception e) { Log.w(TAG, "wallpaper", e); }
            }
        }.start();
        prefs.edit().putInt("defaults", 4).apply();
    }

    /** With no SIM card the mobile radio only searches in vain. It comes back after a restart with a SIM in. */
    void restRadio() {
        try {
            android.telephony.TelephonyManager t = (android.telephony.TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (t != null && t.getSimState() == android.telephony.TelephonyManager.SIM_STATE_ABSENT)
                t.getClass().getMethod("setRadioPower", boolean.class).invoke(t, false);
        } catch (Exception e) { Log.w(TAG, "radio", e); }
    }

    /** The Bluetooth name can only be set while the adapter is on, so this runs once it is. */
    void nameTablet() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (!builtIn() || a == null || !a.isEnabled() || prefs.getBoolean("named", false)) return;
        if (a.setName("AutoPanel")) prefs.edit().putBoolean("named", true).apply();
    }

    // ------------------------------------------------------------ connecting

    void send(String action, String mac) {
        Intent i = new Intent(OHU_NS + "." + action);
        i.setComponent(new ComponentName(OHU, OHU_NS + ".automation.AutomationReceiver"));
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
        if (mac != null) i.putExtra("mac", mac);
        sendBroadcast(i);
    }

    boolean live() { return "projecting".equals(session) || "connected".equals(session); }

    void onSession(String state, String reason) {
        session = state;
        if (live()) { if (!wasLive) freeMemory(); wasLive = true; waitingFor = null; failed = false; handler.removeCallbacks(gaveUp); }
        else if ("failed".equals(state) && waitingFor != null) { waitingFor = null; failed = true; handler.removeCallbacks(gaveUp); }
        if (!live()) wasLive = false;
        if ("projecting".equals(state)) new Thread("told") { @Override public void run() { prefs.edit().putString("told", Picture.told()).commit(); } }.start();
        hold(live());
        refresh(HOME);
    }
    boolean wasLive;

    /**
     * A phone draws its picture for one shape, and Android Auto can only change it by connecting again. So the
     * screen stays the way it is while a phone is connected, and turns freely again afterwards.
     */
    void hold(boolean on) {
        boolean held = prefs.getBoolean("held", false);
        if (on == held || !Settings.System.canWrite(this)) return;
        android.content.ContentResolver r = getContentResolver();
        if (on) {
            if (prefs.getBoolean("turnLive", false) || !rotates()) return;
            prefs.edit().putBoolean("held", true).commit();
            Settings.System.putInt(r, Settings.System.USER_ROTATION, turned());
            Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, 0);
        } else {
            Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, 1);
            prefs.edit().putBoolean("held", false).commit();
        }
    }

    /** Lets a held screen turn to the way the tablet is held now. The phone connects again if the shape changes. */
    void turnOnce() {
        hold(false);
        toast("Hold the tablet the way you want it");
        handler.postDelayed(new Runnable() { @Override public void run() { if (live()) hold(true); refresh(HOME); } }, 4000);
    }

    /** Gives the phone's picture the memory of apps that are not on screen. */
    void freeMemory() {
        new Thread("memory") { @Override public void run() { closeIdleApps(); } }.start();
    }

    private void closeIdleApps() {
        ActivityManager m = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        for (android.content.pm.ApplicationInfo a : getPackageManager().getInstalledApplications(0)) {
            if (a.uid < 10000 || a.packageName.equals(getPackageName()) || a.packageName.equals(OHU) || a.packageName.contains("inputmethod")
                    || a.packageName.contains("bluetooth") || a.packageName.contains("systemui") || a.packageName.contains("networkstack")) continue;
            m.killBackgroundProcesses(a.packageName);
        }
        Runtime.getRuntime().gc();
    }

    /**
     * The connection service can hold on to the measurements of an earlier picture, so a new size sometimes did
     * nothing. Starting it afresh leaves nothing old to use. A phone that was connected is connected again.
     */
    void restartLink() {
        if (!applying) again = live();
        applying = true;
        waitingFor = null;
        session = "";
        wasLive = false;
        hold(false);
        send("ACTION_STOP_SERVICE", null);
        handler.removeCallbacks(endLink);
        handler.removeCallbacks(startLink);
        handler.postDelayed(endLink, 6500);
        handler.postDelayed(startLink, 8000);
        toast(again ? "The phone connects again with the new picture" : "Used the next time a phone connects");
    }
    boolean applying, again;
    static MainActivity me; // for CarPower

    /** The car is off: ends the connection and keeps the service from starting again until the car is back. */
    void stopLink() {
        handler.removeCallbacks(endLink);
        handler.removeCallbacks(startLink);
        applying = true;
        waitingFor = null;
        failed = false;
        session = "";
        wasLive = false;
        hold(false);
        send("ACTION_STOP_SERVICE", null);
        refresh(HOME);
    }

    /** The car is on. With one known phone it is called at once; with several, the first to come near connects. */
    void carStarted() {
        again = prefs.getBoolean("auto", true);
        startLink.run();
        refresh(HOME);
    }
    final Runnable endLink = new Runnable() {
        @Override public void run() { ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).killBackgroundProcesses(OHU); }
    };
    final Runnable startLink = new Runnable() {
        @Override public void run() {
            applying = false;
            armed = false;
            Picture.send(MainActivity.this, prefs);
            UsbManager m = (UsbManager) getSystemService(USB_SERVICE);
            List<BluetoothDevice> p = phones();
            if (m != null && !m.getDeviceList().isEmpty()) send("ACTION_CHECK_USB", null);
            else if (again && p.size() == 1 && !iphone(p.get(0))) { connect(p.get(0)); return; }
            listenForPhones();
        }
    };

    /** The service may have been connected before this screen existed. */
    void askState() {
        if (applying) return; // asking would start the service again
        Intent i = new Intent(OHU_NS + ".ACTION_QUERY_STATE");
        i.setComponent(new ComponentName(OHU, OHU_NS + ".automation.AutomationReceiver"));
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
        sendOrderedBroadcast(i, null, new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent x) {
                try {
                    boolean on = new org.json.JSONObject(str(getResultData())).getBoolean("connected");
                    if (on == live()) { if (!on) hold(false); return; }
                    session = on ? "connected" : "";
                    hold(on);
                    refresh(HOME);
                } catch (org.json.JSONException e) { Log.w(TAG, "state " + getResultData()); }
            }
        }, handler, 1, null, null);
    }

    /** Known phones that come near connect by themselves once this has been sent. */
    void listenForPhones() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (applying || armed || live() || !prefs.getBoolean("auto", true) || a == null || !a.isEnabled() || !wifiManager().isWifiEnabled()) return;
        armed = true;
        send("ACTION_START_WIRELESS", null);
    }

    final Runnable gaveUp = new Runnable() {
        @Override public void run() { if (waitingFor != null && !live()) { waitingFor = null; failed = true; refresh(HOME); } }
    };

    /** iPhones pair like any phone but never answer Android Auto. Say so instead of trying for a minute. */
    boolean iphone(BluetoothDevice d) {
        if (name(d).toLowerCase(java.util.Locale.ROOT).contains("iphone")) return true;
        android.os.ParcelUuid[] u = d.getUuids();
        if (u != null) for (android.os.ParcelUuid x : u) if (x.toString().toLowerCase(java.util.Locale.ROOT).startsWith("00000000-deca-fade-deca-")) return true;
        return false;
    }
    boolean apple;

    void connect(final BluetoothDevice d) {
        apple = iphone(d);
        if (apple) { waitingFor = null; failed = false; refresh(HOME); return; }
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        boolean ready = a != null && a.isEnabled() && wifiManager().isWifiEnabled();
        if (!ready) { setBluetooth(true); wifiManager().setWifiEnabled(true); }
        waitingFor = name(d);
        failed = false;
        armed = true;
        final String mac = d.getAddress();
        handler.postDelayed(new Runnable() { @Override public void run() { if (waitingFor != null) send("ACTION_CONNECT", mac); } }, ready ? 100 : 5000);
        handler.removeCallbacks(gaveUp);
        handler.postDelayed(gaveUp, 75000);
        refresh(HOME);
    }

    void cancel() {
        waitingFor = null;
        session = "";
        hold(false);
        handler.removeCallbacks(gaveUp);
        send("ACTION_NATIVE_AA_CANCEL_POKE", null);
        refresh(HOME);
    }

    List<BluetoothDevice> phones() {
        List<BluetoothDevice> l = new ArrayList<BluetoothDevice>();
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled()) return l;
        for (BluetoothDevice d : a.getBondedDevices()) {
            if (car.isCar(d)) continue;
            BluetoothClass k = d.getBluetoothClass();
            if (k == null || k.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE
                    || k.getMajorDeviceClass() == BluetoothClass.Device.Major.UNCATEGORIZED) l.add(d);
        }
        return l;
    }

    String name(BluetoothDevice d) { return d.getName() == null ? (CarSound.audio(d) ? "the car" : "the phone") : d.getName(); }

    boolean dongle() {
        UsbManager m = (UsbManager) getSystemService(USB_SERVICE);
        if (m == null) return false;
        for (UsbDevice d : m.getDeviceList().values()) {
            if (d.getVendorId() == 0x1314 && (d.getProductId() == 0x1520 || d.getProductId() == 0x1521)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ pairing

    boolean isPairing() { return SystemClock.elapsedRealtime() < pairingUntil; }

    final Runnable pairingOver = new Runnable() { @Override public void run() { stopPairing(); refresh(PHONES); } };

    void startPairing(boolean forCar) {
        final BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) return;
        final boolean on = a.isEnabled();
        if (!on) setBluetooth(true);
        if (!wifiManager().isWifiEnabled()) wifiManager().setWifiEnabled(true);
        // The phone learns what this tablet can do while it pairs, so Android Auto has to be announced already.
        pairingCar = forCar;
        if (!forCar) { armed = true; send("ACTION_START_WIRELESS", null); }
        pairingUntil = SystemClock.elapsedRealtime() + 180000;
        pairingNote = null;
        nearby.clear();
        choosing = false;
        handler.removeCallbacks(pairingOver);
        handler.postDelayed(pairingOver, 180000);
        handler.postDelayed(new Runnable() { @Override public void run() { if (!isPairing()) return; if (!on2() && !pairingCar) send("ACTION_START_WIRELESS", null); visible(a); find(); } boolean on2() { return on; } }, on ? 1500 : 5000);
        show(PHONES);
    }

    void stopPairing() {
        if (pairingUntil == 0) return;
        pairingUntil = 0;
        pairingNote = null;
        car.dismiss();
        handler.removeCallbacks(pairingOver);
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a != null && a.isEnabled()) { a.cancelDiscovery(); scanMode(a, BluetoothAdapter.SCAN_MODE_CONNECTABLE, 0); }
    }

    final List<BluetoothDevice> nearby = new ArrayList<BluetoothDevice>();
    boolean choosing;

    void find() {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (isPairing() && a != null && a.isEnabled() && !a.isDiscovering()) a.startDiscovery();
    }

    void choose(BluetoothDevice d) {
        BluetoothAdapter.getDefaultAdapter().cancelDiscovery();
        choosing = true;
        pairingNote = pairingCar ? "Waiting for " + name(d) + ". Look at the car's screen too." : "Tap Pair on " + name(d) + ".";
        if (!d.createBond()) { choosing = false; pairingNote = null; toast("Try again"); find(); }
        refresh(PHONES);
    }

    void visible(BluetoothAdapter a) {
        if (scanMode(a, BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE, 180000)) return;
        Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
        i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180);
        start(i);
    }

    /** Without the system's own question. Android 11 takes milliseconds as a long; before that it was seconds. */
    boolean scanMode(BluetoothAdapter a, int mode, long ms) {
        try { return (Boolean) BluetoothAdapter.class.getMethod("setScanMode", int.class, long.class).invoke(a, mode, ms); }
        catch (Exception e) { Log.w(TAG, "scan mode", e); }
        return false;
    }

    // ------------------------------------------------------------ frame

    boolean portrait() {
        Configuration c = getResources().getConfiguration();
        return c.screenHeightDp > c.screenWidthDp;
    }

    void build() {
        boolean tall = portrait();
        LinearLayout root = tall ? ui.col() : ui.row();
        root.setGravity(Gravity.TOP);
        root.setBackgroundColor(ui.BG);
        LinearLayout rail = tall ? ui.row() : ui.col();
        rail.setPadding(ui.dp(16), ui.dp(tall ? 8 : 24), ui.dp(tall ? 16 : 0), ui.dp(tall ? 16 : 24));
        for (int i = 0; i < NAMES.length; i++) {
            final int p = i;
            TextView t = ui.text(NAMES[i], 19, ui.MUTED);
            t.setGravity(tall ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            t.setSingleLine(true);
            t.setPadding(ui.dp(tall ? 4 : 20), 0, ui.dp(4), 0);
            t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { show(p); } });
            nav[i] = t;
            rail.addView(t, tall ? ui.lp(0, 68, 1, i == 0 ? 0 : 6, 0) : ui.lp(Ui.MATCH, 72, 0, 0, i == 0 ? 0 : 8));
        }
        content = new FrameLayout(this);
        content.setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(tall ? 8 : 24));
        if (tall) {
            root.addView(content, ui.lp(Ui.MATCH, 0, 1, 0, 0));
            root.addView(rail, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 0));
        } else {
            root.addView(rail, ui.lp(172, Ui.MATCH, 0, 0, 0));
            root.addView(content, ui.lp(0, Ui.MATCH, 1, 0, 0));
        }
        setContentView(root);
        immersive();
    }

    void refresh(int p) { if (content != null && page == p) show(p); }

    void show(int p) {
        boolean same = p == page && content.getChildCount() > 0;
        int y = same ? content.getChildAt(0).getScrollY() : 0;
        if (page == PHONES && p != PHONES) stopPairing();
        if (page == UPDATE && p != UPDATE) stopFtp();
        if (p != page) typed = "";
        if (p != SECURITY) setup.forgetPin();
        page = p;
        for (int i = 0; i < nav.length; i++) {
            boolean at = i == p || (p >= 10 && i == SETTINGS);
            nav[i].setTextColor(at ? ui.INK : ui.MUTED);
            nav[i].setBackground(ui.press(ui.shape(at ? ui.RAISED : 0, 12)));
        }
        clock = null;
        final View v = locked(p) ? lockPage() : p == PHONES ? phonesPage() : p == FILES ? files.page() : p == WIFI ? wifi() : p == UPDATE ? updatePage() : p >= SETTINGS ? setup.page(p) : home();
        content.removeAllViews();
        content.addView(v, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        final int fy = y;
        if (y > 0) v.post(new Runnable() { @Override public void run() { v.scrollTo(0, fy); } });
    }

    LinearLayout list(String heading) {
        LinearLayout l = ui.col();
        if (page < 10) { l.addView(ui.title(heading), ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 0)); return l; }
        LinearLayout r = ui.row();
        r.addView(ui.button("Back", false, new View.OnClickListener() { @Override public void onClick(View v) { show(SETTINGS); } }));
        r.addView(ui.title(heading), ui.lp(0, Ui.WRAP, 1, 18, 0));
        l.addView(r, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 0));
        return l;
    }

    void add(LinearLayout l, View v) { l.addView(v, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 10)); }

    void heading(LinearLayout l, String s) { l.addView(ui.text(s, 17, ui.MUTED), ui.lp(Ui.MATCH, Ui.WRAP, 0, 2, 22)); }

    // ------------------------------------------------------------ home page

    View home() {
        LinearLayout l = ui.col();
        LinearLayout top = ui.row();
        clock = ui.text("", 76, ui.INK);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        top.addView(clock);
        date = ui.text("", 19, ui.MUTED);
        top.addView(date, ui.lp(0, Ui.WRAP, 1, 26, 0));
        l.addView(top);

        l.addView(ui.scroll(connection()), ui.lp(Ui.MATCH, 0, 1, 0, 18));

        final WifiManager w = wifiManager();
        final BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        final boolean wifi = w.isWifiEnabled(), bt = a != null && a.isEnabled();
        final boolean turns = rotates();
        LinearLayout tiles = ui.row();
        tile(tiles, "Wi-Fi", wifi ? "On" : "Off", wifi, new View.OnClickListener() {
            @Override public void onClick(View v) { if (!w.setWifiEnabled(!wifi)) toast("Wi-Fi could not be changed"); }
        });
        tile(tiles, "Bluetooth", bt ? "On" : "Off", bt, new View.OnClickListener() {
            @Override public void onClick(View v) { setBluetooth(!bt); }
        });
        tile(tiles, "Dark mode", ui.dark ? "On" : "Off", ui.dark, new View.OnClickListener() {
            @Override public void onClick(View v) { setTheme2(ui.dark ? LIGHT : DARK); }
        });
        final boolean held = prefs.getBoolean("held", false);
        tile(tiles, "Rotate", held ? "Turn now" : turns ? "On" : "Locked", turns, new View.OnClickListener() {
            @Override public void onClick(View v) { if (held) turnOnce(); else setRotation(turns ? turned() : -1); }
        });
        tile(tiles, "Screen", "Turn off", false, new View.OnClickListener() {
            @Override public void onClick(View v) { power(PowerService.LOCK_SCREEN); }
        });
        l.addView(tiles, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 16));

        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(ui.PANEL, 14));
        bar.setPadding(ui.dp(22), ui.dp(8), ui.dp(12), ui.dp(8));
        bar.addView(ui.text("Brightness", 17, ui.MUTED));
        bar.addView(brightness(), ui.lp(0, Ui.WRAP, 1, 0, 0));
        bar.addView(ui.text("Volume", 17, ui.MUTED), ui.lp(Ui.WRAP, Ui.WRAP, 0, 8, 0));
        bar.addView(volume(), ui.lp(0, Ui.WRAP, 1, 0, 0));
        l.addView(bar, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 12));
        tick();
        return l;
    }

    void tile(LinearLayout row, String name, String state, boolean on, View.OnClickListener l) {
        row.addView(ui.tile(name, state, on, l), ui.lp(0, Ui.WRAP, 1, row.getChildCount() == 0 ? 0 : 10, 0));
    }

    /** The one thing this tablet is for, in one panel: what is happening and what to press next. */
    View connection() {
        LinearLayout p = ui.panel();
        if (live()) {
            p.addView(ui.title("Your phone is connected"));
            note(p, "Hold the volume down button to come back here from the phone's screen.");
            big(p, "Open Android Auto", true, new View.OnClickListener() {
                @Override public void onClick(View v) { send("ACTION_RAISE_PROJECTION", null); }
            });
            big(p, "Disconnect", false, new View.OnClickListener() {
                @Override public void onClick(View v) { send("ACTION_DISCONNECT", null); }
            });
            return p;
        }
        if (waitingFor != null || "connecting".equals(session)) {
            p.addView(ui.title("Connecting to " + (waitingFor == null ? "your phone" : waitingFor)));
            note(p, "This can take a minute the first time. Unlock the phone and say yes if it asks anything.");
            ProgressBar b = new ProgressBar(this);
            b.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ui.STRONG));
            LinearLayout.LayoutParams q = ui.lp(56, 56, 0, 0, 20);
            q.gravity = Gravity.LEFT;
            p.addView(b, q);
            big(p, "Cancel", false, new View.OnClickListener() { @Override public void onClick(View v) { cancel(); } });
            return p;
        }
        if (apple && !dongle()) {
            p.addView(ui.title("This is an iPhone"));
            note(p, "iPhones cannot connect to this tablet over Bluetooth. Put a Carlinkit CPC200-CCPA dongle in the tablet's USB port, then pair the iPhone with the dongle.");
            big(p, "OK", true, new View.OnClickListener() { @Override public void onClick(View v) { apple = false; refresh(HOME); } });
            return p;
        }
        List<BluetoothDevice> known = phones();
        p.addView(ui.title(failed ? "The phone did not connect" : "Connect a phone"));
        note(p, failed ? "Check that the phone is near, unlocked, and has Bluetooth and Wi-Fi on. Then try again."
                : known.isEmpty() ? "With a cable: plug the phone into this tablet. Without a cable: add the phone once, and it connects by itself after that."
                : "Tap your phone, or plug it in with a cable.");
        for (final BluetoothDevice d : known) {
            big(p, name(d), true, new View.OnClickListener() { @Override public void onClick(View v) { connect(d); } });
        }
        if (failed) big(p, "Save a problem report", false, new View.OnClickListener() { @Override public void onClick(View v) { saveReport(); } });
        big(p, known.isEmpty() ? "Add a phone" : "Add another phone", known.isEmpty(), new View.OnClickListener() {
            @Override public void onClick(View v) { startPairing(false); }
        });
        if (dongle()) big(p, "Start CarPlay", true, new View.OnClickListener() {
            @Override public void onClick(View v) { send("ACTION_CHECK_USB", null); }
        });
        return p;
    }

    void note(LinearLayout p, String s) { p.addView(ui.text(s, 19, ui.MUTED), ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 6)); }

    void big(LinearLayout p, String s, boolean primary, View.OnClickListener l) {
        TextView b = ui.button(s, primary, l);
        b.setTextSize(22);
        p.addView(b, ui.lp(Ui.MATCH, 80, 0, 0, 14));
    }

    void tick() {
        if (clock == null) return;
        Date now = new Date();
        clock.setText(DateFormat.getTimeFormat(this).format(now));
        date.setText(DateFormat.format("EEEE d MMMM", now) + "\n" + batteryText());
    }

    // ------------------------------------------------------------ phones

    View phonesPage() {
        LinearLayout l = list("Phones");
        if (isPairing()) {
            LinearLayout p = ui.panel();
            p.addView(ui.text(pairingNote != null ? pairingNote : pairingCar ? "Choose to add a Bluetooth audio player in the car, and leave that screen open" : "Open Bluetooth on the phone and leave it open", 24, ui.INK));
            if (pairingNote == null) {
                note(p, pairingCar ? (nearby.isEmpty() ? "Looking for the car. It shows up here in a few seconds." : "Is this your car? Tap it here.") : nearby.isEmpty() ? "Looking for your phone. It shows up here in a few seconds." : "Is this your phone? Tap it here, then tap Pair on the phone.");
                for (final BluetoothDevice d : nearby) big(p, name(d), true, new View.OnClickListener() { @Override public void onClick(View v) { choose(d); } });
                note(p, pairingCar ? "If the car searches by itself, choose AutoPanel on its screen. The car must be parked." : "You can also tap AutoPanel on the phone. This is for Android phones; an iPhone needs the dongle described below.");
            }
            big(p, "Cancel", false, new View.OnClickListener() { @Override public void onClick(View v) { stopPairing(); show(PHONES); } });
            add(l, p);
        } else {
            TextView b = ui.button("Add a phone", true, new View.OnClickListener() { @Override public void onClick(View v) { startPairing(false); } });
            b.setTextSize(22);
            l.addView(b, ui.lp(Ui.MATCH, 80, 0, 0, 14));
        }
        heading(l, "Your phones");
        List<BluetoothDevice> known = phones();
        for (final BluetoothDevice d : known) {
            LinearLayout two = ui.row();
            two.addView(ui.button("Connect", true, new View.OnClickListener() {
                @Override public void onClick(View v) { show(HOME); connect(d); }
            }));
            two.addView(ui.button("Remove", false, new View.OnClickListener() {
                @Override public void onClick(View v) { remove(d); }
            }), ui.lp(Ui.WRAP, Ui.WRAP, 0, 10, 0));
            add(l, ui.item(name(d), null, two));
        }
        if (known.isEmpty()) add(l, ui.item("No phones yet", "Phones you add show up here.", null));
        heading(l, "Sound in the car");
        for (final BluetoothDevice d : car.cars()) {
            LinearLayout two = ui.row();
            boolean on = car.connected(d);
            if (!on) two.addView(ui.button("Connect", true, new View.OnClickListener() {
                @Override public void onClick(View v) { car.added(d); toast("Connecting. Choose Bluetooth audio in the car."); }
            }));
            two.addView(ui.button("Remove", false, new View.OnClickListener() {
                @Override public void onClick(View v) { remove(d); }
            }), ui.lp(Ui.WRAP, Ui.WRAP, 0, 10, 0));
            add(l, ui.item(name(d), on ? "Connected. The sound plays in the car." : "Not connected", two));
        }
        if (!isPairing()) add(l, ui.item("Play through the car's speakers", "Pairs this tablet with the car as a music player. Calls stay between the phone and the car.",
                ui.button("Add a car", true, new View.OnClickListener() { @Override public void onClick(View v) { startPairing(true); } })));
        heading(l, "Options");
        add(l, ui.item("Connect by itself", "A phone you have added connects when it comes near.", ui.toggle(prefs.getBoolean("auto", true),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean v) {
                        prefs.edit().putBoolean("auto", v).apply();
                        armed = false;
                        if (v) listenForPhones(); else if (!live()) send("ACTION_STOP_WIRELESS", null);
                    }
                })));
        add(l, ui.item("iPhone", "Needs a Carlinkit CPC200-CCPA dongle in the tablet's USB port. It connects by itself after that.", null));
        return ui.scroll(l);
    }

    void remove(final BluetoothDevice d) {
        dialog().setTitle("Remove " + name(d) + "?").setMessage("You can add it again later.")
                .setPositiveButton("Remove", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) {
                        try { BluetoothDevice.class.getMethod("removeBond").invoke(d); }
                        catch (Exception e) { Log.w(TAG, e); toast("It could not be removed"); }
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, ui.dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    void setBluetooth(boolean on) {
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) { toast("Bluetooth is not available"); return; }
        if (on) a.enable(); else a.disable();
    }

    // ------------------------------------------------------------ wifi

    WifiManager wifiManager() { return (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE); }

    View wifi() {
        final WifiManager m = wifiManager();
        LinearLayout l = list("Wi-Fi");
        final boolean on = m.isWifiEnabled();
        WifiInfo info = m.getConnectionInfo();
        String current = on && info != null && info.getNetworkId() != -1 ? unquote(info.getSSID()) : null;
        add(l, ui.item("Wi-Fi", current != null ? "Connected to " + current
                : "Keep it on to connect phones without a cable. You do not have to choose a network.",
                ui.toggle(on, new CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(CompoundButton b, boolean v) {
                        if (!m.setWifiEnabled(v)) toast("Wi-Fi could not be changed");
                    }
                })));
        if (!on) return ui.scroll(l);
        if (Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 0) == 0) {
            add(l, ui.item("Location is off", "Android needs it to find phones and networks.", ui.button("Turn on", true, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { Settings.Secure.putInt(getContentResolver(), Settings.Secure.LOCATION_MODE, 3); }
                    catch (SecurityException e) { start(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); }
                    show(WIFI);
                }
            })));
        }
        heading(l, "Networks nearby");
        List<ScanResult> r = new ArrayList<ScanResult>(m.getScanResults());
        Collections.sort(r, new Comparator<ScanResult>() {
            @Override public int compare(ScanResult a, ScanResult b) { return b.level - a.level; }
        });
        List<String> seen = new ArrayList<String>();
        for (final ScanResult s : r) {
            if (TextUtils.isEmpty(s.SSID) || seen.contains(s.SSID)) continue;
            seen.add(s.SSID);
            boolean mine = s.SSID.equals(current);
            final int saved = saved(m, s.SSID);
            LinearLayout it = ui.item(s.SSID, mine ? "Connected" : saved >= 0 ? "Saved" : secure(s) ? "Password needed" : "Open", null);
            if (!mine) tap(it, new Runnable() { @Override public void run() { join(m, s, saved); } });
            add(l, it);
        }
        if (seen.isEmpty()) add(l, ui.item("No networks found", "Tap Search and wait a few seconds.", null));
        add(l, ui.button("Search", false, new View.OnClickListener() {
            @Override public void onClick(View v) { toast(m.startScan() ? "Searching" : "Wait a moment and try again"); }
        }));
        return ui.scroll(l);
    }

    boolean secure(ScanResult s) { return s.capabilities.contains("PSK") || s.capabilities.contains("WEP") || s.capabilities.contains("SAE") || s.capabilities.contains("EAP"); }

    int saved(WifiManager m, String ssid) {
        try {
            List<WifiConfiguration> l = m.getConfiguredNetworks();
            if (l != null) for (WifiConfiguration c : l) if (ssid.equals(unquote(c.SSID))) return c.networkId;
        } catch (SecurityException e) { Log.w(TAG, e); }
        return -1;
    }

    void join(final WifiManager m, final ScanResult s, int saved) {
        if (saved >= 0) { connect(m, saved); return; }
        if (!secure(s)) { addNetwork(m, s, null); return; }
        if (!s.capabilities.contains("PSK")) {
            toast("This network type is set up in Android settings");
            start(new Intent(Settings.ACTION_WIFI_SETTINGS));
            return;
        }
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setHint("Password");
        FrameLayout f = new FrameLayout(this);
        f.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0);
        f.addView(e);
        AlertDialog d = dialog().setTitle(s.SSID).setView(f)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) {
                        String p = e.getText().toString();
                        if (p.length() < 8) toast("The password has at least 8 characters"); else addNetwork(m, s, p);
                    }
                }).setNegativeButton("Cancel", null).create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }

    void addNetwork(WifiManager m, ScanResult s, String pass) {
        WifiConfiguration c = new WifiConfiguration();
        c.SSID = "\"" + s.SSID + "\"";
        if (pass == null) c.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        else c.preSharedKey = "\"" + pass + "\"";
        int id = m.addNetwork(c);
        if (id < 0) toast("Android refused the network. Use Android settings."); else connect(m, id);
    }

    void connect(WifiManager m, int id) {
        m.disconnect();
        toast(m.enableNetwork(id, true) && m.reconnect() ? "Connecting" : "Could not connect");
    }


    // ------------------------------------------------------------ screen and sound

    View brightness() {
        int v = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
        return ui.slider(245, Math.max(0, v - 10), new Ui.Slide() {
            @Override public void to(int x) {
                if (!canWrite()) return;
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE, 0);
                Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, x + 10);
            }
        });
    }

    View volume() {
        final AudioManager m = (AudioManager) getSystemService(AUDIO_SERVICE);
        return ui.slider(m.getStreamMaxVolume(AudioManager.STREAM_MUSIC), m.getStreamVolume(AudioManager.STREAM_MUSIC), new Ui.Slide() {
            @Override public void to(int x) {
                try { m.setStreamVolume(AudioManager.STREAM_MUSIC, x, 0); } catch (SecurityException e) { Log.w(TAG, e); }
            }
        });
    }

    boolean asked;
    boolean canWrite() {
        if (Settings.System.canWrite(this)) return true;
        if (!asked) { asked = true; start(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        return false;
    }

    /** Rotation as held (-1), or fixed at a Surface.ROTATION_ value. */
    void setRotation(int fixed) {
        if (!canWrite()) return;
        prefs.edit().putBoolean("held", false).commit();
        if (fixed >= 0) Settings.System.putInt(getContentResolver(), Settings.System.USER_ROTATION, fixed);
        Settings.System.putInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, fixed < 0 ? 1 : 0);
        if (live()) hold(true);
        show(page);
    }

    /** What the person chose. While a phone is connected the screen can be held still without changing that. */
    boolean rotates() { return prefs.getBoolean("held", false) || Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 1) != 0; }

    int turned() { return getWindowManager().getDefaultDisplay().getRotation(); }

    boolean isDark() {
        int t = prefs.getInt("theme", DARK);
        if (t != AUTO) return t == DARK;
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return h >= 18 || h < 7;
    }

    /** Rebuilds everything in the new colours without losing the place on the page. */
    void setColor(String key, int i) {
        prefs.edit().putInt(key, i).commit();
        final int y = content.getChildCount() > 0 ? content.getChildAt(0).getScrollY() : 0;
        applyTheme();
        content.post(new Runnable() { @Override public void run() { if (content.getChildCount() > 0) content.getChildAt(0).scrollTo(0, y); } });
    }

    void setTheme2(int t) { prefs.edit().putInt("theme", t).apply(); applyTheme(); }

    /** This screen, Android's own pages and the phone's picture all follow the same choice. */
    void applyTheme() {
        boolean dark = isDark();
        ui = new Ui(this, dark);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(ui.BG));
        build();
        show(page);
        if (prefs.getInt("themeSent", -1) == (dark ? 1 : 0)) return;
        prefs.edit().putInt("themeSent", dark ? 1 : 0).apply();
        try { ((UiModeManager) getSystemService(UI_MODE_SERVICE)).setNightMode(dark ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO); }
        catch (Exception e) { Log.w(TAG, "night mode", e); }
        Intent i = new Intent(OHU_NS + ".ACTION_SET_NIGHT_MODE");
        i.setComponent(new ComponentName(OHU, OHU_NS + ".automation.AutomationReceiver"));
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
        i.putExtra("state", dark ? "night" : "day");
        sendBroadcast(i);
    }

    // ------------------------------------------------------------ more

    List<ResolveInfo> launchable() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return getPackageManager().queryIntentActivities(i, 0);
    }

    void launch(ResolveInfo r) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(new ComponentName(r.activityInfo.packageName, r.activityInfo.name));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        start(i);
    }

    String batteryText() {
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return "";
        int pct = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
        return "Battery " + pct + "%" + (b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ? ", charging" : "");
    }

    // ------------------------------------------------------------ PIN

    static long unlockedUntil; // elapsedRealtime; ends when the screen goes off
    String typed = "";
    String lockNote = "Enter the PIN";

    boolean hasPin() { return prefs.getString("pin", null) != null; }

    boolean locked(int p) { return hasPin() && p >= FILES && SystemClock.elapsedRealtime() > unlockedUntil; }

    void unlock() { unlockedUntil = SystemClock.elapsedRealtime() + 10 * 60000; typed = ""; lockNote = "Enter the PIN"; }

    View lockPage() {
        return keypad(lockNote, new Entered() { @Override public void pin(String p) {
            long wait = prefs.getLong("pinWait", 0) - System.currentTimeMillis();
            if (wait > 0 && wait <= 300000) { lockNote = "Wait " + (wait / 1000 + 1) + " seconds, then try again"; typed = ""; show(page); return; }
            int wrong = prefs.getInt("pinWrong", 0);
            if (Pin.check(prefs.getString("pin", ""), p)) { prefs.edit().remove("pinWrong").remove("pinWait").apply(); unlock(); show(page); return; }
            wrong++;
            android.content.SharedPreferences.Editor e = prefs.edit().putInt("pinWrong", wrong);
            if (wrong >= 5) e.putLong("pinWait", System.currentTimeMillis() + Math.min(300000, 30000L << Math.min(4, wrong - 5)));
            e.commit();
            typed = "";
            lockNote = "Wrong PIN";
            show(page);
        } });
    }

    interface Entered { void pin(String p); }

    View keypad(String title, final Entered done) {
        LinearLayout l = ui.col();
        l.setGravity(Gravity.CENTER);
        l.addView(ui.title(title), new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        final TextView dots = ui.text(typed.isEmpty() ? " " : typed.replaceAll(".", "\u25cf "), 30, ui.INK);
        l.addView(dots, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "Erase", "0", "OK"};
        LinearLayout row = null;
        for (int i = 0; i < keys.length; i++) {
            if (i % 3 == 0) { row = ui.row(); l.addView(row, ui.lp(420, Ui.WRAP, 0, 0, 10)); }
            final String k = keys[i];
            TextView b = ui.button(k, k.equals("OK"), new View.OnClickListener() { @Override public void onClick(View v) {
                if (k.equals("OK")) { if (typed.length() >= 4) done.pin(typed); return; }
                if (k.equals("Erase")) typed = typed.isEmpty() ? "" : typed.substring(0, typed.length() - 1);
                else if (typed.length() < 12) typed += k;
                dots.setText(typed.isEmpty() ? " " : typed.replaceAll(".", "\u25cf "));
            } });
            b.setTextSize(24);
            row.addView(b, ui.lp(0, 76, 1, i % 3 == 0 ? 0 : 10, 0));
        }
        return l;
    }

    // ------------------------------------------------------------ updates

    String updateState;
    Ftp ftp;
    String ftpPass;

    final Updater.Show updateShow = new Updater.Show() {
        @Override public void state(String text, boolean busy) { updateState = text; refresh(UPDATE); }
    };

    File downloads() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }

    boolean storage() {
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) return true;
        requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, 2);
        return false;
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { if (content != null) show(page); }

    View updatePage() {
        LinearLayout l = list("Update AutoPanel");
        add(l, ui.item("Version " + version(getPackageName()), updateState, null));
        if (Updater.isBusy()) {
            ProgressBar b = new ProgressBar(this);
            LinearLayout.LayoutParams q = ui.lp(56, 56, 0, 0, 16);
            q.gravity = Gravity.LEFT;
            l.addView(b, q);
            return ui.scroll(l);
        }
        heading(l, "Over the internet or your own network");
        final String address = prefs.getString("updateAddress", "");
        LinearLayout r = ui.row();
        r.addView(ui.button("Check for update", true, new View.OnClickListener() {
            @Override public void onClick(View v) { if (address.isEmpty()) askAddress(); else new Updater(MainActivity.this, updateShow).check(address); }
        }), ui.lp(0, 68, 1, 0, 0));
        r.addView(ui.button("Change address", false, new View.OnClickListener() {
            @Override public void onClick(View v) { askAddress(); }
        }), ui.lp(0, 68, 1, 10, 0));
        add(l, r);
        l.addView(ui.text(address.isEmpty() ? "No update address yet." : "Address: " + address.replaceAll("//[^/@]*@", "//"), 16, ui.MUTED), ui.lp(Ui.MATCH, Ui.WRAP, 0, 2, 8));

        heading(l, "From a file");
        List<File> found = updateFiles();
        for (final File f : found) add(l, ui.item(f.getName(), "In " + f.getParent(), ui.button("Install", true, new View.OnClickListener() {
            @Override public void onClick(View v) { new Updater(MainActivity.this, updateShow).local(f); }
        })));
        add(l, ui.button("Look in Files", found.isEmpty(), new View.OnClickListener() {
            @Override public void onClick(View v) { toast("Tap the .apu file to install it"); show(FILES); }
        }));

        heading(l, "Send a file here with FTP");
        if (ftp == null) add(l, ui.button("Turn on FTP", false, new View.OnClickListener() { @Override public void onClick(View v) { startFtp(); } }));
        else {
            LinearLayout p = ui.panel();
            p.addView(ui.text("ftp://" + address4() + ":" + ftp.port(), 24, ui.INK));
            note(p, "Name: autopanel     Password: " + ftpPass);
            note(p, "Upload the .apu file. It shows up above when it is here. FTP turns off when you leave this page.");
            big(p, "Turn off FTP", false, new View.OnClickListener() { @Override public void onClick(View v) { stopFtp(); show(UPDATE); } });
            add(l, p);
        }
        return ui.scroll(l);
    }

    /** Update files in Downloads, and at the top of a USB stick or memory card. */
    List<File> updateFiles() {
        List<File> out = new ArrayList<File>();
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) return out;
        List<File> dirs = new ArrayList<File>();
        dirs.add(downloads());
        for (Files.Place p : files.places()) if (!p.dir.equals(Environment.getExternalStorageDirectory())) dirs.add(p.dir);
        for (File d : dirs) {
            File[] in = d.listFiles();
            if (in != null) for (File f : in) if (f.isFile() && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apu")) out.add(f);
        }
        return out;
    }

    void askAddress() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        e.setSingleLine(true);
        e.setHint("https://example.com/autopanel/");
        e.setText(prefs.getString("updateAddress", ""));
        FrameLayout f = new FrameLayout(this);
        f.setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0);
        f.addView(e);
        dialog().setTitle("Where are the updates?").setMessage("A folder address that starts with https, http or ftp.").setView(f)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String a = e.getText().toString().trim();
                        if (!a.isEmpty() && !a.matches("(?i)(https?|ftp)://[^/\\s]+.*")) { toast("The address must start with https, http or ftp"); return; }
                        prefs.edit().putString("updateAddress", a).apply();
                        updateState = null;
                        show(UPDATE);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    String address4() {
        int a = wifiManager().getConnectionInfo().getIpAddress();
        return Formatter.formatIpAddress(a);
    }

    void startFtp() {
        if (!storage()) return;
        if (wifiManager().getConnectionInfo().getIpAddress() == 0) { toast("Connect to a Wi-Fi network first"); show(WIFI); return; }
        String set = "abcdefghjkmnpqrstuvwxyz23456789";
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(set.charAt(rnd.nextInt(set.length())));
        ftpPass = b.toString();
        try {
            downloads().mkdirs();
            ftp = new Ftp(2121, downloads(), "autopanel", ftpPass, new Ftp.Done() {
                @Override public void received(final File f) {
                    handler.post(new Runnable() { @Override public void run() { updateState = f.getName() + " has arrived."; refresh(UPDATE); } });
                }
            });
            ftp.start();
        } catch (java.io.IOException e) { Log.w(TAG, e); toast("FTP could not start"); }
        show(UPDATE);
    }

    void stopFtp() { if (ftp != null) { ftp.close(); ftp = null; } }

    /** The log of the last minutes, for whoever is helping. It can hold phone names and Bluetooth addresses. */
    void saveReport() {
        if (!storage()) return;
        toast("Saving");
        new Thread("report") {
            @Override public void run() {
                String end;
                try {
                    File f = new File(downloads(), "autopanel-report.txt");
                    java.io.OutputStream o = new java.io.FileOutputStream(f);
                    try {
                        o.write(("AutoPanel " + version(getPackageName()) + ", link " + version(OHU) + ", " + Build.DISPLAY + "\n").getBytes("UTF-8"));
                        java.io.InputStream i = new ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "12000").redirectErrorStream(true).start().getInputStream();
                        byte[] b = new byte[65536];
                        for (int r; (r = i.read(b)) > 0; ) o.write(b, 0, r);
                    } finally { o.close(); }
                    end = "Saved as autopanel-report.txt in Downloads";
                } catch (Exception e) { Log.w(TAG, e); end = "The report could not be saved"; }
                final String t = end;
                handler.post(new Runnable() { @Override public void run() { toast(t); } });
            }
        }.start();
    }

    void powerMenu() {
        if (checkSelfPermission(Manifest.permission.REBOOT) != PackageManager.PERMISSION_GRANTED) {
            power(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_POWER_DIALOG);
            return;
        }
        dialog().setTitle("Restart or power off?")
                .setPositiveButton("Restart", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try { ((PowerManager) getSystemService(POWER_SERVICE)).reboot(null); }
                        catch (Exception e) { Log.w(TAG, e); toast("Hold the power button instead"); }
                    }
                })
                .setNegativeButton("Power off", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        Intent i = new Intent("com.android.internal.intent.action.REQUEST_SHUTDOWN");
                        i.putExtra("android.intent.extra.KEY_CONFIRM", false);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        start(i);
                    }
                })
                .setNeutralButton("Cancel", null).show();
    }

    void power(int action) {
        if (!PowerService.run(action)) toast("Press the power button instead");
    }

    void safeMode(String crash) {
        LinearLayout l = ui.col();
        l.setPadding(ui.dp(40), ui.dp(32), ui.dp(40), ui.dp(32));
        l.setBackgroundColor(ui.BG);
        l.addView(ui.title("AutoPanel stopped"));
        l.addView(ui.text("The tablet still works. Try again, or use Android settings to pick another home app.", 18, ui.MUTED), ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 8));
        LinearLayout r = ui.row();
        r.addView(ui.button("Try again", true, new View.OnClickListener() {
            @Override public void onClick(View v) { prefs.edit().remove("crash").commit(); recreate(); }
        }), ui.lp(0, 60, 1, 0, 0));
        r.addView(ui.button("Android settings", false, go(Settings.ACTION_SETTINGS)), ui.lp(0, 60, 1, 12, 0));
        r.addView(ui.button("Change home app", false, go(Settings.ACTION_HOME_SETTINGS)), ui.lp(0, 60, 1, 12, 0));
        r.addView(ui.button("Allow USB debugging", false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { Settings.Global.putInt(getContentResolver(), Settings.Global.ADB_ENABLED, 1); toast("USB debugging is on"); }
                catch (SecurityException e) { toast("This could not be changed"); }
            }
        }), ui.lp(0, 60, 1, 12, 0));
        l.addView(r, ui.lp(Ui.MATCH, Ui.WRAP, 0, 0, 20));
        TextView t = ui.text(crash, 14, ui.MUTED);
        t.setTypeface(Typeface.MONOSPACE);
        l.addView(ui.scroll(t), ui.lp(Ui.MATCH, 0, 1, 0, 20));
        setContentView(l);
    }

    // ------------------------------------------------------------ helpers

    void tap(View v, final Runnable r) {
        v.setBackground(ui.press(ui.shape(ui.PANEL, 12)));
        v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { r.run(); } });
    }

    View.OnClickListener go(final String action) {
        return new View.OnClickListener() { @Override public void onClick(View v) { start(new Intent(action)); } };
    }

    void start(Intent i) {
        try { startActivity(i); } catch (Exception e) { Log.w(TAG, e); toast("Could not open that"); }
    }

    String version(String p) {
        try { return getPackageManager().getPackageInfo(p, 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "(missing)"; }
    }

    static String str(String s) { return s == null ? "" : s; }
    static String unquote(String s) { return s == null ? "" : s.replaceAll("^\"|\"$", ""); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}

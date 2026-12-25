package se.autopanel;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Follows the car by its charger: power gone means the car is off, power back means it is on. Asleep, the screen,
 * Wi-Fi, Bluetooth and Android Auto are off, so Android can stop the processor and the battery lasts.
 * Lives in PowerService, which Android keeps running, so it also works while Android Auto covers the launcher.
 */
final class CarPower extends BroadcastReceiver {
    static final int[] DELAYS = {30, 120, 600};
    private final PowerService service;
    private final Context app;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler();
    private final PowerManager power;
    private final PowerManager.WakeLock work;
    private int tries;
    private long stoppedAt = -10000; // elapsedRealtime when Android Auto was told to stop

    CarPower(PowerService s) {
        service = s;
        app = s.getApplicationContext();
        prefs = app.getSharedPreferences("autopanel", Context.MODE_PRIVATE);
        power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        work = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoPanel:car");
        work.setReferenceCounted(false);
        IntentFilter f = new IntentFilter(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        app.registerReceiver(this, f);
        // The tablet can have been restarted, or run flat, while the car was off
        if (prefs.getBoolean("asleep", false)) { if (charging()) carOn(); else if (power.isInteractive()) wake(); }
        else if (charging()) prefs.edit().putBoolean("carOff", false).apply();
    }

    void close() { handler.removeCallbacksAndMessages(null); app.unregisterReceiver(this); if (work.isHeld()) work.release(); }

    static boolean on(SharedPreferences p) { return p.getBoolean("carSleep", true); }
    static int delay(SharedPreferences p) { return p.getInt("carDelay", DELAYS[0]); }

    private int battery(String what, int none) {
        Intent b = app.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return b == null ? none : b.getIntExtra(what, none);
    }
    boolean charging() { return battery(BatteryManager.EXTRA_PLUGGED, 0) != 0; }

    @Override public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_POWER_DISCONNECTED.equals(a)) carOff();
        else if (Intent.ACTION_POWER_CONNECTED.equals(a)) carOn();
        else if (Intent.ACTION_SCREEN_ON.equals(a)) {
            // Someone pressed the power button in a parked car: give them a working tablet
            handler.removeCallbacks(sleep);
            if (prefs.getBoolean("asleep", false)) wake();
        } else if (Intent.ACTION_SCREEN_OFF.equals(a) && prefs.getBoolean("carOff", false) && !prefs.getBoolean("asleep", false)) later(5);
    }

    private void later(int seconds) {
        work.acquire((seconds + 60) * 1000L); // the wait must also end while the screen is off
        handler.removeCallbacks(sleep);
        handler.postDelayed(sleep, seconds * 1000L);
    }

    private void carOff() {
        if (!on(prefs)) return;
        prefs.edit().putBoolean("carOff", true).commit();
        int s = delay(prefs);
        MainActivity m = MainActivity.me;
        if (m != null) m.toast("Power is gone. Sleeping in " + (s < 60 ? s + " seconds" : s / 60 + " minutes"));
        later(s);
    }

    private void carOn() {
        handler.removeCallbacks(sleep);
        boolean asleep = prefs.getBoolean("asleep", false);
        prefs.edit().putBoolean("carOff", false).commit();
        if (!asleep) {
            if (work.isHeld()) work.release();
            if (MainActivity.me != null) MainActivity.me.car.connect(8000, 5);
            return;
        } // starting the engine, or a quick stop
        screenOn();
        wake();
    }

    private final Runnable sleep = new Runnable() {
        @Override public void run() {
            if (charging() || !on(prefs)) { prefs.edit().putBoolean("carOff", false).commit(); work.release(); return; }
            WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
            boolean wifi = w.isWifiEnabled(), bt = b != null && b.isEnabled();
            prefs.edit().putBoolean("asleep", true).putBoolean("sleepWifi", wifi).putBoolean("sleepBt", bt)
                    .putLong("sleepAt", System.currentTimeMillis()).putInt("sleepPct", battery(BatteryManager.EXTRA_LEVEL, -1)).commit();
            final MainActivity m = MainActivity.me;
            if (m != null) m.stopLink();
            stoppedAt = SystemClock.elapsedRealtime();
            service.performGlobalAction(PowerService.LOCK_SCREEN);
            handler.removeCallbacks(radiosOn);
            handler.postDelayed(radiosOff, 7000); // Android Auto says goodbye to the phone first
        }
    };

    private final Runnable radiosOff = new Runnable() {
        @Override public void run() {
            if (!prefs.getBoolean("asleep", false)) return;
            MainActivity m = MainActivity.me;
            if (m != null) m.endLink.run();
            ((WifiManager) app.getSystemService(Context.WIFI_SERVICE)).setWifiEnabled(false);
            BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
            if (b != null) b.disable();
            work.acquire(5000); // long enough for both to finish, then the processor may stop
        }
    };

    @SuppressWarnings("deprecation")
    private void screenOn() {
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP | PowerManager.ON_AFTER_RELEASE, "AutoPanel:on").acquire(5000);
    }

    private void wake() {
        work.acquire(60000);
        handler.removeCallbacks(sleep);
        handler.removeCallbacks(radiosOff);
        long at = prefs.getLong("sleepAt", 0), min = Math.max(0, (System.currentTimeMillis() - at) / 60000);
        prefs.edit().putBoolean("asleep", false).putString("lastSleep", describe(min, prefs.getInt("sleepPct", -1), battery(BatteryManager.EXTRA_LEVEL, -1))).commit();
        tries = 0;
        handler.removeCallbacks(radiosOn);
        // Back within seconds: Android Auto must finish stopping, or the new start is lost
        long wait = stoppedAt + 8000 - SystemClock.elapsedRealtime();
        final MainActivity m = MainActivity.me;
        if (wait > 0 && m != null) handler.postDelayed(m.endLink, Math.max(0, wait - 1000));
        handler.postDelayed(radiosOn, Math.max(0, wait));
    }

    static String describe(long min, int from, int to) {
        return (min >= 60 ? min / 60 + " h " : "") + min % 60 + " min, battery " + from + "% to " + to + "%";
    }

    /** Asks again each second: a radio that was still switching off does not hear the first time. */
    private final Runnable radiosOn = new Runnable() {
        @Override public void run() {
            WifiManager w = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
            BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
            boolean wifi = !prefs.getBoolean("sleepWifi", true) || w.isWifiEnabled();
            boolean bt = b == null || !prefs.getBoolean("sleepBt", true) || b.isEnabled();
            if (!wifi) w.setWifiEnabled(true);
            if (!bt) b.enable();
            if ((!wifi || !bt) && tries++ < 30) { handler.postDelayed(this, 1000); return; }
            Log.i(MainActivity.TAG, "awake, wifi " + wifi + ", bluetooth " + bt + " after " + tries);
            MainActivity m = MainActivity.me;
            if (m != null) m.carStarted();
        }
    };
}

package se.autopanel;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Installs an update file (.apu, a zip of apps). Where the file came from is not trusted: only AutoPanel's own
 * two apps are taken, only when signed with the same key as this one, and never an older version.
 */
final class Updater {
    static final String LATEST = "autopanel-latest.json";
    private static final String DONE = "se.autopanel.INSTALLED";
    interface Show { void state(String text, boolean busy); }

    private static volatile boolean busy;
    private final Context c;
    private final Show show;
    private final Handler ui = new Handler(Looper.getMainLooper());

    Updater(Context c, Show show) { this.c = c.getApplicationContext(); this.show = show; }

    static boolean isBusy() { return busy; }

    private static final class Problem extends Exception { Problem(String s) { super(s); } }

    private void say(final String s, final boolean b) { ui.post(new Runnable() { @Override public void run() { show.state(s, b); } }); }

    private interface Work { void run() throws Exception; }

    private void go(final String first, final Work w) {
        if (busy) return;
        busy = true;
        say(first, true);
        new Thread("update") {
            @Override public void run() {
                String end;
                try { w.run(); return; }
                catch (Problem e) { end = e.getMessage(); }
                catch (java.net.UnknownHostException e) { end = "The update address was not found. Check Wi-Fi and the address."; }
                catch (IOException e) { Log.w(MainActivity.TAG, "update", e); end = "The update could not be read: " + e.getMessage(); }
                catch (Exception e) { Log.w(MainActivity.TAG, "update", e); end = "The update failed: " + e; }
                busy = false;
                say(end, false);
            }
        }.start();
    }

    /** Address of a folder over http, https or ftp that holds autopanel-latest.json and the update file. */
    void check(final String address) {
        go("Looking for an update", new Work() {
            @Override public void run() throws Exception {
                URL base = new URL(address.endsWith("/") ? address : address + "/");
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                fetch(new URL(base, LATEST), b, 65536, false);
                JSONObject j = new JSONObject(b.toString("UTF-8"));
                int code = j.getInt("code");
                if (code <= version(c, c.getPackageName())) { busy = false; say("You have the newest version.", false); return; }
                String file = j.getString("file");
                if (!file.matches("[A-Za-z0-9][A-Za-z0-9._-]*\\.apu")) throw new Problem("The update list is not valid.");
                File f = new File(c.getCacheDir(), "download.apu");
                say("Downloading version " + j.getString("version"), true);
                OutputStream o = new FileOutputStream(f);
                try { fetch(new URL(base, file), o, Ftp.MAX, true); } finally { o.close(); }
                if (!hash(f).equalsIgnoreCase(j.getString("sha256"))) { f.delete(); throw new Problem("The download was damaged. Try again."); }
                unpackAndInstall(f);
            }
        });
    }

    void local(final File f) { go("Reading the file", new Work() { @Override public void run() throws Exception { unpackAndInstall(f); } }); }

    void local(final android.net.Uri u) {
        go("Reading the file", new Work() {
            @Override public void run() throws Exception {
                File f = new File(c.getCacheDir(), "picked.apu");
                InputStream i = c.getContentResolver().openInputStream(u);
                if (i == null) throw new Problem("The file could not be opened.");
                OutputStream o = new FileOutputStream(f);
                try { copy(i, o, Ftp.MAX, -1); } finally { o.close(); i.close(); }
                unpackAndInstall(f);
            }
        });
    }

    private void fetch(URL u, OutputStream o, long max, boolean progress) throws Exception {
        String p = u.getProtocol();
        if (!p.equals("http") && !p.equals("https") && !p.equals("ftp")) throw new Problem("The address must start with http, https or ftp.");
        URLConnection x = u.openConnection();
        x.setConnectTimeout(15000);
        x.setReadTimeout(30000);
        x.setUseCaches(false);
        if (x instanceof HttpURLConnection) {
            if (u.getUserInfo() != null) x.setRequestProperty("Authorization", "Basic " + android.util.Base64.encodeToString(
                    java.net.URLDecoder.decode(u.getUserInfo(), "UTF-8").getBytes("UTF-8"), android.util.Base64.NO_WRAP));
            int r = ((HttpURLConnection) x).getResponseCode();
            if (r == 404) throw new Problem("There is no update at this address.");
            if (r != 200) throw new Problem("The update server answered " + r + ".");
        }
        InputStream i = x.getInputStream();
        try { copy(i, o, max, progress ? x.getContentLength() : -1); } finally { i.close(); }
    }

    private void copy(InputStream i, OutputStream o, long max, int total) throws Exception {
        byte[] b = new byte[65536];
        long n = 0;
        int last = -1;
        for (int r; (r = i.read(b)) > 0; ) {
            n += r;
            if (n > max) throw new Problem("The file is too large to be an update.");
            o.write(b, 0, r);
            int pct = total > 0 ? (int) (n * 100 / total) : -1;
            if (pct / 5 != last / 5) { last = pct; say("Downloading, " + pct + "%", true); }
        }
    }

    private static String hash(File f) throws Exception {
        MessageDigest m = MessageDigest.getInstance("SHA-256");
        InputStream i = new FileInputStream(f);
        try { byte[] b = new byte[65536]; for (int r; (r = i.read(b)) > 0; ) m.update(b, 0, r); } finally { i.close(); }
        StringBuilder s = new StringBuilder();
        for (byte x : m.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }

    @SuppressWarnings("deprecation")
    static int version(Context c, String pkg) {
        try { return c.getPackageManager().getPackageInfo(pkg, 0).versionCode; } catch (PackageManager.NameNotFoundException e) { return 0; }
    }

    @SuppressWarnings("deprecation")
    private void unpackAndInstall(File f) throws Exception {
        File dir = new File(c.getCacheDir(), "update");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File x : old) x.delete();
        PackageManager pm = c.getPackageManager();
        Signature[] mine = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
        File link = null, self = null;
        int apps = 0;
        ZipInputStream z = new ZipInputStream(new FileInputStream(f));
        try {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (!e.getName().endsWith(".apk") || ++apps > 4) continue;
                File a = new File(dir, apps + ".apk"); // never the name from the file
                OutputStream o = new FileOutputStream(a);
                try { copy(z, o, Ftp.MAX, -1); } finally { o.close(); }
                PackageInfo p = pm.getPackageArchiveInfo(a.getPath(), PackageManager.GET_SIGNATURES);
                if (p == null) throw new Problem("The update file is damaged.");
                boolean me = p.packageName.equals(c.getPackageName());
                if (!me && !p.packageName.equals(MainActivity.OHU)) throw new Problem("This file is not an AutoPanel update.");
                if (p.signatures == null || !Arrays.equals(p.signatures, mine)) throw new Problem("This update was not made by the owner of this AutoPanel, so it was refused.");
                if (p.versionCode <= version(c, p.packageName)) { a.delete(); continue; }
                if (me) self = a; else link = a;
            }
        } finally { z.close(); }
        if (apps == 0) throw new Problem("This file is not an AutoPanel update.");
        List<File> todo = new ArrayList<File>();
        if (link != null) todo.add(link);
        if (self != null) todo.add(self); // last, because it restarts this app
        if (todo.isEmpty()) throw new Problem("You already have this version or a newer one.");
        install(todo);
    }

    private void install(final List<File> todo) throws Exception {
        if (todo.isEmpty()) { busy = false; say("The update is installed.", false); return; }
        final File a = todo.remove(0);
        say("Installing. The screen may blink.", true);
        final PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setSize(a.length());
        Guard.block(c, false); // back on when this install is done, or when AutoPanel starts again
        final int id = pi.createSession(sp);
        PackageInstaller.Session s = pi.openSession(id);
        boolean sent = false;
        try {
            OutputStream o = s.openWrite("app", 0, a.length());
            InputStream i = new FileInputStream(a);
            try { copy(i, o, Ftp.MAX, -1); s.fsync(o); } finally { i.close(); o.close(); }
            final String action = DONE + id;
            c.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context x, Intent r) {
                    int st = r.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        Intent ask = r.getParcelableExtra(Intent.EXTRA_INTENT);
                        if (ask != null) try { c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException e) { Log.w(MainActivity.TAG, e); }
                        return;
                    }
                    c.unregisterReceiver(this);
                    Guard.block(c, Guard.wanted(c));
                    a.delete();
                    if (st != PackageInstaller.STATUS_SUCCESS) {
                        busy = false;
                        say("The update could not be installed: " + r.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), false);
                        return;
                    }
                    new Thread("update") { @Override public void run() {
                        try { install(todo); } catch (Exception e) { Log.w(MainActivity.TAG, "update", e); busy = false; say("The update failed: " + e.getMessage(), false); }
                    } }.start();
                }
            }, new IntentFilter(action));
            IntentSender to = PendingIntent.getBroadcast(c, id, new Intent(action).setPackage(c.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender();
            s.commit(to);
            sent = true;
        } finally { if (!sent) { s.abandon(); Guard.block(c, Guard.wanted(c)); } s.close(); }
    }
}

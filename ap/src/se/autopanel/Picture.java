package se.autopanel;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.util.Log;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Size and sharpness of the phone's picture. Android Auto refuses sizes above a limit that depends on the
 * shape of the screen and on the resolution, so there is one size for wide and one for tall, both kept as
 * DPI at 720p and converted when they are sent.
 */
final class Picture {
    static final int MIN = 80, STEP = 5;
    static final int P480 = 1, P720 = 2, P1080 = 3;

    /** The largest size the phone accepts at 720p: 748 dp across when wide, 731 dp when tall, on this 16:10 screen. */
    static int max(boolean tall) { return tall ? 175 : 270; }

    /** The same size on screen at another resolution. Tall has no 480p, so Lighter is 720p there too. A wide 1080p picture is shown pixel for pixel with its edges left empty, so it needs no change. */
    static int at(int dpi, int res, boolean tall) {
        if (dpi <= 0) return 0;
        return res == P480 && !tall ? dpi * 5 / 8 : res == P1080 && tall ? dpi * 3 / 2 : dpi;
    }

    /** What the phone was really told for the last connection, from the connection service's own log, or "" if unknown. */
    static String told() {
        String dpi = "", size = "";
        try {
            Process l = new ProcessBuilder("logcat", "-d", "-v", "brief", "-t", "6000", "-s", "OPENHU:I").redirectErrorStream(true).start();
            java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(l.getInputStream(), "UTF-8"));
            try {
                for (String s; (s = in.readLine()) != null; ) {
                    String d = after(s, "Density is: "), z = after(s, "NegotiatedResolution is: ");
                    if (d != null) dpi = d; else if (z != null) size = z;
                }
            } finally { in.close(); }
        } catch (java.io.IOException e) { Log.w(MainActivity.TAG, "told", e); }
        return dpi.isEmpty() ? "" : dpi + " DPI, " + size;
    }

    /** The first word after a label, or null. */
    static String after(String line, String label) {
        int i = line.indexOf(label);
        if (i < 0) return null;
        String r = line.substring(i + label.length()).trim();
        int e = r.indexOf(' ');
        return e < 0 ? r : r.substring(0, e);
    }

    static String key(boolean tall) { return tall ? "aaDpiTall" : "aaDpiWide"; }

    static boolean tall(Context c) {
        return c.getApplicationContext().getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    /** Until 3.0 there was one size for both shapes, and Automatic meant 1080p, twice the pixels this screen has. */
    static void migrate(SharedPreferences p) {
        if (p.contains("aaRes2")) return;
        int res = p.getInt("aaRes", 0), old = p.getInt("aaDpi", 0);
        int d = res == P480 ? old * 8 / 5 : old;
        p.edit().putInt("aaRes2", res == P480 ? P480 : P720).putInt(key(false), fit(d, false))
                .putInt(key(true), fit(res == 0 ? d * 2 / 3 : d, true)).commit();
    }

    private static int fit(int d, boolean tall) { return d <= 0 ? 0 : Math.max(MIN, Math.min(max(tall), d / STEP * STEP)); }

    /** Hands the settings for the way the tablet is held now to the connection service, which uses them for the next connection. */
    static void send(Context c, SharedPreferences p) {
        boolean tall = tall(c);
        int res = p.getInt("aaRes2", P720), dpi = p.getInt(key(tall), 0);
        try {
            JSONObject s = new JSONObject().put("resolutionId", res).put("fps-limit", p.getInt("aaFps", 30))
                    .put("dpi-pixel-density", at(dpi, res, tall)).put("dpi-auto-layout", "").put("carplay-dpi", dpi);
            Intent i = new Intent(MainActivity.OHU_NS + ".ACTION_SET_SETTINGS");
            i.setComponent(new ComponentName(MainActivity.OHU, MainActivity.OHU_NS + ".automation.AutomationReceiver"));
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
            i.putExtra("json", new JSONObject().put("format", "open-headunit-settings").put("version", 1).put("settings", s).toString());
            c.sendBroadcast(i);
        } catch (JSONException e) { Log.w(MainActivity.TAG, "picture", e); }
    }
}

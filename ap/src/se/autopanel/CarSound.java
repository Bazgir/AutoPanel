package se.autopanel;

import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.app.AlertDialog;
import android.os.Handler;
import android.text.InputType;
import android.util.Log;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The tablet as a music player for the car's own Bluetooth. The car keeps the phone for calls: the tablet
 * offers it sound only, so the two do not fight over the car's one hands-free place.
 */
final class CarSound implements BluetoothProfile.ServiceListener {
    private final MainActivity a;
    private final Handler handler = new Handler();
    private BluetoothProfile a2dp, headset;
    private AlertDialog question;

    CarSound(MainActivity a) { this.a = a; open(); }

    /** Also after Bluetooth has been off, when Android has let go of the old connection to it. */
    void open() {
        BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
        if (b == null || !b.isEnabled()) return;
        if (a2dp == null) b.getProfileProxy(a.getApplicationContext(), this, BluetoothProfile.A2DP);
        if (headset == null) b.getProfileProxy(a.getApplicationContext(), this, BluetoothProfile.HEADSET);
    }

    void close() {
        handler.removeCallbacksAndMessages(null);
        dismiss();
        BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
        if (b == null) return;
        if (a2dp != null) b.closeProfileProxy(BluetoothProfile.A2DP, a2dp);
        if (headset != null) b.closeProfileProxy(BluetoothProfile.HEADSET, headset);
        a2dp = headset = null;
    }

    @Override public void onServiceConnected(int profile, BluetoothProfile p) {
        if (profile == BluetoothProfile.A2DP) a2dp = p; else headset = p;
        a.refresh(MainActivity.PHONES);
    }
    @Override public void onServiceDisconnected(int profile) { if (profile == BluetoothProfile.A2DP) a2dp = null; else headset = null; }

    static boolean audio(BluetoothDevice d) {
        BluetoothClass k = d.getBluetoothClass();
        return k != null && k.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO;
    }

    static boolean phone(BluetoothDevice d) {
        BluetoothClass k = d.getBluetoothClass();
        return k != null && k.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE;
    }

    boolean isCar(BluetoothDevice d) { return audio(d) || known().contains(d.getAddress()); }
    private Set<String> known() { return a.prefs.getStringSet("cars", new HashSet<String>()); }

    List<BluetoothDevice> cars() {
        List<BluetoothDevice> l = new ArrayList<BluetoothDevice>();
        BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
        if (b != null && b.isEnabled()) for (BluetoothDevice d : b.getBondedDevices()) if (isCar(d)) l.add(d);
        return l;
    }

    boolean connected(BluetoothDevice d) { return a2dp != null && a2dp.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED; }

    /** A car has just been paired. */
    void added(BluetoothDevice d) {
        Set<String> s = new HashSet<String>(known());
        s.add(d.getAddress());
        a.prefs.edit().putStringSet("cars", s).commit();
        connect(3000, 4);
    }

    /** Asks now and again: the car's radio can take a while to start. */
    void connect(long wait, final int tries) {
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                open();
                boolean done = false;
                for (BluetoothDevice d : cars()) {
                    if (!known().contains(d.getAddress())) continue;
                    policy(headset, d, 0);
                    call(headset, "disconnect", d);
                    if (connected(d)) { done = true; continue; }
                    policy(a2dp, d, 100);
                    call(a2dp, "connect", d);
                }
                if (!done && tries > 1 && !cars().isEmpty()) connect(12000, tries - 1);
            }
        }, wait);
    }

    /** 0 forbids and 100 allows a kind of connection. The name changed in Android 11. */
    private static void policy(BluetoothProfile p, BluetoothDevice d, int value) {
        if (p == null) return;
        for (String m : new String[]{"setConnectionPolicy", "setPriority"}) {
            try { p.getClass().getMethod(m, BluetoothDevice.class, int.class).invoke(p, d, value); return; }
            catch (Exception e) { Log.w(MainActivity.TAG, m + " " + (e.getCause() == null ? e : e.getCause())); }
        }
    }

    private static void call(BluetoothProfile p, String m, BluetoothDevice d) {
        if (p == null) return;
        try { p.getClass().getMethod(m, BluetoothDevice.class).invoke(p, d); }
        catch (Exception e) { Log.w(MainActivity.TAG, "car " + m + " " + (e.getCause() == null ? e : e.getCause())); }
    }

    // ------------------------------------------------------------ accepting

    void dismiss() { if (question != null) { question.dismiss(); question = null; } }

    /** What the person has to do for each way of pairing: type a code, compare one, or just agree. */
    static final int TYPE = 0, COMPARE = 1, SHOW = 2, AGREE = 3, UNKNOWN = -1;
    static int kind(int variant) {
        switch (variant) {
            case 0: case 1: case 7: return TYPE;   // PIN, passkey, 16-digit PIN
            case 2: return COMPARE;
            case 3: return AGREE;
            case 4: case 5: return SHOW;           // the code is typed in the car
            default: return UNKNOWN;
        }
    }

    boolean ask(final BluetoothDevice d, final int variant, final int key) {
        final int kind = kind(variant);
        if (kind == UNKNOWN) return false;
        dismiss();
        final String code = key < 0 ? "" : String.format(java.util.Locale.ROOT, variant == 5 ? "%04d" : "%06d", key);
        String text = kind == TYPE ? "Type the code that the car shows. If it shows none, try 0000."
                : kind == COMPARE ? "Does the car show " + code + "?"
                : kind == SHOW ? "Type " + code + " in the car." : "Tap Accept if this is your car.";
        final EditText e = new EditText(a);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTextSize(30);
        AlertDialog.Builder b = a.dialog().setTitle("Pair with " + a.name(d) + "?").setMessage(text).setCancelable(false)
                .setPositiveButton("Accept", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) { question = null; accept(d, variant, kind == TYPE ? e.getText().toString().trim() : code); }
                }).setNegativeButton("Refuse", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) { question = null; refuse(d); }
                });
        if (kind == TYPE) b.setView(e);
        question = b.create();
        if (kind == TYPE) question.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        question.show();
        return true;
    }

    private void accept(BluetoothDevice d, int variant, String code) {
        try {
            boolean ok = variant == 0 || variant == 7 || variant == 5 ? d.setPin(code.getBytes("UTF-8"))
                    : variant == 1 ? (Boolean) BluetoothDevice.class.getMethod("setPasskey", int.class).invoke(d, Integer.parseInt(code))
                    : d.setPairingConfirmation(true);
            if (!ok) a.toast("The code was not accepted. Try again.");
        } catch (Exception e) { Log.w(MainActivity.TAG, "accept", e); a.toast("That did not work. Try again."); refuse(d); }
    }

    static void refuse(BluetoothDevice d) {
        try { d.setPairingConfirmation(false); BluetoothDevice.class.getMethod("cancelPairingUserInput").invoke(d); }
        catch (Exception e) { Log.w(MainActivity.TAG, "refuse " + e); }
    }
}

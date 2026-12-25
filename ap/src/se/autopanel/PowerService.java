package se.autopanel;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;

/**
 * Replaces the navigation bar. It shows Back and Home over other apps, takes "hold volume down" as Home,
 * and turns the screen off. It only learns which app is in front; it cannot read what is on screen.
 */
public class PowerService extends AccessibilityService {
    static final int LOCK_SCREEN = 8; // GLOBAL_ACTION_LOCK_SCREEN, API 28
    private static PowerService live;
    private LinearLayout pill;
    private final Handler handler = new Handler();
    private boolean held;
    private final Runnable goHome = new Runnable() {
        @Override public void run() { held = true; performGlobalAction(GLOBAL_ACTION_HOME); }
    };

    private CarPower car;
    @Override protected void onServiceConnected() { live = this; Bars.lock(this); if (car == null) car = new CarPower(this); }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String p = e.getPackageName().toString(), k = String.valueOf(e.getClassName());
        if (p.equals("com.android.systemui") || p.equals("android") || p.contains("inputmethod")) return;
        // Our own windows include these very buttons, so the launcher says itself when it is in front.
        if (p.equals(getPackageName())) return;
        if (p.equals(MainActivity.OHU)) {
            if (k.endsWith("ProjectionActivity") || k.contains("CarPlay")) setPill(false);
            return;
        }
        setPill(true);
    }

    /** Called when the launcher comes to the front, where the buttons are not needed. */
    static void launcherInFront() { if (live != null) live.setPill(false); }

    private void setPill(boolean on) {
        WindowManager w = (WindowManager) getSystemService(WINDOW_SERVICE);
        try {
            if (!on) {
                if (pill != null) { w.removeView(pill); pill = null; }
                return;
            }
            if (pill != null) return;
            Ui ui = new Ui(this, true);
            LinearLayout l = ui.row();
            l.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
            l.setBackground(ui.shape(0xf0000000 | ui.PANEL & 0xffffff, 18));
            l.addView(ui.button("Back", false, action(GLOBAL_ACTION_BACK)), ui.lp(140, 60, 0, 0, 0));
            l.addView(ui.button("Home", true, action(GLOBAL_ACTION_HOME)), ui.lp(140, 60, 0, 8, 0));
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(-2, -2,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            p.y = ui.dp(10);
            w.addView(l, p);
            pill = l;
        } catch (RuntimeException ex) { Log.w(MainActivity.TAG, "pill", ex); pill = null; }
    }

    private View.OnClickListener action(final int a) {
        return new View.OnClickListener() { @Override public void onClick(View v) { performGlobalAction(a); } };
    }

    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) { held = false; handler.postDelayed(goHome, 1000); }
        } else {
            handler.removeCallbacks(goHome);
            if (!held) ((AudioManager) getSystemService(Context.AUDIO_SERVICE)).adjustSuggestedStreamVolume(
                    AudioManager.ADJUST_LOWER, AudioManager.STREAM_MUSIC, 0);
        }
        return true;
    }

    @Override public void onInterrupt() { }
    @Override public boolean onUnbind(Intent i) { gone(); return super.onUnbind(i); }
    @Override public void onDestroy() { gone(); super.onDestroy(); }

    private void gone() {
        handler.removeCallbacks(goHome);
        setPill(false);
        if (car != null) { car.close(); car = null; }
        live = null;
    }

    static boolean run(int action) { return live != null && live.performGlobalAction(action); }
}

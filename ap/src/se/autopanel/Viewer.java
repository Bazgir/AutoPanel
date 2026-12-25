package se.autopanel;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.File;
import java.io.FileInputStream;

/** Shows a picture, plays a film or song, or shows a text file. Only AutoPanel can open it. */
public class Viewer extends Activity {
    /** 1 picture, 2 film or sound, 3 text, 0 something else. The name must be in lower case. */
    static int kind(String n) {
        if (n.matches(".*\\.(jpe?g|png|gif|webp|bmp|heic|heif)")) return 1;
        if (n.matches(".*\\.(mp4|m4v|mkv|webm|3gp|mov|mp3|m4a|aac|ogg|opus|flac|wav)")) return 2;
        if (n.matches(".*\\.(txt|log|json|xml|csv|md|ini|conf|cfg|html?|ps1|sh)")) return 3;
        return 0;
    }

    private Ui ui;
    private final Handler handler = new Handler();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        android.content.SharedPreferences p = getSharedPreferences("autopanel", MODE_PRIVATE);
        ui = new Ui(this, p.getInt("themeSent", 1) != 0);
        String path = getIntent().getStringExtra("file");
        if (path == null) { finish(); return; }
        final File f = new File(path);
        LinearLayout l = ui.col();
        l.setBackgroundColor(ui.BG);
        l.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(16));
        LinearLayout bar = ui.row();
        bar.addView(ui.button("Back", false, new View.OnClickListener() { @Override public void onClick(View v) { finish(); } }));
        TextView t = ui.text(f.getName(), 22, ui.INK);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(t, ui.lp(0, -2, 1, 18, 0));
        l.addView(bar);
        int k = kind(f.getName().toLowerCase(java.util.Locale.ROOT));
        View body = k == 1 ? picture(f) : k == 2 ? media(f) : text(f);
        l.addView(body, ui.lp(-1, 0, 1, 0, 14));
        setContentView(l);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override protected void onResume() { super.onResume(); PowerService.launcherInFront(); }

    private View picture(final File f) {
        final ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        final int want = Math.max(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        new Thread("picture") {
            @Override public void run() {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                int s = 1;
                while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= want) s *= 2;
                o.inJustDecodeBounds = false;
                o.inSampleSize = s;
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap b = null;
                try {
                    b = BitmapFactory.decodeFile(f.getPath(), o);
                    int turn = 0;
                    try {
                        int e = new android.media.ExifInterface(f.getPath()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
                        turn = e == 6 ? 90 : e == 3 ? 180 : e == 8 ? 270 : 0;
                    } catch (Exception ignored) { }
                    if (b != null && turn != 0) {
                        android.graphics.Matrix m = new android.graphics.Matrix();
                        m.postRotate(turn);
                        b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                    }
                } catch (OutOfMemoryError e) { b = null; }
                final Bitmap done = b;
                handler.post(new Runnable() { @Override public void run() { if (done != null) v.setImageBitmap(done); else fail(); } });
            }
        }.start();
        return v;
    }

    private void fail() { android.widget.Toast.makeText(this, "This file could not be shown", android.widget.Toast.LENGTH_LONG).show(); }

    private View media(File f) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout box = ui.col();
        box.setGravity(Gravity.CENTER);
        final VideoView v = new VideoView(this);
        final MediaController c = new MediaController(this);
        c.setAnchorView(v);
        v.setMediaController(c);
        v.setOnErrorListener(new MediaPlayer.OnErrorListener() { @Override public boolean onError(MediaPlayer m, int a, int b) { fail(); return true; } });
        v.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { @Override public void onPrepared(MediaPlayer m) { v.start(); c.show(0); } });
        v.setVideoPath(f.getPath());
        box.addView(v, ui.lp(-1, 0, 1, 0, 0));
        return box;
    }

    private View text(File f) {
        String s;
        try {
            FileInputStream i = new FileInputStream(f);
            try {
                byte[] b = new byte[(int) Math.min(f.length(), 400000)];
                int n = 0;
                for (int r; n < b.length && (r = i.read(b, n, b.length - n)) > 0; ) n += r;
                s = new String(b, 0, n, "UTF-8") + (f.length() > n ? "\n\n(Only the first part is shown.)" : "");
            } finally { i.close(); }
        } catch (java.io.IOException e) { s = "This file could not be read."; }
        TextView t = ui.text(s, 16, ui.INK);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        return ui.scroll(t);
    }
}

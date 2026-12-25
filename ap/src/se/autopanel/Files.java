package se.autopanel;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Environment;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** The file manager. It shows one folder at a time and stays inside the tablet's storage and memory cards. */
final class Files {
    private final MainActivity a;
    private File root, dir;
    private File clip;
    private boolean cut;
    private int top;
    private ListView view;
    private volatile boolean busy;
    private String state = "";

    Files(MainActivity a) { this.a = a; }

    static final class Place { final String name; final File dir; Place(String n, File d) { name = n; dir = d; } }

    /** The tablet itself, memory cards and USB sticks. */
    List<Place> places() {
        List<Place> l = new ArrayList<Place>();
        l.add(new Place("This tablet", Environment.getExternalStorageDirectory()));
        try {
            android.os.storage.StorageManager sm = (android.os.storage.StorageManager) a.getSystemService(android.content.Context.STORAGE_SERVICE);
            for (Object v : (List<?>) sm.getClass().getMethod("getStorageVolumes").invoke(sm)) {
                Class<?> k = v.getClass();
                String id = (String) k.getMethod("getUuid").invoke(v);
                if (id == null || !id.matches("[A-Za-z0-9-]+") || !String.valueOf(k.getMethod("getState").invoke(v)).startsWith("mounted")) continue;
                String name = (String) k.getMethod("getDescription", android.content.Context.class).invoke(v, a);
                // Android shows apps only memory cards under /storage; USB sticks stay where they are mounted
                for (String p : new String[]{"/storage/", "/mnt/media_rw/"}) {
                    File d = new File(p + id);
                    if (d.listFiles() != null) { l.add(new Place(name == null ? "USB stick" : name, d)); break; }
                }
            }
        } catch (Exception e) { android.util.Log.w(MainActivity.TAG, "volumes", e); }
        return l;
    }

    private String rootName() {
        for (Place p : places()) if (p.dir.equals(root)) return p.name;
        return "Files";
    }

    /** Back inside folders. False when already at the top. */
    boolean up() {
        if (dir == null) return false;
        top = 0;
        view = null;
        if (dir.equals(root)) { dir = null; root = null; } else dir = dir.getParentFile();
        a.show(MainActivity.FILES);
        return true;
    }

    private void go(File f) { dir = f; top = 0; view = null; a.show(MainActivity.FILES); }

    View page() {
        final Ui ui = a.ui;
        if (view != null) top = view.getFirstVisiblePosition();
        view = null;
        if (dir != null && !dir.isDirectory()) { dir = null; root = null; }
        LinearLayout l = ui.col();
        if (a.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            l.addView(ui.title("Files"));
            l.addView(ui.text("AutoPanel needs permission to show your files.", 19, ui.MUTED), ui.lp(-1, -2, 0, 0, 8));
            l.addView(ui.button("Allow", true, new View.OnClickListener() { @Override public void onClick(View v) { a.storage(); } }), ui.lp(-1, 76, 0, 0, 16));
            return l;
        }
        if (dir == null) {
            l.addView(ui.title("Files"));
            final List<Place> r = places();
            for (final Place x : r) {
                LinearLayout it = ui.item(x.name, Formatter.formatShortFileSize(a, x.dir.getUsableSpace()) + " free of "
                        + Formatter.formatShortFileSize(a, x.dir.getTotalSpace()), arrow(ui));
                a.tap(it, new Runnable() { @Override public void run() { root = x.dir; go(x.dir); } });
                a.add(l, it);
            }
            for (final String name : new String[]{Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_PICTURES, Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_MOVIES}) {
                final File f = Environment.getExternalStoragePublicDirectory(name);
                if (!f.isDirectory()) continue;
                LinearLayout it = ui.item(name.equals("Download") ? "Downloads" : name, null, arrow(ui));
                a.tap(it, new Runnable() { @Override public void run() { root = r.get(0).dir; go(f); } });
                a.add(l, it);
            }
            l.addView(ui.text("Memory cards and USB sticks show up here when you plug them in.", 17, ui.MUTED), ui.lp(-1, -2, 0, 2, 12));
            return ui.scroll(l);
        }

        LinearLayout bar = ui.row();
        bar.addView(ui.button("Back", false, new View.OnClickListener() { @Override public void onClick(View v) { up(); } }));
        TextView t = ui.title(dir.equals(root) ? rootName() : dir.getName());
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        bar.addView(t, ui.lp(0, -2, 1, 18, 0));
        if (clip != null && !busy) {
            bar.addView(ui.button("Paste here", true, new View.OnClickListener() { @Override public void onClick(View v) { paste(); } }), ui.lp(-2, -2, 0, 10, 0));
            bar.addView(ui.button("Cancel", false, new View.OnClickListener() { @Override public void onClick(View v) { clip = null; a.show(MainActivity.FILES); } }), ui.lp(-2, -2, 0, 10, 0));
        } else if (!busy) {
            bar.addView(ui.button("New folder", false, new View.OnClickListener() { @Override public void onClick(View v) {
                ask("New folder", "", new Named() { @Override public void go(String s) {
                    File f = new File(dir, s);
                    if (f.exists()) a.toast("That name is already used"); else if (!f.mkdir()) a.toast("The folder could not be made here");
                    a.show(MainActivity.FILES);
                } });
            } }), ui.lp(-2, -2, 0, 10, 0));
        }
        l.addView(bar);
        if (state.length() > 0) l.addView(ui.text(state, 17, ui.MUTED), ui.lp(-1, -2, 0, 2, 10));

        File[] in = dir.listFiles();
        final List<File> files = new ArrayList<File>();
        if (in != null) {
            for (File f : in) if (!f.getName().startsWith(".")) files.add(f);
            java.util.Collections.sort(files, new Comparator<File>() {
                @Override public int compare(File x, File y) {
                    boolean dx = x.isDirectory(), dy = y.isDirectory();
                    return dx != dy ? (dx ? -1 : 1) : x.getName().compareToIgnoreCase(y.getName());
                }
            });
        }
        if (files.isEmpty()) {
            l.addView(ui.text(in == null ? "This folder cannot be read." : "This folder is empty.", 19, ui.MUTED), ui.lp(-1, -2, 0, 2, 26));
            return l;
        }
        view = new ListView(a);
        view.setDivider(null);
        view.setDividerHeight(ui.dp(8));
        view.setVerticalScrollBarEnabled(false);
        view.setSelector(new android.graphics.drawable.ColorDrawable(0));
        view.setItemsCanFocus(true);
        view.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return files.size(); }
            @Override public Object getItem(int i) { return files.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup g) {
                Row r = old == null ? new Row(ui) : (Row) old.getTag();
                r.set(files.get(i));
                return r.box;
            }
        });
        l.addView(view, ui.lp(-1, 0, 1, 0, 16));
        view.setSelection(top);
        return l;
    }

    private final class Row {
        final LinearLayout box;
        final TextView name, note;
        File f;

        Row(Ui ui) {
            box = ui.row();
            box.setPadding(ui.dp(22), ui.dp(8), ui.dp(10), ui.dp(8));
            box.setMinimumHeight(ui.dp(76));
            LinearLayout t = ui.col();
            name = ui.text("", 20, ui.INK);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            note = ui.text("", 16, ui.MUTED);
            t.addView(name);
            t.addView(note);
            box.addView(t, ui.lp(0, -2, 1, 0, 0));
            box.addView(ui.button("More", false, new View.OnClickListener() { @Override public void onClick(View v) { menu(f); } }), ui.lp(-2, -2, 0, 14, 0));
            a.tap(box, new Runnable() { @Override public void run() { open(f); } });
            box.setTag(this);
        }

        void set(File x) {
            f = x;
            name.setText(x.getName());
            note.setText(x.isDirectory() ? "Folder" : Formatter.formatShortFileSize(a, x.length()) + ", " + DateFormat.format("d MMM yyyy", x.lastModified()));
        }
    }

    static TextView arrow(Ui ui) { return ui.text("\u203a", 30, ui.MUTED); }

    private void open(File f) {
        if (f.isDirectory()) { go(f); return; }
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (n.endsWith(".apu")) { a.show(MainActivity.UPDATE); new Updater(a, a.updateShow).local(f); return; }
        if (Viewer.kind(n) == 0) { a.toast("AutoPanel cannot open this kind of file"); return; }
        a.start(new Intent(a, Viewer.class).putExtra("file", f.getPath()));
    }

    private void menu(final File f) {
        if (busy) { a.toast("Wait until the copy is done"); return; }
        a.dialog().setTitle(f.getName()).setItems(new String[]{"Open", "Copy", "Move", "Rename", "Delete"}, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int i) {
                if (i == 0) open(f);
                else if (i == 1 || i == 2) { clip = f; cut = i == 2; state = "Go to the folder where \"" + f.getName() + "\" should be, then tap Paste here."; a.show(MainActivity.FILES); }
                else if (i == 3) ask("Rename", f.getName(), new Named() { @Override public void go(String s) {
                    File to = new File(f.getParentFile(), s);
                    if (to.exists()) a.toast("That name is already used"); else if (!f.renameTo(to)) a.toast("The name could not be changed");
                    a.show(MainActivity.FILES);
                } });
                else a.dialog().setTitle("Delete " + f.getName() + "?").setMessage(f.isDirectory() ? "Everything in the folder is deleted too. This cannot be undone." : "This cannot be undone.")
                        .setPositiveButton("Delete", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface x, int w) {
                            work("Deleting", new Job() { @Override public String run() { return FileOps.delete(f) ? "" : "Some files could not be deleted"; } });
                        } }).setNegativeButton("Cancel", null).show();
            }
        }).show();
    }

    private void paste() {
        final File from = clip, to = dir;
        final boolean move = cut;
        clip = null;
        work(move ? "Moving" : "Copying", new Job() {
            long shown;
            @Override public String run() throws java.io.IOException {
                FileOps.Watch w = new FileOps.Watch() { @Override public void at(String n, long b) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - shown < 700) return;
                    shown = now;
                    tell((move ? "Moving " : "Copying ") + n + ", " + Formatter.formatShortFileSize(a, b));
                } };
                if (!from.isDirectory() && from.length() > to.getUsableSpace() && !(move && FileOps.inside(root, from))) return "There is not enough free space";
                if (move) FileOps.move(from, to, w); else FileOps.copy(from, to, w);
                return "";
            }
        });
    }

    private interface Job { String run() throws java.io.IOException; }
    private interface Named { void go(String s); }

    private void tell(final String s) { a.handler.post(new Runnable() { @Override public void run() { state = s; a.refresh(MainActivity.FILES); } }); }

    private void work(String what, final Job j) {
        busy = true;
        state = what;
        a.show(MainActivity.FILES);
        new Thread("files") {
            @Override public void run() {
                String end;
                try { end = j.run(); }
                catch (java.io.IOException e) { end = e.getMessage() == null ? "It did not work" : e.getMessage(); if (end.contains("EACCES") || end.contains("Permission")) end = "This storage cannot be written to"; }
                catch (RuntimeException e) { android.util.Log.w(MainActivity.TAG, "files", e); end = "It did not work"; }
                busy = false;
                tell(end);
            }
        }.start();
    }

    private void ask(String title, String now, final Named done) {
        final EditText e = new EditText(a);
        e.setSingleLine(true);
        e.setText(now);
        int dot = now.lastIndexOf('.');
        e.setSelection(0, dot > 0 ? dot : now.length());
        FrameLayout f = new FrameLayout(a);
        f.setPadding(a.ui.dp(24), a.ui.dp(12), a.ui.dp(24), 0);
        f.addView(e);
        AlertDialog d = a.dialog().setTitle(title).setView(f).setPositiveButton("OK", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface x, int w) {
                String s = e.getText().toString().trim();
                if (FileOps.goodName(s)) done.go(s); else a.toast("That name cannot be used");
            }
        }).setNegativeButton("Cancel", null).create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
    }
}

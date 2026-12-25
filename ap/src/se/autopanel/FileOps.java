package se.autopanel;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** File work without any Android in it, so it can be tested on a PC. Nothing is ever overwritten. */
final class FileOps {
    interface Watch { void at(String name, long bytes); }
    private FileOps() { }

    /** True when f is root itself or below it, after links and ".." are followed. */
    static boolean inside(File root, File f) {
        try {
            String r = root.getCanonicalPath(), p = f.getCanonicalPath();
            return p.equals(r) || p.startsWith(r.endsWith(File.separator) ? r : r + File.separator);
        } catch (IOException e) { return false; }
    }

    static boolean goodName(String s) {
        return s != null && !s.trim().isEmpty() && s.length() <= 200 && !s.equals(".") && !s.equals("..")
                && s.indexOf('/') < 0 && s.indexOf('\\') < 0 && s.indexOf('\0') < 0;
    }

    /** "photo.jpg", then "photo (2).jpg" and so on. */
    static File free(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.');
        String a = dot > 0 ? name.substring(0, dot) : name, b = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; f.exists(); i++) f = new File(dir, a + " (" + i + ")" + b);
        return f;
    }

    static File copy(File from, File dir, Watch w) throws IOException {
        if (inside(from, dir)) throw new IOException("A folder cannot be copied into itself");
        File to = free(dir, from.getName());
        try { copyTo(from, to, w); }
        catch (IOException e) { delete(to); throw e; } // no half files left behind
        return to;
    }

    private static void copyTo(File from, File to, Watch w) throws IOException {
        if (link(from)) return;
        if (from.isDirectory()) {
            if (!to.mkdir()) throw new IOException("The folder could not be made here");
            File[] in = from.listFiles();
            if (in == null) throw new IOException(from.getName() + " could not be read");
            for (File f : in) copyTo(f, new File(to, f.getName()), w);
            return;
        }
        InputStream i = new FileInputStream(from);
        try {
            OutputStream o = new FileOutputStream(to);
            try {
                byte[] b = new byte[262144];
                long n = 0;
                for (int r; (r = i.read(b)) > 0; ) { o.write(b, 0, r); n += r; if (w != null) w.at(from.getName(), n); }
            } finally { o.close(); }
        } finally { i.close(); }
        if (to.length() != from.length()) throw new IOException(from.getName() + " was not copied completely");
    }

    /** The original goes only after a complete copy. */
    static File move(File from, File dir, Watch w) throws IOException {
        if (dir.equals(from.getParentFile())) return from;
        if (inside(from, dir)) throw new IOException("A folder cannot be moved into itself");
        File to = free(dir, from.getName());
        if (from.renameTo(to)) return to;
        to = copy(from, dir, w);
        if (!delete(from)) throw new IOException("It was copied, but the original could not be deleted");
        return to;
    }

    /** Never follows links out of the folder. */
    static boolean delete(File f) {
        if (!link(f) && f.isDirectory()) {
            File[] in = f.listFiles();
            if (in != null) for (File x : in) delete(x);
        }
        return f.delete() || !f.exists();
    }

    private static boolean link(File f) {
        try {
            File p = f.getParentFile() == null ? f : new File(f.getParentFile().getCanonicalFile(), f.getName());
            return !p.getCanonicalFile().equals(p.getAbsoluteFile());
        } catch (IOException e) { return true; }
    }
}

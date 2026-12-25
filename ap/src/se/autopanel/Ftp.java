package se.autopanel;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Just enough FTP to receive an update file: one folder, upload only, passive mode, one connection at a
 * time, with a password made up for each run. It runs only while the update page asks for it.
 */
final class Ftp extends Thread {
    interface Done { void received(File f); }
    static final long MAX = 300L * 1024 * 1024;

    private final ServerSocket server;
    private final File dir;
    private final String user, pass;
    private final Done done;
    private volatile Socket client;
    private volatile ServerSocket data;
    private volatile boolean stopped;
    private int wrong;

    Ftp(int port, File dir, String user, String pass, Done done) throws IOException {
        super("ftp");
        setDaemon(true);
        server = new ServerSocket(port);
        this.dir = dir; this.user = user; this.pass = pass; this.done = done;
    }

    int port() { return server.getLocalPort(); }

    void close() {
        stopped = true;
        shut(server); shut(data); shut(client);
    }

    private static void shut(java.io.Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) { } }

    @Override public void run() {
        while (!stopped) {
            try { client = server.accept(); client.setSoTimeout(300000); serve(client); }
            catch (IOException ignored) { }
            finally { shut(client); shut(data); data = null; }
        }
    }

    private void serve(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
        OutputStream out = s.getOutputStream();
        say(out, "220 AutoPanel update");
        boolean named = false, in2 = false;
        String line;
        while ((line = in.readLine()) != null) {
            int sp = line.indexOf(' ');
            String cmd = (sp < 0 ? line : line.substring(0, sp)).toUpperCase(java.util.Locale.ROOT), arg = sp < 0 ? "" : line.substring(sp + 1).trim();
            if (cmd.equals("QUIT")) { say(out, "221 Bye"); return; }
            if (cmd.equals("USER")) { named = arg.equals(user); in2 = false; say(out, "331 Password"); continue; }
            if (cmd.equals("PASS")) {
                in2 = named && arg.equals(pass);
                if (in2) { wrong = 0; say(out, "230 Welcome"); continue; }
                say(out, "530 Wrong name or password");
                if (++wrong >= 5) { close(); return; } // a new password is needed after that
                continue;
            }
            if (cmd.equals("SYST")) { say(out, "215 UNIX Type: L8"); continue; }
            if (cmd.equals("FEAT")) { say(out, "211-Features\r\n EPSV\r\n PASV\r\n UTF8\r\n211 End"); continue; }
            if (cmd.equals("NOOP") || cmd.equals("OPTS")) { say(out, "200 OK"); continue; }
            if (cmd.equals("AUTH")) { say(out, "502 No TLS"); continue; }
            if (!in2) { say(out, "530 Log in first"); continue; }
            if (cmd.equals("PWD") || cmd.equals("XPWD")) say(out, "257 \"/\"");
            else if (cmd.equals("CWD") || cmd.equals("CDUP")) say(out, "250 OK");
            else if (cmd.equals("TYPE") || cmd.equals("MODE") || cmd.equals("STRU") || cmd.equals("ALLO")) say(out, "200 OK");
            else if (cmd.equals("PASV") || cmd.equals("EPSV")) {
                shut(data);
                data = passive(s.getLocalAddress());
                data.setSoTimeout(30000);
                int p = data.getLocalPort();
                if (cmd.equals("EPSV")) say(out, "229 Entering Extended Passive Mode (|||" + p + "|)");
                else say(out, "227 Entering Passive Mode (" + s.getLocalAddress().getHostAddress().replace("::ffff:", "").replace('.', ',') + "," + p / 256 + "," + p % 256 + ")");
            }
            else if (cmd.equals("LIST") || cmd.equals("NLST") || cmd.equals("MLSD")) {
                if (data == null) { say(out, "425 Use PASV first"); continue; }
                say(out, "150 Empty folder");
                shut(peer(s.getInetAddress()));
                say(out, "226 Done");
            }
            else if (cmd.equals("STOR")) store(arg, s.getInetAddress(), out);
            else say(out, "502 Upload only");
        }
    }

    /** A small fixed range, so the firewall needs no more than that open. */
    private static ServerSocket passive(InetAddress on) throws IOException {
        for (int p = 2122; p <= 2129; p++) try { return new ServerSocket(p, 1, on); } catch (IOException busy) { }
        return new ServerSocket(0, 1, on);
    }

    /** The data connection must come from the machine that logged in. */
    private Socket peer(InetAddress from) throws IOException {
        try {
            Socket d = data.accept();
            d.setSoTimeout(60000);
            if (!d.getInetAddress().equals(from)) { shut(d); throw new IOException("other host"); }
            return d;
        } finally { shut(data); data = null; }
    }

    private void store(String arg, InetAddress from, OutputStream out) throws IOException {
        String name = arg.substring(Math.max(arg.lastIndexOf('/'), arg.lastIndexOf('\\')) + 1);
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,80}\\.apu")) { say(out, "553 Only .apu files"); return; }
        if (data == null) { say(out, "425 Use PASV first"); return; }
        File part = new File(dir, name + ".part"), end = new File(dir, name);
        say(out, "150 Send it");
        boolean ok = false;
        Socket d = null;
        try {
            d = peer(from);
            InputStream i = d.getInputStream();
            FileOutputStream o = new FileOutputStream(part);
            try {
                byte[] b = new byte[65536];
                long n = 0;
                for (int r; (r = i.read(b)) > 0; ) { n += r; if (n > MAX) throw new IOException("too large"); o.write(b, 0, r); }
                ok = n > 0;
            } finally { o.close(); }
        } catch (IOException e) { ok = false; }
        finally { shut(d); }
        if (ok) { end.delete(); ok = part.renameTo(end); }
        if (!ok) { part.delete(); say(out, "426 Upload failed"); return; }
        say(out, "226 Received");
        done.received(end);
    }

    private static void say(OutputStream o, String s) throws IOException { o.write((s + "\r\n").getBytes("UTF-8")); o.flush(); }
}

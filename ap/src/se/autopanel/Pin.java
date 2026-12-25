package se.autopanel;

import java.security.SecureRandom;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Keeps a PIN only as a salted, slow hash. */
final class Pin {
    private static final int ROUNDS = 30000;
    private Pin() { }

    static String make(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return ROUNDS + ":" + hex(salt) + ":" + hex(hash(pin, salt, ROUNDS));
    }

    static boolean check(String stored, String pin) {
        try {
            String[] p = stored.split(":");
            byte[] want = bytes(p[2]), got = hash(pin, bytes(p[1]), Integer.parseInt(p[0]));
            return java.security.MessageDigest.isEqual(want, got);
        } catch (RuntimeException e) { return false; }
    }

    private static byte[] hash(String pin, byte[] salt, int rounds) {
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(new PBEKeySpec(pin.toCharArray(), salt, rounds, 160)).getEncoded(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format("%02x", x)); return s.toString(); }

    private static byte[] bytes(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return b;
    }
}

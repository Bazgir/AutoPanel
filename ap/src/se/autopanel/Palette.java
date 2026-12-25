package se.autopanel;

import android.content.Context;
import android.content.SharedPreferences;

/** The colours a person can choose. Buttons carry dark text, so every accent is light enough to read it on. */
final class Palette {
    static final String[] ACCENTS = {"Amber", "Blue", "Green", "Red", "Purple", "White"};
    /** The accent itself, the text on it, and a deeper shade for thin lines on a light background. */
    private static final int[][] A = {
        {0xffffb454, 0xff221500, 0xffb36b00},
        {0xff6cb8ff, 0xff001a30, 0xff1268b3},
        {0xff6fd68a, 0xff00210c, 0xff1c7a3a},
        {0xffff8a80, 0xff2b0400, 0xffb8322a},
        {0xffc9a4ff, 0xff1d0638, 0xff7440b8},
        {0xffe3e9ea, 0xff14191b, 0xff4a5559},
    };
    static final String[] GROUNDS = {"Standard", "Plain", "Blue", "Forest", "Warm"};
    /** Background, panel and raised, first when dark and then when light. Plain is black or white. */
    private static final int[][] G = {
        {0xff12171a, 0xff1c2428, 0xff2b363b, 0xffeef1f0, 0xffffffff, 0xffdde4e2},
        {0xff000000, 0xff161616, 0xff2a2a2a, 0xffffffff, 0xfff1f1f1, 0xffe0e0e0},
        {0xff0d1626, 0xff16233a, 0xff243552, 0xffe8eef7, 0xffffffff, 0xffd5e0ef},
        {0xff0e1a14, 0xff17271f, 0xff25392e, 0xffe9f2ec, 0xffffffff, 0xffd5e5da},
        {0xff1c1512, 0xff2a201b, 0xff3d2f28, 0xfff6efe9, 0xffffffff, 0xffeaddd2},
    };

    static int accent(Context c) { return pick(c, "accent", A.length); }
    static int ground(Context c) { return pick(c, "ground", G.length); }

    private static int pick(Context c, String key, int n) {
        SharedPreferences p = c.getSharedPreferences("autopanel", Context.MODE_PRIVATE);
        int i = p.getInt(key, 0);
        return i < 0 || i >= n ? 0 : i;
    }

    static int[] accentColors(int i) { return A[i]; }
    static int[] groundColors(int i, boolean dark) { int o = dark ? 0 : 3; return new int[]{G[i][o], G[i][o + 1], G[i][o + 2]}; }
}

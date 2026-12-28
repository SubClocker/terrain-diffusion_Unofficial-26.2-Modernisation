package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.explorer.ExplorerVolcanoes.Ground;
import com.github.xandergos.terraindiffusionmc.explorer.ExplorerVolcanoes.Look;

/**
 * Self-checking test of the rule that says which volcanoes are mountains on the explorer's map
 * ({@link ExplorerVolcanoes#look(Ground, double, double, double)}), on made-up ground; run its main, a second.
 */
public final class ExplorerVolcanoesCheck {
    private static int bad;

    private ExplorerVolcanoesCheck() {
    }

    private static void check(String what, int want, Look got) {
        boolean ok = got.what() == want;
        System.out.println((ok ? "PASS " : "FAIL ") + what + "   [" + got + "]");
        if (!ok) bad++;
    }

    /** A cone on a level: its middle in cells (n + 0.5 is the middle of cell n), its foot's radius in cells. */
    private static double cone(double row, double col, double atRow, double atCol, double high, double foot) {
        double d = Math.hypot(row + 0.5 - atRow, col + 0.5 - atCol) / foot;
        return d >= 1 ? 0 : high * (1 - d);
    }

    public static void main(String[] args) {
        int no = ExplorerVolcanoes.FLAT, yes = ExplorerVolcanoes.MOUNT, open = ExplorerVolcanoes.UNSEEN;
        double arc = 18, giant = 41;   // km
        check("a cone where the volcano is", yes, ExplorerVolcanoes.look((r, c) -> (float) (700 + cone(r, c, 100.5, 200.5, 1500, 2.5)), 100.2, 199.8, arc));
        Look moved = ExplorerVolcanoes.look((r, c) -> (float) (700 + cone(r, c, 101.5, 201.5, 1500, 2.5)), 100.2, 199.8, arc);
        check("the same a cell farther south and east", yes, moved);
        check("... with the sign on its summit", 1, new Look((byte) (moved.row() == 101 && moved.col() == 201 ? 1 : 0), moved.row(), moved.col(), moved.elev(), moved.over()));
        check("a cone three cells away", no, ExplorerVolcanoes.look((r, c) -> (float) (700 + cone(r, c, 103.5, 200.5, 1500, 2.5)), 100.2, 199.8, arc));
        check("level land, however high", no, ExplorerVolcanoes.look((r, c) -> 4200, 100.2, 199.8, arc));
        check("a hill of 250 m", no, ExplorerVolcanoes.look((r, c) -> (float) (700 + cone(r, c, 100.5, 200.5, 250, 2.5)), 100.2, 199.8, arc));
        check("a slope that only goes on up", no, ExplorerVolcanoes.look((r, c) -> 400 + 350 * (c - 195), 100.2, 199.8, arc));
        check("a shoulder of a larger mountain", no, ExplorerVolcanoes.look((r, c) -> (float) (500 + cone(r, c, 100.5, 203.5, 4000, 6)), 100.2, 199.8, arc));
        check("a valley between mountains", no, ExplorerVolcanoes.look((r, c) -> (float) (2500 - cone(r, c, 100.5, 200.5, 1500, 4)), 100.2, 199.8, arc));
        check("a large volcano, 41 km from middle to foot", yes, ExplorerVolcanoes.look((r, c) -> (float) (900 + cone(r, c, 100.5, 200.5, 2100, 5.3)), 100.2, 199.8, giant));
        check("the same with its summit two and a half cells off", yes, ExplorerVolcanoes.look((r, c) -> (float) (900 + cone(r, c, 101.5, 202.5, 2100, 5.3)), 100.2, 199.8, giant));
        check("an island 450 m high in a deep sea", yes, ExplorerVolcanoes.look((r, c) -> (float) (r == 100 && c == 200 ? 450 : -4000), 100.2, 199.8, arc));
        check("an island 90 m high in a deep sea", no, ExplorerVolcanoes.look((r, c) -> (float) (r == 100 && c == 200 ? 90 : -4000), 100.2, 199.8, arc));
        check("a mountain under the sea", no, ExplorerVolcanoes.look((r, c) -> (float) (-4000 + cone(r, c, 100.5, 200.5, 3800, 2.5)), 100.2, 199.8, arc));
        for (int[] gap : new int[][]{{100, 200}, {100, 204}, {97, 197}})
            check("a cell not made yet at " + gap[0] + " " + gap[1], open, ExplorerVolcanoes.look((r, c) -> r == gap[0] && c == gap[1] ? Float.NaN : (float) (700 + cone(r, c, 100.5, 200.5, 1500, 2.5)), 100.2, 199.8, arc));
        System.out.println(bad == 0 ? "ExplorerVolcanoesCheck: ALL PASS" : "ExplorerVolcanoesCheck: " + bad + " FAILED");
        if (bad > 0) System.exit(1);
    }
}

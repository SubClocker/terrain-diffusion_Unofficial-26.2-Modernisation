package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.infinitetensor.FloatTensor;
import com.github.xandergos.terraindiffusionmc.world.WorldBrooks;

import java.util.Locale;

/**
 * Self-checking test of the level a river goes on at behind the edge of the router's cell (run its main; no model runs, half a minute). On made-up
 * ground, a long valley with a ridge across it along a cell's edge: the river is let through the ridge in a gorge, and its water never stands
 * higher behind the edge than it came to it, however high the finished ground is there, also where two such ridges lie one behind the other. With
 * {@code -Dfault=true} the rivers are laid as in worlds made before {@link WorldBrooks#STEEP}, and it has to find a step up.
 */
public final class EdgeLevelsCheck {
    /** The row of cells the valley runs along, and the cell with a ridge along its western edge. */
    private static final int CI = 4, CJ = 4, CELL = 256, LC = 8;
    /** How much higher (m) the water may stand behind an edge than before it. */
    private static final float UP = 0.05f;

    /** @param high of the ridge (m) @param wide half its width (native pixels) @param fall of the valley from cell to cell (m) @param ridges how many, one cell apart */
    private record Valley(float high, float wide, float fall, int ridges) {
        /** Ground (m) at native row i, column j. */
        float at(float i, float j) {
            float y = i / CELL - CI - 0.5f, x = j / CELL - CJ;   // (cells from the valley's middle; inland is east)
            if (x < -3f) return -30f;
            float side = Math.abs(y) % 6f, g = 12f + fall * (x + 3f) + 90f * Math.min(side, 6f - side) + 2f * (float) (Math.sin(i * 0.11) * Math.sin(j * 0.07));
            for (int r = 0; r < ridges; r++) {
                float d = Math.abs(j - (CJ + r) * CELL) / wide;
                if (d < 1f) g += high * (1f - d * d);
            }
            return g;
        }
    }

    private static float[] fine(Valley v, int i0, int j0, int i1, int j1) {
        float[] g = new float[(i1 - i0) * (j1 - j0)];
        for (int i = i0, p = 0; i < i1; i++) for (int j = j0; j < j1; j++) g[p++] = v.at(i + 0.5f, j + 0.5f);
        return g;
    }

    /** The mean of every sample's pixels, as the low-frequency ground has it. */
    private static float[] coarse(Valley v, int i0, int j0, int i1, int j1) {
        float[] g = new float[(i1 - i0) * (j1 - j0)];
        for (int i = i0, p = 0; i < i1; i++) for (int j = j0; j < j1; j++, p++) {
            float sum = 0f;
            for (int a = 0; a < 4; a++) for (int b = 0; b < 4; b++) sum += v.at((i + (a + 0.5f) / 4f) * LC, (j + (b + 0.5f) / 4f) * LC);
            g[p] = sum / 16f;
        }
        return g;
    }

    private static HydroNetwork network(Valley v) {
        return new HydroNetwork((i0, j0, i1, j1) -> {
            int h = i1 - i0, w = j1 - j0;
            float[] d = new float[7 * h * w], g = new float[64];
            for (int c = 0; c < h * w; c++) {
                float sum = 0f;
                for (int a = 0; a < 64; a++) sum += g[a] = v.at((i0 + c / w + (a / 8 + 0.5f) / 8f) * CELL, (j0 + c % w + (a % 8 + 0.5f) / 8f) * CELL);
                java.util.Arrays.sort(g);
                d[c] = root(sum / 64f);
                d[h * w + c] = root(g[3]);
                d[2 * h * w + c] = 12f;
                d[4 * h * w + c] = 1500f;
                d[6 * h * w + c] = 1f;
            }
            return new FloatTensor(new int[]{7, h, w}, d);
        }, 1L);
    }

    private static float root(float m) {
        return Math.signum(m) * (float) Math.sqrt(Math.abs(m));
    }

    /** The largest river that meets the edge between cells cj - 1 and cj: its last vertex there in cell cj, or its first in cell cj - 1. */
    private static float level(RiverRouter.CellRivers c, int cj, boolean last) {
        float edge = cj * CELL - c.oj, most = 0f, level = Float.NaN;
        for (RiverRouter.Reach r : c.reaches) {
            int k = last ? r.n - 1 : 0;
            if (r.discharge == null || r.discharge[k] <= most || Math.abs(r.j[k] - edge) > 0.6f) continue;
            most = r.discharge[k];
            level = r.level[k];
        }
        return level;
    }

    private static int valley(String what, Valley v) {
        RiverRouter router = new RiverRouter(network(v), (i0, j0, i1, j1) -> coarse(v, i0, j0, i1, j1), (i0, j0, i1, j1) -> fine(v, i0, j0, i1, j1), 1L);
        int bad = 0, met = 0, gorges = 0;
        StringBuilder said = new StringBuilder();
        for (int cj = CJ + v.ridges; cj > CJ - 2; cj--) {
            RiverRouter.CellRivers from = router.cell(CI, cj), to = router.cell(CI, cj - 1);
            if (from.notes.indexOf("gorge: exit") >= 0) gorges++;
            float a = level(from, cj, true), b = level(to, cj, false);
            if (Float.isNaN(a) || Float.isNaN(b)) continue;
            met++;
            if (b > a + UP) bad++;
            said.append(String.format(Locale.ROOT, " %.1f|%.1f", a, b));
        }
        boolean good = bad == 0 && met > 0 && gorges >= v.ridges;
        System.out.printf(Locale.ROOT, "%s  %s: %d gorges, %d edges crossed, the water before and behind each:%s; it steps up at %d%n", good ? "ok   " : "WRONG", what, gorges, met, said, bad);
        return good ? 0 : 1;
    }

    public static void main(String[] args) throws Exception {
        LagoonOutletCheck.start(null);
        WorldBrooks.set(Boolean.getBoolean("fault") ? WorldBrooks.MOUTHS : WorldBrooks.CURRENT);
        int bad = valley("a narrow ridge 45 m high", new Valley(45f, 6f, 3f, 1)) + valley("two ridges, one behind the other", new Valley(35f, 20f, 2f, 2));
        System.out.println(bad == 0 ? "ALL GOOD" : bad + " WRONG");
        if (bad > 0) System.exit(1);
    }

    private EdgeLevelsCheck() {
    }
}

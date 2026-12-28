package com.github.xandergos.terraindiffusionmc.worldgen;

/**
 * Self-checking test of {@link BedLevel} (run its main; part of the build). In made ground of mesas, plains and hills: nodes on
 * the edge of two cells must come out the same in both, also where the wide shift bends; no node may be moved too far, nor two neighbours too far apart; ground
 * without walls, rock that is as strong at every height and folded rock leave the beds where they are; and walls must come to
 * stand in stronger beds than without. {@code fault} as argument gives one cell other rock, which must be found.
 */
public final class BedLevelCheck {
    private static final int S = BedLevel.SIDE, E = S - 1;
    private static final double RES = 30;
    private static int fails;

    /** Mesas whose rims stand at heights that change over some 20 km, 260 m over the ground between them, and a plain in the west. */
    private static float ground(long i, long j) {
        double x = j * RES, z = i * RES, base = 900 + 250 * Math.sin(x / 21000 + 1) * Math.cos(z / 17000);
        double mesa = Math.sin(x / 1900 + 0.7 * Math.sin(z / 2300)) + Math.sin(z / 2600 + 0.9 * Math.sin(x / 3100));
        double up = 1 / (1 + Math.exp(-45 * (mesa - 0.4)));
        double plain = 1 / (1 + Math.exp(-(x - 9000) / 900));
        return (float) (base + plain * (260 * up + 25 * Math.sin(x / 700) * Math.sin(z / 800)));
    }

    private static final BedLevel.Ground GROUND = (i0, j0, i1, j1) -> {
        float[] g = new float[(i1 - i0) * (j1 - j0)];
        int q = 0;
        for (int i = i0; i < i1; i++) for (int j = j0; j < j1; j++) g[q++] = ground(i, j);
        return g;
    };

    /** What is known of whole cells: the mean and the low height of every eighth row and column. */
    private static final BedLevel.Cells CELLS = (ci0, cj0, ci1, cj1) -> {
        float[][] h = new float[2][(ci1 - ci0) * (cj1 - cj0)];
        int q = 0;
        for (int ci = ci0; ci < ci1; ci++) {
            for (int cj = cj0; cj < cj1; cj++, q++) {
                float[] g = new float[32 * 32];
                for (int k = 0; k < g.length; k++) h[0][q] += (g[k] = ground(ci * (long) BedLevel.CELL + k / 32 * 8, cj * (long) BedLevel.CELL + k % 32 * 8)) / g.length;
                java.util.Arrays.sort(g);
                h[1][q] = g[g.length / 20];
            }
        }
        return h;
    };

    /** Wide nodes that all lie elsewhere, which no ground makes: the worst case for the seams. */
    private static final BedLevel.Nodes ROUGH = (ci, cj) -> Math.floorMod(ci * 7919 + cj * 104729, 61) * 10 - 300;
    private static final BedLevel.Nodes NONE = (ci, cj) -> 0f;

    /** Beds of 250 m, hard over soft, nearly level. */
    private static float bed(double x, double z, double y, double begin) {
        double d = (begin + 0.004 * x - y) / 500;
        return d - Math.floor(d) < 0.5 ? 1f : -0.7f;
    }

    private static BedLevel.Beds beds(double begin, double level) {
        return new BedLevel.Beds() {
            @Override
            public void strength(double x, double z, double regional, double low, float[] out) {
                for (int k = 0; k < out.length; k++) out[k] = bed(x, z, low + k * BedLevel.RISE, begin);
            }

            @Override
            public double level(double x, double z) {
                return level;
            }
        };
    }

    public static void main(String[] args) {
        boolean fault = args.length > 0;
        BedLevel.Beds rock = beds(0, 1);
        int far = 0, apart = 0, differ = 0, moved = 0;
        double before = 0, after = 0, walls = 0;
        float[][][] all = new float[4][4][];
        float[][][] rough = new float[4][4][];
        int seams = 0;
        for (int a = 0; a < 4; a++) {
            for (int b = 0; b < 4; b++) {
                float[] n = rough[a][b] = BedLevel.cell(GROUND, rock, ROUGH, a - 2, b - 1, RES);
                for (int k = 0; k < S; k++) {
                    if (a > 0 && n[k] != rough[a - 1][b][E * S + k]) seams++;
                    if (b > 0 && n[k * S] != rough[a][b - 1][k * S + E]) seams++;
                }
            }
        }
        is("no seam between cells where every wide node wants something else", seams == 0);
        for (int a = 0; a < 4; a++) {
            for (int b = 0; b < 4; b++) {
                // (cells on both sides of 0)
                float[] n = all[a][b] = BedLevel.cell(GROUND, fault && a == 1 && b == 2 ? beds(90, 1) : rock, NONE, a - 2, b - 1, RES);
                for (int k = 0; k < n.length; k++) {
                    if (Math.abs(n[k]) > BedLevel.MOST) far++;
                    if (n[k] != 0) moved++;
                    if (k % S < E && Math.abs(n[k] - n[k + 1]) > BedLevel.BEND || k / S < E && Math.abs(n[k] - n[k + S]) > BedLevel.BEND) apart++;
                    if (a > 0 && k / S == 0 && n[k] != all[a - 1][b][E * S + k]) differ++;
                    if (b > 0 && k % S == 0 && n[k] != all[a][b - 1][k + E]) differ++;
                }
                for (int r = 0; r < BedLevel.CELL; r += 2) {
                    for (int c = 0; c < BedLevel.CELL; c += 2) {
                        long i = (a - 2L) * BedLevel.CELL + r, j = (b - 1L) * BedLevel.CELL + c;
                        double g = ground(i, j), up = Math.hypot(ground(i + 1, j) - ground(i - 1, j), ground(i, j + 1) - ground(i, j - 1)) / (2 * RES);
                        if (up < 1.2) continue;
                        double x = (j + 0.5) * RES, z = (i + 0.5) * RES;
                        walls++;
                        before += bed(x, z, g, 0);
                        after += bed(x, z, g - BedLevel.between(n, r + 0.5, c + 0.5), 0);
                    }
                }
            }
        }
        System.out.printf(java.util.Locale.ROOT, "  %d of %d nodes moved; strength of the walls (%.0f) %.2f before, %.2f after%n", moved, 16 * S * S, walls, before / walls, after / walls);
        is("nodes on an edge come out the same in both cells", differ == 0);
        is("none is moved further than " + BedLevel.MOST + " m", far == 0);
        is("neighbours differ by " + BedLevel.BEND + " m at most", apart == 0);
        is("walls stand in stronger beds than before", walls > 1000 && after > before + 0.25 * walls);
        is("ground without walls leaves the beds where they are", still(BedLevel.cell((i0, j0, i1, j1) -> {
            float[] g = GROUND.get(i0, j0, i1, j1);
            for (int k = 0; k < g.length; k++) g[k] = 900 + 0.1f * (g[k] - 900);
            return g;
        }, rock, NONE, 0, 1, RES)));
        is("rock as strong at every height stays where it is", still(BedLevel.cell(GROUND, (x, z, regional, low, out) -> java.util.Arrays.fill(out, 0.9f), NONE, 0, 1, RES)));
        is("folded rock stays where it is", still(BedLevel.cell(GROUND, beds(0, 0), NONE, 0, 1, RES)));
        wide(rock);
        // whatever the edges come to be: no two neighbours too far apart
        java.util.Random dice = new java.util.Random(7);
        int torn = 0;
        for (int t = 0; t < 400; t++) {
            float[][] gain = new float[S * S][2 * BedLevel.MOST / BedLevel.RISE + 1];
            for (float[] g : gain) {
                int peak = dice.nextInt(g.length);
                for (int k = 0; k < g.length; k++) g[k] = dice.nextInt(3) == 0 ? dice.nextFloat() : -Math.abs(k - peak);
            }
            int[] at = BedLevel.choose(gain);
            for (int k = 0; k < at.length; k++) {
                int most = BedLevel.BEND / BedLevel.RISE;
                if (at[k] < 0 || at[k] >= gain[0].length || k % S < E && Math.abs(at[k] - at[k + 1]) > most || k / S < E && Math.abs(at[k] - at[k + S]) > most) torn++;
            }
        }
        is("no tear between nodes that all want something else", torn == 0);
        System.out.println(fails == 0 ? "BedLevelCheck: ok" : "BedLevelCheck: " + fails + " faults");
        if (fails > 0) System.exit(1);
    }

    /** The wide shift: the thick weak rock gets out of the way of the walls, and nothing moves for no reason. */
    private static void wide(BedLevel.Beds rock) {
        // 600 m of strong rock over 400 m of weak rock, begun at every height
        double before = 0, after = 0;
        int far = 0, n = 0;
        for (int begin = 0; begin < 1000; begin += 50) {
            int from = begin;
            BedLevel.Beds pile = (x, z, regional, low, out) -> {
                for (int k = 0; k < out.length; k++) out[k] = thick(from - low - k * BedLevel.RISE);
            };
            for (int c = 4; c <= 8; c += 4) {
                float s = BedLevel.wide(CELLS, pile, NONE, 0, c, RES);
                if (Math.abs(s) > BedLevel.WIDE_MOST) far++;
                float[][] h = CELLS.get(-1, c - 1, 1, c + 1);
                for (int k = 0; k < 4; k++, n++) {
                    before += thick(from - h[0][k]);
                    after += thick(from + s - h[0][k]);
                }
            }
        }
        System.out.printf(java.util.Locale.ROOT, "  strength at the mean height of the cells around a wide node: %.2f before, %.2f after%n", before / n, after / n);
        is("the wide shift is " + BedLevel.WIDE_MOST + " m at most", far == 0);
        is("the wide shift brings strong rock to the height of the walls", after / n > before / n + 0.4);
        // the same nodes asked for from the north-west, from the south-east and all over the place: whoever comes first, they stay the same
        int[] order = new int[121];
        for (int k = 0; k < 121; k++) order[k] = k;
        java.util.Random dice = new java.util.Random(11);
        float[][] found = new float[3][121];
        int deep = 0;
        for (int way = 0; way < 3; way++) {
            java.util.Map<Integer, Float> kept = new java.util.HashMap<>();
            int[] depth = new int[2];
            BedLevel.Nodes[] own = new BedLevel.Nodes[1];
            own[0] = (ci, cj) -> {
                int key = (ci + 500) * 1000 + cj + 500;
                Float known = kept.get(key);
                if (known != null) return known;
                depth[1] = Math.max(depth[1], ++depth[0]);
                float s = BedLevel.wide(CELLS, rock, own[0], ci, cj, RES);
                depth[0]--;
                kept.put(key, s);
                return s;
            };
            if (way == 2) for (int k = 120; k > 0; k--) {
                int other = dice.nextInt(k + 1), was = order[k];
                order[k] = order[other];
                order[other] = was;
            }
            for (int k = 0; k < 121; k++) {
                int at = way == 1 ? 120 - k : order[k];
                found[way][at] = own[0].get((at / 11 - 5) * BedLevel.WIDE, (at % 11 - 5) * BedLevel.WIDE);
            }
            deep = Math.max(deep, depth[1]);
        }
        int moved = 0;
        for (float s : found[0]) if (s != 0) moved++;
        is("wide nodes come out the same in whatever order they are asked for (" + moved + " of 121 moved)",
                moved > 20 && java.util.Arrays.equals(found[0], found[1]) && java.util.Arrays.equals(found[0], found[2]));
        is("a wide node asks for its neighbours at most, and these for no others", deep == 2);
        is("plains leave the wide shift at 0", BedLevel.wide((a, b, c, d) -> {
            float[][] h = new float[2][(c - a) * (d - b)];
            java.util.Arrays.fill(h[0], 500);
            java.util.Arrays.fill(h[1], 460);
            return h;
        }, rock, NONE, 0, 0, RES) == 0);
        is("rock as strong at every height leaves the wide shift at 0", BedLevel.wide(CELLS, (x, z, regional, low, out) -> java.util.Arrays.fill(out, 0.9f), NONE, 0, 4, RES) == 0);
    }

    private static float thick(double depth) {
        return Math.floorMod((int) Math.floor(depth), 1000) < 600 ? 1f : -0.7f;
    }

    private static boolean still(float[] n) {
        for (float v : n) if (v != 0) return false;
        return true;
    }

    private static void is(String what, boolean so) {
        System.out.println((so ? "  ok     " : "  FAULT  ") + what);
        if (!so) fails++;
    }
}
